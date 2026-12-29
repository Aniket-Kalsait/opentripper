package com.opentripper;

/**
 * Tracks Hunter 350 estimated fuel remaining (supports partial INR/liter refills!),
 * fuel range, and maintenance countdowns from GPS trip deltas.
 * Defaults: 13 L tank, 36 km/L average, 500 km chain lube, 5000 km service.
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
            lastTripKm = sessionTripKm;
            return;
        }
        float delta = sessionTripKm - lastTripKm;
        if (delta >= 0.05f && delta < 50.0f) {
            float litersUsed = delta / Math.max(1f, prefs.getAvgKmPerLiter());
            prefs.setFuelRemainingLiters(prefs.getFuelRemainingLiters() - litersUsed);
            prefs.setKmSinceRefill(prefs.getKmSinceRefill() + delta);
            prefs.setKmSinceChainLube(prefs.getKmSinceChainLube() + delta);
            prefs.setKmSinceService(prefs.getKmSinceService() + delta);
            lastTripKm = sessionTripKm;
        }
    }

    public void resetSessionBaseline() {
        lastTripKm = 0.0f;
    }

    public float getFuelRemainingLiters() {
        return prefs.getFuelRemainingLiters();
    }

    public int getEstimatedRangeKm() {
        return Math.max(0, Math.round(prefs.getFuelRemainingLiters() * prefs.getAvgKmPerLiter()));
    }

    public int getChainRemainingKm() {
        return Math.round(DEFAULT_CHAIN_INTERVAL_KM - prefs.getKmSinceChainLube());
    }

    public int getServiceRemainingKm() {
        return Math.round(DEFAULT_SERVICE_INTERVAL_KM - prefs.getKmSinceService());
    }

    /** Full tank refill (resets tank to full capacity). */
    public void markRefilled() {
        prefs.setFuelRemainingLiters(prefs.getTankCapacityLiters());
        prefs.setKmSinceRefill(0.0f);
    }

    /** Adds partial fuel in liters (capped at tank capacity). Returns true if capped at full. */
    public boolean addFuelLiters(float litersAdded) {
        float before = prefs.getFuelRemainingLiters();
        float target = before + Math.max(0f, litersAdded);
        float cap = prefs.getTankCapacityLiters();
        prefs.setFuelRemainingLiters(Math.min(cap, target));
        prefs.setKmSinceRefill(Math.max(0f, (cap - prefs.getFuelRemainingLiters()) * prefs.getAvgKmPerLiter()));
        return target > cap + 0.01f;
    }

    /** Adds partial fuel by INR amount using given price per liter. Returns liters actually added. */
    public float addFuelAmountInr(float amountInr, float pricePerLiter) {
        float liters = FuelPriceHelper.computeLiters(amountInr, pricePerLiter);
        addFuelLiters(liters);
        return liters;
    }

    public void markChainLubed() { prefs.setKmSinceChainLube(0.0f); }
    public void markServiced() { prefs.setKmSinceService(0.0f); }
}
