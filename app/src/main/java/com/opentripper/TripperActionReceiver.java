package com.opentripper;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

/**
 * Automation Broadcast API for Samsung Modes & Routines, Tasker, and MacroDroid.
 *
 * Supported actions:
 *   com.opentripper.ACTION_CONNECT
 *   com.opentripper.ACTION_DISCONNECT
 *   com.opentripper.ACTION_MODE_SPEED
 *   com.opentripper.ACTION_MODE_COMPASS
 *   com.opentripper.ACTION_MODE_FUEL
 *   com.opentripper.ACTION_TOGGLE_NIGHT
 *   com.opentripper.ACTION_RESET_TRIP
 */
public class TripperActionReceiver extends BroadcastReceiver {

    public static final String ACTION_CONNECT = "com.opentripper.ACTION_CONNECT";
    public static final String ACTION_DISCONNECT = "com.opentripper.ACTION_DISCONNECT";
    public static final String ACTION_MODE_SPEED = "com.opentripper.ACTION_MODE_SPEED";
    public static final String ACTION_MODE_COMPASS = "com.opentripper.ACTION_MODE_COMPASS";
    public static final String ACTION_MODE_FUEL = "com.opentripper.ACTION_MODE_FUEL";
    public static final String ACTION_TOGGLE_NIGHT = "com.opentripper.ACTION_TOGGLE_NIGHT";
    public static final String ACTION_RESET_TRIP = "com.opentripper.ACTION_RESET_TRIP";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || intent.getAction() == null) return;
        String action = intent.getAction();
        TripperService svc = TripperService.getInstance();
        TripperPrefs prefs = new TripperPrefs(context);

        switch (action) {
            case ACTION_CONNECT:
                Intent startIntent = new Intent(context, TripperService.class);
                startIntent.setAction(ACTION_CONNECT);
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        context.startForegroundService(startIntent);
                    } else {
                        context.startService(startIntent);
                    }
                } catch (Throwable ignored) {}
                break;

            case ACTION_DISCONNECT:
                if (svc != null && svc.getBridge() != null) {
                    svc.getBridge().disconnect();
                }
                break;

            case ACTION_MODE_SPEED:
                if (svc != null && svc.getDisplayCoordinator() != null) {
                    svc.getDisplayCoordinator().setCruiseMode(DisplayCoordinator.CruiseMode.SPEEDOMETER);
                }
                break;

            case ACTION_MODE_COMPASS:
                if (svc != null && svc.getDisplayCoordinator() != null) {
                    svc.getDisplayCoordinator().setCruiseMode(DisplayCoordinator.CruiseMode.COMPASS);
                }
                break;

            case ACTION_MODE_FUEL:
                if (svc != null && svc.getDisplayCoordinator() != null) {
                    svc.getDisplayCoordinator().setCruiseMode(DisplayCoordinator.CruiseMode.FUEL_RANGE);
                }
                break;

            case ACTION_TOGGLE_NIGHT:
                String cur = prefs.getNightMode();
                String next = TripperPrefs.NIGHT_NIGHT.equals(cur) ? TripperPrefs.NIGHT_DAY : TripperPrefs.NIGHT_NIGHT;
                prefs.setNightMode(next);
                if (svc != null && svc.getDisplayCoordinator() != null) {
                    svc.getDisplayCoordinator().updateScreenAndMirror();
                }
                break;

            case ACTION_RESET_TRIP:
                if (svc != null && svc.getDisplayCoordinator() != null) {
                    svc.getDisplayCoordinator().resetTripDistance();
                }
                break;
        }
    }
}
