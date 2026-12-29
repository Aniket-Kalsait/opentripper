package com.opentripper;

import android.os.Handler;
import android.os.Looper;

import java.util.ArrayList;
import java.util.List;

/**
 * Desk simulator that replays GPX waypoints (imported, last ride, or built-in India demo)
 * at 1x or 5x speed directly into DisplayCoordinator and the Tripper Pod.
 */
public class GpxReplayer {

    public interface ReplayListener {
        void onReplayPoint(double lat, double lon, int speedKmH, float bearing, float tripKm, int index, int total);
        void onReplayFinished();
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final List<GpxTrackFollower.Waypoint> points = new ArrayList<>();
    private ReplayListener listener;
    private int index = 0;
    private int speedMultiplier = 1;
    private float cumulativeKm = 0.0f;
    private boolean running = false;

    private final Runnable tickRunnable = new Runnable() {
        @Override
        public void run() {
            if (!running || index >= points.size()) {
                stop();
                if (listener != null) listener.onReplayFinished();
                return;
            }
            GpxTrackFollower.Waypoint cur = points.get(index);
            float bearing = 0f;
            int simSpeed = 45;
            if (index > 0) {
                GpxTrackFollower.Waypoint prev = points.get(index - 1);
                double segM = GpxTrackFollower.haversineMeters(prev.lat, prev.lon, cur.lat, cur.lon);
                cumulativeKm += (float) (segM / 1000.0);
                bearing = (float) GpxTrackFollower.bearingDegrees(prev.lat, prev.lon, cur.lat, cur.lon);
                simSpeed = Math.max(15, Math.min(95, (int) Math.round((segM / 2.0) * 3.6)));
            }
            if (listener != null) {
                listener.onReplayPoint(cur.lat, cur.lon, simSpeed, bearing, cumulativeKm, index + 1, points.size());
            }
            index++;
            long delayMs = Math.max(200L, 1000L / Math.max(1, speedMultiplier));
            handler.postDelayed(this, delayMs);
        }
    };

    public void start(List<GpxTrackFollower.Waypoint> trackPoints, int multiplier, ReplayListener l) {
        stop();
        if (trackPoints == null || trackPoints.size() < 2) return;
        this.points.clear();
        this.points.addAll(trackPoints);
        this.speedMultiplier = Math.max(1, multiplier);
        this.listener = l;
        this.index = 0;
        this.cumulativeKm = 0.0f;
        this.running = true;
        handler.post(tickRunnable);
    }

    public void stop() {
        running = false;
        handler.removeCallbacks(tickRunnable);
    }

    public boolean isRunning() { return running; }

    /** Built-in short Pune / India loop for desk testing without importing a GPX file. */
    public static List<GpxTrackFollower.Waypoint> buildIndiaDemoTrack() {
        List<GpxTrackFollower.Waypoint> demo = new ArrayList<>();
        demo.add(new GpxTrackFollower.Waypoint(18.5204, 73.8567, 560));
        demo.add(new GpxTrackFollower.Waypoint(18.5215, 73.8568, 560));
        demo.add(new GpxTrackFollower.Waypoint(18.5228, 73.8570, 561));
        demo.add(new GpxTrackFollower.Waypoint(18.5236, 73.8579, 562));
        demo.add(new GpxTrackFollower.Waypoint(18.5239, 73.8592, 561));
        demo.add(new GpxTrackFollower.Waypoint(18.5230, 73.8602, 560));
        demo.add(new GpxTrackFollower.Waypoint(18.5218, 73.8605, 560));
        demo.add(new GpxTrackFollower.Waypoint(18.5208, 73.8595, 560));
        return demo;
    }
}
