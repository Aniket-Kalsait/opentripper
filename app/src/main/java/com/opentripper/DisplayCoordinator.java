package com.opentripper;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.location.Location;
import android.os.BatteryManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;

import java.util.Locale;

/**
 * Hybrid Display Coordinator for the Hunter 350 Tripper Pod.
 *
 * Priority order:
 *  0. Incoming Call Overlay (0x40 0x05 + Caller Name TTS + UI banner)
 *  1. Active Turn-by-Turn Navigation (Maps / OsmAnd / Organic Maps / GPX / Demo)
 *     - Smooth GPS distance interpolation between updates
 *     - Smart 10s arrival flag hold before returning to cruise
 *     - Configurable City/Highway LED ring & Bottom Line (ETA / Trip / Blank)
 *  2. System Warning Overlay (Low Phone Battery 0x44 / Lost GPS 0x42)
 *  3. Cruise Mode (Speedometer / 360° Compass / Estimated Fuel Range)
 */
public class DisplayCoordinator implements
        TurnByTurnService.NavListener,
        TurnByTurnService.CallListener,
        BatteryAwareLocationProvider.SpeedListener,
        SensorEventListener,
        CrashDetector.Listener {

    public enum CruiseMode {
        SPEEDOMETER,
        COMPASS,
        FUEL_RANGE
    }

    public interface MirrorListener {
        void onDisplayMirrorUpdated(String mode, int iconCode, String primaryText, String bottomText);
        void onTelemetryUpdated(int speedKmH, float bearing, float tripDistanceKm);
        default void onStatusBannerUpdated(String callerBanner, String alertBanner, boolean nightActive, boolean overspeed) {}
        default void onCrashAlert(float peakG) {}
    }

    private static final long NAV_EXPIRY_MS = 120000L;
    private static final long ARRIVAL_HOLD_MS = 10000L;
    private static final long LOST_GPS_ALERT_MS = 12000L;

    private final Context context;
    private final TripperBridge bridge;
    private final TripperPrefs prefs;
    private final BatteryAwareLocationProvider locationProvider;
    private final VoiceAlertManager voiceAlerts;
    private final BikeMaintenanceTracker maintenanceTracker;
    private final RideLogger rideLogger;
    private final CrashDetector crashDetector;
    private final GpxTrackFollower gpxFollower;
    private final GpxReplayer gpxReplayer;
    private final SpeedCameraStore speedCameraStore;
    private final BikeProfileManager profileManager;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private SensorManager sensorManager;
    private Sensor lightSensor;
    private boolean receiversRegistered = false;

    private CruiseMode cruiseMode = CruiseMode.SPEEDOMETER;
    private MirrorListener mirrorListener = null;

    private int currentSpeedKmH = 0;
    private float currentBearing = 0.0f;
    private float tripDistanceKm = 0.0f;
    private double lastLat = Double.NaN;
    private double lastLon = Double.NaN;
    private SpeedCameraStore.MatchResult activeCameraMatch = null;
    private float ambientLux = -1.0f;
    private int phoneBatteryPct = 100;
    private boolean phoneCharging = false;
    private long lastGpsFixElapsedMs = 0L;
    private boolean gpsLostActive = false;

    // Navigation & Call State
    private TurnByTurnService.NavStep currentNavStep = null;
    private int interpolatedDistMeters = -1;
    private long lastInterpolationElapsedMs = 0L;
    private long arrivalDetectedAtMs = 0L;
    private boolean arrivalClearedScheduled = false;

    private boolean callActive = false;
    private String activeCallerName = "";
    private String activeCallSource = "";

    private boolean connected = false;
    private boolean lowBatteryWarnedThisSession = false;

    private final BroadcastReceiver batteryReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context ctx, Intent intent) {
            if (intent == null) return;
            int level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
            int status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
            if (level >= 0 && scale > 0) {
                phoneBatteryPct = Math.round((level * 100f) / scale);
            }
            phoneCharging = (status == BatteryManager.BATTERY_STATUS_CHARGING
                    || status == BatteryManager.BATTERY_STATUS_FULL);

            if (connected && prefs.isLowBatteryAlertEnabled() && !phoneCharging
                    && phoneBatteryPct <= prefs.getLowBatteryThreshold()) {
                if (!lowBatteryWarnedThisSession) {
                    lowBatteryWarnedThisSession = true;
                    voiceAlerts.speakThrottled("low_bat", "Low phone battery, " + phoneBatteryPct + " percent", 120000L);
                }
                updateScreenAndMirror();
            } else if (phoneBatteryPct > prefs.getLowBatteryThreshold() + 2 || phoneCharging) {
                lowBatteryWarnedThisSession = false;
            }
        }
    };

    public DisplayCoordinator(Context context, TripperBridge bridge) {
        this.context = context.getApplicationContext();
        this.bridge = bridge;
        this.prefs = new TripperPrefs(this.context);
        this.locationProvider = new BatteryAwareLocationProvider(this.context, this);
        this.voiceAlerts = new VoiceAlertManager(this.context, this.prefs);
        this.maintenanceTracker = new BikeMaintenanceTracker(this.prefs);
        this.rideLogger = new RideLogger(this.context);
        this.crashDetector = new CrashDetector(this.context, this);
        this.gpxFollower = new GpxTrackFollower();
        this.gpxReplayer = new GpxReplayer();
        this.speedCameraStore = new SpeedCameraStore(this.prefs);
        this.profileManager = new BikeProfileManager(this.prefs);

        this.sensorManager = (SensorManager) this.context.getSystemService(Context.SENSOR_SERVICE);
        if (this.sensorManager != null) {
            this.lightSensor = this.sensorManager.getDefaultSensor(Sensor.TYPE_LIGHT);
        }

        TurnByTurnService.setNavListener(this);
        TurnByTurnService.setCallListener(this);
    }

    public void setMirrorListener(MirrorListener listener) {
        this.mirrorListener = listener;
        updateScreenAndMirror();
    }

    public void setCruiseMode(CruiseMode mode) {
        this.cruiseMode = mode;
        updateScreenAndMirror();
    }

    public CruiseMode getCruiseMode() { return cruiseMode; }
    public int getCurrentSpeedKmH() { return currentSpeedKmH; }
    public float getTripDistanceKm() { return tripDistanceKm; }
    public float getCurrentBearing() { return currentBearing; }
    public int getPhoneBatteryPct() { return phoneBatteryPct; }
    public BikeMaintenanceTracker getMaintenanceTracker() { return maintenanceTracker; }
    public RideLogger getRideLogger() { return rideLogger; }
    public VoiceAlertManager getVoiceAlerts() { return voiceAlerts; }
    public TripperPrefs getPrefs() { return prefs; }
    public GpxTrackFollower getGpxFollower() { return gpxFollower; }
    public GpxReplayer getGpxReplayer() { return gpxReplayer; }
    public SpeedCameraStore getSpeedCameraStore() { return speedCameraStore; }
    public BikeProfileManager getProfileManager() { return profileManager; }
    public double getLastLat() { return lastLat; }
    public double getLastLon() { return lastLon; }

    public boolean startGpxReplay(java.util.List<GpxTrackFollower.Waypoint> points, int multiplier) {
        if (points == null || points.size() < 2) return false;
        StringBuilder xml = new StringBuilder("<gpx><trk><trkseg>");
        for (GpxTrackFollower.Waypoint wp : points) {
            xml.append("<trkpt lat=\"").append(wp.lat).append("\" lon=\"").append(wp.lon).append("\" />");
        }
        xml.append("</trkseg></trk></gpx>");
        gpxFollower.loadFromXmlString(xml.toString(), "Replay (" + multiplier + "x)");
        gpxReplayer.start(points, multiplier, new GpxReplayer.ReplayListener() {
            @Override
            public void onReplayPoint(double lat, double lon, int speedKmH, float bearing, float tripKm, int idx, int total) {
                lastLat = lat;
                lastLon = lon;
                currentSpeedKmH = speedKmH;
                currentBearing = bearing;
                tripDistanceKm = tripKm;
                activeCameraMatch = speedCameraStore.findNearestWithinAlert(lat, lon);
                TurnByTurnService.NavStep step = gpxFollower.updatePosition(lat, lon, bearing);
                if (step != null) {
                    currentNavStep = step;
                    interpolatedDistMeters = step.distanceMeters;
                }
                updateScreenAndMirror();
            }

            @Override
            public void onReplayFinished() {
                gpxFollower.stop();
                currentNavStep = null;
                interpolatedDistMeters = -1;
                updateScreenAndMirror();
            }
        });
        return true;
    }

    public void stopGpxReplayAndFollow() {
        gpxReplayer.stop();
        gpxFollower.stop();
        currentNavStep = null;
        interpolatedDistMeters = -1;
        updateScreenAndMirror();
    }

    public void resetTripDistance() {
        locationProvider.resetTripDistance();
        maintenanceTracker.resetSessionBaseline();
        tripDistanceKm = 0.0f;
        updateScreenAndMirror();
    }

    public void onConnected() {
        connected = true;
        lowBatteryWarnedThisSession = false;
        lastGpsFixElapsedMs = SystemClock.elapsedRealtime();
        gpsLostActive = false;

        locationProvider.start();
        rideLogger.startRide();
        registerSensorsAndReceivers();
        if (prefs.isCrashDetectionEnabled()) {
            crashDetector.start();
        }
        updateScreenAndMirror();
    }

    public void onDisconnected() {
        connected = false;
        locationProvider.stop();
        unregisterSensorsAndReceivers();
        crashDetector.stop();
        rideLogger.stopAndBuildSummary();
        currentNavStep = null;
        interpolatedDistMeters = -1;
        callActive = false;
        gpsLostActive = false;
        updateScreenAndMirror();
    }

    public void refreshCrashDetectorState() {
        if (connected && prefs.isCrashDetectionEnabled()) {
            crashDetector.start();
        } else {
            crashDetector.stop();
        }
    }

    public void shutdown() {
        gpxReplayer.stop();
        onDisconnected();
        voiceAlerts.shutdown();
    }

    private void registerSensorsAndReceivers() {
        if (!receiversRegistered) {
            try {
                context.registerReceiver(batteryReceiver, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
                receiversRegistered = true;
            } catch (Throwable ignored) {}
        }
        if (sensorManager != null && lightSensor != null) {
            try {
                sensorManager.registerListener(this, lightSensor, SensorManager.SENSOR_DELAY_NORMAL);
            } catch (Throwable ignored) {}
        }
    }

    private void unregisterSensorsAndReceivers() {
        if (receiversRegistered) {
            try {
                context.unregisterReceiver(batteryReceiver);
            } catch (Throwable ignored) {}
            receiversRegistered = false;
        }
        if (sensorManager != null) {
            try {
                sensorManager.unregisterListener(this);
            } catch (Throwable ignored) {}
        }
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        if (event != null && event.sensor != null && event.sensor.getType() == Sensor.TYPE_LIGHT && event.values.length > 0) {
            ambientLux = event.values[0];
        }
    }

    @Override public void onAccuracyChanged(Sensor sensor, int accuracy) {}

    @Override
    public void onIncomingCall(String callerName, String sourceApp) {
        if (!prefs.isAutoCallAlertsEnabled()) return;
        this.callActive = true;
        this.activeCallerName = callerName != null ? callerName : "Unknown caller";
        this.activeCallSource = sourceApp != null ? sourceApp : "Phone";

        voiceAlerts.announceIncomingCall(this.activeCallerName, this.activeCallSource);

        TripperService svc = TripperService.getInstance();
        if (svc != null) {
            svc.updateNotificationStatus("Incoming " + this.activeCallSource + " call: " + this.activeCallerName);
        }
        updateScreenAndMirror();
    }

    @Override
    public void onCallEnded() {
        this.callActive = false;
        this.activeCallerName = "";
        this.activeCallSource = "";
        TripperService svc = TripperService.getInstance();
        if (svc != null && connected) {
            svc.updateNotificationStatus("Connected to Tripper Pod (Hunter 350)");
        }
        updateScreenAndMirror();
    }

    public void simulateIncomingCall(String callerName) {
        onIncomingCall(callerName, "Phone");
        mainHandler.postDelayed(this::onCallEnded, 8000L);
    }

    @Override
    public void onNavStepUpdated(TurnByTurnService.NavStep step) {
        this.currentNavStep = step;
        this.interpolatedDistMeters = step.distanceMeters;
        this.lastInterpolationElapsedMs = SystemClock.elapsedRealtime();

        boolean isArrival = step.iconCode == TripperProtocol.MANEUVER_DESTINATION
                || step.iconCode == TripperProtocol.MANEUVER_DESTINATION_LEFT
                || step.iconCode == TripperProtocol.MANEUVER_DESTINATION_RIGHT;

        if (isArrival) {
            arrivalDetectedAtMs = SystemClock.elapsedRealtime();
            voiceAlerts.speakThrottled("arrival", "You have arrived at your destination", 20000L);
            if (!arrivalClearedScheduled) {
                arrivalClearedScheduled = true;
                mainHandler.postDelayed(() -> {
                    arrivalClearedScheduled = false;
                    if (currentNavStep != null && SystemClock.elapsedRealtime() - arrivalDetectedAtMs >= ARRIVAL_HOLD_MS) {
                        currentNavStep = null;
                        interpolatedDistMeters = -1;
                        updateScreenAndMirror();
                    }
                }, ARRIVAL_HOLD_MS + 200L);
            }
        } else {
            arrivalDetectedAtMs = 0L;
            if (step.nextIconCode == TripperProtocol.NEXT_RADAR) {
                voiceAlerts.speakThrottled("radar", "Speed camera ahead", 20000L);
            } else if (step.distanceMeters > 0 && step.distanceMeters <= 120) {
                voiceAlerts.speakThrottled("turn_" + step.iconCode,
                        TripperProtocol.getIconName(step.iconCode) + " in " + step.distanceMeters + " meters",
                        15000L);
            }
        }

        updateScreenAndMirror();
    }

    @Override
    public void onNavigationFinished() {
        this.currentNavStep = null;
        this.interpolatedDistMeters = -1;
        this.arrivalDetectedAtMs = 0L;
        updateScreenAndMirror();
    }

    @Override
    public void onSpeedUpdated(int speedKmH, float bearing, float tripDistanceKm) {
        this.currentSpeedKmH = speedKmH;
        if (bearing >= 0.0f) {
            this.currentBearing = bearing;
        }
        this.tripDistanceKm = tripDistanceKm;
        this.maintenanceTracker.onTripUpdated(tripDistanceKm);

        long now = SystemClock.elapsedRealtime();
        boolean stale = (lastGpsFixElapsedMs > 0L) && (now - lastGpsFixElapsedMs >= LOST_GPS_ALERT_MS);
        this.gpsLostActive = connected && prefs.isLostGpsAlertEnabled() && stale;

        // Smooth distance countdown between Google Maps notifications
        if (currentNavStep != null && interpolatedDistMeters > 0 && speedKmH > 3) {
            if (lastInterpolationElapsedMs > 0) {
                float dtSec = (now - lastInterpolationElapsedMs) / 1000.0f;
                if (dtSec > 0f && dtSec < 10f) {
                    float movedM = (speedKmH / 3.6f) * dtSec;
                    interpolatedDistMeters = Math.max(0, Math.round(interpolatedDistMeters - movedM));
                }
            }
            lastInterpolationElapsedMs = now;
        }

        int limit = prefs.getOverspeedLimitKmH();
        if (limit > 0 && speedKmH > limit) {
            voiceAlerts.speakThrottled("overspeed", "Overspeed warning, " + speedKmH + " kilometers per hour", 15000L);
        }

        updateScreenAndMirror();
    }

    @Override
    public void onLocationFix(Location location, int speedKmH, float tripDistanceKm) {
        lastGpsFixElapsedMs = SystemClock.elapsedRealtime();
        gpsLostActive = false;
        if (location != null) {
            lastLat = location.getLatitude();
            lastLon = location.getLongitude();
            activeCameraMatch = speedCameraStore.findNearestWithinAlert(lastLat, lastLon);
            if (activeCameraMatch != null) {
                voiceAlerts.speakThrottled("cam_" + activeCameraMatch.camera.name,
                        "Speed camera ahead in " + activeCameraMatch.distanceMeters + " meters", 25000L);
            }
            if (gpxFollower.isActive() && !gpxReplayer.isRunning()) {
                TurnByTurnService.NavStep gpxStep = gpxFollower.updatePosition(lastLat, lastLon, currentBearing);
                if (gpxStep != null) {
                    currentNavStep = gpxStep;
                    interpolatedDistMeters = gpxStep.distanceMeters;
                    lastInterpolationElapsedMs = lastGpsFixElapsedMs;
                }
            }
        }
        rideLogger.record(location, speedKmH, tripDistanceKm);
    }

    @Override
    public void onGpsStatusChanged(boolean active, String status) {}

    @Override
    public void onPossibleCrashDetected(float peakG) {
        voiceAlerts.speakImmediate("Impact detected. Open OpenTripper to cancel SOS.");
        if (mirrorListener != null) {
            mainHandler.post(() -> {
                if (mirrorListener != null) mirrorListener.onCrashAlert(peakG);
            });
        }
    }

    public synchronized void updateScreenAndMirror() {
        boolean night = TripperProtocol.isNightTimeNow(prefs.getNightMode(), ambientLux);
        boolean highwayLed = prefs.isHighwayLedProfile();
        int overspeedLimit = prefs.getOverspeedLimitKmH();
        boolean isOverspeed = (overspeedLimit > 0 && currentSpeedKmH > overspeedLimit);
        boolean isLowBattery = connected && prefs.isLowBatteryAlertEnabled() && !phoneCharging
                && phoneBatteryPct <= prefs.getLowBatteryThreshold();

        boolean isNavigating = (currentNavStep != null && (System.currentTimeMillis() - currentNavStep.timestamp < NAV_EXPIRY_MS));
        if (!isNavigating && currentNavStep != null) {
            currentNavStep = null;
            interpolatedDistMeters = -1;
        }

        String modeName;
        int iconCode;
        String primaryText;
        String bottomText;
        String callerBanner = "";
        String alertBanner = "";
        byte[] packet;

        if (callActive) {
            modeName = "Incoming " + activeCallSource + " Call";
            iconCode = TripperProtocol.MANEUVER_ROUTE_STARTED; // Call overlay placeholder name
            primaryText = activeCallerName;
            bottomText = "CALL FROM " + activeCallSource.toUpperCase(Locale.US);
            callerBanner = "📞 " + activeCallSource + ": " + activeCallerName;
            packet = TripperProtocol.buildCallIconPacket();
        } else if (isNavigating) {
            modeName = "GPS Navigation" + (night ? " (Night)" : " (Day)");
            iconCode = currentNavStep.iconCode;

            int distM = interpolatedDistMeters >= 0 ? interpolatedDistMeters : currentNavStep.distanceMeters;
            int[] enc = TripperProtocol.encodeDistance(Math.max(0, distM));
            int distVal = ((enc[0] & 0xFF) << 8) | (enc[1] & 0xFF);
            int distUnit = enc[2];

            if (distUnit == 0x02) {
                primaryText = String.format(Locale.US, "%.1f km", distVal / 10.0f);
            } else {
                primaryText = distVal + " m";
            }

            String bottomMode = prefs.getBottomLineMode();
            int pktBottomH = currentNavStep.etaHour;
            int pktBottomM = currentNavStep.etaMinute;
            if (TripperPrefs.BOTTOM_TRIP.equalsIgnoreCase(bottomMode)) {
                bottomText = String.format(Locale.US, "Trip: %.1f km", tripDistanceKm);
            } else if (TripperPrefs.BOTTOM_BLANK.equalsIgnoreCase(bottomMode)) {
                bottomText = "";
            } else if (TripperPrefs.BOTTOM_TIME_LEFT.equalsIgnoreCase(bottomMode) && currentNavStep.etaHour != 0xFF) {
                java.util.Calendar now = java.util.Calendar.getInstance();
                int remMin = (currentNavStep.etaHour * 60 + currentNavStep.etaMinute)
                        - (now.get(java.util.Calendar.HOUR_OF_DAY) * 60 + now.get(java.util.Calendar.MINUTE));
                if (remMin < 0) remMin += 24 * 60;
                pktBottomH = Math.min(23, remMin / 60);
                pktBottomM = remMin % 60;
                bottomText = String.format(Locale.US, "LEFT: %dh %02dm", remMin / 60, remMin % 60);
            } else if (currentNavStep.etaHour != 0xFF) {
                bottomText = "ETA: " + TripperProtocol.formatClockTime(currentNavStep.etaHour, currentNavStep.etaMinute, prefs.isClock12Hour());
            } else if (!TextUtils.isEmpty(currentNavStep.rawTitle)) {
                bottomText = currentNavStep.rawTitle;
            } else {
                bottomText = "Navigating";
            }

            int nextIcon = prefs.isSecondaryIconEnabled() ? currentNavStep.nextIconCode : TripperProtocol.NEXT_NONE;
            if (activeCameraMatch != null && prefs.isSecondaryIconEnabled()) {
                nextIcon = TripperProtocol.NEXT_RADAR;
                alertBanner = "📷 Speed camera: " + activeCameraMatch.distanceMeters + "m (" + activeCameraMatch.camera.speedLimitKmH + " km/h)";
            } else if (isOverspeed && nextIcon == TripperProtocol.NEXT_NONE) {
                nextIcon = TripperProtocol.NEXT_RADAR;
                alertBanner = "⚠️ OVERSPEED: " + currentSpeedKmH + " / " + overspeedLimit + " km/h";
            }

            int intensityByte = TripperProtocol.distanceIntensity(Math.max(0, distM), night, highwayLed);
            packet = TripperProtocol.buildNavFullPacket(
                    currentNavStep.iconCode,
                    distVal,
                    distUnit,
                    intensityByte,
                    nextIcon,
                    pktBottomH,
                    pktBottomM,
                    bottomMode,
                    tripDistanceKm
            );
        } else if (isLowBattery && currentSpeedKmH < 5) {
            modeName = "Alert: Low Phone Battery";
            iconCode = TripperProtocol.SYSTEM_LOW_BATTERY;
            primaryText = phoneBatteryPct + "%";
            bottomText = "CHARGE PHONE";
            alertBanner = "🔋 Low phone battery (" + phoneBatteryPct + "%)";
            packet = TripperProtocol.buildSystemAlertPacket(TripperProtocol.SYSTEM_LOW_BATTERY, night);
        } else if (gpsLostActive) {
            modeName = "Alert: GPS Lost";
            iconCode = TripperProtocol.SYSTEM_NO_GPS;
            primaryText = "NO GPS";
            bottomText = String.format(Locale.US, "Trip: %.1f km", tripDistanceKm);
            alertBanner = "📡 GPS signal lost";
            packet = TripperProtocol.buildSystemAlertPacket(TripperProtocol.SYSTEM_NO_GPS, night);
        } else if (cruiseMode == CruiseMode.COMPASS) {
            modeName = "Cruise: 360° Compass" + (night ? " (Night)" : "");
            iconCode = TripperProtocol.SCREEN_COMPASS;
            int headingInt = Math.round(((currentBearing % 360f) + 360f) % 360f);
            primaryText = headingInt + "° " + TripperProtocol.headingToCompassName(headingInt);
            bottomText = String.format(Locale.US, "Trip: %.1f km", tripDistanceKm);
            packet = TripperProtocol.buildCompassPacket(TripperProtocol.bearingToDirection(currentBearing), night);
        } else if (cruiseMode == CruiseMode.FUEL_RANGE) {
            int rangeKm = maintenanceTracker.getEstimatedRangeKm();
            modeName = "Cruise: Est. Fuel Range" + (night ? " (Night)" : "");
            iconCode = TripperProtocol.MANEUVER_STRAIGHT;
            primaryText = "~" + rangeKm + " km";
            bottomText = String.format(Locale.US, "Trip: %.1f km", tripDistanceKm);
            packet = TripperProtocol.buildFuelRangePacket(rangeKm, tripDistanceKm, night);
        } else {
            modeName = "Cruise: Speedometer" + (night ? " (Night)" : "");
            iconCode = TripperProtocol.MANEUVER_STRAIGHT;
            primaryText = currentSpeedKmH + " km/h";
            bottomText = String.format(Locale.US, "Trip: %.1f km", tripDistanceKm);
            packet = TripperProtocol.buildSpeedometerPacket(currentSpeedKmH, tripDistanceKm, night);
        }

        if (activeCameraMatch != null && alertBanner.isEmpty()) {
            alertBanner = "📷 Speed camera: " + activeCameraMatch.distanceMeters + "m (" + activeCameraMatch.camera.speedLimitKmH + " km/h)";
        } else if (isOverspeed && alertBanner.isEmpty()) {
            alertBanner = "⚠️ OVERSPEED: " + currentSpeedKmH + " / " + overspeedLimit + " km/h";
        } else if (isLowBattery && alertBanner.isEmpty()) {
            alertBanner = "🔋 Low phone battery (" + phoneBatteryPct + "%)";
        }

        if (bridge != null && bridge.isConnected()) {
            bridge.setActiveDisplayPacket(packet);
        }
        TripperWidgetProvider.refreshAll(context);

        if (mirrorListener != null) {
            final String fMode = modeName;
            final int fIcon = iconCode;
            final String fPrimary = primaryText;
            final String fBottom = bottomText;
            final String fCaller = callerBanner;
            final String fAlert = alertBanner;
            final boolean fNight = night;
            final boolean fOver = isOverspeed;
            final int s = currentSpeedKmH;
            final float b = currentBearing;
            final float t = tripDistanceKm;
            mainHandler.post(() -> {
                if (mirrorListener != null) {
                    mirrorListener.onDisplayMirrorUpdated(fMode, fIcon, fPrimary, fBottom);
                    mirrorListener.onTelemetryUpdated(s, b, t);
                    mirrorListener.onStatusBannerUpdated(fCaller, fAlert, fNight, fOver);
                }
            });
        }
    }
}
