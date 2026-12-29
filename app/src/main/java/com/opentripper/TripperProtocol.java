package com.opentripper;

import java.nio.charset.StandardCharsets;
import java.util.Calendar;
import java.util.Locale;

/**
 * Protocolo Bluetooth Low Energy (BLE) do Royal Enfield Tripper Pod.
 * 
 * Compatível com o firmware original da Royal Enfield Hunter 350 / Meteor 350
 * e com as descobertas de engenharia reversa do projeto WazeTripper.
 */
public final class TripperProtocol {

    private TripperProtocol() {}

    // --- Códigos de Ícones de Manobra (Byte [2] e Byte [7]) ---
    public static final int MANEUVER_DESTINATION = 0x00;        // Chegada ao Destino (Bandeira)
    public static final int MANEUVER_DESTINATION_LEFT = 0x01;   // Destino à Esquerda
    public static final int MANEUVER_DESTINATION_RIGHT = 0x02;  // Destino à Direita
    public static final int MANEUVER_MERGE_RIGHT = 0x03;        // Fusão à Direita
    public static final int MANEUVER_MERGE_LEFT = 0x04;         // Fusão à Esquerda
    public static final int MANEUVER_FORK_RIGHT = 0x05;         // Bifurcação à Direita
    public static final int MANEUVER_FORK_LEFT = 0x06;          // Bifurcação à Esquerda
    public static final int MANEUVER_OFFRAMP_RIGHT = 0x07;      // Saída/Rampa Direita
    public static final int MANEUVER_OFFRAMP_LEFT = 0x08;       // Saída/Rampa Esquerda
    public static final int MANEUVER_STRAIGHT = 0x09;           // Seguir em Frente
    public static final int MANEUVER_ROUNDABOUT_CW_BASE = 0x0A; // Rotatória Horária (Mão inglesa / Índia)
    public static final int MANEUVER_ROUNDABOUT_CW_EXIT_1 = 0x0B;
    public static final int MANEUVER_ROUNDABOUT_CW_EXIT_9 = 0x13;
    public static final int MANEUVER_TURN_LEFT = 0x14;          // Virar à Esquerda (90°)
    public static final int MANEUVER_TURN_RIGHT = 0x15;         // Virar à Direita (90°)
    public static final int MANEUVER_SHARP_LEFT = 0x16;         // Curva Acentuada à Esquerda
    public static final int MANEUVER_SHARP_RIGHT = 0x17;        // Curva Acentuada à Direita
    public static final int MANEUVER_SLIGHT_LEFT = 0x18;        // Curva Suave à Esquerda
    public static final int MANEUVER_SLIGHT_RIGHT = 0x19;       // Curva Suave à Direita
    public static final int MANEUVER_UTURN_CW = 0x1A;           // Retorno Horário
    public static final int MANEUVER_MERGE = 0x1B;              // Fusão de Pista
    public static final int MANEUVER_RE_ROUTING = 0x1C;         // Recalculando Rota (Ícone carregando)
    public static final int MANEUVER_KEEP_RIGHT = 0x27;         // Mantenha à Direita (Via expressa)
    public static final int MANEUVER_KEEP_LEFT = 0x28;          // Mantenha à Esquerda (Via expressa)
    public static final int NEXT_KEEP_LEFT = 0x2B;              // Mantenha Faixa Esquerda (Seta pequena [7])
    public static final int NEXT_KEEP_RIGHT = 0x2C;             // Mantenha Faixa Direita (Seta pequena [7])
    public static final int MANEUVER_EXIT_RIGHT = 0x2D;         // Saída de Rodovia à Direita
    public static final int MANEUVER_EXIT_LEFT = 0x2E;          // Saída de Rodovia à Esquerda
    public static final int MANEUVER_ROUNDABOUT_CCW_BASE = 0x31;// Rotatória Anti-Horária Base (Brasil / Mão direita)
    public static final int MANEUVER_ROUNDABOUT_EXIT_1 = 0x32;  // Rotatória 1ª Saída (Anti-horária)
    public static final int MANEUVER_ROUNDABOUT_EXIT_2 = 0x33;  // Rotatória 2ª Saída
    public static final int MANEUVER_ROUNDABOUT_EXIT_3 = 0x34;  // Rotatória 3ª Saída
    public static final int MANEUVER_ROUNDABOUT_EXIT_4 = 0x35;  // Rotatória 4ª Saída
    public static final int MANEUVER_ROUNDABOUT_EXIT_5 = 0x36;  // Rotatória 5ª Saída
    public static final int MANEUVER_ROUNDABOUT_EXIT_6 = 0x37;  // Rotatória 6ª Saída
    public static final int MANEUVER_ROUNDABOUT_EXIT_7 = 0x38;  // Rotatória 7ª Saída
    public static final int MANEUVER_ROUNDABOUT_EXIT_8 = 0x39;  // Rotatória 8ª Saída
    public static final int MANEUVER_ROUNDABOUT_EXIT_9 = 0x3A;  // Rotatória 9ª Saída
    public static final int NEXT_RADAR = 0x3C;                  // Radar / Partida (Seta pequena [7])
    public static final int MANEUVER_UTURN_CCW = 0x3D;          // Retorno Anti-Horário (Brasil / Mão direita)
    public static final int MANEUVER_FERRY = 0x3E;              // Balsa (Barco)
    public static final int SCREEN_COMPASS = 0x41;              // Tela Especial da Bússola
    public static final int SYSTEM_NO_GPS = 0x42;               // Sem GPS / Sem Dados
    public static final int SYSTEM_LOW_BATTERY = 0x44;          // Bateria fraca do celular
    public static final int MANEUVER_ROUTE_STARTED = 0x45;      // Tela Grande de "Rota Iniciada"
    public static final int NEXT_NONE = 0xFF;                   // Sem próxima manobra secundária

