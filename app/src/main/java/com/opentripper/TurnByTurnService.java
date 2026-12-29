package com.opentripper;

import android.app.Notification;
import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.text.TextUtils;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Serviço de Interceptação de Navegação Turn-by-Turn para Google Maps e Waze.
 * 
 * Utiliza o NotificationListenerService oficial do Android para ler as instruções de
 * navegação curva a curva sem precisar de APIs pagas ou engenharia reversa de mapas.
 */
public class TurnByTurnService extends NotificationListenerService {

    public static class NavStep {
        public final int iconCode;
        public final int distanceValue;
        public final int distanceUnit; // 0x01 = metros, 0x02 = km x 10
        public final int distanceMeters;
        public final int remainingDistanceMeters; // Total remaining distance to destination (-1 if unknown)
        public final int nextIconCode; // Seta pequena (Byte [7]) ou NEXT_NONE (0xFF)
        public final int etaHour;
        public final int etaMinute;
        public final String rawTitle;
        public final String rawText;
        public final long timestamp;

        public NavStep(int iconCode, int distanceValue, int distanceUnit, int distanceMeters,
                       int nextIconCode, int etaHour, int etaMinute, String rawTitle, String rawText) {
            this(iconCode, distanceValue, distanceUnit, distanceMeters, -1, nextIconCode, etaHour, etaMinute, rawTitle, rawText);
        }

        public NavStep(int iconCode, int distanceValue, int distanceUnit, int distanceMeters, int remainingDistanceMeters,
                       int nextIconCode, int etaHour, int etaMinute, String rawTitle, String rawText) {
            this.iconCode = iconCode;
            this.distanceValue = distanceValue;
            this.distanceUnit = distanceUnit;
            this.distanceMeters = distanceMeters;
            this.remainingDistanceMeters = remainingDistanceMeters;
            this.nextIconCode = nextIconCode;
            this.etaHour = etaHour;
            this.etaMinute = etaMinute;
            this.rawTitle = rawTitle;
            this.rawText = rawText;
            this.timestamp = System.currentTimeMillis();
        }
    }

    public interface NavListener {
        void onNavStepUpdated(NavStep step);
        void onNavigationFinished();
    }

    public interface CallListener {
        void onIncomingCall(String callerName, String sourceApp);
        void onCallEnded();
    }

    private static NavListener activeListener = null;
    private static CallListener callListener = null;
    private static NavStep lastActiveStep = null;
    private static String activeCallKey = null;
    public static String lastCallerName = "";
    public static String lastCallSource = "";
    public static boolean isCallRinging = false;

    // Diagnósticos em Tempo Real
    public static boolean isServiceConnected = false;
    public static String lastNotificationSummary = "No notification read yet";
    public static long lastNotificationTimestamp = 0;
    private static int simulationStepIndex = 0;

    // Default true for Hunter 350 (India / left-hand traffic -> CW roundabouts & U-turns)
    private static volatile boolean leftHandTraffic = true;

    public static void setCallListener(CallListener listener) {
        callListener = listener;
        if (callListener != null && isCallRinging) {
            callListener.onIncomingCall(lastCallerName, lastCallSource);
        }
    }

    public static void setLeftHandTraffic(boolean enabled) {
        leftHandTraffic = enabled;
    }

    public static boolean isLeftHandTraffic() {
        return leftHandTraffic;
    }

    private static boolean isSupportedNavPackage(String pkg) {
        return "com.google.android.apps.maps".equals(pkg)
                || "com.waze".equals(pkg)
                || "net.osmand".equals(pkg)
                || "net.osmand.plus".equals(pkg)
                || "app.organicmaps".equals(pkg);
    }

    private static String getNavAppLabel(String pkg) {
        if (pkg == null) return "Nav";
        if (pkg.contains("waze")) return "Waze";
        if (pkg.contains("osmand")) return "OsmAnd";
        if (pkg.contains("organicmaps")) return "Organic Maps";
        return "Maps";
    }

    public static void setNavListener(NavListener listener) {
        activeListener = listener;
        if (activeListener != null && lastActiveStep != null) {
            // Entrega imediatamente a última instrução conhecida se ainda for recente (< 2 min)
            if (System.currentTimeMillis() - lastActiveStep.timestamp < 120000) {
                activeListener.onNavStepUpdated(lastActiveStep);
            }
        }
    }

