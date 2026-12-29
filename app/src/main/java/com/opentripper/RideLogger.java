package com.opentripper;

import android.content.Context;
import android.location.Location;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Lightweight in-memory ride tracker that exports GPX XML on demand or ride completion.
 * Avoids continuous flash writes during rides.
 */
public class RideLogger {

    public static class TrackPoint {
        public final double lat;
        public final double lon;
        public final double ele;
        public final long timeMs;
        public final float speedKmH;

        public TrackPoint(double lat, double lon, double ele, long timeMs, float speedKmH) {
            this.lat = lat;
            this.lon = lon;
            this.ele = ele;
            this.timeMs = timeMs;
            this.speedKmH = speedKmH;
        }
    }

    private static final int MAX_POINTS = 7200; // ~2 hours at 1 Hz

    private final Context context;
    private final TripperPrefs prefs;
    private final List<TrackPoint> points = new ArrayList<>();
    private long startTimeMs = 0;
    private int maxSpeedKmH = 0;
    private double speedSum = 0;
    private int speedSamples = 0;
    private float distanceKm = 0.0f;
    private String lastSummary;

    public RideLogger(Context context) {
        this.context = context.getApplicationContext();
        this.prefs = new TripperPrefs(this.context);
        this.lastSummary = prefs.getLastRideSummary();
    }

    public synchronized void startRide() {
        points.clear();
        startTimeMs = System.currentTimeMillis();
        maxSpeedKmH = 0;
        speedSum = 0;
        speedSamples = 0;
        distanceKm = 0.0f;
    }

    public synchronized void record(Location loc, int speedKmH, float sessionTripKm) {
        if (loc == null || startTimeMs == 0) return;
        if (points.size() >= MAX_POINTS) {
            points.remove(0);
        }
        points.add(new TrackPoint(
                loc.getLatitude(),
                loc.getLongitude(),
                loc.hasAltitude() ? loc.getAltitude() : 0.0,
                loc.getTime() > 0 ? loc.getTime() : System.currentTimeMillis(),
                speedKmH
        ));
        if (speedKmH > maxSpeedKmH) maxSpeedKmH = speedKmH;
        if (speedKmH > 0) {
            speedSum += speedKmH;
            speedSamples++;
        }
        distanceKm = sessionTripKm;
    }

    public synchronized String stopAndBuildSummary() {
        if (startTimeMs == 0) return lastSummary;
        long durationSec = Math.max(1, (System.currentTimeMillis() - startTimeMs) / 1000L);
        int avgSpeed = speedSamples > 0 ? (int) Math.round(speedSum / speedSamples) : 0;
        lastSummary = String.format(
                Locale.US,
                "Distance: %.2f km | Max: %d km/h | Avg: %d km/h | Time: %dm %ds | Points: %d",
                distanceKm, maxSpeedKmH, avgSpeed, durationSec / 60, durationSec % 60, points.size()
        );
        prefs.setLastRideSummary(lastSummary);
        if (points.size() >= 3) {
            saveGpxToDisk();
        }
        startTimeMs = 0;
        return lastSummary;
    }

    public synchronized String getLastSummary() {
        return lastSummary;
    }

    public synchronized String buildGpxXml() {
        SimpleDateFormat iso = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
        iso.setTimeZone(TimeZone.getTimeZone("UTC"));

        StringBuilder sb = new StringBuilder();
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        sb.append("<gpx version=\"1.1\" creator=\"OpenTripper\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n");
        sb.append("  <trk>\n    <name>OpenTripper Ride</name>\n    <trkseg>\n");
        for (TrackPoint p : points) {
            sb.append(String.format(Locale.US,
                    "      <trkpt lat=\"%.6f\" lon=\"%.6f\"><ele>%.1f</ele><time>%s</time></trkpt>\n",
                    p.lat, p.lon, p.ele, iso.format(new Date(p.timeMs))));
        }
        sb.append("    </trkseg>\n  </trk>\n</gpx>\n");
        return sb.toString();
    }

    public synchronized File saveGpxToDisk() {
        if (points.isEmpty()) return null;
        try {
            File dir = new File(context.getFilesDir(), "rides");
            if (!dir.exists()) dir.mkdirs();
            String stamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
            File out = new File(dir, "ride_" + stamp + ".gpx");
            try (FileOutputStream fos = new FileOutputStream(out)) {
                fos.write(buildGpxXml().getBytes(StandardCharsets.UTF_8));
            }
            return out;
        } catch (Throwable ignored) {
            return null;
        }
    }
}
