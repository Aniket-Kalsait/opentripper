package com.opentripper;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.companion.AssociationRequest;
import android.companion.BluetoothLeDeviceFilter;
import android.companion.CompanionDeviceManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentSender;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.CountDownTimer;
import android.os.IBinder;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.method.ScrollingMovementMethod;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedList;
import java.util.List;
import java.util.Locale;

public class MainActivity extends Activity implements TripperBridge.Listener, DisplayCoordinator.MirrorListener {

    private static final String LOG_FILE_NAME = "opentripper_logs.txt";
    private static final int REQ_PERMISSIONS = 1;
    private static final int REQ_COMPANION_DEVICE = 42;
    private static final int REQ_PICK_GPX = 43;
    private static final int REQ_PICK_CAMERA_CSV = 44;

    private static final int COLOR_CYAN = Color.parseColor("#00C2D9");
    private static final int COLOR_MUTED = Color.parseColor("#8B9BB4");
    private static final int COLOR_GREEN = Color.parseColor("#22C785");
    private static final int COLOR_RED = Color.parseColor("#E05252");
    private static final int COLOR_AMBER = Color.parseColor("#F5A623");

    private TripperBridge bridge;
    private DisplayCoordinator coordinator;
    private TripperService boundService;
    private boolean serviceBound = false;
    private boolean pendingConnect = false;
    private TripperPrefs prefs;

    // Top bar
    private View statusDot;
    private TextView statusText;

    // Tabs
    private ScrollView tabDashboard, tabNavigation, tabCruise, tabDevice;
    private Button btnTabDashboard, btnTabNavigation, btnTabCruise, btnTabDevice;

    // Tab 1: Dashboard
    private TextView tvCallerBanner, tvAlertBanner;
    private TextView tvMirrorClock, tvMirrorIcon, tvMirrorPrimary, tvMirrorBottom, tvMirrorMode;
    private TextView tvDashSpeed, tvDashTrip;

    // Tab 2: Navigation
    private LinearLayout llNotificationWarning;
    private TextView tvNotificationStatus;
    private Button btnEnableNotifications, btnAppDetailsSettings, btnReconnectListener;
    private TextView tvNavManeuverTitle, tvNavDistance, tvNavEta, tvLastNotificationIntercepted;
    private Button btnSimulateManeuver, btnTestCall;
    private TextView tvLastRideSummary;
    private Button btnShareGpx;
    private TextView tvGpxStatus, tvCameraCount;
    private Button btnImportGpx, btnStopGpx, btnReplay1x, btnReplay5x;
    private Button btnPinCamera, btnImportCameras, btnClearCameras;

    // Tab 3: Cruise & Maintenance
    private TextView tvCruiseSpeedLarge, tvCruiseBearing, tvCruiseTrip;
    private RadioGroup rgCruiseMode;
    private RadioButton rbSpeedometer, rbCompass, rbFuelRange;
    private TextView tvFuelRange, tvFuelPriceInfo, tvChainRemaining, tvServiceRemaining;
    private Button btnRefillTank, btnFuelCityPrice, btnChainLubed, btnServiced, btnResetTrip, btnSaveFuelSpec;
    private EditText etTankLiters, etAvgKmpl;

    // Tab 4: Device & Settings
    private Button btnConnect, btnSyncClock, btnCall, btnForgetDevice;
    private CheckBox cbAutoConnect, cbLeftHandTraffic;

    private RadioGroup rgNightMode, rgBottomLine;
    private RadioButton rbNightAuto, rbNightDay, rbNightDark;
    private RadioButton rbBottomEta, rbBottomTimeLeft, rbBottomTrip, rbBottomBlank;
    private CheckBox cbHighwayLed, cbSecondaryIcon, cbClock12h;

    private CheckBox cbAutoCallAlerts, cbCallVoiceAnnounce, cbCallVoiceBtOnly, cbVoiceAlerts, cbLowBatteryAlert, cbLostGpsAlert, cbCrashDetection;
    private EditText etOverspeedLimit, etEmergencyContact;
    private Button btnSaveSafety;

    private TextView tvDeviceHint, tvActiveProfile;
    private Button btnBatterySetup, btnCompanionPair;
    private Button btnSwitchProfile, btnAddProfile, btnDeleteProfile;
    private Button btnExportBackup, btnImportBackup;

    private CheckBox cbDeveloperMode;
    private LinearLayout llDevFuzzer;
    private TextView tvFuzzerOpcode;
    private Button btnFuzzPrev, btnFuzzSend, btnFuzzNext, btnFuzzJump1F, btnFuzzJump3F, btnFuzzJump46, btnFuzzLog;
    private int currentFuzzOpcode = 0x1F;

    // PIN card
    private LinearLayout llPinValidationCard;
    private EditText pinInput;
    private Button btnSendPin;

    // Logs
    private Button btnGenerateLogs, btnCopyLogs, btnShareLogs, btnClearLogs;
    private TextView logView;
    private static final int MAX_MEMORY_LOGS = 40;
    private final LinkedList<String> memoryLogs = new LinkedList<>();
    private String currentReport = "";

    private final SimpleDateFormat timeFormat = new SimpleDateFormat("HH:mm:ss", Locale.getDefault());
    private final SimpleDateFormat clock24Format = new SimpleDateFormat("HH:mm", Locale.US);
    private final SimpleDateFormat clock12Format = new SimpleDateFormat("h:mm a", Locale.US);

    private AlertDialog activeCrashDialog = null;
    private CountDownTimer activeCrashTimer = null;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        prefs = new TripperPrefs(this);

        statusDot = findViewById(R.id.statusDot);
        statusText = findViewById(R.id.statusText);

        tabDashboard = findViewById(R.id.tabDashboard);
        tabNavigation = findViewById(R.id.tabNavigation);
        tabCruise = findViewById(R.id.tabCruise);
        tabDevice = findViewById(R.id.tabDevice);

        btnTabDashboard = findViewById(R.id.btnTabDashboard);
        btnTabNavigation = findViewById(R.id.btnTabNavigation);
        btnTabCruise = findViewById(R.id.btnTabCruise);
        btnTabDevice = findViewById(R.id.btnTabDevice);
        setupBottomNavigation();

        bindDashboardViews();
        bindNavigationViews();
        bindCruiseViews();
        bindDeviceViews();
        setupLogControls();

        try {
            File oldLogFile = new File(getFilesDir(), LOG_FILE_NAME);
            if (oldLogFile.exists()) oldLogFile.delete();
        } catch (Exception ignored) {}

        initServiceAndBridge();
        refreshMaintenanceUi();

