package com.opentripper;

import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserFactory;

import java.io.InputStream;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Lightweight offline GPX track follower (zero external dependencies).
 *
 * Parses <trkpt>/<rtept> points via XmlPullParser, tracks progress against live GPS,
 * computes maneuver opcodes from bearing deltas, and supplies a true next-next turn
 * preview for Tripper Pod byte [7].
 */
public class GpxTrackFollower {

    public static class Waypoint {
        public final double lat;
        public final double lon;
        public final double ele;

        public Waypoint(double lat, double lon, double ele) {
            this.lat = lat;
            this.lon = lon;
            this.ele = ele;
        }
    }

    private static final double EARTH_RADIUS_M = 6371000.0;
    private static final double ARRIVAL_RADIUS_M = 35.0;
    private static final double ADVANCE_RADIUS_M = 45.0;

    private final List<Waypoint> track = new ArrayList<>();
    private int currentIndex = 0;
    private String trackName = "";
    private boolean active = false;

    public boolean loadFromInputStream(InputStream is, String name) {
        List<Waypoint> parsed = parseGpx(is, null);
        return applyLoaded(parsed, name);
    }

    public boolean loadFromXmlString(String xml, String name) {
        List<Waypoint> parsed = parseGpx(null, xml);
        return applyLoaded(parsed, name);
    }

    private synchronized boolean applyLoaded(List<Waypoint> parsed, String name) {
        if (parsed == null || parsed.size() < 2) return false;
        track.clear();
        track.addAll(parsed);
        currentIndex = 0;
        trackName = (name != null && !name.trim().isEmpty()) ? name.trim() : "GPX Route";
        active = true;
        return true;
    }

    public synchronized void stop() {
        active = false;
        track.clear();
        currentIndex = 0;
        trackName = "";
    }

    public synchronized boolean isActive() { return active && track.size() >= 2; }
    public synchronized String getTrackName() { return trackName; }
    public synchronized int getPointCount() { return track.size(); }
    public synchronized List<Waypoint> snapshotPoints() { return new ArrayList<>(track); }

    /** Updates progress and returns the current offline NavStep with next-next turn preview. */
    public synchronized TurnByTurnService.NavStep updatePosition(double lat, double lon, float currentBearingDeg) {
        if (!isActive()) return null;

        // Advance past waypoints already reached
        while (currentIndex < track.size() - 1) {
            Waypoint wp = track.get(currentIndex);
            double d = haversineMeters(lat, lon, wp.lat, wp.lon);
            if (d <= ADVANCE_RADIUS_M) {
                currentIndex++;
            } else {
                break;
            }
        }

        Waypoint target = track.get(currentIndex);
        double distM = haversineMeters(lat, lon, target.lat, target.lon);
        boolean isLast = (currentIndex >= track.size() - 1);

        int iconCode;
        int nextIconCode = TripperProtocol.NEXT_NONE;
        String label;

        if (isLast && distM <= ARRIVAL_RADIUS_M) {
            iconCode = TripperProtocol.MANEUVER_DESTINATION;
            label = "Arrived: " + trackName;
            active = false;
        } else {
            double bearingToTarget = bearingDegrees(lat, lon, target.lat, target.lon);
            double refBearing = currentBearingDeg >= 0f ? currentBearingDeg : bearingToTarget;
            double turnAngle = normalizeDelta(bearingToTarget - refBearing);
            iconCode = angleToOpcode(turnAngle);
            label = TripperProtocol.getIconName(iconCode) + " (" + trackName + ")";

            // True next-next turn preview for byte [7]!
            if (currentIndex + 1 < track.size()) {
                Waypoint nextWp = track.get(currentIndex + 1);
                double nextLegBearing = bearingDegrees(target.lat, target.lon, nextWp.lat, nextWp.lon);
                double nextTurn = normalizeDelta(nextLegBearing - bearingToTarget);
                nextIconCode = angleToOpcode(nextTurn);
            }
        }

        int dInt = Math.max(0, (int) Math.round(distM));
        int[] enc = TripperProtocol.encodeDistance(dInt);
        int val = ((enc[0] & 0xFF) << 8) | (enc[1] & 0xFF);
        int unit = enc[2];

        return new TurnByTurnService.NavStep(
                iconCode, val, unit, dInt, nextIconCode, 0xFF, 0xFF, label,
                String.format(Locale.US, "GPX wp %d/%d", currentIndex + 1, track.size())
        );
    }