    /** CRC-16/CCITT-FALSE: poly 0x1021, init 0xFFFF, MSB-first, sem XOR final. */
    public static int crc16(byte[] buf) {
        int crc = 0xFFFF;
        for (byte b : buf) {
            crc ^= (b & 0xFF) << 8;
            for (int i = 0; i < 8; i++) {
                if ((crc & 0x8000) != 0) {
                    crc = ((crc << 1) ^ 0x1021) & 0xFFFF;
                } else {
                    crc = (crc << 1) & 0xFFFF;
                }
            }
        }
        return crc & 0xFFFF;
    }

    public static byte[] withCrc(byte[] first18) {
        if (first18.length != 18) {
            throw new IllegalArgumentException("esperava 18 bytes, recebi " + first18.length);
        }
        int crc = crc16(first18);
        byte[] out = new byte[20];
        System.arraycopy(first18, 0, out, 0, 18);
        out[18] = (byte) ((crc >> 8) & 0xFF);
        out[19] = (byte) (crc & 0xFF);
        return out;
    }

    public static byte[] hex(String s) {
        String[] parts = s.trim().split("\\s+");
        byte[] out = new byte[parts.length];
        for (int i = 0; i < parts.length; i++) {
            out[i] = (byte) Integer.parseInt(parts[i], 16);
        }
        return out;
    }

    public static String toHexString(byte[] bytes) {
        if (bytes == null || bytes.length == 0) return "";
        StringBuilder sb = new StringBuilder(bytes.length * 3);
        for (byte b : bytes) {
            if (sb.length() > 0) sb.append(' ');
            sb.append(String.format(Locale.US, "%02X", b));
        }
        return sb.toString();
    }

    // Pacotes fixos de controle
    public static final byte[] HANDSHAKE_SHOW_PIN =
            hex("21 01 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 50 A7");

    public static final byte[] HANDSHAKE_RESUME =
            hex("21 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 40 45");

    public static final byte[] PING_FW =
            hex("03 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 45 D9");

    public static byte[] buildPinPacket(String pin) {
        byte[] buf = new byte[18];
        buf[0] = 0x20;
        byte[] pinBytes = pin.getBytes(StandardCharsets.UTF_8);
        int n = Math.min(pinBytes.length, 6);
        System.arraycopy(pinBytes, 0, buf, 1, n);
        return withCrc(buf);
    }

    public static byte[] buildSetTimeNowPacket() {
        Calendar now = Calendar.getInstance();
        byte[] buf = new byte[18];
        buf[0] = 0x50;
        buf[1] = (byte) now.get(Calendar.HOUR_OF_DAY);
        buf[2] = (byte) now.get(Calendar.MINUTE);
        return withCrc(buf);
    }

    /**
     * Returns the roundabout exit icon opcode for left-hand traffic (CW: 0x0B..0x13)
     * or right-hand traffic (CCW: 0x32..0x3A).
     */
    public static int getRoundaboutExitOpcode(int exitNumber, boolean clockwise) {
        if (exitNumber < 1 || exitNumber > 9) {
            return clockwise ? MANEUVER_ROUNDABOUT_CW_BASE : MANEUVER_ROUNDABOUT_CCW_BASE;
        }
        return (clockwise ? MANEUVER_ROUNDABOUT_CW_EXIT_1 : MANEUVER_ROUNDABOUT_EXIT_1) + (exitNumber - 1);
    }

