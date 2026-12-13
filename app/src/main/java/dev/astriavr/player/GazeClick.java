package dev.astriavr.player;

/**
 * Gaze ("dwell") click like Google Cardboard: keeping the pointer on the same target for the dwell
 * time clicks it once; the target must change before it can click again. Plus the Cardboard
 * "tilt the viewer up" back gesture. Android independent so it can be unit-checked.
 */
public final class GazeClick {
    public static final long DEFAULT_DWELL_MS = 1500;
    /** Choices offered in Ajustes, in cycling order; 0 = gaze click off. */
    public static final long[] DWELL_CHOICES = {1000, 1500, 2000, 0};

    private long dwellMs;
    private int target = -1;
    private long since;
    private boolean fired;

    public GazeClick(long dwellMs) { this.dwellMs = Math.max(0, dwellMs); }
    public void setDwell(long ms) { dwellMs = Math.max(0, ms); }
    public long dwell() { return dwellMs; }
    public int target() { return target; }
    public void reset() { target = -1; fired = false; }

    /** Hovered target id (-1 = nothing). Returns the id to click now, or -1. */
    public int update(int hovered, long nowMs) {
        if (hovered != target) { target = hovered; since = nowMs; fired = false; return -1; }
        if (target < 0 || dwellMs <= 0 || fired) return -1;
        if (nowMs - since >= dwellMs) { fired = true; return target; }
        return -1;
    }

    /** Ring fill 0..1 for the current target. */
    public float progress(long nowMs) {
        if (target < 0 || dwellMs <= 0 || fired) return 0f;
        return Math.max(0f, Math.min(1f, (nowMs - since) / (float) dwellMs));
    }

    public static long nextDwell(long current) {
        for (int i = 0; i < DWELL_CHOICES.length; i++)
            if (DWELL_CHOICES[i] == current) return DWELL_CHOICES[(i + 1) % DWELL_CHOICES.length];
        return DEFAULT_DWELL_MS;
    }

    /** Tilting the viewer up (about 70° or more for 350 ms) means "back"; fires once until lowered below 45°. */
    public static final class TiltBack {
        public static final float UP_DEGREES = 70f, REARM_DEGREES = 45f;
        public static final long HOLD_MS = 350;
        private long upSince = -1;
        private boolean armed = true;
        public boolean update(float pitchDegrees, long nowMs) {
            if (!(pitchDegrees >= REARM_DEGREES)) { armed = true; upSince = -1; return false; }
            if (!armed) return false;
            if (pitchDegrees >= UP_DEGREES) {
                if (upSince < 0) upSince = nowMs;
                if (nowMs - upSince >= HOLD_MS) { armed = false; upSince = -1; return true; }
            } else upSince = -1;
            return false;
        }
        /** After entering a screen, wait until the head is lowered before another back. */
        public void disarm() { armed = false; upSince = -1; }
    }
}