    public static NavStep getLastActiveStep() {
        if (lastActiveStep != null && (System.currentTimeMillis() - lastActiveStep.timestamp < 120000)) {
            return lastActiveStep;
        }
        return null;
    }

    /** Verifica se o usuário concedeu permissão de leitura de notificações para o OpenTripper */
    public static boolean isNotificationAccessGranted(Context context) {
        if (context == null) return false;
        String pkgName = context.getPackageName();
        String flat = Settings.Secure.getString(context.getContentResolver(), "enabled_notification_listeners");
        if (!TextUtils.isEmpty(flat)) {
            String[] names = flat.split(":");
            for (String name : names) {
                ComponentName cn = ComponentName.unflattenFromString(name);
                if (cn != null && TextUtils.equals(pkgName, cn.getPackageName())) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Força a reconexão do NotificationListenerService junto ao Android OS.
     * Resolve o bug crítico do Android que desvincula o serviço silenciosamente após updates/instalações de APK.
     */
    public static void ensureServiceBound(Context context) {
        if (context == null) return;
        if (!isNotificationAccessGranted(context)) return;

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            try {
                requestRebind(new ComponentName(context, TurnByTurnService.class));
                TripperBridge.logStatic("🔄 Asked to rebind notification reader", "sys");
            } catch (Throwable ignored) {}
        }

        try {
            PackageManager pm = context.getPackageManager();
            ComponentName cn = new ComponentName(context, TurnByTurnService.class);
            pm.setComponentEnabledSetting(cn, PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP);
            pm.setComponentEnabledSetting(cn, PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP);
        } catch (Throwable ignored) {}
    }

    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
        isServiceConnected = true;
        TripperBridge.logStatic("🟢 [TurnByTurn] Service connected and listening!", "sys");

        // Lê imediatamente notificações ativas caso o Maps ou Waze já estejam navegando
        try {
            StatusBarNotification[] active = getActiveNotifications();
            if (active != null) {
                for (StatusBarNotification sbn : active) {
                    if (sbn != null && isSupportedNavPackage(sbn.getPackageName())) {
                        onNotificationPosted(sbn);
                    }
                }
            }
        } catch (Throwable ignored) {}
    }

    @Override
    public void onListenerDisconnected() {
        super.onListenerDisconnected();
        isServiceConnected = false;
        TripperBridge.logStatic("⚠️ [TurnByTurn] Service unbound by Android! Reconnecting...", "err");
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            try {
                requestRebind(new ComponentName(this, TurnByTurnService.class));
            } catch (Throwable ignored) {}
        }
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        if (sbn == null) return;
        isServiceConnected = true;

        // If the app was cleared from Recents / TripperService is stopped, do no background work.
        if (TripperService.getInstance() == null) {
            return;
        }

        String pkg = sbn.getPackageName();
        Notification notification = sbn.getNotification();
        if (notification == null || notification.extras == null) return;

        // 1. Intercept incoming calls (Samsung Dialer, Google Dialer, WhatsApp, Telegram, CATEGORY_CALL)
        if (handleCallNotificationIfApplicable(sbn, pkg, notification)) {
            return;
        }

        if (!isSupportedNavPackage(pkg)) {
            return;
        }

        Bundle extras = notification.extras;

        // Extrai todos os campos padrão
        String title = getExtraString(extras, Notification.EXTRA_TITLE, "android.title.big");
        String text = getExtraString(extras, Notification.EXTRA_TEXT, Notification.EXTRA_BIG_TEXT);
        String subText = getExtraString(extras, Notification.EXTRA_SUB_TEXT, Notification.EXTRA_INFO_TEXT);
        String summary = getExtraString(extras, Notification.EXTRA_SUMMARY_TEXT);
        String ticker = notification.tickerText != null ? notification.tickerText.toString() : "";

        // Coleta textos extras dinâmicos (evita perda de dados de novas versões do Maps/Waze)
        StringBuilder allExtrasBuilder = new StringBuilder();
        try {
            for (String key : extras.keySet()) {
                Object val = extras.get(key);
                if (val instanceof CharSequence) {
                    allExtrasBuilder.append(val.toString()).append(" ");
                } else if (val instanceof CharSequence[]) {
                    for (CharSequence cs : (CharSequence[]) val) {
                        if (cs != null) allExtrasBuilder.append(cs.toString()).append(" ");
                    }
                }
            }
        } catch (Throwable ignored) {}

        String appName = getNavAppLabel(pkg);
        BitmapMatchResult iconMatch = inspectLargeIcon(notification);
        int iconFingerprint = iconMatch.hash;
        lastNotificationTimestamp = System.currentTimeMillis();
        lastNotificationSummary = "[" + appName + "] " + (!title.isEmpty() ? title : "") + (!text.isEmpty() ? " | " + text : "")
                + (iconFingerprint != 0 ? " (icon#" + Integer.toHexString(iconFingerprint) + ")" : "");
        TripperBridge.logStatic("[NAV] Interceptado " + lastNotificationSummary, "info");

        // Se a notificação indicar término de trajeto
        if (isNavigationEnded(title, text, subText, allExtrasBuilder.toString())) {
            lastActiveStep = null;
            TripperBridge.logStatic("[NAV] Trajeto finalizado no " + appName, "sys");
            if (activeListener != null) {
                activeListener.onNavigationFinished();
            }
            return;
        }

        NavStep step = parseNavigation(title, text, subText, summary, ticker, allExtrasBuilder.toString());
        if (step != null) {
            // If text fell back to straight and bitmap matcher has a stronger learned/classified arrow, use it
            if (step.iconCode == TripperProtocol.MANEUVER_STRAIGHT && iconMatch.suggestedOpcode >= 0) {
                step = new NavStep(iconMatch.suggestedOpcode, step.distanceValue, step.distanceUnit,
                        step.distanceMeters, step.remainingDistanceMeters, step.nextIconCode, step.etaHour, step.etaMinute, step.rawTitle, step.rawText);
            } else if (iconFingerprint != 0 && step.iconCode != TripperProtocol.MANEUVER_STRAIGHT) {
                NavIconMatcher.learn(iconFingerprint, step.iconCode);
            }
            lastActiveStep = step;
            String unitStr = step.distanceUnit == 0x02 ? String.format("%.1f km", step.distanceValue / 10.0f) : (step.distanceValue + " m");
            TripperBridge.logStatic("[NAV] ✅ Manobra: " + TripperProtocol.getIconName(step.iconCode) + " a " + unitStr, "tx");
            if (activeListener != null) {
                activeListener.onNavStepUpdated(step);
            }
        } else {
            TripperBridge.logStatic("[NAV] ℹ️ Ignored (no active turn or distance)", "sys");
        }
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification sbn) {
        if (sbn == null) return;
        if (activeCallKey != null && activeCallKey.equals(sbn.getKey())) {
            clearActiveCall("call notification removed");
            return;
        }
        String pkg = sbn.getPackageName();
        if (isSupportedNavPackage(pkg)) {
            lastActiveStep = null;
            TripperBridge.logStatic("[NAV] Navigation notification removed by " + getNavAppLabel(pkg), "sys");
            if (activeListener != null) {
                activeListener.onNavigationFinished();
            }
        }
    }

