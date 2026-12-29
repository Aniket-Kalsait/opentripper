package com.opentripper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Multiple saved bike profiles (e.g. Hunter 350, Meteor 350, Classic 350)
 * plus full JSON settings backup export & import.
 */
public class BikeProfileManager {

    public static class BikeProfile {
        public final String name;
        public final String podMac;
        public final boolean leftHandTraffic;
        public final boolean highwayLed;
        public final float tankLiters;
        public final float avgKmpl;

        public BikeProfile(String name, String podMac, boolean leftHandTraffic,
                           boolean highwayLed, float tankLiters, float avgKmpl) {
            this.name = name;
            this.podMac = podMac != null ? podMac : "";
            this.leftHandTraffic = leftHandTraffic;
            this.highwayLed = highwayLed;
            this.tankLiters = tankLiters;
            this.avgKmpl = avgKmpl;
        }
    }

    private static final String PREF_KEY = "bike_profiles_json";
    private final TripperPrefs prefs;

    public BikeProfileManager(TripperPrefs prefs) {
        this.prefs = prefs;
        ensureDefaultProfile();
    }

    private void ensureDefaultProfile() {
        if (listProfiles().isEmpty()) {
            saveProfile(new BikeProfile("Hunter 350", prefs.getSavedPodAddress(), true, false, 13.0f, 36.0f));
        }
    }

    public List<BikeProfile> listProfiles() {
        List<BikeProfile> out = new ArrayList<>();
        String raw = prefs.raw().getString(PREF_KEY, "[]");
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                out.add(new BikeProfile(
                        o.getString("name"),
                        o.optString("mac", ""),
                        o.optBoolean("lht", true),
                        o.optBoolean("highway", false),
                        (float) o.optDouble("tank", 13.0),
                        (float) o.optDouble("kmpl", 36.0)
                ));
            }
        } catch (Throwable ignored) {}
        return out;
    }

    public void saveProfile(BikeProfile profile) {
        List<BikeProfile> all = listProfiles();
        boolean replaced = false;
        for (int i = 0; i < all.size(); i++) {
            if (all.get(i).name.equalsIgnoreCase(profile.name)) {
                all.set(i, profile);
                replaced = true;
                break;
            }
        }
        if (!replaced) all.add(profile);
        persist(all);
    }

    public void deleteProfile(String name) {
        List<BikeProfile> all = listProfiles();
        if (all.size() <= 1) return; // keep at least one profile
        all.removeIf(p -> p.name.equalsIgnoreCase(name));
        persist(all);
    }

    public void applyProfile(BikeProfile p) {
        prefs.setActiveBikeProfile(p.name);
        prefs.setSavedPodAddress(p.podMac);
        prefs.setLeftHandTraffic(p.leftHandTraffic);
        prefs.setHighwayLedProfile(p.highwayLed);
        prefs.setTankCapacityLiters(p.tankLiters);
        prefs.setAvgKmPerLiter(p.avgKmpl);
        TurnByTurnService.setLeftHandTraffic(p.leftHandTraffic);
    }

    private void persist(List<BikeProfile> all) {
        try {
            JSONArray arr = new JSONArray();
            for (BikeProfile p : all) {
                JSONObject o = new JSONObject();
                o.put("name", p.name);
                o.put("mac", p.podMac);
                o.put("lht", p.leftHandTraffic);
                o.put("highway", p.highwayLed);
                o.put("tank", p.tankLiters);
                o.put("kmpl", p.avgKmpl);
                arr.put(o);
            }
            prefs.raw().edit().putString(PREF_KEY, arr.toString()).apply();
        } catch (Throwable ignored) {}
    }

    /** Exports all SharedPreferences entries as a portable JSON backup string. */
    public String exportAllSettingsJson() {
        try {
            JSONObject root = new JSONObject();
            for (Map.Entry<String, ?> entry : prefs.raw().getAll().entrySet()) {
                root.put(entry.getKey(), entry.getValue());
            }
            return root.toString(2);
        } catch (Throwable ignored) {
            return "{}";
        }
    }

    /** Imports settings from JSON backup string. Returns count of restored keys. */
    public int importAllSettingsJson(String jsonText) {
        if (jsonText == null || jsonText.trim().isEmpty()) return 0;
        int count = 0;
        try {
            JSONObject root = new JSONObject(jsonText);
            android.content.SharedPreferences.Editor ed = prefs.raw().edit();
            java.util.Iterator<String> keys = root.keys();
            while (keys.hasNext()) {
                String k = keys.next();
                Object v = root.get(k);
                if (v instanceof Boolean) { ed.putBoolean(k, (Boolean) v); count++; }
                else if (v instanceof Integer) { ed.putInt(k, (Integer) v); count++; }
                else if (v instanceof Long) { ed.putLong(k, (Long) v); count++; }
                else if (v instanceof Double) { ed.putFloat(k, ((Double) v).floatValue()); count++; }
                else if (v instanceof String) { ed.putString(k, (String) v); count++; }
            }
            ed.apply();
            TurnByTurnService.setLeftHandTraffic(prefs.isLeftHandTraffic());
        } catch (Throwable ignored) {}
        return count;
    }
}
