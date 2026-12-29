package com.opentripper;

import java.util.HashMap;
import java.util.Map;

/**
 * Language-independent maneuver helper for Google Maps EXTRA_LARGE_ICON bitmaps.
 *
 * Maintains a small in-memory table of learned 8x8 icon fingerprints plus a
 * pixel-symmetry heuristic for straight / left / right fallback when notification
 * text omits the turn direction.
 */
public final class NavIconMatcher {

    private static final Map<Integer, Integer> LEARNED_FINGERPRINTS = new HashMap<>();

    private NavIconMatcher() {}

    public static void learn(int fingerprintHash, int opcode) {
        if (fingerprintHash != 0) {
            LEARNED_FINGERPRINTS.put(fingerprintHash, opcode);
        }
    }

    /** Returns learned opcode for hash, or -1 if unknown. */
    public static int lookup(int fingerprintHash) {
        Integer code = LEARNED_FINGERPRINTS.get(fingerprintHash);
        return code != null ? code : -1;
    }

    /**
     * Pure-Java classifier on an 8x8 binary alpha mask (row-major, length 64).
     * Returns a best-effort maneuver opcode, or -1 if ambiguous.
     */
    public static int classifyAlphaMask8x8(boolean[] mask) {
        if (mask == null || mask.length != 64) return -1;
        int topLeft = 0, topRight = 0, totalTop = 0, total = 0;
        for (int y = 0; y < 8; y++) {
            for (int x = 0; x < 8; x++) {
                if (mask[y * 8 + x]) {
                    total++;
                    if (y < 4) {
                        totalTop++;
                        if (x < 3) topLeft++;
                        else if (x >= 5) topRight++;
                    }
                }
            }
        }
        if (total < 6 || totalTop == 0) return -1;
        int diff = topRight - topLeft;
        if (diff >= 3) return TripperProtocol.MANEUVER_TURN_RIGHT;
        if (diff <= -3) return TripperProtocol.MANEUVER_TURN_LEFT;
        if (topLeft == 0 && topRight == 0) return TripperProtocol.MANEUVER_STRAIGHT;
        return -1;
    }
}
