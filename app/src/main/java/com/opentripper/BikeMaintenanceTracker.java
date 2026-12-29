package com.opentripper;

/**
 * Estimates Hunter 350 fuel range and maintenance countdowns from GPS trip deltas.
 * Defaults: 13 L tank, 36 km/L average (~468 km range), 500 km chain lube, 5000 km service.
 */
public class BikeMaintenanceTracker {

    public static final float DEFAULT_CHAIN_INTERVAL_KM = 500.0f;
    public static final float DEFAULT_SERVICE_INTERVAL_KM = 5000.0f;

    private final TripperPrefs prefs;
    private float lastTripKm = 0.0f;

    public BikeMaintenanceTracker(TripperPrefs prefs) {
        this.prefs = prefs;
    }

    public synchronized void onTripUpdated(float sessionTripKm) {
        if (sessionTripKm < lastTripKm) {
            // Session reset
            lastTripKm = sessionTripKm;
            return;
        }
        float delta = sessionTripKm - lastTripKm;
        if (delta >= 0.05f && delta < 50.0f) {
            prefs.setKmSinceRefill(prefs.getKmSinceRefill() + delta);
            prefs.setKmSinceChainLube(prefs.getKmSinceChainLube() + delta);
            prefs.setKmSinceService(prefs.getKmSinceService() + delta);
            lastTripKm = sessionTripKm;
        }
    }

    public void resetSessionBaseline() {
        lastTripKm = 0.0f;
    }

    public int getEstimatedRangeKm() {
        float fullRange = prefs.getTankCapacityLiters() * prefs.getAvgKmPerLiter();
        return Math.max(0, Math.round(fullRange - prefs.getKmSinceRefill()));
    }

    public int getChainRemainingKm() {
        return Math.round(DEFAULT_CHAIN_INTERVAL_KM - prefs.getKmSinceChainLube());
    }

    public int getServiceRemainingKm() {
        return Math.round(DEFAULT_SERVICE_INTERVAL_KM - prefs.getKmSinceService());
    }

    public void markRefilled() { prefs.setKmSinceRefill(0.0f); }
    public void markChainLubed() { prefs.setKmSinceChainLube(0.0f); }
    public void markServiced() { prefs.setKmSinceService(0.0f); }
}
