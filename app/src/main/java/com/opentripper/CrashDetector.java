package com.opentripper;

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.SystemClock;

/**
 * Optional accelerometer impact detector (default OFF).
 * Triggers onImpactDetected() only after a severe spike (> 3.8 G) followed by cooldown.
 */
public class CrashDetector implements SensorEventListener {

    public interface Listener {
        void onPossibleCrashDetected(float peakG);
    }

    private static final float IMPACT_THRESHOLD_G = 3.8f;
    private static final float STILL_DELTA_G = 0.28f;
    private static final long STILL_CONFIRM_MS = 3000L;
    private static final long COOLDOWN_MS = 60000L;

    private final SensorManager sensorManager;
    private final Sensor accelerometer;
    private final Listener listener;
    private boolean active = false;
    private long lastTriggerMs = 0;

    private boolean awaitingStillness = false;
    private float pendingPeakG = 0f;
    private long impactTimeMs = 0L;
    private long stillSinceMs = 0L;

    public CrashDetector(Context context, Listener listener) {
        this.sensorManager = (SensorManager) context.getApplicationContext().getSystemService(Context.SENSOR_SERVICE);
        this.accelerometer = sensorManager != null ? sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) : null;
        this.listener = listener;
    }

    public void start() {
        if (active || sensorManager == null || accelerometer == null) return;
        awaitingStillness = false;
        stillSinceMs = 0L;
        sensorManager.registerListener(this, accelerometer, SensorManager.SENSOR_DELAY_NORMAL);
        active = true;
    }

    public void stop() {
        if (!active || sensorManager == null) return;
        try {
            sensorManager.unregisterListener(this);
        } catch (Throwable ignored) {}
        active = false;
        awaitingStillness = false;
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        if (!active || event == null || event.values == null || event.values.length < 3) return;
        float x = event.values[0];
        float y = event.values[1];
        float z = event.values[2];
        double magnitudeG = Math.sqrt(x * x + y * y + z * z) / SensorManager.GRAVITY_EARTH;
        long now = SystemClock.elapsedRealtime();

        if (!awaitingStillness) {
            if (magnitudeG >= IMPACT_THRESHOLD_G && (now - lastTriggerMs >= COOLDOWN_MS)) {
                awaitingStillness = true;
                pendingPeakG = (float) magnitudeG;
                impactTimeMs = now;
                stillSinceMs = 0L;
            }
            return;
        }

        // Cancel if user keeps riding/moving strongly for > 12s after the bump
        if (now - impactTimeMs > 12000L) {
            awaitingStillness = false;
            return;
        }

        // Confirm sustained stillness (~1.0 G +/- STILL_DELTA_G) for STILL_CONFIRM_MS
        if (Math.abs(magnitudeG - 1.0) <= STILL_DELTA_G) {
            if (stillSinceMs == 0L) {
                stillSinceMs = now;
            } else if (now - stillSinceMs >= STILL_CONFIRM_MS) {
                awaitingStillness = false;
                lastTriggerMs = now;
                if (listener != null) {
                    listener.onPossibleCrashDetected(pendingPeakG);
                }
            }
        } else {
            stillSinceMs = 0L;
        }
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {}
}