        if (prefs.isAutoConnect()) {
            checkPermissionsAndConnect();
        }
    }

    private void bindDashboardViews() {
        tvCallerBanner = findViewById(R.id.tvCallerBanner);
        tvAlertBanner = findViewById(R.id.tvAlertBanner);
        tvMirrorClock = findViewById(R.id.tvMirrorClock);
        tvMirrorIcon = findViewById(R.id.tvMirrorIcon);
        tvMirrorPrimary = findViewById(R.id.tvMirrorPrimary);
        tvMirrorBottom = findViewById(R.id.tvMirrorBottom);
        tvMirrorMode = findViewById(R.id.tvMirrorMode);
        tvDashSpeed = findViewById(R.id.tvDashSpeed);
        tvDashTrip = findViewById(R.id.tvDashTrip);
    }

    private void bindNavigationViews() {
        llNotificationWarning = findViewById(R.id.llNotificationWarning);
        tvNotificationStatus = findViewById(R.id.tvNotificationStatus);
        btnEnableNotifications = findViewById(R.id.btnEnableNotifications);
        btnAppDetailsSettings = findViewById(R.id.btnAppDetailsSettings);
        btnReconnectListener = findViewById(R.id.btnReconnectListener);
        tvNavManeuverTitle = findViewById(R.id.tvNavManeuverTitle);
        tvNavDistance = findViewById(R.id.tvNavDistance);
        tvNavEta = findViewById(R.id.tvNavEta);
        tvLastNotificationIntercepted = findViewById(R.id.tvLastNotificationIntercepted);
        btnSimulateManeuver = findViewById(R.id.btnSimulateManeuver);
        btnTestCall = findViewById(R.id.btnTestCall);
        tvLastRideSummary = findViewById(R.id.tvLastRideSummary);
        btnShareGpx = findViewById(R.id.btnShareGpx);

        btnEnableNotifications.setOnClickListener(v ->
                startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)));

        btnAppDetailsSettings.setOnClickListener(v -> openAppDetails());

        btnReconnectListener.setOnClickListener(v -> {
            TurnByTurnService.ensureServiceBound(this);
            Toast.makeText(this, "Reconnecting notification reader...", Toast.LENGTH_SHORT).show();
            checkNotificationPermissionStatus();
        });

        btnSimulateManeuver.setOnClickListener(v -> {
            TurnByTurnService.simulateNextStep();
            Toast.makeText(this, "India demo route step sent!", Toast.LENGTH_SHORT).show();
        });

        btnTestCall.setOnClickListener(v -> {
            if (coordinator != null) {
                coordinator.simulateIncomingCall("Rahul Sharma");
                Toast.makeText(this, "Simulating incoming call (8s)...", Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(this, "Connect/start service first.", Toast.LENGTH_SHORT).show();
            }
        });

        btnShareGpx.setOnClickListener(v -> {
            if (coordinator == null) {
                Toast.makeText(this, "No active ride logger yet.", Toast.LENGTH_SHORT).show();
                return;
            }
            String gpx = coordinator.getRideLogger().buildGpxXml();
            Intent share = new Intent(Intent.ACTION_SEND);
            share.setType("text/plain");
            share.putExtra(Intent.EXTRA_SUBJECT, "OpenTripper Ride GPX");
            share.putExtra(Intent.EXTRA_TEXT, gpx);
            startActivity(Intent.createChooser(share, "Share GPX track via..."));
        });

        tvGpxStatus = findViewById(R.id.tvGpxStatus);
        btnImportGpx = findViewById(R.id.btnImportGpx);
        btnStopGpx = findViewById(R.id.btnStopGpx);
        btnReplay1x = findViewById(R.id.btnReplay1x);
        btnReplay5x = findViewById(R.id.btnReplay5x);

        btnImportGpx.setOnClickListener(v -> openDocumentPicker("*/*", REQ_PICK_GPX));
        btnStopGpx.setOnClickListener(v -> {
            if (coordinator != null) coordinator.stopGpxReplayAndFollow();
            tvGpxStatus.setText("GPX stopped.");
        });
        btnReplay1x.setOnClickListener(v -> startReplay(1));
        btnReplay5x.setOnClickListener(v -> startReplay(5));

        tvCameraCount = findViewById(R.id.tvCameraCount);
        btnPinCamera = findViewById(R.id.btnPinCamera);
        btnImportCameras = findViewById(R.id.btnImportCameras);
        btnClearCameras = findViewById(R.id.btnClearCameras);

        btnPinCamera.setOnClickListener(v -> {
            if (coordinator == null || Double.isNaN(coordinator.getLastLat())) {
                Toast.makeText(this, "Wait for a GPS fix first.", Toast.LENGTH_SHORT).show();
                return;
            }
            coordinator.getSpeedCameraStore().addCamera(
                    coordinator.getLastLat(), coordinator.getLastLon(),
                    prefs.getOverspeedLimitKmH() > 0 ? prefs.getOverspeedLimitKmH() : 60,
                    "Pinned cam");
            refreshMaintenanceUi();
            Toast.makeText(this, "Speed camera pinned here!", Toast.LENGTH_SHORT).show();
        });
        btnImportCameras.setOnClickListener(v -> openDocumentPicker("*/*", REQ_PICK_CAMERA_CSV));
        btnClearCameras.setOnClickListener(v -> {
            if (coordinator != null) coordinator.getSpeedCameraStore().clearAll();
            else new SpeedCameraStore(prefs).clearAll();
            refreshMaintenanceUi();
            Toast.makeText(this, "Saved cameras cleared.", Toast.LENGTH_SHORT).show();
        });
    }

    private void startReplay(int multiplier) {
        if (coordinator == null) {
            Toast.makeText(this, "Connect/start service first.", Toast.LENGTH_SHORT).show();
            return;
        }
        List<GpxTrackFollower.Waypoint> pts = coordinator.getGpxFollower().isActive()
                ? coordinator.getGpxFollower().snapshotPoints()
                : GpxReplayer.buildIndiaDemoTrack();
        coordinator.startGpxReplay(pts, multiplier);
        tvGpxStatus.setText("Replaying " + pts.size() + " pts at " + multiplier + "x...");
    }

    private void openDocumentPicker(String mime, int requestCode) {
        try {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType(mime);
            startActivityForResult(intent, requestCode);
        } catch (Throwable t) {
            Toast.makeText(this, "File picker unavailable.", Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (requestCode == REQ_PICK_GPX && coordinator != null) {
            try (java.io.InputStream is = getContentResolver().openInputStream(uri)) {
                String name = uri.getLastPathSegment() != null ? uri.getLastPathSegment() : "Imported GPX";
                if (coordinator.getGpxFollower().loadFromInputStream(is, name)) {
                    tvGpxStatus.setText("Loaded: " + name + " (" + coordinator.getGpxFollower().getPointCount() + " pts)");
                    Toast.makeText(this, "GPX loaded! Ready to ride or replay.", Toast.LENGTH_SHORT).show();
                } else {
                    Toast.makeText(this, "No valid track points found in GPX.", Toast.LENGTH_SHORT).show();
                }
            } catch (Throwable t) {
                Toast.makeText(this, "Error reading GPX: " + t.getMessage(), Toast.LENGTH_SHORT).show();
            }
        } else if (requestCode == REQ_PICK_CAMERA_CSV) {
            try (java.io.BufferedReader br = new java.io.BufferedReader(
                    new java.io.InputStreamReader(getContentResolver().openInputStream(uri)))) {
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = br.readLine()) != null) sb.append(line).append("\n");
                SpeedCameraStore store = coordinator != null ? coordinator.getSpeedCameraStore() : new SpeedCameraStore(prefs);
                int added = store.importCsv(sb.toString());
                refreshMaintenanceUi();
                Toast.makeText(this, "Imported " + added + " speed cameras.", Toast.LENGTH_SHORT).show();
            } catch (Throwable t) {
                Toast.makeText(this, "Error reading CSV: " + t.getMessage(), Toast.LENGTH_SHORT).show();
            }
        }
    }

    private void bindCruiseViews() {
        tvCruiseSpeedLarge = findViewById(R.id.tvCruiseSpeedLarge);
        tvCruiseBearing = findViewById(R.id.tvCruiseBearing);
        tvCruiseTrip = findViewById(R.id.tvCruiseTrip);
        rgCruiseMode = findViewById(R.id.rgCruiseMode);
        rbSpeedometer = findViewById(R.id.rbSpeedometer);
        rbCompass = findViewById(R.id.rbCompass);
        rbFuelRange = findViewById(R.id.rbFuelRange);

        tvFuelRange = findViewById(R.id.tvFuelRange);
        tvFuelPriceInfo = findViewById(R.id.tvFuelPriceInfo);
        tvChainRemaining = findViewById(R.id.tvChainRemaining);
        tvServiceRemaining = findViewById(R.id.tvServiceRemaining);
        btnRefillTank = findViewById(R.id.btnRefillTank);
        btnFuelCityPrice = findViewById(R.id.btnFuelCityPrice);
        btnChainLubed = findViewById(R.id.btnChainLubed);
        btnServiced = findViewById(R.id.btnServiced);
        btnResetTrip = findViewById(R.id.btnResetTrip);

        rgCruiseMode.setOnCheckedChangeListener((group, checkedId) -> {
            if (coordinator == null) return;
            if (checkedId == R.id.rbCompass) {
                coordinator.setCruiseMode(DisplayCoordinator.CruiseMode.COMPASS);
            } else if (checkedId == R.id.rbFuelRange) {
                coordinator.setCruiseMode(DisplayCoordinator.CruiseMode.FUEL_RANGE);
            } else {
                coordinator.setCruiseMode(DisplayCoordinator.CruiseMode.SPEEDOMETER);
            }
        });

        btnRefillTank.setOnClickListener(v -> openSmartRefillDialog());
        btnFuelCityPrice.setOnClickListener(v -> openCityPriceDialog());

        btnChainLubed.setOnClickListener(v -> {
            prefs.setKmSinceChainLube(0f);
            refreshMaintenanceUi();
            Toast.makeText(this, "Chain lube reset to 500 km.", Toast.LENGTH_SHORT).show();
        });

        btnServiced.setOnClickListener(v -> {
            prefs.setKmSinceService(0f);
            refreshMaintenanceUi();
            Toast.makeText(this, "Service reminder reset to 5000 km.", Toast.LENGTH_SHORT).show();
        });

        btnResetTrip.setOnClickListener(v -> {
            if (coordinator != null) {
                coordinator.resetTripDistance();
                Toast.makeText(this, "Session trip reset.", Toast.LENGTH_SHORT).show();
            }
        });

        etTankLiters = findViewById(R.id.etTankLiters);
        etAvgKmpl = findViewById(R.id.etAvgKmpl);
        btnSaveFuelSpec = findViewById(R.id.btnSaveFuelSpec);
        etTankLiters.setText(String.format(Locale.US, "%.1f", prefs.getTankCapacityLiters()));
        etAvgKmpl.setText(String.format(Locale.US, "%.1f", prefs.getAvgKmPerLiter()));
        btnSaveFuelSpec.setOnClickListener(v -> {
            try {
                prefs.setTankCapacityLiters(Float.parseFloat(etTankLiters.getText().toString().trim()));
                prefs.setAvgKmPerLiter(Float.parseFloat(etAvgKmpl.getText().toString().trim()));
                refreshMaintenanceUi();
                if (coordinator != null) coordinator.updateScreenAndMirror();
                Toast.makeText(this, "Fuel spec saved!", Toast.LENGTH_SHORT).show();
            } catch (Exception e) {
                Toast.makeText(this, "Enter valid numbers.", Toast.LENGTH_SHORT).show();
            }
        });
    }

    private void bindDeviceViews() {
        btnConnect = findViewById(R.id.btnConnect);
        cbAutoConnect = findViewById(R.id.cbAutoConnect);
        cbLeftHandTraffic = findViewById(R.id.cbLeftHandTraffic);
        btnSyncClock = findViewById(R.id.btnSyncClock);
        btnCall = findViewById(R.id.btnCall);
        btnForgetDevice = findViewById(R.id.btnForgetDevice);

        llPinValidationCard = findViewById(R.id.llPinValidationCard);
        pinInput = findViewById(R.id.pinInput);
        btnSendPin = findViewById(R.id.btnSendPin);

        btnSendPin.setOnClickListener(v -> {
            if (bridge == null) return;
            String pin = pinInput.getText().toString().trim();
            if (pin.length() >= 4) {
                bridge.sendPin(pin);
                pinInput.setText("");
                llPinValidationCard.setVisibility(View.GONE);
                Toast.makeText(this, "PIN sent!", Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(this, "Enter the PIN digits", Toast.LENGTH_SHORT).show();
            }
        });

        btnForgetDevice.setOnClickListener(v -> {
            if (bridge == null) return;
            new AlertDialog.Builder(this)
                    .setTitle("Forget Tripper Pod")
                    .setMessage("Reset pairing? A new PIN will appear on the pod next time.")
                    .setPositiveButton("Yes, forget", (d, w) -> {
                        bridge.setPaired(false);
                        bridge.disconnect();
                        log("Device forgotten. Pairing reset.", "info");
                    })
                    .setNegativeButton("Cancel", null)
                    .show();
        });

        btnConnect.setOnClickListener(v -> {
            if (bridge != null && bridge.isConnected()) {
                bridge.disconnect();
            } else {
                checkPermissionsAndConnect();
            }
        });

        cbAutoConnect.setChecked(prefs.isAutoConnect());
        cbAutoConnect.setOnCheckedChangeListener((btn, checked) -> {
            prefs.setAutoConnect(checked);
            log("Auto-connect: " + (checked ? "ON" : "OFF"), "info");
        });

        boolean leftHandSaved = prefs.isLeftHandTraffic();
        TurnByTurnService.setLeftHandTraffic(leftHandSaved);
        cbLeftHandTraffic.setChecked(leftHandSaved);
        cbLeftHandTraffic.setOnCheckedChangeListener((btn, checked) -> {
            prefs.setLeftHandTraffic(checked);
            TurnByTurnService.setLeftHandTraffic(checked);
            log("Traffic mode: " + (checked ? "Left-hand (CW)" : "Right-hand (CCW)"), "info");
        });

        btnSyncClock.setOnClickListener(v -> {
            if (bridge != null) {
                bridge.syncTime();
                Toast.makeText(this, "Clock synced!", Toast.LENGTH_SHORT).show();
            }
        });

        btnCall.setOnClickListener(v -> {
            if (bridge != null) bridge.setCallOverlay();
        });

        // Display settings (Point 1)
        rgNightMode = findViewById(R.id.rgNightMode);
        rbNightAuto = findViewById(R.id.rbNightAuto);
        rbNightDay = findViewById(R.id.rbNightDay);
        rbNightDark = findViewById(R.id.rbNightDark);
        String savedNight = prefs.getNightMode();
        if (TripperPrefs.NIGHT_DAY.equals(savedNight)) rbNightDay.setChecked(true);
        else if (TripperPrefs.NIGHT_NIGHT.equals(savedNight)) rbNightDark.setChecked(true);
        else rbNightAuto.setChecked(true);
        rgNightMode.setOnCheckedChangeListener((g, id) -> {
            if (id == R.id.rbNightDay) prefs.setNightMode(TripperPrefs.NIGHT_DAY);
            else if (id == R.id.rbNightDark) prefs.setNightMode(TripperPrefs.NIGHT_NIGHT);
            else prefs.setNightMode(TripperPrefs.NIGHT_AUTO);
            if (coordinator != null) coordinator.updateScreenAndMirror();
        });

        rgBottomLine = findViewById(R.id.rgBottomLine);
        rbBottomEta = findViewById(R.id.rbBottomEta);
        rbBottomTimeLeft = findViewById(R.id.rbBottomTimeLeft);
        rbBottomTrip = findViewById(R.id.rbBottomTrip);
        rbBottomBlank = findViewById(R.id.rbBottomBlank);
        String savedBottom = prefs.getBottomLineMode();
        if (TripperPrefs.BOTTOM_TRIP.equals(savedBottom)) rbBottomTrip.setChecked(true);
        else if (TripperPrefs.BOTTOM_REM_DIST.equals(savedBottom)) rbBottomTimeLeft.setChecked(true);
        else if (TripperPrefs.BOTTOM_BLANK.equals(savedBottom)) rbBottomBlank.setChecked(true);
        else rbBottomEta.setChecked(true);
        rgBottomLine.setOnCheckedChangeListener((g, id) -> {
            if (id == R.id.rbBottomTrip) prefs.setBottomLineMode(TripperPrefs.BOTTOM_TRIP);
            else if (id == R.id.rbBottomTimeLeft) prefs.setBottomLineMode(TripperPrefs.BOTTOM_REM_DIST);
            else if (id == R.id.rbBottomBlank) prefs.setBottomLineMode(TripperPrefs.BOTTOM_BLANK);
            else prefs.setBottomLineMode(TripperPrefs.BOTTOM_ETA);
            if (coordinator != null) coordinator.updateScreenAndMirror();
        });

        cbHighwayLed = findViewById(R.id.cbHighwayLed);
        cbHighwayLed.setChecked(prefs.isHighwayLedProfile());
        cbHighwayLed.setOnCheckedChangeListener((b, c) -> {
            prefs.setHighwayLedProfile(c);
            if (coordinator != null) coordinator.updateScreenAndMirror();
        });

        cbSecondaryIcon = findViewById(R.id.cbSecondaryIcon);
        cbSecondaryIcon.setChecked(prefs.isSecondaryIconEnabled());
        cbSecondaryIcon.setOnCheckedChangeListener((b, c) -> {
            prefs.setSecondaryIconEnabled(c);
            if (coordinator != null) coordinator.updateScreenAndMirror();
        });

        cbClock12h = findViewById(R.id.cbClock12h);
        cbClock12h.setChecked(prefs.isClock12Hour());
        cbClock12h.setOnCheckedChangeListener((b, c) -> {
            prefs.setClock12Hour(c);
            if (coordinator != null) coordinator.updateScreenAndMirror();
        });

        // Alerts & Safety
        cbAutoCallAlerts = findViewById(R.id.cbAutoCallAlerts);
        cbAutoCallAlerts.setChecked(prefs.isAutoCallAlertsEnabled());
        cbAutoCallAlerts.setOnCheckedChangeListener((b, c) -> prefs.setAutoCallAlertsEnabled(c));

        cbCallVoiceAnnounce = findViewById(R.id.cbCallVoiceAnnounce);
        cbCallVoiceAnnounce.setChecked(prefs.isCallVoiceAnnounceEnabled());
        cbCallVoiceAnnounce.setOnCheckedChangeListener((b, c) -> prefs.setCallVoiceAnnounceEnabled(c));

        cbCallVoiceBtOnly = findViewById(R.id.cbCallVoiceBtOnly);
        cbCallVoiceBtOnly.setChecked(prefs.isCallVoiceBtOnly());
        cbCallVoiceBtOnly.setOnCheckedChangeListener((b, c) -> prefs.setCallVoiceBtOnly(c));

        cbVoiceAlerts = findViewById(R.id.cbVoiceAlerts);
        cbVoiceAlerts.setChecked(prefs.isVoiceAlertsEnabled());
        cbVoiceAlerts.setOnCheckedChangeListener((b, c) -> prefs.setVoiceAlertsEnabled(c));

        cbLowBatteryAlert = findViewById(R.id.cbLowBatteryAlert);
        cbLowBatteryAlert.setChecked(prefs.isLowBatteryAlertEnabled());
        cbLowBatteryAlert.setOnCheckedChangeListener((b, c) -> prefs.setLowBatteryAlertEnabled(c));

        cbLostGpsAlert = findViewById(R.id.cbLostGpsAlert);
        cbLostGpsAlert.setChecked(prefs.isLostGpsAlertEnabled());
        cbLostGpsAlert.setOnCheckedChangeListener((b, c) -> prefs.setLostGpsAlertEnabled(c));

        etOverspeedLimit = findViewById(R.id.etOverspeedLimit);
        etOverspeedLimit.setText(String.valueOf(prefs.getOverspeedLimitKmH()));
        etEmergencyContact = findViewById(R.id.etEmergencyContact);
        etEmergencyContact.setText(prefs.getEmergencyContact());
        btnSaveSafety = findViewById(R.id.btnSaveSafety);
        btnSaveSafety.setOnClickListener(v -> {
            try {
                int limit = Integer.parseInt(etOverspeedLimit.getText().toString().trim());
                prefs.setOverspeedLimitKmH(limit);
            } catch (Exception ignored) {}
            prefs.setEmergencyContact(etEmergencyContact.getText().toString());
            Toast.makeText(this, "Safety settings saved!", Toast.LENGTH_SHORT).show();
        });

        cbCrashDetection = findViewById(R.id.cbCrashDetection);
        cbCrashDetection.setChecked(prefs.isCrashDetectionEnabled());
        cbCrashDetection.setOnCheckedChangeListener((b, c) -> {
            prefs.setCrashDetectionEnabled(c);
            if (coordinator != null) coordinator.refreshCrashDetectorState();
        });

        // Samsung S25+ / One UI stability helpers
        tvDeviceHint = findViewById(R.id.tvDeviceHint);
        boolean isSamsung = Build.MANUFACTURER != null && Build.MANUFACTURER.toLowerCase(Locale.US).contains("samsung");
        if (isSamsung) {
            tvDeviceHint.setText("Samsung (" + Build.MODEL + ") detected: Open Battery setup -> Unrestricted, then Device care -> Battery -> Background usage limits (ensure NOT sleeping). Use Quick Panel tile or Modes & Routines (com.opentripper.ACTION_CONNECT).");
        }
        btnBatterySetup = findViewById(R.id.btnBatterySetup);
        btnBatterySetup.setOnClickListener(v -> openBatteryOptimizationSetup());
        btnCompanionPair = findViewById(R.id.btnCompanionPair);
        btnCompanionPair.setOnClickListener(v -> startCompanionDeviceAssociation());

        // Saved bike profiles
        tvActiveProfile = findViewById(R.id.tvActiveProfile);
        btnSwitchProfile = findViewById(R.id.btnSwitchProfile);
        btnAddProfile = findViewById(R.id.btnAddProfile);
        btnDeleteProfile = findViewById(R.id.btnDeleteProfile);
        tvActiveProfile.setText("Active: " + prefs.getActiveBikeProfile());

        btnSwitchProfile.setOnClickListener(v -> {
            BikeProfileManager pm = new BikeProfileManager(prefs);
            List<BikeProfileManager.BikeProfile> list = pm.listProfiles();
            String[] names = new String[list.size()];
            for (int i = 0; i < list.size(); i++) names[i] = list.get(i).name;
            new AlertDialog.Builder(this)
                    .setTitle("Select bike profile")
                    .setItems(names, (d, which) -> {
                        BikeProfileManager.BikeProfile chosen = list.get(which);
                        pm.applyProfile(chosen);
                        tvActiveProfile.setText("Active: " + chosen.name);
                        cbLeftHandTraffic.setChecked(chosen.leftHandTraffic);
                        cbHighwayLed.setChecked(chosen.highwayLed);
                        etTankLiters.setText(String.format(Locale.US, "%.1f", chosen.tankLiters));
                        etAvgKmpl.setText(String.format(Locale.US, "%.1f", chosen.avgKmpl));
                        refreshMaintenanceUi();
                        Toast.makeText(this, "Switched to " + chosen.name, Toast.LENGTH_SHORT).show();
                    })
                    .show();
        });

        btnAddProfile.setOnClickListener(v -> {
            final EditText input = new EditText(this);
            input.setHint("e.g. Hunter 350 Highway");
            new AlertDialog.Builder(this)
                    .setTitle("Save current settings as profile")
                    .setView(input)
                    .setPositiveButton("Save", (d, w) -> {
                        String name = input.getText().toString().trim();
                        if (name.isEmpty()) return;
                        BikeProfileManager pm = new BikeProfileManager(prefs);
                        pm.saveProfile(new BikeProfileManager.BikeProfile(
                                name, prefs.getSavedPodAddress(), prefs.isLeftHandTraffic(),
                                prefs.isHighwayLedProfile(), prefs.getTankCapacityLiters(), prefs.getAvgKmPerLiter()));
                        prefs.setActiveBikeProfile(name);
                        tvActiveProfile.setText("Active: " + name);
                        Toast.makeText(this, "Saved profile: " + name, Toast.LENGTH_SHORT).show();
                    })
                    .setNegativeButton("Cancel", null)
                    .show();
        });

        btnDeleteProfile.setOnClickListener(v -> {
            BikeProfileManager pm = new BikeProfileManager(prefs);
            String active = prefs.getActiveBikeProfile();
            pm.deleteProfile(active);
            List<BikeProfileManager.BikeProfile> remaining = pm.listProfiles();
            if (!remaining.isEmpty()) {
                pm.applyProfile(remaining.get(0));
                tvActiveProfile.setText("Active: " + remaining.get(0).name);
            }
            Toast.makeText(this, "Deleted profile (minimum 1 kept).", Toast.LENGTH_SHORT).show();
        });

        // Backup & restore JSON
        btnExportBackup = findViewById(R.id.btnExportBackup);
        btnImportBackup = findViewById(R.id.btnImportBackup);
        btnExportBackup.setOnClickListener(v -> {
            String json = new BikeProfileManager(prefs).exportAllSettingsJson();
            Intent share = new Intent(Intent.ACTION_SEND);
            share.setType("text/plain");
            share.putExtra(Intent.EXTRA_SUBJECT, "OpenTripper Backup JSON");
            share.putExtra(Intent.EXTRA_TEXT, json);
            startActivity(Intent.createChooser(share, "Export settings JSON..."));
        });
        btnImportBackup.setOnClickListener(v -> {
            final EditText input = new EditText(this);
            input.setHint("Paste exported JSON here");
            new AlertDialog.Builder(this)
                    .setTitle("Import settings JSON")
                    .setView(input)
                    .setPositiveButton("Import", (d, w) -> {
                        int count = new BikeProfileManager(prefs).importAllSettingsJson(input.getText().toString());
                        refreshMaintenanceUi();
                        Toast.makeText(this, "Restored " + count + " settings. Reopen app to refresh UI.", Toast.LENGTH_LONG).show();
                    })
                    .setNegativeButton("Cancel", null)
                    .show();
        });

        // Developer icon fuzzer
        cbDeveloperMode = findViewById(R.id.cbDeveloperMode);
        llDevFuzzer = findViewById(R.id.llDevFuzzer);
        tvFuzzerOpcode = findViewById(R.id.tvFuzzerOpcode);
        btnFuzzPrev = findViewById(R.id.btnFuzzPrev);
        btnFuzzSend = findViewById(R.id.btnFuzzSend);
        btnFuzzNext = findViewById(R.id.btnFuzzNext);
        btnFuzzJump1F = findViewById(R.id.btnFuzzJump1F);
        btnFuzzJump3F = findViewById(R.id.btnFuzzJump3F);
        btnFuzzJump46 = findViewById(R.id.btnFuzzJump46);
        btnFuzzLog = findViewById(R.id.btnFuzzLog);

        boolean devSaved = prefs.isDeveloperMode();
        cbDeveloperMode.setChecked(devSaved);
        llDevFuzzer.setVisibility(devSaved ? View.VISIBLE : View.GONE);
        cbDeveloperMode.setOnCheckedChangeListener((b, c) -> {
            prefs.setDeveloperMode(c);
            llDevFuzzer.setVisibility(c ? View.VISIBLE : View.GONE);
        });
        updateFuzzerLabel();
        btnFuzzPrev.setOnClickListener(v -> { currentFuzzOpcode = (currentFuzzOpcode - 1) & 0xFF; sendFuzzOpcode(); });
        btnFuzzNext.setOnClickListener(v -> { currentFuzzOpcode = (currentFuzzOpcode + 1) & 0xFF; sendFuzzOpcode(); });
        btnFuzzSend.setOnClickListener(v -> sendFuzzOpcode());
        btnFuzzJump1F.setOnClickListener(v -> { currentFuzzOpcode = 0x1F; sendFuzzOpcode(); });
        btnFuzzJump3F.setOnClickListener(v -> { currentFuzzOpcode = 0x3F; sendFuzzOpcode(); });
        btnFuzzJump46.setOnClickListener(v -> { currentFuzzOpcode = 0x46; sendFuzzOpcode(); });
        btnFuzzLog.setOnClickListener(v -> {
            String note = String.format(Locale.US, "FUZZ OBSERVATION: 0x%02X (%s)", currentFuzzOpcode, TripperProtocol.getIconName(currentFuzzOpcode));
            log(note, "sys");
            Toast.makeText(this, "Logged 0x" + String.format(Locale.US, "%02X", currentFuzzOpcode), Toast.LENGTH_SHORT).show();
        });

        btnGenerateLogs = findViewById(R.id.btnGenerateLogs);
        btnCopyLogs = findViewById(R.id.btnCopyLogs);
        btnShareLogs = findViewById(R.id.btnShareLogs);
        btnClearLogs = findViewById(R.id.btnClearLogs);
        logView = findViewById(R.id.logView);
        logView.setMovementMethod(new ScrollingMovementMethod());
    }

    private void updateFuzzerLabel() {
        tvFuzzerOpcode.setText(String.format(Locale.US, "Opcode: 0x%02X (%s)", currentFuzzOpcode, TripperProtocol.getIconName(currentFuzzOpcode)));
    }

    private void sendFuzzOpcode() {
        updateFuzzerLabel();
        if (bridge != null && bridge.isConnected()) {
            boolean night = TripperProtocol.isNightTimeNow(prefs.getNightMode(), -1f);
            bridge.setExplorerIcon(currentFuzzOpcode, night);
        } else {
            Toast.makeText(this, "Connect to Tripper Pod first.", Toast.LENGTH_SHORT).show();
        }
    }

    private void openAppDetails() {
        Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
        intent.setData(Uri.parse("package:" + getPackageName()));
        startActivity(intent);
    }

    private void openBatteryOptimizationSetup() {
        try {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            if (pm != null && !pm.isIgnoringBatteryOptimizations(getPackageName())) {
                Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
                i.setData(Uri.parse("package:" + getPackageName()));
                startActivity(i);
                return;
            }
        } catch (Throwable ignored) {}
        openAppDetails();
    }

    private void startCompanionDeviceAssociation() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            Toast.makeText(this, "Requires Android 8.0+", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            CompanionDeviceManager cdm = (CompanionDeviceManager) getSystemService(Context.COMPANION_DEVICE_SERVICE);
            if (cdm == null) return;
            BluetoothLeDeviceFilter filter = new BluetoothLeDeviceFilter.Builder()
                    .setNamePattern(java.util.regex.Pattern.compile("RE_DISP.*"))
                    .build();
            AssociationRequest req = new AssociationRequest.Builder()
                    .addDeviceFilter(filter)
                    .setSingleDevice(true)
                    .build();
            cdm.associate(req, new CompanionDeviceManager.Callback() {
                @Override
                public void onDeviceFound(IntentSender chooserLauncher) {
                    try {
                        startIntentSenderForResult(chooserLauncher, REQ_COMPANION_DEVICE, null, 0, 0, 0);
                    } catch (IntentSender.SendIntentException e) {
                        log("Companion chooser error: " + e.getMessage(), "err");
                    }
                }

                @Override
                public void onFailure(CharSequence error) {
                    log("Companion association failed: " + error, "err");
                    Toast.makeText(MainActivity.this, "Turn bike ignition ON and retry.", Toast.LENGTH_LONG).show();
                }
            }, null);
        } catch (Throwable t) {
            log("CompanionDeviceManager error: " + t.getMessage(), "err");
        }
    }

    private void openSmartRefillDialog() {
        String cityName = prefs.getFuelCityName();
        String cityKey = prefs.getFuelCityKey();
        float savedPrice = prefs.getPetrolPricePerLiter();

        // Check live petrol price first; prompt user if it mismatches saved price!
        Toast.makeText(this, "Checking live petrol price for " + cityName + "...", Toast.LENGTH_SHORT).show();
        FuelPriceHelper.fetchLivePrice(prefs, cityKey, true, new FuelPriceHelper.Callback() {
            @Override
            public void onPriceFetched(FuelPriceHelper.PriceResult live) {
                if (FuelPriceHelper.isPriceMismatch(savedPrice, live.petrolPrice)) {
                    showPriceMismatchDialog(savedPrice, live);
                } else {
                    prefs.setPetrolPricePerLiter(live.petrolPrice);
                    prefs.setPetrolPriceAsOf(live.asOf);
                    prefs.setFuelCity(live.cityKey, live.cityName);
                    refreshMaintenanceUi();
                    showRefillAmountDialog(live.petrolPrice, live.cityName, "live " + live.asOf);
                }
            }

            @Override
            public void onError(String message) {
                showRefillAmountDialog(savedPrice, cityName, "saved / offline");
            }
        });
    }

    private void showPriceMismatchDialog(float savedPrice, FuelPriceHelper.PriceResult live) {
        String msg = String.format(Locale.US,
                "Petrol price mismatch for %s:\n\n• Saved price: ₹%.2f / L\n• Live price (%s): ₹%.2f / L\n\nWhich price should we use?",
                live.cityName, savedPrice, live.asOf, live.petrolPrice);

        new AlertDialog.Builder(this)
                .setTitle("Petrol Price Changed")
                .setMessage(msg)
                .setPositiveButton(String.format(Locale.US, "Use Live (₹%.2f)", live.petrolPrice), (d, w) -> {
                    prefs.setPetrolPricePerLiter(live.petrolPrice);
                    prefs.setPetrolPriceAsOf(live.asOf);
                    prefs.setFuelCity(live.cityKey, live.cityName);
                    refreshMaintenanceUi();
                    showRefillAmountDialog(live.petrolPrice, live.cityName, "live " + live.asOf);
                })
                .setNeutralButton("Custom ₹/L", (d, w) -> promptCustomPetrolPrice(live.cityKey, live.cityName, true))
                .setNegativeButton(String.format(Locale.US, "Keep ₹%.2f", savedPrice), (d, w) ->
                        showRefillAmountDialog(savedPrice, live.cityName, "saved"))
                .show();
    }

    private void showRefillAmountDialog(float pricePerL, String cityName, String priceSource) {
        float curL = prefs.getFuelRemainingLiters();
        float capL = prefs.getTankCapacityLiters();
        String[] options = {
                String.format(Locale.US, "₹200  (+%.2f L)", FuelPriceHelper.computeLiters(200f, pricePerL)),
                String.format(Locale.US, "₹350  (+%.2f L)", FuelPriceHelper.computeLiters(350f, pricePerL)),
                String.format(Locale.US, "₹500  (+%.2f L)", FuelPriceHelper.computeLiters(500f, pricePerL)),
                String.format(Locale.US, "₹1000 (+%.2f L)", FuelPriceHelper.computeLiters(1000f, pricePerL)),
                "Custom ₹ amount",
                "Custom liters",
                String.format(Locale.US, "Full Tank (%.1f L)", capL)
        };
        String title = String.format(Locale.US, "Refill • %s ₹%.2f/L (%s) [%.1f/%.1f L]",
                cityName, pricePerL, priceSource, curL, capL);

        new AlertDialog.Builder(this)
                .setTitle(title)
                .setItems(options, (d, which) -> {
                    switch (which) {
                        case 0: applyRefillInr(200f, pricePerL); break;
                        case 1: applyRefillInr(350f, pricePerL); break;
                        case 2: applyRefillInr(500f, pricePerL); break;
                        case 3: applyRefillInr(1000f, pricePerL); break;
                        case 4: promptCustomRefillInput(true, pricePerL); break;
                        case 5: promptCustomRefillInput(false, pricePerL); break;
                        case 6:
                            new BikeMaintenanceTracker(prefs).markRefilled();
                            refreshMaintenanceUi();
                            if (coordinator != null) coordinator.updateScreenAndMirror();
                            Toast.makeText(this, "Full tank recorded!", Toast.LENGTH_SHORT).show();
                            break;
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void promptCustomRefillInput(boolean isInr, float pricePerL) {
        final EditText input = new EditText(this);
        input.setInputType(android.text.InputType.TYPE_CLASS_NUMBER | android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL);
        input.setHint(isInr ? "Enter amount in ₹ (e.g. 450)" : "Enter liters (e.g. 3.5)");
        new AlertDialog.Builder(this)
                .setTitle(isInr ? "Custom Refill (₹)" : "Custom Refill (Liters)")
                .setView(input)
                .setPositiveButton("Add Fuel", (d, w) -> {
                    try {
                        float val = Float.parseFloat(input.getText().toString().trim());
                        if (val <= 0f) return;
                        if (isInr) {
                            applyRefillInr(val, pricePerL);
                        } else {
                            boolean capped = new BikeMaintenanceTracker(prefs).addFuelLiters(val);
                            refreshMaintenanceUi();
                            if (coordinator != null) coordinator.updateScreenAndMirror();
                            Toast.makeText(this, String.format(Locale.US, "Added %.2f L%s", val, capped ? " (capped at full)" : ""), Toast.LENGTH_LONG).show();
                        }
                    } catch (Exception e) {
                        Toast.makeText(this, "Enter a valid number.", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void applyRefillInr(float amountInr, float pricePerL) {
        BikeMaintenanceTracker tracker = new BikeMaintenanceTracker(prefs);
        float liters = FuelPriceHelper.computeLiters(amountInr, pricePerL);
        boolean capped = tracker.addFuelLiters(liters);
        refreshMaintenanceUi();
        if (coordinator != null) coordinator.updateScreenAndMirror();
        Toast.makeText(this, String.format(Locale.US, "Added ₹%.0f (%.2f L @ ₹%.2f/L)%s",
                amountInr, liters, pricePerL, capped ? " — capped at full tank" : ""), Toast.LENGTH_LONG).show();
    }

    private void openCityPriceDialog() {
        String[] choices = {"Select Indian city (live)", "Enter custom ₹/L", "Force refresh live price"};
        new AlertDialog.Builder(this)
                .setTitle("Fuel City & Petrol Price")
                .setItems(choices, (d, which) -> {
                    if (which == 0) {
                        Toast.makeText(this, "Loading city petrol prices...", Toast.LENGTH_SHORT).show();
                        FuelPriceHelper.fetchAllCities(prefs, false, new FuelPriceHelper.CitiesCallback() {
                            @Override
                            public void onCitiesLoaded(List<FuelPriceHelper.CityItem> cities) {
                                String[] labels = new String[cities.size()];
                                for (int i = 0; i < cities.size(); i++) {
                                    FuelPriceHelper.CityItem ci = cities.get(i);
                                    labels[i] = String.format(Locale.US, "%s — ₹%.2f/L", ci.label, ci.petrolPrice);
                                }
                                new AlertDialog.Builder(MainActivity.this)
                                        .setTitle("Pick city (" + cities.size() + ")")
                                        .setItems(labels, (dd, idx) -> {
                                            FuelPriceHelper.CityItem picked = cities.get(idx);
                                            String nameOnly = picked.label.contains(",") ? picked.label.substring(0, picked.label.indexOf(",")) : picked.label;
                                            prefs.setFuelCity(picked.key, nameOnly);
                                            prefs.setPetrolPricePerLiter(picked.petrolPrice);
                                            prefs.setPetrolPriceAsOf(picked.asOf);
                                            refreshMaintenanceUi();
                                            Toast.makeText(MainActivity.this, nameOnly + ": ₹" + String.format(Locale.US, "%.2f/L", picked.petrolPrice), Toast.LENGTH_SHORT).show();
                                        })
                                        .show();
                            }

                            @Override
                            public void onError(String message) {
                                Toast.makeText(MainActivity.this, message, Toast.LENGTH_LONG).show();
                            }
                        });
                    } else if (which == 1) {
                        promptCustomPetrolPrice(prefs.getFuelCityKey(), prefs.getFuelCityName(), false);
                    } else {
                        openSmartRefillDialog();
                    }
                })
                .show();
    }

    private void promptCustomPetrolPrice(String cityKey, String cityName, boolean openRefillAfter) {
        final EditText input = new EditText(this);
        input.setInputType(android.text.InputType.TYPE_CLASS_NUMBER | android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL);
        input.setText(String.format(Locale.US, "%.2f", prefs.getPetrolPricePerLiter()));
        new AlertDialog.Builder(this)
                .setTitle("Custom Petrol Price (₹/L)")
                .setView(input)
                .setPositiveButton("Save", (d, w) -> {
                    try {
                        float p = Float.parseFloat(input.getText().toString().trim());
                        if (p <= 0f) return;
                        prefs.setFuelCity(cityKey, cityName);
                        prefs.setPetrolPricePerLiter(p);
                        prefs.setPetrolPriceAsOf("manual");
                        refreshMaintenanceUi();
                        if (openRefillAfter) showRefillAmountDialog(p, cityName, "custom");
                    } catch (Exception e) {
                        Toast.makeText(this, "Enter a valid price.", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void refreshMaintenanceUi() {
        float remL = prefs.getFuelRemainingLiters();
        float capL = prefs.getTankCapacityLiters();
        float kmpl = prefs.getAvgKmPerLiter();
        int estRange = Math.max(0, Math.round(remL * kmpl));
        int chainLeft = Math.round(BikeMaintenanceTracker.DEFAULT_CHAIN_INTERVAL_KM - prefs.getKmSinceChainLube());
        int serviceLeft = Math.round(BikeMaintenanceTracker.DEFAULT_SERVICE_INTERVAL_KM - prefs.getKmSinceService());

        if (tvFuelRange != null) {
            tvFuelRange.setText(String.format(Locale.US, "Est. fuel range: ~%d km (%.1f / %.1f L @ %.0f km/L)",
                    estRange, remL, capL, kmpl));
            tvFuelRange.setTextColor(estRange < 60 ? COLOR_RED : COLOR_GREEN);
        }
        if (tvFuelPriceInfo != null) {
            tvFuelPriceInfo.setText(String.format(Locale.US, "%s • Petrol ₹%.2f/L (%s)",
                    prefs.getFuelCityName(), prefs.getPetrolPricePerLiter(), prefs.getPetrolPriceAsOf()));
        }
        if (tvChainRemaining != null) {
            tvChainRemaining.setText("Chain lube due in: " + chainLeft + " km");
            tvChainRemaining.setTextColor(chainLeft < 50 ? COLOR_AMBER : Color.parseColor("#E8EDF3"));
        }
        if (tvServiceRemaining != null) {
            tvServiceRemaining.setText("Next service due in: " + serviceLeft + " km");
        }
        if (tvLastRideSummary != null) {
            tvLastRideSummary.setText(coordinator != null ? coordinator.getRideLogger().getLastSummary() : prefs.getLastRideSummary());
        }
        if (tvCameraCount != null) {
            int count = coordinator != null ? coordinator.getSpeedCameraStore().count() : new SpeedCameraStore(prefs).count();
            tvCameraCount.setText("Saved cameras: " + count + " (CSV: lat,lon,limit,name)");
        }
    }

    private void setupBottomNavigation() {
        btnTabDashboard.setOnClickListener(v -> selectTab(0));
        btnTabNavigation.setOnClickListener(v -> selectTab(1));
        btnTabCruise.setOnClickListener(v -> selectTab(2));
        btnTabDevice.setOnClickListener(v -> selectTab(3));
        selectTab(0);
    }

    private void selectTab(int index) {
        tabDashboard.setVisibility(index == 0 ? View.VISIBLE : View.GONE);
        tabNavigation.setVisibility(index == 1 ? View.VISIBLE : View.GONE);
        tabCruise.setVisibility(index == 2 ? View.VISIBLE : View.GONE);
        tabDevice.setVisibility(index == 3 ? View.VISIBLE : View.GONE);

        btnTabDashboard.setTextColor(index == 0 ? COLOR_CYAN : COLOR_MUTED);
        btnTabNavigation.setTextColor(index == 1 ? COLOR_CYAN : COLOR_MUTED);
        btnTabCruise.setTextColor(index == 2 ? COLOR_CYAN : COLOR_MUTED);
        btnTabDevice.setTextColor(index == 3 ? COLOR_CYAN : COLOR_MUTED);

        if (index == 1 || index == 2) refreshMaintenanceUi();
    }

    @Override
    protected void onResume() {
        super.onResume();
        TurnByTurnService.ensureServiceBound(this);
        checkNotificationPermissionStatus();
        refreshMaintenanceUi();
    }

    private void checkNotificationPermissionStatus() {
        boolean granted = TurnByTurnService.isNotificationAccessGranted(this);
        llNotificationWarning.setVisibility(View.VISIBLE);

        if (granted) {
            btnEnableNotifications.setVisibility(View.GONE);
            btnAppDetailsSettings.setVisibility(View.GONE);
            btnReconnectListener.setVisibility(View.VISIBLE);
            if (TurnByTurnService.isServiceConnected) {
                tvNotificationStatus.setText("🟢 Reader active (nav + caller name)");
                tvNotificationStatus.setTextColor(COLOR_GREEN);
            } else {
                tvNotificationStatus.setText("🟡 Reader allowed: waiting for Android (tap Reconnect)");
                tvNotificationStatus.setTextColor(COLOR_AMBER);
            }
        } else {
            btnEnableNotifications.setVisibility(View.VISIBLE);
            btnAppDetailsSettings.setVisibility(View.VISIBLE);
            btnReconnectListener.setVisibility(View.GONE);
            tvNotificationStatus.setText("⚠️ Allow notification access for Maps turns & Caller Name:");
            tvNotificationStatus.setTextColor(COLOR_AMBER);
        }

        if (tvLastNotificationIntercepted != null) {
            tvLastNotificationIntercepted.setText("Last notification: " + TurnByTurnService.lastNotificationSummary);
        }
    }

    @Override
    public void onDisplayMirrorUpdated(String mode, int iconCode, String primaryText, String bottomText) {
        String currentTime = (prefs.isClock12Hour() ? clock12Format : clock24Format).format(new Date());
        tvMirrorClock.setText(currentTime);
        tvMirrorMode.setText("MODE: " + mode.toUpperCase(Locale.ROOT));
        tvMirrorIcon.setText(TripperProtocol.getIconName(iconCode));
        tvMirrorPrimary.setText(primaryText);
        tvMirrorBottom.setText(bottomText.toUpperCase(Locale.ROOT));

        TurnByTurnService.NavStep step = TurnByTurnService.getLastActiveStep();
        if (step != null) {
            tvNavManeuverTitle.setText(step.rawTitle.isEmpty() ? TripperProtocol.getIconName(step.iconCode) : step.rawTitle);
            tvNavDistance.setText(primaryText);
            if (step.etaHour != 0xFF) {
                tvNavEta.setText("Estimated arrival: " + TripperProtocol.formatClockTime(step.etaHour, step.etaMinute, prefs.isClock12Hour()));
            } else {
                tvNavEta.setText("Route in progress");
            }
        } else {
            tvNavManeuverTitle.setText("No active route");
            tvNavDistance.setText("-- m");
            tvNavEta.setText("Waiting for Maps / OsmAnd / Organic Maps");
        }

        if (tvLastNotificationIntercepted != null) {
            tvLastNotificationIntercepted.setText("Last notification: " + TurnByTurnService.lastNotificationSummary);
        }
    }

    @Override
    public void onTelemetryUpdated(int speedKmH, float bearing, float tripDistanceKm) {
        String speedText = speedKmH + " km/h";
        String tripText = String.format(Locale.US, "%.1f km", tripDistanceKm);
        int headingInt = Math.round(((bearing % 360f) + 360f) % 360f);
        String headingText = headingInt + "° " + TripperProtocol.headingToCompassName(headingInt);

        if (tvDashSpeed != null) tvDashSpeed.setText(speedText);
        if (tvDashTrip != null) tvDashTrip.setText(tripText);
        if (tvCruiseSpeedLarge != null) tvCruiseSpeedLarge.setText(String.valueOf(speedKmH));
        if (tvCruiseBearing != null) tvCruiseBearing.setText(headingText);
        if (tvCruiseTrip != null) tvCruiseTrip.setText(tripText);
        refreshMaintenanceUi();
    }

    @Override
    public void onStatusBannerUpdated(String callerBanner, String alertBanner, boolean nightActive, boolean overspeed) {
        if (tvCallerBanner != null) {
            if (callerBanner != null && !callerBanner.isEmpty()) {
                tvCallerBanner.setText(callerBanner);
                tvCallerBanner.setVisibility(View.VISIBLE);
            } else {
                tvCallerBanner.setVisibility(View.GONE);
            }
        }
        if (tvAlertBanner != null) {
            if (alertBanner != null && !alertBanner.isEmpty()) {
                tvAlertBanner.setText(alertBanner);
                tvAlertBanner.setVisibility(View.VISIBLE);
            } else {
                tvAlertBanner.setVisibility(View.GONE);
            }
        }
        if (tvDashSpeed != null) tvDashSpeed.setTextColor(overspeed ? COLOR_RED : COLOR_GREEN);
        if (tvCruiseSpeedLarge != null) tvCruiseSpeedLarge.setTextColor(overspeed ? COLOR_RED : COLOR_GREEN);
    }

    @Override
    public void onCrashAlert(float peakG) {
        if (activeCrashDialog != null && activeCrashDialog.isShowing()) return;
        String phone = prefs.getEmergencyContact();
        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("⚠️ Impact Detected (" + String.format(Locale.US, "%.1f", peakG) + " G)")
                .setMessage("Sending SOS SMS in 15s unless canceled.")
                .setNegativeButton("I'm OK — Cancel", (d, w) -> {
                    if (activeCrashTimer != null) activeCrashTimer.cancel();
                })
                .setCancelable(false)
                .create();
        activeCrashDialog = dialog;
        dialog.show();

        activeCrashTimer = new CountDownTimer(15000L, 1000L) {
            @Override
            public void onTick(long ms) {
                dialog.setMessage("Opening SOS SMS in " + (ms / 1000L) + "s unless canceled.");
            }

            @Override
            public void onFinish() {
                dialog.dismiss();
                String body = "SOS from OpenTripper: possible motorcycle impact detected.";
                if (coordinator != null && !Double.isNaN(coordinator.getLastLat())) {
                    body += String.format(Locale.US, " Location: https://maps.google.com/?q=%.6f,%.6f",
                            coordinator.getLastLat(), coordinator.getLastLon());
                }
                Intent sms = new Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + phone));
                sms.putExtra("sms_body", body);
                try {
                    startActivity(sms);
                } catch (Throwable ignored) {}
            }
        }.start();
    }

    private void setupLogControls() {
        btnGenerateLogs.setOnClickListener(v -> {
            currentReport = generateReportString();
            logView.setText(currentReport);
            Toast.makeText(this, "Log report created!", Toast.LENGTH_SHORT).show();
        });

        btnCopyLogs.setOnClickListener(v -> {
            String text = currentReport.isEmpty() ? generateReportString() : currentReport;
            ClipboardManager cb = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            cb.setPrimaryClip(ClipData.newPlainText("OpenTripper Logs", text));
            Toast.makeText(this, "Logs copied!", Toast.LENGTH_SHORT).show();
        });

        btnShareLogs.setOnClickListener(v -> {
            String text = currentReport.isEmpty() ? generateReportString() : currentReport;
            Intent share = new Intent(Intent.ACTION_SEND);
            share.setType("text/plain");
            share.putExtra(Intent.EXTRA_SUBJECT, "OpenTripper Logs");
            share.putExtra(Intent.EXTRA_TEXT, text);
            startActivity(Intent.createChooser(share, "Send logs via..."));
        });

        btnClearLogs.setOnClickListener(v -> {
            synchronized (memoryLogs) { memoryLogs.clear(); }
            currentReport = "";
            logView.setText("Logs cleared.\nTap 'Create log report' to refresh.");
        });
    }

    private String generateReportString() {
        StringBuilder sb = new StringBuilder();
        sb.append("=== OpenTripper v0.8.1 Diagnostic report ===\n");
        sb.append("Device: ").append(Build.MANUFACTURER).append(" ").append(Build.MODEL).append(" (API ").append(Build.VERSION.SDK_INT).append(")\n");
        sb.append("Date/time: ").append(new Date()).append("\n");
        sb.append("BLE status: ").append(bridge != null ? bridge.getState().name() : "N/A").append("\n");
        sb.append("Pod MAC: ").append(prefs.getSavedPodAddress()).append("\n");
        sb.append("Traffic: ").append(prefs.isLeftHandTraffic() ? "Left-hand (CW / India)" : "Right-hand (CCW)").append("\n");
        sb.append("Night mode: ").append(prefs.getNightMode()).append(" | LED: ").append(prefs.isHighwayLedProfile() ? "Highway" : "City").append("\n");
        sb.append("Notification reader: ").append(TurnByTurnService.isServiceConnected ? "CONNECTED" : "DISCONNECTED").append("\n");
        sb.append("Last notification: ").append(TurnByTurnService.lastNotificationSummary).append("\n\n");
        sb.append("--- Last events ---\n");
        synchronized (memoryLogs) {
            if (memoryLogs.isEmpty()) sb.append("(No recent events)\n");
            else for (String line : memoryLogs) sb.append(line).append("\n");
        }
        return sb.toString();
    }

    private final ServiceConnection serviceConnection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            TripperService.LocalBinder binder = (TripperService.LocalBinder) service;
            TripperService s = binder.getService();
            if (s != null) {
                boundService = s;
                serviceBound = true;
                bridge = s.getBridge();
                coordinator = s.getDisplayCoordinator();
                s.setUiListener(MainActivity.this);
                coordinator.setMirrorListener(MainActivity.this);
                onStateChanged(bridge.getState());
                refreshMaintenanceUi();
                if (pendingConnect) {
                    pendingConnect = false;
                    bridge.startConnect();
                }
            }
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            serviceBound = false;
            boundService = null;
        }
    };

    private void initServiceAndBridge() {
        try {
            bindService(new Intent(this, TripperService.class), serviceConnection, Context.BIND_AUTO_CREATE);
        } catch (Exception ignored) {}
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (activeCrashTimer != null) activeCrashTimer.cancel();
        if (boundService != null) boundService.setUiListener(null);
        if (coordinator != null) coordinator.setMirrorListener(null);
        if (serviceBound) {
            try { unbindService(serviceConnection); } catch (Exception ignored) {}
            serviceBound = false;
        }
    }

    private void checkPermissionsAndConnect() {
        List<String> needed = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED) needed.add(Manifest.permission.BLUETOOTH_SCAN);
            if (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) needed.add(Manifest.permission.BLUETOOTH_CONNECT);
        }
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) needed.add(Manifest.permission.ACCESS_FINE_LOCATION);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) needed.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        if (!needed.isEmpty()) {
            requestPermissions(needed.toArray(new String[0]), REQ_PERMISSIONS);
            return;
        }
        startServiceAndConnect();
    }

    private void startServiceAndConnect() {
        try {
            Intent si = new Intent(this, TripperService.class);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(si);
            else startService(si);
        } catch (Exception ignored) {}

        if (bridge != null) bridge.startConnect();
        else pendingConnect = true;
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_PERMISSIONS) {
            boolean ok = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                ok = ok && checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED
                        && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED;
            }
            if (ok) startServiceAndConnect();
            else Toast.makeText(this, "Bluetooth & Location permissions are required.", Toast.LENGTH_LONG).show();
        }
    }

    @Override
    public void onStateChanged(TripperBridge.State state) {
        switch (state) {
            case WAITING_PIN:
                statusDot.setBackgroundColor(COLOR_AMBER);
                statusText.setText("ENTER THE PIN SHOWN ON THE BIKE");
                llPinValidationCard.setVisibility(View.VISIBLE);
                pinInput.requestFocus();
                break;
            case DISCONNECTED:
                statusDot.setBackgroundColor(COLOR_RED);
                statusText.setText("DISCONNECTED");
                btnConnect.setText("Connect to Tripper Pod");
                btnConnect.setEnabled(true);
                llPinValidationCard.setVisibility(View.GONE);
                if (coordinator != null) coordinator.onDisconnected();
                break;
            case SCANNING:
                statusDot.setBackgroundColor(COLOR_AMBER);
                statusText.setText("SEARCHING (RE_DISP)...");
                btnConnect.setText("Searching for pod...");
                btnConnect.setEnabled(false);
                break;
            case CONNECTING:
                statusDot.setBackgroundColor(COLOR_CYAN);
                statusText.setText("CONNECTING...");
                btnConnect.setText("Connecting...");
                btnConnect.setEnabled(false);
                break;
            case CONNECTED:
                statusDot.setBackgroundColor(COLOR_GREEN);
                statusText.setText("CONNECTED (RE_DISP)");
                btnConnect.setText("Disconnect pod");
                btnConnect.setEnabled(true);
                llPinValidationCard.setVisibility(View.GONE);
                if (coordinator != null) coordinator.onConnected();
                break;
        }
    }

    @Override
    public void onLog(String message, String type) {
        String line = "[" + timeFormat.format(new Date()) + "] " + message;
        synchronized (memoryLogs) {
            memoryLogs.add(line);
            if (memoryLogs.size() > MAX_MEMORY_LOGS) memoryLogs.removeFirst();
        }
    }

    private void log(String msg, String type) {
        onLog(msg, type);
    }
}