    /** Returns the U-turn icon opcode for left-hand (CW) or right-hand (CCW) traffic. */
    public static int getUTurnOpcode(boolean clockwise) {
        return clockwise ? MANEUVER_UTURN_CW : MANEUVER_UTURN_CCW;
    }

    /** Converts compass degrees (0..360) to cardinal direction string in English. */
    public static String headingToCompassName(float degrees) {
        float normalized = ((degrees % 360f) + 360f) % 360f;
        String[] directions = {"N", "NE", "E", "SE", "S", "SW", "W", "NW"};
        int idx = Math.round(normalized / 45.0f) % 8;
        return directions[idx];
    }

    /**
     * Mapeia um ângulo de bússola em graus (0° = Norte) para os setores discretos
     * esperados pelo hardware do Tripper Pod no byte [14].
     */
    public static byte bearingToDirection(float bearing) {
        float normalized = ((bearing % 360f) + 360f) % 360f;
        int sector = (int) (((normalized + 22.5f) % 360f) / 45f);
        sector = Math.max(0, Math.min(7, sector));
        switch (sector) {
            case 0: return (byte) 0x10; // N
            case 1: return (byte) 0x50; // NE
            case 2: return (byte) 0x20; // E
            case 3: return (byte) 0x70; // SE
            case 4: return (byte) 0x40; // S
            case 5: return (byte) 0x80; // SW
            case 6: return (byte) 0x30; // W
            default: return (byte) 0x60; // NW
        }
    }

    /**
     * Pacote da Bússola Digital 360° no Tripper Pod (CMD 0x10 0x11, tela 0x41)
     */
    public static byte[] buildCompassPacket(byte direction) {
        return buildCompassPacket(direction, false);
    }

    public static byte[] buildCompassPacket(byte direction, boolean nightMode) {
        byte[] buf = new byte[18];
        buf[0] = 0x10;
        buf[1] = 0x11;
        buf[2] = (byte) SCREEN_COMPASS;
        buf[6] = (byte) (nightMode ? 1 : 0);
        buf[7] = (byte) 0xFF;
        buf[11] = (byte) 0xFF;
        buf[12] = (byte) 0xFF;
        buf[13] = (byte) 0xFF;
        buf[14] = direction;
        return withCrc(buf);
    }

    /**
     * Calcula a intensidade do anel de progresso em torno da manobra (Byte [6]).
     * O aro acende progressivamente conforme a moto se aproxima da curva.
     */
    public static int distanceIntensity(int meters, boolean night) {
        return distanceIntensity(meters, night, false);
    }

    public static int distanceIntensity(int meters, boolean night, boolean highwayMode) {
        int v;
        if (highwayMode) {
            if (meters <= 25) v = 0x50;
            else if (meters <= 60) v = 0x40;
            else if (meters <= 120) v = 0x30;
            else if (meters <= 200) v = 0x20;
            else if (meters <= 300) v = 0x10;
            else v = 0x00;
        } else {
            if (meters <= 10) v = 0x50;
            else if (meters <= 20) v = 0x40;
            else if (meters <= 45) v = 0x30;
            else if (meters <= 70) v = 0x20;
            else if (meters <= 95) v = 0x10;
            else v = 0x00;
        }
        return v + (night ? 1 : 0);
    }

    /**
     * Resolves day/night theme:
     * - "DAY" -> false, "NIGHT" -> true
     * - "AUTO" -> India solar schedule (18:30..06:00). Ignores ambient light sensor
     *   so putting the phone inside a dark pocket during daytime never flips to Night Mode.
     */
    public static boolean resolveNightMode(String mode, float ambientLux, int hour24, int minute) {
        if ("NIGHT".equalsIgnoreCase(mode)) return true;
        if ("DAY".equalsIgnoreCase(mode)) return false;
        int mins = hour24 * 60 + minute;
        return mins >= (18 * 60 + 30) || mins < (6 * 60);
    }

    public static boolean isNightTimeNow(String mode, float ambientLux) {
        Calendar now = Calendar.getInstance();
        return resolveNightMode(mode, ambientLux, now.get(Calendar.HOUR_OF_DAY), now.get(Calendar.MINUTE));
    }

