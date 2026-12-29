package com.opentripper;

import android.content.Context;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.speech.tts.TextToSpeech;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Lightweight Text-to-Speech alert manager for Bluetooth helmet intercoms & phone audio.
 * Especially important for speaking incoming Caller Name (since the round Tripper Pod
 * hardware cannot render arbitrary text strings).
 */
public class VoiceAlertManager implements TextToSpeech.OnInitListener {

    private final Context context;
    private final TripperPrefs prefs;
    private TextToSpeech tts;
    private boolean ready = false;
    private final Map<String, Long> lastSpokenByKey = new HashMap<>();

    public VoiceAlertManager(Context context, TripperPrefs prefs) {
        this.context = context.getApplicationContext();
        this.prefs = prefs;
        try {
            this.tts = new TextToSpeech(this.context, this);
        } catch (Throwable ignored) {
            this.tts = null;
        }
    }

    @Override
    public void onInit(int status) {
        if (status == TextToSpeech.SUCCESS && tts != null) {
            int res = tts.setLanguage(new Locale("en", "IN"));
            if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                tts.setLanguage(Locale.ENGLISH);
            }
            tts.setSpeechRate(1.0f);
            ready = true;
        }
    }

    public void speakImmediate(String text) {
        if (!ready || tts == null || !prefs.isVoiceAlertsEnabled() || text == null || text.trim().isEmpty()) {
            return;
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                Bundle params = new Bundle();
                tts.speak(text, TextToSpeech.QUEUE_FLUSH, params, "ot_" + SystemClock.elapsedRealtime());
            } else {
                tts.speak(text, TextToSpeech.QUEUE_FLUSH, null);
            }
        } catch (Throwable ignored) {}
    }

    public void speakThrottled(String key, String text, long cooldownMs) {
        long now = SystemClock.elapsedRealtime();
        Long prev = lastSpokenByKey.get(key);
        if (prev != null && (now - prev) < cooldownMs) {
            return;
        }
        lastSpokenByKey.put(key, now);
        speakImmediate(text);
    }

    public void announceIncomingCall(String callerName, String sourceApp) {
        if (!prefs.isCallVoiceAnnounceEnabled()) {
            return;
        }
        if (prefs.isCallVoiceBtOnly() && !isBluetoothAudioConnected()) {
            return;
        }
        String label = (callerName != null && !callerName.trim().isEmpty()) ? callerName.trim() : "Unknown caller";
        if (sourceApp != null && !sourceApp.isEmpty() && !"Phone".equalsIgnoreCase(sourceApp)) {
            speakThrottled("call_" + label, "Incoming " + sourceApp + " call from " + label, 8000L);
        } else {
            speakThrottled("call_" + label, "Incoming call from " + label, 8000L);
        }
    }

    private boolean isBluetoothAudioConnected() {
        try {
            android.media.AudioManager am = (android.media.AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return false;
            android.media.AudioDeviceInfo[] outs = am.getDevices(android.media.AudioManager.GET_DEVICES_OUTPUTS);
            for (android.media.AudioDeviceInfo d : outs) {
                int t = d.getType();
                if (t == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
                        || t == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                        || t == android.media.AudioDeviceInfo.TYPE_BLE_HEADSET
                        || t == android.media.AudioDeviceInfo.TYPE_BLE_SPEAKER) {
                    return true;
                }
            }
        } catch (Throwable ignored) {}
        return false;
    }

    public void shutdown() {
        ready = false;
        if (tts != null) {
            try {
                tts.stop();
                tts.shutdown();
            } catch (Throwable ignored) {}
            tts = null;
        }
    }
}