    private boolean handleCallNotificationIfApplicable(StatusBarNotification sbn, String pkg, Notification notification) {
        boolean isCallPkg = pkg != null && (
                pkg.contains("incallui")
                || pkg.contains("dialer")
                || pkg.contains("telecom")
                || "com.whatsapp".equals(pkg)
                || "com.whatsapp.w4b".equals(pkg)
                || "org.telegram.messenger".equals(pkg));
        boolean isCallCategory = Notification.CATEGORY_CALL.equals(notification.category);
        if (!isCallCategory && !isCallPkg) {
            return false;
        }

        Bundle extras = notification.extras;
        String title = getExtraString(extras, Notification.EXTRA_TITLE, "android.title.big");
        String text = getExtraString(extras, Notification.EXTRA_TEXT, Notification.EXTRA_BIG_TEXT);
        String subText = getExtraString(extras, Notification.EXTRA_SUB_TEXT, Notification.EXTRA_INFO_TEXT);
        String combined = (title + " " + text + " " + subText).toLowerCase(java.util.Locale.US);

        // Explicitly reject outgoing, dialing, ongoing, and ended calls.
        boolean isOutgoingOrEnded = combined.contains("missed call")
                || combined.contains("call ended")
                || combined.contains("declined")
                || combined.contains("answered")
                || combined.contains("ongoing")
                || combined.contains("call in progress")
                || combined.contains("in call")
                || combined.contains("dialing")
                || combined.contains("dialling")
                || combined.contains("outgoing")
                || combined.contains("you called")
                || combined.contains("connecting")
                || combined.contains("hang up")
                || combined.contains("mute")
                || combined.contains("speaker")
                || combined.contains("on hold")
                || combined.contains("calling…")
                || combined.contains("calling...");

        boolean hasAnswerAction = hasIncomingCallAction(notification);
        boolean explicitIncomingText = combined.contains("incoming")
                || combined.contains("is calling")
                || combined.contains("wants to call");
        boolean isRingingIncoming = hasAnswerAction || explicitIncomingText;

        if (isRingingIncoming && !isOutgoingOrEnded) {
            String callerName = extractCallerName(extras, title, text);
            String source = getCallAppLabel(pkg);
            activeCallKey = sbn.getKey();
            isCallRinging = true;
            lastCallerName = callerName;
            lastCallSource = source;
            lastNotificationTimestamp = System.currentTimeMillis();
            lastNotificationSummary = "[CALL:" + source + "] " + callerName;
            TripperBridge.logStatic("[CALL] Incoming " + source + " call from: " + callerName, "tx");
            if (callListener != null) {
                callListener.onIncomingCall(callerName, source);
            }
            return true;
        }

        if (activeCallKey != null && activeCallKey.equals(sbn.getKey()) && isOutgoingOrEnded) {
            clearActiveCall("call state changed (" + text + ")");
            return true;
        }
        return false;
    }