    public static String formatClockTime(int hour24, int minute, boolean use12Hour) {
        if (!use12Hour) {
            return String.format(Locale.US, "%02d:%02d", hour24, minute);
        }
        String ampm = hour24 >= 12 ? "PM" : "AM";
        int h12 = hour24 % 12;
        if (h12 == 0) h12 = 12;
        return String.format(Locale.US, "%d:%02d %s", h12, minute, ampm);
    }

    /**
     * Codifica uma distância em metros para o barramento do Pod:
     * Até 999m -> metros com unidade 1
     * Acima de 999m -> (metros / 100) com unidade 2 (km x 10)
     */
    public static int[] encodeDistance(int meters) {
        int value;
        int unit;
        if (meters <= 999) {
            value = Math.max(0, meters);
            unit = 1;
        } else {
            value = Math.max(0, meters / 100);
            unit = 2;
        }
        int v = Math.min(value, 0xFFFF);
        return new int[]{(v >> 8) & 0xFF, v & 0xFF, unit};
    }

    public static byte[] buildNavPacket(int maneuver, int distanceM) {
        int[] dist = encodeDistance(distanceM);
        byte[] pkt = new byte[18];
        pkt[0] = 0x10;
        pkt[1] = 0x11;
        pkt[2] = (byte) maneuver;
        pkt[3] = (byte) dist[0];
        pkt[4] = (byte) dist[1];
        pkt[5] = (byte) dist[2];
        pkt[6] = (byte) distanceIntensity(distanceM, false);
        pkt[7] = (byte) 0xFF; // sem próxima manobra
        pkt[8] = (byte) 0xFF;
        pkt[9] = (byte) 0xFF;
        pkt[10] = 0x41;
        pkt[11] = (byte) 0xFF;
        pkt[12] = (byte) 0xFF;
        pkt[13] = (byte) 0xFF;
        return withCrc(pkt);
    }

    /**
     * Pacote de Navegação Completo com intensidade, próxima manobra e ETA
     */
    public static byte[] buildNavFullPacket(int iconCode, int distanceVal, int distanceUnit, int byte6Intensity, int nextIconCode, int etaHour, int etaMinute) {
        return buildNavFullPacket(iconCode, distanceVal, distanceUnit, byte6Intensity, nextIconCode, etaHour, etaMinute, "ETA", 0.0f);
    }

    public static byte[] buildNavFullPacket(int iconCode, int distanceVal, int distanceUnit, int byte6Intensity,
                                            int nextIconCode, int etaHour, int etaMinute,
                                            String bottomMode, float tripDistanceKm) {
        return buildNavFullPacket(iconCode, distanceVal, distanceUnit, byte6Intensity, nextIconCode, etaHour, etaMinute, bottomMode, tripDistanceKm, -1);
    }

    public static byte[] buildNavFullPacket(int iconCode, int distanceVal, int distanceUnit, int byte6Intensity,
                                            int nextIconCode, int etaHour, int etaMinute,
                                            String bottomMode, float tripDistanceKm, int remDistMeters) {
        byte[] pkt = new byte[18];
        pkt[0] = 0x10;
        pkt[1] = 0x11;
        pkt[2] = (byte) iconCode;
        pkt[3] = (byte) ((distanceVal >> 8) & 0xFF);
        pkt[4] = (byte) (distanceVal & 0xFF);
        pkt[5] = (byte) distanceUnit;
        pkt[6] = (byte) byte6Intensity;
        pkt[7] = (byte) (nextIconCode >= 0 ? nextIconCode : 0xFF);
        pkt[8] = (byte) 0xFF;
        pkt[9] = (byte) 0xFF;
        pkt[10] = 0x41;

        if ("REM_DIST".equalsIgnoreCase(bottomMode)) {
            if (remDistMeters >= 0) {
                int[] encRem = encodeDistance(remDistMeters);
                pkt[11] = (byte) encRem[0];
                pkt[12] = (byte) encRem[1];
                pkt[13] = (byte) encRem[2];
            } else {
                pkt[11] = (byte) 0xFF;
                pkt[12] = (byte) 0xFF;
                pkt[13] = (byte) 0xFF;
            }
        } else if ("TRIP".equalsIgnoreCase(bottomMode)) {
            int tripTenths = Math.round(tripDistanceKm * 10.0f);
            if (tripTenths > 0 && tripTenths < 9999) {
                pkt[11] = (byte) ((tripTenths >> 8) & 0xFF);
                pkt[12] = (byte) (tripTenths & 0xFF);
                pkt[13] = 0x02;
            } else {
                pkt[11] = (byte) 0xFF;
                pkt[12] = (byte) 0xFF;
                pkt[13] = (byte) 0xFF;
            }
        } else if ("BLANK".equalsIgnoreCase(bottomMode)) {
            pkt[11] = (byte) 0xFF;
            pkt[12] = (byte) 0xFF;
            pkt[13] = (byte) 0xFF;
        } else if ("TIME_LEFT".equalsIgnoreCase(bottomMode) && etaHour >= 0 && etaHour <= 23 && etaMinute >= 0 && etaMinute <= 59) {
            pkt[11] = (byte) etaHour;
            pkt[12] = (byte) etaMinute;
            pkt[13] = 0x00;
        } else if (etaHour >= 0 && etaHour <= 23 && etaMinute >= 0 && etaMinute <= 59) {
            pkt[11] = (byte) etaHour;
            pkt[12] = (byte) etaMinute;
            pkt[13] = 0x00;
        } else {
            pkt[11] = (byte) 0xFF;
            pkt[12] = (byte) 0xFF;
            pkt[13] = (byte) 0xFF;
        }

        return withCrc(pkt);
    }