    public static int angleToOpcode(double deltaDeg) {
        double a = normalizeDelta(deltaDeg);
        double abs = Math.abs(a);
        if (abs < 22) return TripperProtocol.MANEUVER_STRAIGHT;
        if (abs < 60) return a > 0 ? TripperProtocol.MANEUVER_SLIGHT_RIGHT : TripperProtocol.MANEUVER_SLIGHT_LEFT;
        if (abs < 120) return a > 0 ? TripperProtocol.MANEUVER_TURN_RIGHT : TripperProtocol.MANEUVER_TURN_LEFT;
        if (abs < 155) return a > 0 ? TripperProtocol.MANEUVER_SHARP_RIGHT : TripperProtocol.MANEUVER_SHARP_LEFT;
        return TripperProtocol.getUTurnOpcode(TurnByTurnService.isLeftHandTraffic());
    }

    public static double normalizeDelta(double deg) {
        double d = deg % 360.0;
        if (d > 180.0) d -= 360.0;
        if (d < -180.0) d += 360.0;
        return d;
    }

    public static double haversineMeters(double lat1, double lon1, double lat2, double lon2) {
        double dLat = Math.toRadians(lat2 - lat1);
        double dLon = Math.toRadians(lon2 - lon1);
        double rLat1 = Math.toRadians(lat1);
        double rLat2 = Math.toRadians(lat2);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(rLat1) * Math.cos(rLat2) * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return EARTH_RADIUS_M * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
    }

    public static double bearingDegrees(double lat1, double lon1, double lat2, double lon2) {
        double rLat1 = Math.toRadians(lat1);
        double rLat2 = Math.toRadians(lat2);
        double dLon = Math.toRadians(lon2 - lon1);
        double y = Math.sin(dLon) * Math.cos(rLat2);
        double x = Math.cos(rLat1) * Math.sin(rLat2) - Math.sin(rLat1) * Math.cos(rLat2) * Math.cos(dLon);
        return (Math.toDegrees(Math.atan2(y, x)) + 360.0) % 360.0;
    }

    public static List<Waypoint> parseGpx(InputStream is, String xmlText) {
        List<Waypoint> result = new ArrayList<>();
        try {
            XmlPullParserFactory factory = XmlPullParserFactory.newInstance();
            factory.setNamespaceAware(false);
            XmlPullParser parser = factory.newPullParser();
            if (is != null) {
                parser.setInput(is, "UTF-8");
            } else if (xmlText != null) {
                parser.setInput(new StringReader(xmlText));
            } else {
                return result;
            }

            int event = parser.getEventType();
            double pendingLat = Double.NaN;
            double pendingLon = Double.NaN;
            double pendingEle = 0.0;
            boolean inEle = false;

            while (event != XmlPullParser.END_DOCUMENT) {
                String tag = parser.getName();
                if (event == XmlPullParser.START_TAG && tag != null) {
                    if ("trkpt".equalsIgnoreCase(tag) || "rtept".equalsIgnoreCase(tag)) {
                        String latStr = parser.getAttributeValue(null, "lat");
                        String lonStr = parser.getAttributeValue(null, "lon");
                        try {
                            pendingLat = Double.parseDouble(latStr);
                            pendingLon = Double.parseDouble(lonStr);
                            pendingEle = 0.0;
                        } catch (Exception ignored) {
                            pendingLat = Double.NaN;
                        }
                    } else if ("ele".equalsIgnoreCase(tag)) {
                        inEle = true;
                    }
                } else if (event == XmlPullParser.TEXT && inEle) {
                    try {
                        pendingEle = Double.parseDouble(parser.getText().trim());
                    } catch (Exception ignored) {}
                } else if (event == XmlPullParser.END_TAG && tag != null) {
                    if ("ele".equalsIgnoreCase(tag)) {
                        inEle = false;
                    } else if (("trkpt".equalsIgnoreCase(tag) || "rtept".equalsIgnoreCase(tag)) && !Double.isNaN(pendingLat)) {
                        result.add(new Waypoint(pendingLat, pendingLon, pendingEle));
                        pendingLat = Double.NaN;
                    }
                }
                event = parser.next();
            }
        } catch (Throwable ignored) {}
        return result;
    }
}
