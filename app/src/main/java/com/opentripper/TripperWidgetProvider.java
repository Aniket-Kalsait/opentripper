package com.opentripper;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.widget.RemoteViews;

/**
 * Home Screen Widget for OpenTripper (Samsung S25+ One UI home screen).
 * Displays live connection state, active mode / speed, and provides
 * one-tap Open & Connect/Disconnect actions.
 */
public class TripperWidgetProvider extends AppWidgetProvider {

    @Override
    public void onUpdate(Context context, AppWidgetManager appWidgetManager, int[] appWidgetIds) {
        for (int id : appWidgetIds) {
            updateWidget(context, appWidgetManager, id);
        }
    }

    public static void refreshAll(Context context) {
        try {
            AppWidgetManager mgr = AppWidgetManager.getInstance(context);
            int[] ids = mgr.getAppWidgetIds(new ComponentName(context, TripperWidgetProvider.class));
            for (int id : ids) {
                updateWidget(context, mgr, id);
            }
        } catch (Throwable ignored) {}
    }

    private static void updateWidget(Context context, AppWidgetManager mgr, int widgetId) {
        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.widget_tripper);
        TripperService svc = TripperService.getInstance();
        boolean connected = svc != null && svc.getBridge() != null && svc.getBridge().isConnected();

        String statusLabel = connected ? "CONNECTED (RE_DISP)" : "DISCONNECTED";
        String detailLabel = "Tap Connect or Open";
        if (connected && svc.getDisplayCoordinator() != null) {
            DisplayCoordinator dc = svc.getDisplayCoordinator();
            detailLabel = dc.getCurrentSpeedKmH() + " km/h • Trip " + String.format(java.util.Locale.US, "%.1f km", dc.getTripDistanceKm());
        }

        views.setTextViewText(R.id.tvWidgetStatus, statusLabel);
        views.setTextViewText(R.id.tvWidgetDetail, detailLabel);
        views.setTextViewText(R.id.btnWidgetToggle, connected ? "Disconnect" : "Connect");

        Intent openIntent = new Intent(context, MainActivity.class);
        PendingIntent openPending = PendingIntent.getActivity(
                context, 0, openIntent, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        views.setOnClickPendingIntent(R.id.widgetRoot, openPending);

        Intent toggleIntent = new Intent(context, TripperActionReceiver.class);
        toggleIntent.setAction(connected ? TripperActionReceiver.ACTION_DISCONNECT : TripperActionReceiver.ACTION_CONNECT);
        PendingIntent togglePending = PendingIntent.getBroadcast(
                context, 1, toggleIntent, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        views.setOnClickPendingIntent(R.id.btnWidgetToggle, togglePending);

        mgr.updateAppWidget(widgetId, views);
    }
}