    /**
     * Cruise Speedometer Packet: shows ONLY speed, with blank icon (0xFF)
     * and blank bottom line (0xFF 0xFF 0xFF) — nothing extra on the pod.
     */
    public static byte[] buildSpeedometerPacket(int speedKmH, float tripDistanceKm) {
        return buildSpeedometerPacket(speedKmH, tripDistanceKm, false);
    }

    public static byte[] buildSpeedometerPacket(int speedKmH, float tripDistanceKm, boolean night) {
        int safeSpeed = Math.max(0, Math.min(299, speedKmH));
        byte[] pkt = new byte[18];
        pkt[0] = 0x10;
        pkt[1] = 0x11;
        pkt[2] = (byte) NEXT_NONE; // 0xFF Blank icon (no straight arrow)
        pkt[3] = (byte) ((safeSpeed >> 8) & 0xFF);
        pkt[4] = (byte) (safeSpeed & 0xFF);
        pkt[5] = 0x01;
        pkt[6] = (byte) (night ? 0x01 : 0x00);
        pkt[7] = (byte) 0xFF;
        pkt[8] = (byte) 0xFF;
        pkt[9] = (byte) 0xFF;
        pkt[10] = 0x41;
        pkt[11] = (byte) 0xFF; // Blank bottom line (speed only)
        pkt[12] = (byte) 0xFF;
        pkt[13] = (byte) 0xFF;
        return withCrc(pkt);
    }

    /** Cruise mode packet projecting estimated fuel range (km) on the main field. */
    public static byte[] buildFuelRangePacket(int rangeKm, float tripDistanceKm, boolean night) {
        byte[] pkt = new byte[18];
        pkt[0] = 0x10;
        pkt[1] = 0x11;
        pkt[2] = (byte) MANEUVER_STRAIGHT;
        pkt[3] = (byte) ((Math.max(0, rangeKm) >> 8) & 0xFF);
        pkt[4] = (byte) (Math.max(0, rangeKm) & 0xFF);
        pkt[5] = 0x01;
        pkt[6] = (byte) (night ? 0x01 : 0x00);
        pkt[7] = (byte) 0xFF;
        pkt[8] = (byte) 0xFF;
        pkt[9] = (byte) 0xFF;
        pkt[10] = 0x41;
        int tripTenths = Math.round(tripDistanceKm * 10.0f);
        if (tripTenths > 0 && tripTenths < 9999) {
            pkt[11] = (byte) ((tripTenths >> 8) & 0xFF);
            pkt[12] = (byte) (tripTenths & 0xFF);
            pkt[13] = 0x02;
        } else {
            pkt[11] = (byte) 0xFF;
            pkt[12] = (byte) 0xFF;
            pkt[13] = (byte) 0xFF;
        }
        return withCrc(pkt);
    }

    /** System warning overlay packet (e.g. 0x42 No GPS, 0x44 Low Battery). */
    public static byte[] buildSystemAlertPacket(int alertOpcode, boolean night) {
        return buildScreenPacket(alertOpcode, night);
    }

