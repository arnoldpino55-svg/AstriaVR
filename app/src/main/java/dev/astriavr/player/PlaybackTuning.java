package dev.astriavr.player;

public final class PlaybackTuning {
    private static final float[] SPEEDS = {.25f, .5f, .75f, 1f, 1.25f, 1.5f, 1.75f, 2f, 2.5f, 3f};
    public static final String[] SPEED_LABELS = {"0,25x", "0,5x", "0,75x", "1x", "1,25x", "1,5x", "1,75x", "2x", "2,5x", "3x"};
    public static final int DEFAULT_SPEED = 3; // 1x
    public static int speedCount() { return SPEEDS.length; }
    public static int stepSpeed(int index, int direction) {
        return Math.max(0, Math.min(SPEEDS.length - 1, index + direction));
    }
    public static float speed(int index) { return SPEEDS[stepSpeed(index, 0)]; }
    public static float adjustBrightness(float value, float input, float seconds) {
        return Math.max(.05f, Math.min(1f, value + input * .08f * seconds));
    }
}
