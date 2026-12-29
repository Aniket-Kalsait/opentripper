package com.opentripper;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Binder;
import android.os.Build;
import android.os.IBinder;

/**
 * Foreground Service for OpenTripper.
 * Stops completely (and removes notification) when cleared from Recents.
 */
public class TripperService extends Service implements TripperBridge.Listener {

    private static final String CHANNEL_ID = "opentripper_fg_channel";
    private static final int NOTIFICATION_ID = 1001;

    private static TripperService instance = null;

    public static TripperService getInstance() {
        return instance;
    }

    public class LocalBinder extends Binder {
        public TripperService getService() {
            return TripperService.this;
        }
    }

    private final IBinder binder = new LocalBinder();
    private TripperBridge bridge;
    private DisplayCoordinator displayCoordinator;
    private SharedPreferences prefs;
    private TripperBridge.Listener uiListener = null;
    private volatile boolean shuttingDown = false;
    private volatile boolean foregroundStarted = false;

    @Override
    public void onCreate() {
        super.onCreate();
        shuttingDown = false;
        instance = this;
        prefs = getSharedPreferences("opentripper_prefs", Context.MODE_PRIVATE);

        bridge = new TripperBridge(this, this);
        displayCoordinator = new DisplayCoordinator(this, bridge);

        TurnByTurnService.setLeftHandTraffic(prefs.getBoolean("left_hand_traffic", true));
        TurnByTurnService.ensureServiceBound(this);
        createNotificationChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (shuttingDown) return START_NOT_STICKY;

        try {
            startForeground(NOTIFICATION_ID, buildForegroundNotification("Waiting for the bike..."));
            foregroundStarted = true;
        } catch (SecurityException se) {
            onLog("Foreground service permission missing: " + se.getMessage(), "err");
        }

        boolean autoConnect = prefs.getBoolean("auto_connect", false);
        boolean forceConnect = intent != null && TripperActionReceiver.ACTION_CONNECT.equals(intent.getAction());
        if ((autoConnect || forceConnect) && bridge != null && !bridge.isConnected()) {
            bridge.startConnect();
        }

        return START_NOT_STICKY;
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        shutdownCompletely();
        super.onTaskRemoved(rootIntent);
    }

    private synchronized void shutdownCompletely() {
        if (shuttingDown) return;
        shuttingDown = true;
        uiListener = null;
        if (instance == this) {
            instance = null;
        }

        // 1. Stop bridge FIRST with listener nulled so no async DISCONNECTED callback re-posts notification!
        if (bridge != null) {
            bridge.shutdown();
        }
        // 2. Stop GPS, sensors, receivers, crash detector, TTS, GPX replay
        if (displayCoordinator != null) {
            displayCoordinator.shutdown();
        }
        // 3. Remove foreground notification and cancel explicitly
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE);
            } else {
                stopForeground(true);
            }
        } catch (Throwable ignored) {}
        foregroundStarted = false;
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) {
            nm.cancel(NOTIFICATION_ID);
            nm.cancelAll();
        }
        TripperWidgetProvider.refreshAll(this);
        stopSelf();
    }

    public void updateNotificationStatus(String text) {
        if (shuttingDown || !foregroundStarted) return;
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) {
            nm.notify(NOTIFICATION_ID, buildForegroundNotification(text));
        }
    }

    public void setUiListener(TripperBridge.Listener listener) {
        this.uiListener = listener;
        if (this.uiListener != null && bridge != null) {
            this.uiListener.onStateChanged(bridge.getState());
        }
    }

    public TripperBridge getBridge() {
        return bridge;
    }

    public DisplayCoordinator getDisplayCoordinator() {
        return displayCoordinator;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return binder;
    }

    @Override
    public void onDestroy() {
        shutdownCompletely();
        super.onDestroy();
    }

    @Override
    public void onStateChanged(TripperBridge.State state) {
        if (shuttingDown) return;

        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (state == TripperBridge.State.CONNECTED) {
            if (displayCoordinator != null) {
                displayCoordinator.onConnected();
            }
            if (foregroundStarted && nm != null) {
                nm.notify(NOTIFICATION_ID, buildForegroundNotification("🟢 Connected to Tripper Pod (Hunter 350)"));
            }
        } else if (state == TripperBridge.State.DISCONNECTED) {
            if (displayCoordinator != null) {
                displayCoordinator.onDisconnected();
            }
            if (foregroundStarted && nm != null) {
                nm.notify(NOTIFICATION_ID, buildForegroundNotification("🔴 Bike disconnected. Services paused."));
            }
        }

        if (uiListener != null) {
            uiListener.onStateChanged(state);
        }
        TripperWidgetProvider.refreshAll(this);
    }

    @Override
    public void onLog(String message, String type) {
        if (shuttingDown) return;
        if (uiListener != null) {
            uiListener.onLog(message, type);
        }
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID,
                "OpenTripper connection service",
                NotificationManager.IMPORTANCE_LOW
            );
            channel.setDescription("Keeps the Tripper Pod connected while riding");
            channel.setShowBadge(false);
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) {
                nm.createNotificationChannel(channel);
            }
        }
    }

    private Notification buildForegroundNotification(String statusText) {
        Intent notificationIntent = new Intent(this, MainActivity.class);
        PendingIntent pendingIntent = PendingIntent.getActivity(
            this,
            0,
            notificationIntent,
            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT
        );

        Notification.Builder builder;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            builder = new Notification.Builder(this, CHANNEL_ID);
        } else {
            builder = new Notification.Builder(this);
        }

        return builder
            .setContentTitle("OpenTripper")
            .setContentText(statusText)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .build();
    }
}
