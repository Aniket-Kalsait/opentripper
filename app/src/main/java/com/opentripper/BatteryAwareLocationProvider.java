package com.opentripper;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

/**
 * Provedor de Velocidade e Localização com Gestão Agressiva de Bateria.
 * 
 * REGRA DE OURO: Só requisita dados de satélite do GPS quando explicitamente iniciado.
 * Ao chamar stop(), desregistra imediatamente todos os listeners do LocationManager,
 * garantindo que o chip GPS desligue e não consuma bateria com a moto parada.
 */
public class BatteryAwareLocationProvider implements LocationListener {

    public interface SpeedListener {
        void onSpeedUpdated(int speedKmH, float bearing, float tripDistanceKm);
        void onGpsStatusChanged(boolean active, String status);
        default void onLocationFix(Location location, int speedKmH, float tripDistanceKm) {}
    }

    private static final long STALE_GPS_TIMEOUT_MS = 5000L;

    private final Context context;
    private final SpeedListener listener;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private LocationManager locationManager;

    private boolean isRunning = false;
    private Location lastLocation = null;
    private float lastBearing = -1.0f;
    private float tripDistanceMeters = 0.0f;
    private long lastSpeedUpdateTime = 0;

    private final Runnable staleGpsChecker = new Runnable() {
        @Override
        public void run() {
            if (!isRunning) return;
            long age = SystemClock.elapsedRealtime() - lastSpeedUpdateTime;
            if (lastSpeedUpdateTime > 0 && age >= STALE_GPS_TIMEOUT_MS && listener != null) {
                listener.onSpeedUpdated(0, lastBearing, tripDistanceMeters / 1000.0f);
            }
            handler.postDelayed(this, STALE_GPS_TIMEOUT_MS);
        }
    };

    public BatteryAwareLocationProvider(Context context, SpeedListener listener) {
        this.context = context.getApplicationContext();
        this.listener = listener;
        this.locationManager = (LocationManager) this.context.getSystemService(Context.LOCATION_SERVICE);
    }

    /**
     * Inicia a captura de satélite do GPS e provedores auxiliares.
     * Deve ser chamado SOMENTE após o Tripper Pod estar fisicamente conectado.
     */
    public synchronized boolean start() {
        if (isRunning) return true;

        if (context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            if (listener != null) {
                listener.onGpsStatusChanged(false, "GPS permission required");
            }
            return false;
        }

        if (locationManager == null) {
            locationManager = (LocationManager) context.getSystemService(Context.LOCATION_SERVICE);
        }

        if (locationManager == null) {
            if (listener != null) {
                listener.onGpsStatusChanged(false, "GPS service unavailable");
            }
            return false;
        }

        boolean gpsEnabled = false;
        boolean networkEnabled = false;
        try {
            gpsEnabled = locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER);
            networkEnabled = locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER);
        } catch (Exception ignored) {}

        if (!gpsEnabled && !networkEnabled) {
            if (listener != null) {
                listener.onGpsStatusChanged(false, "Location services are off");
            }
            return false;
        }

        try {
            boolean registeredAny = false;
            if (gpsEnabled) {
                locationManager.requestLocationUpdates(
                    LocationManager.GPS_PROVIDER,
                    1000L,
                    0.0f,
                    this
                );
                registeredAny = true;
            }

            if (networkEnabled) {
                try {
                    locationManager.requestLocationUpdates(
                        LocationManager.NETWORK_PROVIDER,
                        2000L,
                        0.0f,
                        this
                    );
                    registeredAny = true;
                } catch (Exception ignored) {}
            }

            if (registeredAny) {
                isRunning = true;
                lastSpeedUpdateTime = SystemClock.elapsedRealtime();
                handler.removeCallbacks(staleGpsChecker);
                handler.postDelayed(staleGpsChecker, STALE_GPS_TIMEOUT_MS);
                if (listener != null) {
                    listener.onGpsStatusChanged(true, "GPS active (speed tracking)");
                }

                // Tenta carregar última localização conhecida imediatamente
                try {
                    Location lastKnown = null;
                    if (gpsEnabled) lastKnown = locationManager.getLastKnownLocation(LocationManager.GPS_PROVIDER);
                    if (lastKnown == null && networkEnabled) lastKnown = locationManager.getLastKnownLocation(LocationManager.NETWORK_PROVIDER);
                    if (lastKnown != null) {
                        onLocationChanged(lastKnown);
                    }
                } catch (Exception ignored) {}

                return true;
            }
            return false;
        } catch (SecurityException se) {
            if (listener != null) {
                listener.onGpsStatusChanged(false, "Security error while starting GPS");
            }
            return false;
        }
    }

    /**
     * Desliga instantaneamente as requisições de satélite para poupar 100% da bateria.
     * Chamado imediatamente na desconexão BLE da moto.
     */
    public synchronized void stop() {
        if (!isRunning) return;

        if (locationManager != null) {
            try {
                locationManager.removeUpdates(this);
            } catch (Exception ignored) {}
        }

        handler.removeCallbacks(staleGpsChecker);
        isRunning = false;
        lastLocation = null;
        lastSpeedUpdateTime = 0;
        if (listener != null) {
            listener.onGpsStatusChanged(false, "GPS paused (saving battery)");
        }
    }

    public synchronized void resetTripDistance() {
        this.tripDistanceMeters = 0.0f;
    }

    public float getTripDistanceKm() {
        return tripDistanceMeters / 1000.0f;
    }

    public boolean isRunning() {
        return isRunning;
    }

    @Override
    public void onLocationChanged(Location location) {
        if (location == null || !isRunning) return;

        // 1. Calcula a velocidade em km/h
        int speedKmH = 0;
        if (location.hasSpeed()) {
            speedKmH = Math.round(location.getSpeed() * 3.6f);
        } else if (lastLocation != null) {
            // Fallback manual por delta de distância se o hardware não reportar hasSpeed
            long dtMs = location.getTime() - lastLocation.getTime();
            if (dtMs > 0 && dtMs < 5000) {
                float distM = lastLocation.distanceTo(location);
                speedKmH = Math.round((distM / (dtMs / 1000.0f)) * 3.6f);
            }
        }

        // Filtra ruído de satélite parado (abaixo de 2 km/h considera 0 km/h)
        if (speedKmH < 2) {
            speedKmH = 0;
        }

        // 2. Acumula distância de viagem (apenas se tiver boa precisão para evitar saltos falsos)
        if (lastLocation != null && location.hasAccuracy() && location.getAccuracy() < 30.0f) {
            float deltaDist = lastLocation.distanceTo(location);
            if (deltaDist > 1.0f && deltaDist < 300.0f) { // descarta saltos anômalos
                tripDistanceMeters += deltaDist;
            }
        }

        lastLocation = location;
        lastSpeedUpdateTime = SystemClock.elapsedRealtime();

        float bearing = location.hasBearing() ? location.getBearing() : -1.0f;
        if (bearing >= 0.0f) {
            lastBearing = bearing;
        }

        if (listener != null) {
            listener.onSpeedUpdated(speedKmH, bearing, tripDistanceMeters / 1000.0f);
            listener.onLocationFix(location, speedKmH, tripDistanceMeters / 1000.0f);
        }
    }

    @Override public void onStatusChanged(String provider, int status, Bundle extras) {}
    @Override public void onProviderEnabled(String provider) {}
    @Override public void onProviderDisabled(String provider) {
        if (LocationManager.GPS_PROVIDER.equals(provider) && isRunning) {
            if (locationManager != null && !locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                stop();
            }
        }
    }
}
