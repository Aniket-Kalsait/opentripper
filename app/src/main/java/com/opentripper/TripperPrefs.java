package com.opentripper;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Centralized SharedPreferences wrapper for OpenTripper settings and Hunter 350 defaults.
 */
public final class TripperPrefs {

    public static final String PREFS_NAME = "opentripper_prefs";

    public static final String NIGHT_AUTO = "AUTO";
    public static final String NIGHT_DAY = "DAY";
    public static final String NIGHT_NIGHT = "NIGHT";

    public static final String BOTTOM_ETA = "ETA";
    public static final String BOTTOM_TRIP = "TRIP";
    public static final String BOTTOM_REM_DIST = "REM_DIST";
    public static final String BOTTOM_BLANK = "BLANK";

    private final SharedPreferences prefs;

    public TripperPrefs(Context context) {
        this.prefs = context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public SharedPreferences raw() {
        return prefs;
    }

    // --- Connection & Region ---
    public boolean isPaired() { return prefs.getBoolean("paired", false); }
    public void setPaired(boolean v) { prefs.edit().putBoolean("paired", v).apply(); }

    public boolean isAutoConnect() { return prefs.getBoolean("auto_connect", false); }
    public void setAutoConnect(boolean v) { prefs.edit().putBoolean("auto_connect", v).apply(); }

    public boolean isLeftHandTraffic() { return prefs.getBoolean("left_hand_traffic", true); }
    public void setLeftHandTraffic(boolean v) { prefs.edit().putBoolean("left_hand_traffic", v).apply(); }

    public String getActiveBikeProfile() { return prefs.getString("active_bike_profile", "Hunter 350"); }
    public void setActiveBikeProfile(String name) { prefs.edit().putString("active_bike_profile", name).apply(); }

    public String getSavedPodAddress() { return prefs.getString("pod_mac", ""); }
    public void setSavedPodAddress(String mac) { prefs.edit().putString("pod_mac", mac != null ? mac : "").apply(); }

    // --- Display / Point 1 ---
    public String getNightMode() { return prefs.getString("night_mode", NIGHT_AUTO); }
    public void setNightMode(String mode) { prefs.edit().putString("night_mode", mode).apply(); }

    public boolean isHighwayLedProfile() { return prefs.getBoolean("led_highway", false); }
    public void setHighwayLedProfile(boolean highway) { prefs.edit().putBoolean("led_highway", highway).apply(); }

    public String getBottomLineMode() {
        String m = prefs.getString("bottom_line_mode", BOTTOM_ETA);
        if ("TIME_LEFT".equalsIgnoreCase(m)) return BOTTOM_REM_DIST;
        return m;
    }
    public void setBottomLineMode(String mode) { prefs.edit().putString("bottom_line_mode", mode).apply(); }

    public boolean isSecondaryIconEnabled() { return prefs.getBoolean("secondary_icon_enabled", true); }
    public void setSecondaryIconEnabled(boolean v) { prefs.edit().putBoolean("secondary_icon_enabled", v).apply(); }

    public boolean isClock12Hour() { return prefs.getBoolean("clock_12h", true); }
    public void setClock12Hour(boolean v) { prefs.edit().putBoolean("clock_12h", v).apply(); }

    public boolean isAutoCallAlertsEnabled() { return prefs.getBoolean("auto_call_alerts", true); }
    public void setAutoCallAlertsEnabled(boolean v) { prefs.edit().putBoolean("auto_call_alerts", v).apply(); }

    public boolean isCallVoiceAnnounceEnabled() { return prefs.getBoolean("call_voice_announce", false); }
    public void setCallVoiceAnnounceEnabled(boolean v) { prefs.edit().putBoolean("call_voice_announce", v).apply(); }

    public boolean isCallVoiceBtOnly() { return prefs.getBoolean("call_voice_bt_only", true); }
    public void setCallVoiceBtOnly(boolean v) { prefs.edit().putBoolean("call_voice_bt_only", v).apply(); }

    public boolean isLowBatteryAlertEnabled() { return prefs.getBoolean("low_battery_alert", true); }
    public void setLowBatteryAlertEnabled(boolean v) { prefs.edit().putBoolean("low_battery_alert", v).apply(); }

    public int getLowBatteryThreshold() { return prefs.getInt("low_battery_threshold", 15); }
    public void setLowBatteryThreshold(int pct) { prefs.edit().putInt("low_battery_threshold", Math.max(5, Math.min(40, pct))).apply(); }

    public boolean isLostGpsAlertEnabled() { return prefs.getBoolean("lost_gps_alert", true); }
    public void setLostGpsAlertEnabled(boolean v) { prefs.edit().putBoolean("lost_gps_alert", v).apply(); }

    public boolean isDeveloperMode() { return prefs.getBoolean("dev_mode", false); }
    public void setDeveloperMode(boolean v) { prefs.edit().putBoolean("dev_mode", v).apply(); }

    // --- Safety & Voice / Point 3 ---
    public boolean isVoiceAlertsEnabled() { return prefs.getBoolean("voice_alerts", true); }
    public void setVoiceAlertsEnabled(boolean v) { prefs.edit().putBoolean("voice_alerts", v).apply(); }

    public int getOverspeedLimitKmH() { return prefs.getInt("overspeed_limit_kmh", 80); }
    public void setOverspeedLimitKmH(int kmh) { prefs.edit().putInt("overspeed_limit_kmh", Math.max(0, Math.min(200, kmh))).apply(); }

    public boolean isCrashDetectionEnabled() { return prefs.getBoolean("crash_detection", false); }
    public void setCrashDetectionEnabled(boolean v) { prefs.edit().putBoolean("crash_detection", v).apply(); }

    public String getEmergencyContact() { return prefs.getString("emergency_contact", ""); }
    public void setEmergencyContact(String phone) { prefs.edit().putString("emergency_contact", phone != null ? phone.trim() : "").apply(); }

    // --- Fuel & Maintenance (Hunter 350 defaults: 13 L tank, 36 km/L) ---
    public float getTankCapacityLiters() { return prefs.getFloat("tank_liters", 13.0f); }
    public void setTankCapacityLiters(float l) { prefs.edit().putFloat("tank_liters", Math.max(1f, l)).apply(); }

    public float getAvgKmPerLiter() { return prefs.getFloat("avg_kmpl", 36.0f); }
    public void setAvgKmPerLiter(float kmpl) { prefs.edit().putFloat("avg_kmpl", Math.max(5f, kmpl)).apply(); }

    public float getKmSinceRefill() { return prefs.getFloat("km_since_refill", 0.0f); }
    public void setKmSinceRefill(float km) { prefs.edit().putFloat("km_since_refill", Math.max(0f, km)).apply(); }

    public float getKmSinceChainLube() { return prefs.getFloat("km_since_chain_lube", 0.0f); }
    public void setKmSinceChainLube(float km) { prefs.edit().putFloat("km_since_chain_lube", Math.max(0f, km)).apply(); }

    public float getKmSinceService() { return prefs.getFloat("km_since_service", 0.0f); }
    public void setKmSinceService(float km) { prefs.edit().putFloat("km_since_service", Math.max(0f, km)).apply(); }

    // --- Fuel Remaining & Live Petrol Price (India) ---
    public float getFuelRemainingLiters() {
        if (!prefs.contains("fuel_remaining_liters")) {
            float full = getTankCapacityLiters();
            float used = getKmSinceRefill() / Math.max(1f, getAvgKmPerLiter());
            return Math.max(0f, Math.min(full, full - used));
        }
        return Math.max(0f, prefs.getFloat("fuel_remaining_liters", getTankCapacityLiters()));
    }
    public void setFuelRemainingLiters(float liters) {
        float capped = Math.max(0f, Math.min(getTankCapacityLiters(), liters));
        prefs.edit().putFloat("fuel_remaining_liters", capped).apply();
    }

    public String getFuelCityKey() { return prefs.getString("fuel_city_key", "pune"); }
    public String getFuelCityName() { return prefs.getString("fuel_city_name", "Pune"); }
    public void setFuelCity(String key, String displayName) {
        prefs.edit()
                .putString("fuel_city_key", key != null ? key.trim().toLowerCase(java.util.Locale.US) : "pune")
                .putString("fuel_city_name", displayName != null ? displayName.trim() : "Pune")
                .apply();
    }

    public float getPetrolPricePerLiter() { return prefs.getFloat("petrol_price_per_l", 111.90f); }
    public void setPetrolPricePerLiter(float price) {
        if (price > 0f) prefs.edit().putFloat("petrol_price_per_l", price).apply();
    }

    public String getPetrolPriceAsOf() { return prefs.getString("petrol_price_as_of", "default"); }
    public void setPetrolPriceAsOf(String asOf) { prefs.edit().putString("petrol_price_as_of", asOf != null ? asOf : "").apply(); }

    public String getCachedPricesJson() { return prefs.getString("cached_fuel_prices_json", ""); }
    public long getCachedPricesTs() { return prefs.getLong("cached_fuel_prices_ts", 0L); }
    public void setCachedPricesJson(String json, long ts) {
        prefs.edit().putString("cached_fuel_prices_json", json != null ? json : "").putLong("cached_fuel_prices_ts", ts).apply();
    }

    public String getLastRideSummary() { return prefs.getString("last_ride_summary", "No rides recorded yet"); }
    public void setLastRideSummary(String summary) { prefs.edit().putString("last_ride_summary", summary != null ? summary : "").apply(); }
}
