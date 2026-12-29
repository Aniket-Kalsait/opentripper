package com.opentripper;

import java.util.Arrays;

/**
 * Lightweight standalone test suite for TripperProtocol (no JUnit/Android required).
 * Run with:
 *   javac -d build/test app/src/main/java/com/opentripper/TripperProtocol.java app/src/test/java/com/opentripper/TripperProtocolTest.java
 *   java -cp build/test com.opentripper.TripperProtocolTest
 */
public final class TripperProtocolTest {

    private static int passed = 0;

    private static void assertEq(String name, Object expected, Object actual) {
        if (!expected.equals(actual)) {
            throw new AssertionError(name + " failed: expected=" + expected + " actual=" + actual);
        }
        passed++;
    }

    private static void assertTrue(String name, boolean cond) {
        if (!cond) {
            throw new AssertionError(name + " failed");
        }
        passed++;
    }

    public static void main(String[] args) {
        // 1. Known packet CRC-16/CCITT-FALSE vectors from PROTOCOL.md
        byte[] pinReq = TripperProtocol.withCrc(Arrays.copyOf(TripperProtocol.HANDSHAKE_SHOW_PIN, 18));
        assertTrue("HANDSHAKE_SHOW_PIN CRC", Arrays.equals(TripperProtocol.HANDSHAKE_SHOW_PIN, pinReq));

        byte[] resumeReq = TripperProtocol.withCrc(Arrays.copyOf(TripperProtocol.HANDSHAKE_RESUME, 18));
        assertTrue("HANDSHAKE_RESUME CRC", Arrays.equals(TripperProtocol.HANDSHAKE_RESUME, resumeReq));

        byte[] ping = TripperProtocol.withCrc(Arrays.copyOf(TripperProtocol.PING_FW, 18));
        assertTrue("PING_FW CRC", Arrays.equals(TripperProtocol.PING_FW, ping));

        // 2. Distance encoding (<= 999m vs >= 1000m)
        int[] d250 = TripperProtocol.encodeDistance(250);
        assertEq("encodeDistance(250) unit", 1, d250[2]);
        assertEq("encodeDistance(250) val", 250, ((d250[0] & 0xFF) << 8) | (d250[1] & 0xFF));

        int[] d1500 = TripperProtocol.encodeDistance(1500);
        assertEq("encodeDistance(1500) unit", 2, d1500[2]);
        assertEq("encodeDistance(1500) val", 15, ((d1500[0] & 0xFF) << 8) | (d1500[1] & 0xFF));

        // 3. Roundabout CW (India) vs CCW (Brazil) opcodes
        assertEq("CW exit 1", 0x0B, TripperProtocol.getRoundaboutExitOpcode(1, true));
        assertEq("CW exit 9", 0x13, TripperProtocol.getRoundaboutExitOpcode(9, true));
        assertEq("CW base", 0x0A, TripperProtocol.getRoundaboutExitOpcode(0, true));
        assertEq("CCW exit 1", 0x32, TripperProtocol.getRoundaboutExitOpcode(1, false));
        assertEq("CCW exit 9", 0x3A, TripperProtocol.getRoundaboutExitOpcode(9, false));
        assertEq("CCW base", 0x31, TripperProtocol.getRoundaboutExitOpcode(0, false));

        // 4. U-turn CW vs CCW
        assertEq("U-turn CW", 0x1A, TripperProtocol.getUTurnOpcode(true));
        assertEq("U-turn CCW", 0x3D, TripperProtocol.getUTurnOpcode(false));

        // 5. Compass direction names (English) and negative bearing wrap
        assertEq("heading 0", "N", TripperProtocol.headingToCompassName(0));
        assertEq("heading 225", "SW", TripperProtocol.headingToCompassName(225));
        assertEq("heading 270", "W", TripperProtocol.headingToCompassName(270));
        assertEq("heading 315", "NW", TripperProtocol.headingToCompassName(315));
        assertEq("heading -90", "W", TripperProtocol.headingToCompassName(-90));
        assertEq("bearingToDirection(-90)", (byte) 0x30, TripperProtocol.bearingToDirection(-90));

        // 6. Distance intensity ring steps
        assertEq("intensity 10m", 0x50, TripperProtocol.distanceIntensity(10, false));
        assertEq("intensity 20m", 0x40, TripperProtocol.distanceIntensity(20, false));
        assertEq("intensity 45m", 0x30, TripperProtocol.distanceIntensity(45, false));
        assertEq("intensity 70m", 0x20, TripperProtocol.distanceIntensity(70, false));
        assertEq("intensity 95m", 0x10, TripperProtocol.distanceIntensity(95, false));
        assertEq("intensity 120m", 0x00, TripperProtocol.distanceIntensity(120, false));
        assertEq("intensity 10m night", 0x51, TripperProtocol.distanceIntensity(10, true));

        // 7. Nav full packet structure (20 bytes + valid CRC + ETA bytes)
        byte[] nav = TripperProtocol.buildNavFullPacket(0x0C, 350, 1, 0x00, 0xFF, 18, 45);
        assertEq("nav length", 20, nav.length);
        assertEq("nav icon", (byte) 0x0C, nav[2]);
        assertEq("nav eta hour", (byte) 18, nav[11]);
        assertEq("nav eta min", (byte) 45, nav[12]);
        assertTrue("nav CRC valid", Arrays.equals(nav, TripperProtocol.withCrc(Arrays.copyOf(nav, 18))));

        // 8. Highway LED profile thresholds
        assertEq("highway 25m", 0x50, TripperProtocol.distanceIntensity(25, false, true));
        assertEq("highway 60m", 0x40, TripperProtocol.distanceIntensity(60, false, true));
        assertEq("highway 120m", 0x30, TripperProtocol.distanceIntensity(120, false, true));
        assertEq("highway 200m", 0x20, TripperProtocol.distanceIntensity(200, false, true));
        assertEq("highway 300m", 0x10, TripperProtocol.distanceIntensity(300, false, true));
        assertEq("highway 400m", 0x00, TripperProtocol.distanceIntensity(400, false, true));
        assertEq("highway 25m night", 0x51, TripperProtocol.distanceIntensity(25, true, true));

        // 9. Night mode resolution (manual + India solar window; dark pocket lux ignored!)
        assertEq("mode DAY", false, TripperProtocol.resolveNightMode("DAY", 0f, 22, 0));
        assertEq("mode NIGHT", true, TripperProtocol.resolveNightMode("NIGHT", 500f, 12, 0));
        assertEq("mode AUTO pocket dark noon", false, TripperProtocol.resolveNightMode("AUTO", 0f, 12, 0));
        assertEq("mode AUTO bright night 22:00", true, TripperProtocol.resolveNightMode("AUTO", 200f, 22, 0));
        assertEq("mode AUTO sunset 19:00", true, TripperProtocol.resolveNightMode("AUTO", -1f, 19, 0));
        assertEq("mode AUTO noon 12:00", false, TripperProtocol.resolveNightMode("AUTO", -1f, 12, 0));

        // 10. Clock formatting (12h vs 24h)
        assertEq("format 24h", "18:05", TripperProtocol.formatClockTime(18, 5, false));
        assertEq("format 12h PM", "6:05 PM", TripperProtocol.formatClockTime(18, 5, true));
        assertEq("format 12h midnight", "12:00 AM", TripperProtocol.formatClockTime(0, 0, true));

        // 11. Bottom line modes (TRIP / BLANK) & fuel range / system alerts
        byte[] navTrip = TripperProtocol.buildNavFullPacket(0x0C, 350, 1, 0x00, 0xFF, 18, 45, "TRIP", 12.4f);
        assertEq("navTrip unit", (byte) 0x02, navTrip[13]);
        assertEq("navTrip val", 124, ((navTrip[11] & 0xFF) << 8) | (navTrip[12] & 0xFF));

        byte[] navBlank = TripperProtocol.buildNavFullPacket(0x0C, 350, 1, 0x00, 0xFF, 18, 45, "BLANK", 12.4f);
        assertEq("navBlank byte11", (byte) 0xFF, navBlank[11]);
        assertEq("navBlank byte13", (byte) 0xFF, navBlank[13]);

        byte[] fuel = TripperProtocol.buildFuelRangePacket(320, 15.0f, true);
        assertEq("fuel range", 320, ((fuel[3] & 0xFF) << 8) | (fuel[4] & 0xFF));
        assertEq("fuel night", (byte) 0x01, fuel[6]);
        assertTrue("fuel CRC valid", Arrays.equals(fuel, TripperProtocol.withCrc(Arrays.copyOf(fuel, 18))));

        byte[] lowBat = TripperProtocol.buildSystemAlertPacket(TripperProtocol.SYSTEM_LOW_BATTERY, true);
        assertEq("lowBat opcode", (byte) 0x44, lowBat[2]);
        assertTrue("lowBat CRC valid", Arrays.equals(lowBat, TripperProtocol.withCrc(Arrays.copyOf(lowBat, 18))));

        // 12. REM_DIST bottom line mode & clean speed-only speedometer packet
        byte[] navRem = TripperProtocol.buildNavFullPacket(0x14, 500, 1, 0x00, 0xFF, 0xFF, 0xFF, "REM_DIST", 0f, 12400);
        assertEq("navRem unit", (byte) 0x02, navRem[13]);
        assertEq("navRem val", 124, ((navRem[11] & 0xFF) << 8) | (navRem[12] & 0xFF));

        byte[] navRemM = TripperProtocol.buildNavFullPacket(0x14, 500, 1, 0x00, 0xFF, 0xFF, 0xFF, "REM_DIST", 0f, 850);
        assertEq("navRemM unit", (byte) 0x01, navRemM[13]);
        assertEq("navRemM val", 850, ((navRemM[11] & 0xFF) << 8) | (navRemM[12] & 0xFF));

        byte[] speedo = TripperProtocol.buildSpeedometerPacket(45, 12.5f, false);
        assertEq("speedo blank icon", (byte) 0xFF, speedo[2]);
        assertEq("speedo speed", 45, ((speedo[3] & 0xFF) << 8) | (speedo[4] & 0xFF));
        assertEq("speedo blank bottom 11", (byte) 0xFF, speedo[11]);
        assertEq("speedo blank bottom 13", (byte) 0xFF, speedo[13]);
        assertTrue("speedo CRC valid", Arrays.equals(speedo, TripperProtocol.withCrc(Arrays.copyOf(speedo, 18))));

        // 13. NavIconMatcher learn/lookup & 8x8 mask classifier
        NavIconMatcher.learn(123456, TripperProtocol.MANEUVER_FORK_LEFT);
        assertEq("icon lookup hit", TripperProtocol.MANEUVER_FORK_LEFT, NavIconMatcher.lookup(123456));
        assertEq("icon lookup miss", -1, NavIconMatcher.lookup(999999));

        boolean[] rightMask = new boolean[64];
        for (int y = 0; y < 4; y++) {
            for (int x = 5; x < 8; x++) rightMask[y * 8 + x] = true;
        }
        assertEq("icon classify right", TripperProtocol.MANEUVER_TURN_RIGHT, NavIconMatcher.classifyAlphaMask8x8(rightMask));

        boolean[] leftMask = new boolean[64];
        for (int y = 0; y < 4; y++) {
            for (int x = 0; x < 3; x++) leftMask[y * 8 + x] = true;
        }
        assertEq("icon classify left", TripperProtocol.MANEUVER_TURN_LEFT, NavIconMatcher.classifyAlphaMask8x8(leftMask));

        boolean[] straightMask = new boolean[64];
        for (int y = 0; y < 6; y++) {
            straightMask[y * 8 + 3] = true;
            straightMask[y * 8 + 4] = true;
        }
        assertEq("icon classify straight", TripperProtocol.MANEUVER_STRAIGHT, NavIconMatcher.classifyAlphaMask8x8(straightMask));

        System.out.println("PASS: " + passed + " assertions succeeded.");
    }
}