    /** Pacote de telas especiais (ex: 0x45 Rota Iniciada, 0x1C Recalculando) */
    public static byte[] buildScreenPacket(int screenCode, boolean night) {
        byte[] pkt = new byte[18];
        pkt[0] = 0x10;
        pkt[1] = 0x11;
        pkt[2] = (byte) screenCode;
        pkt[6] = (byte) (night ? 1 : 0);
        pkt[7] = (byte) 0xFF;
        pkt[8] = (byte) 0xFF;
        pkt[9] = (byte) 0xFF;
        pkt[10] = 0x41;
        pkt[11] = (byte) 0xFF;
        pkt[12] = (byte) 0xFF;
        pkt[13] = (byte) 0xFF;
        return withCrc(pkt);
    }

    public static byte[] buildCallIconPacket() {
        byte[] pkt = new byte[18];
        pkt[0] = 0x40;
        pkt[1] = 0x05;
        return withCrc(pkt);
    }

    /** Mapeamento de nomes de ícones conhecidos */
    public static String getIconName(int code) {
        int c = code & 0xFF;
        switch (c) {
            case 0x00: return "Destination";
            case 0x01: return "Destination on the left";
            case 0x02: return "Destination on the right";
            case 0x03: return "Merge right (Merge Right)";
            case 0x04: return "Merge left (Merge Left)";
            case 0x05: return "Fork right (Fork Right)";
            case 0x06: return "Fork left (Fork Left)";
            case 0x07: return "Exit/ramp right";
            case 0x08: return "Exit/ramp left";
            case 0x09: return "Go straight";
            case 0x0A: return "Roundabout (clockwise) Base";
            case 0x0B: return "Roundabout (1ª exit - clockwise)";
            case 0x0C: return "Roundabout (2ª exit - clockwise)";
            case 0x0D: return "Roundabout (3ª exit - clockwise)";
            case 0x0E: return "Roundabout (4ª exit - clockwise)";
            case 0x0F: return "Roundabout (5ª exit - clockwise)";
            case 0x10: return "Roundabout (6ª exit - clockwise)";
            case 0x11: return "Roundabout (7ª exit - clockwise)";
            case 0x12: return "Roundabout (8ª exit - clockwise)";
            case 0x13: return "Roundabout (9ª exit - clockwise)";
            case 0x14: return "Turn left";
            case 0x15: return "Turn right";
            case 0x16: return "Sharp left";
            case 0x17: return "Sharp right";
            case 0x18: return "Slight left";
            case 0x19: return "Slight right";
            case 0x1A: return "U-turn (clockwise)";
            case 0x1B: return "Lane merge";
            case 0x1C: return "Rerouting";
            case 0x1D: return "Ramp entry right";
            case 0x1E: return "Ramp entry left";
            case 0x1F: return "Slight entry right";
            case 0x20: return "Slight entry left";
            case 0x21: return "Sharp entry right";
            case 0x22: return "Sharp entry left";
            case 0x27: return "Keep right (Keep Right)";
            case 0x28: return "Keep left (Keep Left)";
            case 0x2B: return "Keep lane left (small arrow)";
            case 0x2C: return "Keep lane right (small arrow)";
            case 0x2D: return "Highway exit right";
            case 0x2E: return "Highway exit left";
            case 0x2F: return "Keep right (Sharp)";
            case 0x30: return "Keep left (Sharp)";
            case 0x31: return "Roundabout CCW (base)";
            case 0x32: return "Roundabout 1ª exit (CCW)";
            case 0x33: return "Roundabout 2ª exit (CCW)";
            case 0x34: return "Roundabout 3ª exit (CCW)";
            case 0x35: return "Roundabout 4ª exit (CCW)";
            case 0x36: return "Roundabout 5ª exit (CCW)";
            case 0x37: return "Roundabout 6ª exit (CCW)";
            case 0x38: return "Roundabout 7ª exit (CCW)";
            case 0x39: return "Roundabout 8ª exit (CCW)";
            case 0x3A: return "Roundabout 9ª exit (CCW)";
            case 0x3C: return "Speed camera alert";
            case 0x3D: return "U-turn CCW (Brazil)";
            case 0x3E: return "Ferry (boat)";
            case 0x3F: return "Train / Ferry";
            case 0x41: return "Compass mode 360°";
            case 0x42: return "No data (No Data)";
            case 0x44: return "Low battery";
            case 0x45: return "Route started";
            case 0xFF: return "Blank (Blank)";
            default: return "Opcode 0x" + Integer.toHexString(c).toUpperCase(Locale.US);
        }
    }
}
