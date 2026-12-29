package com.opentripper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Local offline speed-camera database backed by SharedPreferences JSON.
 * Supports pinning the current GPS spot, importing CSV ("lat,lon,limit,name"),
 * and fast proximity matching (< 350 m).
 */
public class SpeedCameraStore {

    public static class SpeedCamera {
        public final double lat;
        public final double lon;
        public final int speedLimitKmH;
        public final String name;

        public SpeedCamera(double lat, double lon, int speedLimitKmH, String name) {
            this.lat = lat;
            this.lon = lon;
            this.speedLimitKmH = speedLimitKmH;
            this.name = name != null ? name : "Camera";
        }
    }

    public static class MatchResult {
        public final SpeedCamera camera;
        public final int distanceMeters;

        public MatchResult(SpeedCamera camera, int distanceMeters) {
            this.camera = camera;
            this.distanceMeters = distanceMeters;
        }
    }

    private static final double ALERT_RADIUS_M = 350.0;
    private static final String PREF_KEY = "speed_cameras_json";

    private final TripperPrefs prefs;
    private final List<SpeedCamera> cameras = new ArrayList<>();

    public SpeedCameraStore(TripperPrefs prefs) {
        this.prefs = prefs;
        reload();
    }

    public synchronized void reload() {
        cameras.clear();
        String json = prefs.raw().getString(PREF_KEY, "[]");
        try {
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject obj = arr.getJSONObject(i);
                cameras.add(new SpeedCamera(
                        obj.getDouble("lat"),
                        obj.getDouble("lon"),
                        obj.optInt("limit", 60),
                        obj.optString("name", "Camera")
                ));
            }
        } catch (Throwable ignored) {}
    }

    private synchronized void persist() {
        try {
            JSONArray arr = new JSONArray();
            for (SpeedCamera c : cameras) {
                JSONObject obj = new JSONObject();
                obj.put("lat", c.lat);
                obj.put("lon", c.lon);
                obj.put("limit", c.speedLimitKmH);
                obj.put("name", c.name);
                arr.put(obj);
            }
            prefs.raw().edit().putString(PREF_KEY, arr.toString()).apply();
        } catch (Throwable ignored) {}
    }

    public synchronized void addCamera(double lat, double lon, int speedLimitKmH, String name) {
        cameras.add(new SpeedCamera(lat, lon, speedLimitKmH, name));
        persist();
    }

    /** Imports lines of: lat,lon,limit,name (limit & name optional). Returns count added. */
    public synchronized int importCsv(String csvText) {
        if (csvText == null || csvText.trim().isEmpty()) return 0;
        int added = 0;
        String[] lines = csvText.split("\\r?\\n");
        for (String line : lines) {
            String t = line.trim();
            if (t.isEmpty() || t.startsWith("#") || t.toLowerCase().startsWith("lat")) continue;
            String[] parts = t.split(",");
            if (parts.length < 2) continue;
            try {
                double lat = Double.parseDouble(parts[0].trim());
                double lon = Double.parseDouble(parts[1].trim());
                int limit = parts.length >= 3 ? Integer.parseInt(parts[2].trim()) : 60;
                String name = parts.length >= 4 ? parts[3].trim() : "Camera";
                cameras.add(new SpeedCamera(lat, lon, limit, name));
                added++;
            } catch (Exception ignored) {}
        }
        if (added > 0) persist();
        return added;
    }

    public synchronized void clearAll() {
        cameras.clear();
        persist();
    }

    public synchronized int count() { return cameras.size(); }

    public synchronized MatchResult findNearestWithinAlert(double lat, double lon) {
        SpeedCamera best = null;
        double bestDist = ALERT_RADIUS_M;
        for (SpeedCamera c : cameras) {
            double d = GpxTrackFollower.haversineMeters(lat, lon, c.lat, c.lon);
            if (d <= bestDist) {
                bestDist = d;
                best = c;
            }
        }
        return best != null ? new MatchResult(best, (int) Math.round(bestDist)) : null;
    }
}
