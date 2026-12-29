package com.opentripper;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattServer;
import android.bluetooth.BluetoothGattServerCallback;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import java.util.ArrayDeque;
import java.util.Collections;
import java.util.UUID;

@SuppressLint("MissingPermission")
public class TripperBridge {

    public static final UUID SERVICE_UUID = UUID.fromString("01FF0100-BA5E-F4EE-5CA1-EB1E5E4B1CE0");
    public static final UUID CHAR_UUID = UUID.fromString("01FF0101-BA5E-F4EE-5CA1-EB1E5E4B1CE0");
    public static final UUID CCCD_UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");
    public static final String DEVICE_NAME = "RE_DISP";

    public enum State { DISCONNECTED, SCANNING, CONNECTING, WAITING_PIN, CONNECTED }

    public interface Listener {
        void onStateChanged(State state);
        void onLog(String line, String type);
    }

    private final Context context;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final BluetoothManager bluetoothManager;
    private final SharedPreferences prefs;

    private Listener listener;
    private State state = State.DISCONNECTED;

    private BluetoothGattServer gattServer;
    private BluetoothGatt bluetoothGatt;
    private BluetoothGattCharacteristic writeCharacteristic;
    private int writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT;

    private static final long WRITE_TIMEOUT_MS = 500L;
    private static final long SCAN_TIMEOUT_MS = 15000L;
    private static final long RECONNECT_INITIAL_DELAY_MS = 2000L;
    private static final long RECONNECT_MAX_DELAY_MS = 15000L;
    private static final long CLOCK_RESYNC_MS = 30L * 60L * 1000L;

    private boolean scanning = false;
    private boolean userInitiatedDisconnect = false;
    private long reconnectDelayMs = RECONNECT_INITIAL_DELAY_MS;
    private long lastClockSyncMs = 0L;
    private String lastDeviceAddress = "";
    private Runnable reconnectRunnable;
    private Runnable scanTimeoutRunnable;
    private Runnable writeTimeoutRunnable;

    private final ArrayDeque<byte[]> controlQueue = new ArrayDeque<>();
    private byte[] pendingDisplayPacket = null;
    private boolean writePending = false;
    private Runnable keepaliveRunnable;

    private byte[] activeScreenPacket = null;
    private String activeScreenDesc = "PING_FW";

    private static TripperBridge activeInstance = null;

    public static void logStatic(String msg, String type) {
        android.util.Log.d("OpenTripper", "[" + type + "] " + msg);
        TripperBridge inst = activeInstance;
        if (inst != null && inst.listener != null) {
            inst.mainHandler.post(() -> {
                if (inst.listener != null) {
                    inst.listener.onLog(msg, type);
                }
            });
        }
    }

    public TripperBridge(Context ctx, Listener l) {
        this.context = ctx.getApplicationContext();
        this.listener = l;
        this.bluetoothManager = (BluetoothManager) context.getSystemService(Context.BLUETOOTH_SERVICE);
        this.prefs = context.getSharedPreferences("opentripper_prefs", Context.MODE_PRIVATE);
        activeInstance = this;
    }

    public void setListener(Listener l) {
        this.listener = l;
    }

    private void log(String msg, String type) {
        if (listener != null) {
            mainHandler.post(() -> listener.onLog(msg, type));
        }
    }

    private void setState(State s) {
        this.state = s;
        if (listener != null) {
            mainHandler.post(() -> listener.onStateChanged(s));
        }
    }

    public State getState() {
        return state;
    }

    public boolean isConnected() {
        return state == State.CONNECTED && bluetoothGatt != null;
    }

    public void setActiveDisplayPacket(byte[] pkt) {
        this.activeScreenPacket = pkt;
        this.activeScreenDesc = "DISPLAY_ACTIVE";
        if (isConnected() && pkt != null) {
            enqueueDisplayPacket(pkt);
        }
    }

    public boolean isPaired() {
        return prefs.getBoolean("paired", false);
    }

    public void setPaired(boolean paired) {
        prefs.edit().putBoolean("paired", paired).apply();
    }

    public boolean isAutoConnectEnabled() {
        return prefs.getBoolean("auto_connect", false);
    }