    private boolean hasIncomingCallAction(Notification notification) {
        if (notification == null || notification.actions == null) return false;
        for (Notification.Action a : notification.actions) {
            if (a == null || a.title == null) continue;
            String label = a.title.toString().toLowerCase(java.util.Locale.US);
            if (label.contains("answer") || label.contains("accept") || label.contains("pick up") || label.contains("decline") || label.contains("reject")) {
                return true;
            }
        }
        return false;
    }

    private void clearActiveCall(String reason) {
        activeCallKey = null;
        isCallRinging = false;
        TripperBridge.logStatic("[CALL] Ended: " + reason, "sys");
        if (callListener != null) {
            callListener.onCallEnded();
        }
    }

    private String getCallAppLabel(String pkg) {
        if (pkg == null) return "Phone";
        if (pkg.contains("whatsapp")) return "WhatsApp";
        if (pkg.contains("telegram")) return "Telegram";
        return "Phone";
    }

    private String extractCallerName(Bundle extras, String title, String text) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                Object personObj = extras.get("android.callPerson");
                if (personObj instanceof android.app.Person) {
                    CharSequence n = ((android.app.Person) personObj).getName();
                    if (n != null && !TextUtils.isEmpty(n)) {
                        return n.toString().trim();
                    }
                }
                Object peopleObj = extras.get("android.people.list");
                if (peopleObj instanceof java.util.List) {
                    for (Object item : (java.util.List<?>) peopleObj) {
                        if (item instanceof android.app.Person) {
                            CharSequence n = ((android.app.Person) item).getName();
                            if (n != null && !TextUtils.isEmpty(n)) {
                                return n.toString().trim();
                            }
                        }
                    }
                }
            }
        } catch (Throwable ignored) {}

        String t = title != null ? title.trim() : "";
        String lowerT = t.toLowerCase(java.util.Locale.US);
        if (!t.isEmpty() && !lowerT.contains("incoming call") && !lowerT.contains("voice call") && !lowerT.contains("video call")) {
            return t;
        }
        String x = text != null ? text.trim() : "";
        if (!x.isEmpty()) {
            return x.replaceFirst("(?i)^incoming\\s+(voice\\s+|video\\s+)?call\\s*(from\\s*)?", "").trim();
        }
        return !t.isEmpty() ? t : "Unknown caller";
    }

    private static class BitmapMatchResult {
        final int hash;
        final int suggestedOpcode;

        BitmapMatchResult(int hash, int suggestedOpcode) {
            this.hash = hash;
            this.suggestedOpcode = suggestedOpcode;
        }
    }

    private BitmapMatchResult inspectLargeIcon(Notification notification) {
        try {
            android.graphics.Bitmap bmp = null;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && notification.getLargeIcon() != null) {
                android.graphics.drawable.Drawable d = notification.getLargeIcon().loadDrawable(this);
                if (d instanceof android.graphics.drawable.BitmapDrawable) {
                    bmp = ((android.graphics.drawable.BitmapDrawable) d).getBitmap();
                }
            }
            if (bmp == null && notification.extras != null) {
                Object obj = notification.extras.get(Notification.EXTRA_LARGE_ICON);
                if (obj instanceof android.graphics.Bitmap) {
                    bmp = (android.graphics.Bitmap) obj;
                }
            }
            if (bmp == null) return new BitmapMatchResult(0, -1);
            android.graphics.Bitmap scaled = android.graphics.Bitmap.createScaledBitmap(bmp, 8, 8, true);
            boolean[] mask = new boolean[64];
            int hash = 17;
            for (int y = 0; y < 8; y++) {
                for (int x = 0; x < 8; x++) {
                    boolean opaque = android.graphics.Color.alpha(scaled.getPixel(x, y)) > 128;
                    mask[y * 8 + x] = opaque;
                    hash = 31 * hash + (opaque ? 1 : 0);
                }
            }
            int learned = NavIconMatcher.lookup(hash);
            int suggested = learned >= 0 ? learned : NavIconMatcher.classifyAlphaMask8x8(mask);
            return new BitmapMatchResult(hash, suggested);
        } catch (Throwable ignored) {
            return new BitmapMatchResult(0, -1);
        }
    }

    private static String getExtraString(Bundle extras, String... keys) {
        for (String k : keys) {
            CharSequence cs = extras.getCharSequence(k);
            if (cs != null && !TextUtils.isEmpty(cs)) {
                return cs.toString().trim();
            }
        }
        return "";
    }

    private static boolean isNavigationEnded(String title, String text, String subText, String extrasText) {
        String combined = (title + " " + text + " " + subText + " " + extrasText).toLowerCase();
        return combined.contains("navegação concluída") ||
               combined.contains("navegação finalizada") ||
               combined.contains("rota concluída") ||
               combined.contains("você chegou ao seu destino") ||
               combined.contains("you have arrived") ||
               combined.contains("navigation ended");
    }

    public static NavStep parseNavigation(String title, String text, String subText, String summary, String ticker) {
        return parseNavigation(title, text, subText, summary, ticker, "");
    }

    /**
     * Decodificador Inteligente e Resiliente de Notificações do Waze e Google Maps.
     */
    public static NavStep parseNavigation(String title, String text, String subText, String summary, String ticker, String extrasText) {
        String fullPrompt = (title + " " + text + " " + subText + " " + summary + " " + ticker + " " + extrasText).toLowerCase();

        // 1. Filtra APENAS notificações explicitamente sem destino
        if (fullPrompt.contains("sem destino") ||
            fullPrompt.contains("sem rota") ||
            fullPrompt.contains("conduzindo sem destino")) {
            return null;
        }

        // 2. Extração da Distância da Manobra (ignora sufixos de velocidade como km/h)
        int distanceValue = -1;
        int distanceUnit = 0x01; // metros
        int distanceMeters = -1;

        Pattern distPattern = Pattern.compile("(\\d+([.,]\\d+)?)\\s*(m|km|metros|metro|quilômetros|quilômetro|ft|feet|pés|pé|mi|milhas|milha)\\b(?!/h)", Pattern.CASE_INSENSITIVE);
        Matcher distMatcher = distPattern.matcher(fullPrompt);

        if (distMatcher.find()) {
            String numStr = distMatcher.group(1).replace(",", ".");
            String unitStr = distMatcher.group(3).toLowerCase();
            try {
                float rawVal = Float.parseFloat(numStr);
                if (unitStr.startsWith("k")) {
                    distanceMeters = Math.round(rawVal * 1000.0f);
                } else if (unitStr.startsWith("mi")) {
                    distanceMeters = Math.round(rawVal * 1609.34f);
                } else if (unitStr.startsWith("f") || unitStr.startsWith("p")) {
                    distanceMeters = Math.round(rawVal * 0.3048f);
                } else {
                    distanceMeters = Math.round(rawVal);
                }
                int[] encoded = TripperProtocol.encodeDistance(distanceMeters);
                distanceValue = ((encoded[0] & 0xFF) << 8) | (encoded[1] & 0xFF);
                distanceUnit = encoded[2];
            } catch (Exception ignored) {}
        }

        // 3. Verificação de eventos sem distância (Chegada ou Recálculo)
        boolean isArrived = fullPrompt.contains("chegou") || fullPrompt.contains("destino") || fullPrompt.contains("arrived");
        boolean isRerouting = fullPrompt.contains("recalcul") || fullPrompt.contains("re-rout");

        // REGRA DE OURO: Se não achou distância e não é chegada/recálculo, NÃO é uma manobra ativa
        if (distanceValue < 0 && !isArrived && !isRerouting) {
            return null;
        }

        if (distanceValue < 0) {
            distanceValue = 0;
            distanceMeters = 0;
            distanceUnit = 0x01;
        }

        // 4. Extração de Horário de Chegada (ETA)
        int etaHour = 0xFF;
        int etaMin = 0xFF;
        Pattern etaPattern = Pattern.compile("\\b([01]?[0-9]|2[0-3]):([0-5][0-9])\\b");
        Matcher etaMatcher = etaPattern.matcher(subText + " " + text + " " + summary + " " + title + " " + extrasText);
        if (etaMatcher.find()) {
            try {
                etaHour = Integer.parseInt(etaMatcher.group(1));
                etaMin = Integer.parseInt(etaMatcher.group(2));
            } catch (Exception ignored) {}
        }

        // 5. Mapeamento Completo de Ícone de Manobra (WazeTripper / Hunter 350)
        int iconCode = TripperProtocol.MANEUVER_STRAIGHT; // 0x09 padrão
        int nextIconCode = TripperProtocol.NEXT_NONE;     // 0xFF

        // Alerta de Radar na via
        if (fullPrompt.contains("radar") || fullPrompt.contains("fiscalização") || fullPrompt.contains("fiscalizacao") || fullPrompt.contains("speed camera")) {
            nextIconCode = TripperProtocol.NEXT_RADAR; // 0x3C seta pequena
        }

        if (isArrived) {
            if (fullPrompt.contains("esquerda") || fullPrompt.contains("left")) {
                iconCode = TripperProtocol.MANEUVER_DESTINATION_LEFT; // 0x01
            } else if (fullPrompt.contains("direita") || fullPrompt.contains("right")) {
                iconCode = TripperProtocol.MANEUVER_DESTINATION_RIGHT; // 0x02
            } else {
                iconCode = TripperProtocol.MANEUVER_DESTINATION; // 0x00 bandeira
            }
        } else if (isRerouting) {
            iconCode = TripperProtocol.MANEUVER_RE_ROUTING; // 0x1C
        } else if (fullPrompt.contains("rotat") || fullPrompt.contains("roundabout") || fullPrompt.contains("rótula") || fullPrompt.contains("rotula") || fullPrompt.contains("circle") || fullPrompt.contains("chowk")) {
            // Supports CW (India / left-hand traffic: 0x0B..0x13) and CCW (right-hand traffic: 0x32..0x3A)
            int exitNum = parseRoundaboutExitNumber(fullPrompt);
            iconCode = TripperProtocol.getRoundaboutExitOpcode(exitNum, leftHandTraffic);
        } else if (fullPrompt.contains("retorno") || fullPrompt.contains("u-turn") || fullPrompt.contains("uturn")) {
            iconCode = TripperProtocol.getUTurnOpcode(leftHandTraffic);
        } else if (fullPrompt.contains("service road")) {
            iconCode = fullPrompt.contains("left") ? TripperProtocol.MANEUVER_EXIT_LEFT : TripperProtocol.MANEUVER_EXIT_RIGHT;
            if (nextIconCode == TripperProtocol.NEXT_NONE) {
                nextIconCode = fullPrompt.contains("left") ? TripperProtocol.NEXT_KEEP_LEFT : TripperProtocol.NEXT_KEEP_RIGHT;
            }
        } else if (fullPrompt.contains("flyover") || fullPrompt.contains("overbridge") || fullPrompt.contains("underpass")) {
            if (fullPrompt.contains("left")) {
                iconCode = TripperProtocol.MANEUVER_KEEP_LEFT;
                if (nextIconCode == TripperProtocol.NEXT_NONE) nextIconCode = TripperProtocol.NEXT_KEEP_LEFT;
            } else if (fullPrompt.contains("right")) {
                iconCode = TripperProtocol.MANEUVER_KEEP_RIGHT;
                if (nextIconCode == TripperProtocol.NEXT_NONE) nextIconCode = TripperProtocol.NEXT_KEEP_RIGHT;
            } else {
                iconCode = TripperProtocol.MANEUVER_STRAIGHT;
            }
        } else if (fullPrompt.contains("esquerda") || fullPrompt.contains("left")) {
            if (fullPrompt.contains("acentuada") || fullPrompt.contains("fechada") || fullPrompt.contains("sharp")) {
                iconCode = TripperProtocol.MANEUVER_SHARP_LEFT; // 0x16
            } else if (fullPrompt.contains("suave") || fullPrompt.contains("slight") || fullPrompt.contains("leve")) {
                iconCode = TripperProtocol.MANEUVER_SLIGHT_LEFT; // 0x18
            } else if (fullPrompt.contains("saída") || fullPrompt.contains("saida") || fullPrompt.contains("exit") || fullPrompt.contains("rampa")) {
                iconCode = TripperProtocol.MANEUVER_EXIT_LEFT; // 0x2E
                if (nextIconCode == TripperProtocol.NEXT_NONE) nextIconCode = TripperProtocol.NEXT_KEEP_LEFT;
            } else if (fullPrompt.contains("mantenha") || fullPrompt.contains("keep") || fullPrompt.contains("faixa") || fullPrompt.contains("bifurcação")) {
                iconCode = TripperProtocol.MANEUVER_KEEP_LEFT; // 0x28
                if (nextIconCode == TripperProtocol.NEXT_NONE) nextIconCode = TripperProtocol.NEXT_KEEP_LEFT;
            } else {
                iconCode = TripperProtocol.MANEUVER_TURN_LEFT; // 0x14 (90 graus)
            }
        } else if (fullPrompt.contains("direita") || fullPrompt.contains("right")) {
            if (fullPrompt.contains("acentuada") || fullPrompt.contains("fechada") || fullPrompt.contains("sharp")) {
                iconCode = TripperProtocol.MANEUVER_SHARP_RIGHT; // 0x17
            } else if (fullPrompt.contains("suave") || fullPrompt.contains("slight") || fullPrompt.contains("leve")) {
                iconCode = TripperProtocol.MANEUVER_SLIGHT_RIGHT; // 0x19
            } else if (fullPrompt.contains("saída") || fullPrompt.contains("saida") || fullPrompt.contains("exit") || fullPrompt.contains("rampa")) {
                iconCode = TripperProtocol.MANEUVER_EXIT_RIGHT; // 0x2D
                if (nextIconCode == TripperProtocol.NEXT_NONE) nextIconCode = TripperProtocol.NEXT_KEEP_RIGHT;
            } else if (fullPrompt.contains("mantenha") || fullPrompt.contains("keep") || fullPrompt.contains("faixa") || fullPrompt.contains("bifurcação")) {
                iconCode = TripperProtocol.MANEUVER_KEEP_RIGHT; // 0x27
                if (nextIconCode == TripperProtocol.NEXT_NONE) nextIconCode = TripperProtocol.NEXT_KEEP_RIGHT;
            } else {
                iconCode = TripperProtocol.MANEUVER_TURN_RIGHT; // 0x15 (90 graus)
            }
        } else if (fullPrompt.contains("balsa") || fullPrompt.contains("ferry")) {
            iconCode = TripperProtocol.MANEUVER_FERRY; // 0x3E
        } else if (fullPrompt.contains("frente") || fullPrompt.contains("reto") || fullPrompt.contains("continue") || fullPrompt.contains("siga") || fullPrompt.contains("straight")) {
            iconCode = TripperProtocol.MANEUVER_STRAIGHT; // 0x09
        }

        // Parse total remaining distance (Google Maps puts summary in subText like "24 min • 12.4 km • 1:15 PM")
        int remainingDistMeters = -1;
        String remSource = (subText + " " + summary).toLowerCase(java.util.Locale.US);
        Matcher remMatcher = Pattern.compile("(\\d+([.,]\\d+)?)\\s*(m|km|metros|metro|quilômetros|quilômetro|ft|feet|pés|pé|mi|milhas|milha)\\b(?!/h)", Pattern.CASE_INSENSITIVE).matcher(remSource);
        while (remMatcher.find()) {
            remainingDistMeters = parseDistanceMeters(remMatcher.group(1), remMatcher.group(3));
        }
        if (remainingDistMeters < 0 && !TextUtils.isEmpty(extrasText)) {
            Matcher allM = Pattern.compile("(\\d+([.,]\\d+)?)\\s*(m|km)\\b(?!/h)", Pattern.CASE_INSENSITIVE).matcher(extrasText.toLowerCase(java.util.Locale.US));
            while (allM.find()) {
                int cand = parseDistanceMeters(allM.group(1), allM.group(3));
                if (cand > 0 && cand != distanceMeters) {
                    remainingDistMeters = cand;
                }
            }
        }

        return new NavStep(iconCode, distanceValue, distanceUnit, distanceMeters, remainingDistMeters, nextIconCode, etaHour, etaMin, title, text);
    }

    private static int parseDistanceMeters(String numStrRaw, String unitStrRaw) {
        try {
            float rawVal = Float.parseFloat(numStrRaw.replace(",", "."));
            String u = unitStrRaw.toLowerCase(java.util.Locale.US);
            if (u.startsWith("k")) return Math.round(rawVal * 1000.0f);
            if (u.startsWith("mi")) return Math.round(rawVal * 1609.34f);
            if (u.startsWith("f") || u.startsWith("p")) return Math.round(rawVal * 0.3048f);
            return Math.round(rawVal);
        } catch (Exception ignored) {
            return -1;
        }
    }

    private static int parseRoundaboutExitNumber(String text) {
        if (text.contains("1ª") || text.contains("1a") || text.contains("primeira") || text.contains("1st") || text.contains("saída 1") || text.contains("exit 1")) return 1;
        if (text.contains("2ª") || text.contains("2a") || text.contains("segunda") || text.contains("2nd") || text.contains("saída 2") || text.contains("exit 2")) return 2;
        if (text.contains("3ª") || text.contains("3a") || text.contains("terceira") || text.contains("3rd") || text.contains("saída 3") || text.contains("exit 3")) return 3;
        if (text.contains("4ª") || text.contains("4a") || text.contains("quarta") || text.contains("4th") || text.contains("saída 4") || text.contains("exit 4")) return 4;
        if (text.contains("5ª") || text.contains("5a") || text.contains("quinta") || text.contains("5th") || text.contains("saída 5") || text.contains("exit 5")) return 5;
        if (text.contains("6ª") || text.contains("6a") || text.contains("sexta") || text.contains("6th") || text.contains("saída 6") || text.contains("exit 6")) return 6;
        if (text.contains("7ª") || text.contains("7a") || text.contains("sétima") || text.contains("7th") || text.contains("saída 7") || text.contains("exit 7")) return 7;
        if (text.contains("8ª") || text.contains("8a") || text.contains("oitava") || text.contains("8th") || text.contains("saída 8") || text.contains("exit 8")) return 8;
        if (text.contains("9ª") || text.contains("9a") || text.contains("nona") || text.contains("9th") || text.contains("saída 9") || text.contains("exit 9")) return 9;
        return 0;
    }

    /**
     * Simula instruções de navegação para teste imediato de bancada / garagem no painel da moto.
     * Alterna ciclicamente entre manobras reais e volta ao velocímetro.
     */
    public static void simulateNextStep() {
        simulationStepIndex = (simulationStepIndex + 1) % 6;
        NavStep step;
        switch (simulationStepIndex) {
            case 1:
                step = parseNavigation("In 600 m", "Continue onto flyover", "22 min • 12.4 km • 18:42", "", "");
                break;
            case 2:
                step = parseNavigation("In 350 m", "Keep left onto service road", "19 min • 10.8 km • 18:43", "", "");
                break;
            case 3:
                step = parseNavigation("In 180 m", "At the chowk take the 2nd exit", "15 min • 8.2 km • 18:45", "", "");
                break;
            case 4:
                step = parseNavigation("In 80 m", "Turn right - speed camera ahead", "6 min • 2.4 km • 18:46", "", "");
                break;
            case 5:
                step = parseNavigation("You have arrived", "Destination on the left", "0 min • 0 m • 18:47", "", "");
                break;
            default:
                lastActiveStep = null;
                TripperBridge.logStatic("🧪 [Test] Demo India route finished. Back to cruise mode.", "sys");
                if (activeListener != null) {
                    activeListener.onNavigationFinished();
                }
                return;
        }

        if (step != null) {
            lastActiveStep = step;
            TripperBridge.logStatic("🧪 [Test] Step " + simulationStepIndex + ": " +
                TripperProtocol.getIconName(step.iconCode) + " a " + step.distanceValue + (step.distanceUnit == 0x02 ? "00m" : "m"), "tx");
            if (activeListener != null) {
                activeListener.onNavStepUpdated(step);
            }
        }
    }
}