    // --- 1. GATT Server Local (O canal de volta obrigatório para o Pod) ---
    private void startGattServer() {
        if (gattServer != null) return;
        BluetoothGattServer server = bluetoothManager.openGattServer(context, gattServerCallback);
        if (server == null) {
            log("Erro: openGattServer() retornou null", "err");
            return;
        }
        gattServer = server;
        BluetoothGattService service = new BluetoothGattService(SERVICE_UUID, BluetoothGattService.SERVICE_TYPE_PRIMARY);
        BluetoothGattCharacteristic characteristic = new BluetoothGattCharacteristic(
                CHAR_UUID,
                BluetoothGattCharacteristic.PROPERTY_WRITE | BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
                BluetoothGattCharacteristic.PERMISSION_WRITE
        );
        service.addCharacteristic(characteristic);
        server.addService(service);
        log("GATT Server local aberto (Canal de volta pronto)", "sys");
    }

    private void stopGattServer() {
        if (gattServer != null) {
            gattServer.close();
            gattServer = null;
        }
    }

    private final BluetoothGattServerCallback gattServerCallback = new BluetoothGattServerCallback() {
        @Override
        public void onConnectionStateChange(BluetoothDevice device, int status, int newState) {
            String est = newState == BluetoothProfile.STATE_CONNECTED ? "conectou" : "desconectou";
            log("[GATT Server] Pod " + est + " no canal de volta (status=" + status + ")", "sys");
        }

        @Override
        public void onCharacteristicWriteRequest(BluetoothDevice device, int requestId,
                                                  BluetoothGattCharacteristic characteristic,
                                                  boolean preparedWrite, boolean responseNeeded,
                                                  int offset, byte[] value) {
            byte[] bytes = value != null ? value : new byte[0];
            String summary = parseRxPacket(bytes);
            log("RX [Pod -> Phone]: " + TripperProtocol.toHexString(bytes) + summary, "rx");
            if (responseNeeded && gattServer != null) {
                try {
                    gattServer.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, new byte[0]);
                } catch (Exception e) {
                    log("Error sendResponse: " + e.getMessage(), "err");
                }
            }
        }
    };

    private String parseRxPacket(byte[] bytes) {
        if (bytes.length == 0) return "";
        int opcode = bytes[0] & 0xFF;
        if (opcode == 0x20 && bytes.length >= 2) {
            return " [PIN_ACK status=0x" + String.format(java.util.Locale.US, "%02X", bytes[1] & 0xFF) + "]";
        } else if (opcode == 0x21) {
            return " [HANDSHAKE_RSP]";
        } else if (opcode == 0x03) {
            return " [KEEPALIVE_ACK]";
        }
        return " [len=" + bytes.length + " op=0x" + String.format(java.util.Locale.US, "%02X", opcode) + "]";
    }

    // --- 2. Conexão Cliente BLE ---
    public void startConnect() {
        cancelReconnect();
        userInitiatedDisconnect = false;
        if (scanning || bluetoothGatt != null) return;

        BluetoothAdapter adapter = bluetoothManager.getAdapter();
        if (adapter == null || !adapter.isEnabled()) {
            log("Phone Bluetooth is off!", "err");
            setState(State.DISCONNECTED);
            return;
        }

        BluetoothLeScanner scanner = adapter.getBluetoothLeScanner();
        if (scanner == null) {
            log("BluetoothLeScanner unavailable", "err");
            setState(State.DISCONNECTED);
            return;
        }

        startGattServer();
        if (gattServer == null) {
            setState(State.DISCONNECTED);
            return;
        }

        ScanFilter filter = new ScanFilter.Builder().setDeviceName(DEVICE_NAME).build();
        ScanSettings settings = new ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                .build();

        scanning = true;
        setState(State.SCANNING);
        log("Searching for Tripper Pod (RE_DISP)...", "info");

        scanner.startScan(Collections.singletonList(filter), settings, scanCallback);

        // Timeout de scan em 15 segundos
        cancelScanTimeout();
        scanTimeoutRunnable = () -> {
            if (scanning) {
                try {
                    scanner.stopScan(scanCallback);
                } catch (Exception ignored) {}
                scanning = false;
                setState(State.DISCONNECTED);
                log("RE_DISP not found in 15s. Turn the bike key off and on.", "err");
                scheduleReconnectIfNeeded();
            }
        };
        mainHandler.postDelayed(scanTimeoutRunnable, SCAN_TIMEOUT_MS);
    }

    private void cancelScanTimeout() {
        if (scanTimeoutRunnable != null) {
            mainHandler.removeCallbacks(scanTimeoutRunnable);
            scanTimeoutRunnable = null;
        }
    }

    private void scheduleReconnectIfNeeded() {
        cancelReconnect();
        if (userInitiatedDisconnect || !isAutoConnectEnabled()) return;
        final long delay = reconnectDelayMs;
        reconnectDelayMs = Math.min(reconnectDelayMs * 2, RECONNECT_MAX_DELAY_MS);
        log("Auto-reconnect scheduled in " + (delay / 1000) + "s...", "info");
        reconnectRunnable = () -> {
            if (!userInitiatedDisconnect && isAutoConnectEnabled() && !scanning && bluetoothGatt == null) {
                startConnect();
            }
        };
        mainHandler.postDelayed(reconnectRunnable, delay);
    }

    private void cancelReconnect() {
        if (reconnectRunnable != null) {
            mainHandler.removeCallbacks(reconnectRunnable);
            reconnectRunnable = null;
        }
    }

    private final ScanCallback scanCallback = new ScanCallback() {
        @Override
        public void onScanResult(int callbackType, ScanResult result) {
            if (!scanning) return;
            scanning = false;
            cancelScanTimeout();
            BluetoothAdapter adapter = bluetoothManager.getAdapter();
            if (adapter != null && adapter.getBluetoothLeScanner() != null) {
                try {
                    adapter.getBluetoothLeScanner().stopScan(this);
                } catch (Exception ignored) {}
            }

            BluetoothDevice dev = result.getDevice();
            lastDeviceAddress = dev.getAddress() != null ? dev.getAddress() : "";
            prefs.edit().putString("pod_mac", lastDeviceAddress).apply();
            log("Found: " + dev.getName() + " (" + lastDeviceAddress + ") - Connecting...", "info");
            setState(State.CONNECTING);
            bluetoothGatt = dev.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE);
        }

        @Override
        public void onScanFailed(int errorCode) {
            scanning = false;
            cancelScanTimeout();
            setState(State.DISCONNECTED);
            log("BLE scan failed, code: " + errorCode, "err");
            scheduleReconnectIfNeeded();
        }
    };

    private final BluetoothGattCallback gattCallback = new BluetoothGattCallback() {
        @Override
        public void onConnectionStateChange(BluetoothGatt gatt, int status, int newState) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                reconnectDelayMs = RECONNECT_INITIAL_DELAY_MS;
                log("Connected! Discovering services...", "info");
                gatt.discoverServices();
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                log("⚠️ Disconnected from Tripper Pod (status=" + status + ")", "err");
                cleanConnection(true);
                scheduleReconnectIfNeeded();
            }
        }

        @Override
        public void onServicesDiscovered(BluetoothGatt gatt, int status) {
            BluetoothGattService service = gatt.getService(SERVICE_UUID);
            if (service == null) {
                log("NXP service not found!", "err");
                return;
            }
            BluetoothGattCharacteristic ch = service.getCharacteristic(CHAR_UUID);
            if (ch == null) {
                log("NXP characteristic not found!", "err");
                return;
            }
            writeCharacteristic = ch;
            int props = ch.getProperties();
            writeType = (props & BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0
                    ? BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                    : BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT;

            gatt.setCharacteristicNotification(ch, true);
            BluetoothGattDescriptor cccd = ch.getDescriptor(CCCD_UUID);
            if (cccd != null) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    gatt.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
                } else {
                    cccd.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
                    gatt.writeDescriptor(cccd);
                }
            }

            log("✅ Channel ready! Waiting 200ms...", "tx");

            // Pausa de 200ms confirmada pelo WazeTripper
            mainHandler.postDelayed(TripperBridge.this::performHandshake, 200);
        }

        @Override
        public void onCharacteristicWrite(BluetoothGatt gatt, BluetoothGattCharacteristic characteristic, int status) {
            cancelWriteTimeout();
            writePending = false;
            pumpQueue();
        }
    };

    private void performHandshake() {
        if (isPaired()) {
            log("Already paired: quick reconnect...", "info");
            enqueuePacket(TripperProtocol.HANDSHAKE_RESUME, "RESUME");
            startKeepalive();
            mainHandler.postDelayed(() -> {
                enqueuePacket(TripperProtocol.buildSetTimeNowPacket(), "SET TIME");
                mainHandler.postDelayed(() -> {
                    enqueuePacket(TripperProtocol.PING_FW, "PING_FW");
                    enqueuePacket(TripperProtocol.PING_FW, "PING_FW");
                    setState(State.CONNECTED);
                    log("✅ Session active!", "tx");
                }, 150);
            }, 200);
        } else {
            log("New device: asking for PIN...", "info");
            enqueuePacket(TripperProtocol.HANDSHAKE_SHOW_PIN, "SHOW PIN");
            startKeepalive();
            setState(State.WAITING_PIN);
            log("👉 Enter the PIN shown on the pod!", "sys");
        }
    }

    public void sendPin(String pin) {
        if (pin == null || pin.trim().isEmpty()) return;
        enqueuePacket(TripperProtocol.buildPinPacket(pin.trim()), "CONFIRM PIN (" + pin + ")");
        setPaired(true);
        setState(State.CONNECTED);
        mainHandler.postDelayed(() -> {
            enqueuePacket(TripperProtocol.buildSetTimeNowPacket(), "SET TIME");
        }, 300);
    }

    public String getLastDeviceAddress() {
        return lastDeviceAddress.isEmpty() ? prefs.getString("pod_mac", "") : lastDeviceAddress;
    }

    public void syncTime() {
        lastClockSyncMs = android.os.SystemClock.elapsedRealtime();
        enqueuePacket(TripperProtocol.buildSetTimeNowPacket(), "SET TIME");
    }

    public void setSystemAlert(int alertOpcode, boolean night) {
        byte[] pkt = TripperProtocol.buildSystemAlertPacket(alertOpcode, night);
        activeScreenPacket = pkt;
        activeScreenDesc = TripperProtocol.getIconName(alertOpcode);
        enqueueDisplayPacket(pkt);
    }

    public void setNavManeuver(int maneuver, int distanceM, String name) {
        byte[] pkt = TripperProtocol.buildNavPacket(maneuver, distanceM);
        activeScreenPacket = pkt;
        activeScreenDesc = name + " (" + distanceM + "m)";
        enqueuePacket(pkt, "NAV " + activeScreenDesc);
    }

    public void setCompass(byte direction, String name) {
        byte[] pkt = TripperProtocol.buildCompassPacket(direction);
        activeScreenPacket = pkt;
        activeScreenDesc = "Compass " + name;
        enqueuePacket(pkt, "COMPASS " + name);
    }

    public void setCallOverlay() {
        byte[] pkt = TripperProtocol.buildCallIconPacket();
        activeScreenPacket = pkt;
        activeScreenDesc = "Call icon";
        enqueuePacket(pkt, "CALL OVERLAY");
    }

    public void setExplorerIcon(int iconByte) {
        setExplorerIcon(iconByte, false);
    }

    public void setExplorerIcon(int iconByte, boolean night) {
        byte[] pkt = TripperProtocol.buildNavPacket(iconByte, 100);
        if (night) {
            pkt[6] = (byte) ((pkt[6] & 0xFE) | 0x01);
            pkt = TripperProtocol.withCrc(java.util.Arrays.copyOf(pkt, 18));
        }
        activeScreenPacket = pkt;
        activeScreenDesc = String.format(java.util.Locale.US, "0x%02X - %s", iconByte & 0xFF, TripperProtocol.getIconName(iconByte));
        enqueueDisplayPacket(pkt);
    }

    private void startKeepalive() {
        stopKeepalive();
        lastClockSyncMs = android.os.SystemClock.elapsedRealtime();
        keepaliveRunnable = new Runnable() {
            @Override
            public void run() {
                if (bluetoothGatt != null && state == State.CONNECTED) {
                    long now = android.os.SystemClock.elapsedRealtime();
                    if (now - lastClockSyncMs >= CLOCK_RESYNC_MS) {
                        syncTime();
                    }
                    if (activeScreenPacket != null) {
                        enqueueDisplayPacket(activeScreenPacket);
                    } else {
                        enqueuePacket(TripperProtocol.PING_FW, "PING_FW");
                    }
                }
                mainHandler.postDelayed(this, 1800);
            }
        };
        mainHandler.postDelayed(keepaliveRunnable, 1800);
    }

    private void stopKeepalive() {
        if (keepaliveRunnable != null) {
            mainHandler.removeCallbacks(keepaliveRunnable);
            keepaliveRunnable = null;
        }
    }

    private void cancelWriteTimeout() {
        if (writeTimeoutRunnable != null) {
            mainHandler.removeCallbacks(writeTimeoutRunnable);
            writeTimeoutRunnable = null;
        }
    }

    private void scheduleWriteTimeout() {
        cancelWriteTimeout();
        writeTimeoutRunnable = () -> {
            if (writePending) {
                log("⚠️ BLE write callback timed out; recovering queue", "err");
                writePending = false;
                pumpQueue();
            }
        };
        mainHandler.postDelayed(writeTimeoutRunnable, WRITE_TIMEOUT_MS);
    }

    private synchronized void enqueuePacket(byte[] pkt, String desc) {
        if (bluetoothGatt == null || writeCharacteristic == null || pkt == null) return;
        controlQueue.addLast(pkt);
        pumpQueue();
    }

    private synchronized void enqueueDisplayPacket(byte[] pkt) {
        if (bluetoothGatt == null || writeCharacteristic == null || pkt == null) return;
        // Coalesce display updates so control/handshake packets are never dropped.
        pendingDisplayPacket = pkt;
        pumpQueue();
    }

    private synchronized void pumpQueue() {
        if (writePending || bluetoothGatt == null || writeCharacteristic == null) return;
        byte[] pkt = controlQueue.pollFirst();
        if (pkt == null) {
            pkt = pendingDisplayPacket;
            pendingDisplayPacket = null;
        }
        if (pkt == null) return;

        writePending = true;
        scheduleWriteTimeout();

        boolean ok;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            int result = bluetoothGatt.writeCharacteristic(writeCharacteristic, pkt, writeType);
            ok = (result == android.bluetooth.BluetoothStatusCodes.SUCCESS);
        } else {
            writeCharacteristic.setValue(pkt);
            writeCharacteristic.setWriteType(writeType);
            ok = bluetoothGatt.writeCharacteristic(writeCharacteristic);
        }

        if (ok) {
            log("TX: " + TripperProtocol.toHexString(pkt), "tx");
        } else {
            cancelWriteTimeout();
            writePending = false;
            log("Failed to write to BLE", "err");
        }
    }

    public void shutdown() {
        this.listener = null;
        disconnect();
        mainHandler.removeCallbacksAndMessages(null);
    }

    public void disconnect() {
        userInitiatedDisconnect = true;
        cancelReconnect();
        cancelScanTimeout();
        if (scanning) {
            scanning = false;
            BluetoothAdapter adapter = bluetoothManager.getAdapter();
            if (adapter != null && adapter.getBluetoothLeScanner() != null) {
                try {
                    adapter.getBluetoothLeScanner().stopScan(scanCallback);
                } catch (Exception ignored) {}
            }
        }
        cleanConnection(false);
        stopGattServer();
    }

    private void cleanConnection(boolean alreadyDisconnected) {
        stopKeepalive();
        cancelWriteTimeout();
        controlQueue.clear();
        pendingDisplayPacket = null;
        writePending = false;
        final BluetoothGatt gattToClose = bluetoothGatt;
        bluetoothGatt = null;
        writeCharacteristic = null;
        activeScreenPacket = null;
        activeScreenDesc = "PING_FW";
        if (gattToClose != null) {
            if (alreadyDisconnected) {
                try {
                    gattToClose.close();
                } catch (Exception ignored) {}
            } else {
                try {
                    gattToClose.disconnect();
                } catch (Exception ignored) {}
                mainHandler.postDelayed(() -> {
                    try {
                        gattToClose.close();
                    } catch (Exception ignored) {}
                }, 150);
            }
        }
        setState(State.DISCONNECTED);
    }
}
