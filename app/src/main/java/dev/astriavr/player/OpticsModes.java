package dev.astriavr.player;

/**
 * The ten "Óptica" menu options mapped onto the player's projection + layout pair, plus the size of
 * the flat virtual screens drawn inside VR (stage 2). Android independent so it can be unit-checked.
 * Layout: 0 SBS, 1 TB, 2 mono.
 */
public final class OpticsModes {
    private OpticsModes() {}

    private static final int[][] MODES = {
        {VideoProjection.FLAT_HEAD, 2},              // 1 Desactivar: flat 2D screen in front of you
        {360, 2},                                    // 2 Esférico (360)
        {VideoProjection.FLAT_WORLD, 0},             // 3 Estereoscópico horizontal: flat SBS 3D screen
        {180, 0},                                    // 4 Estereoscópico horizontal (180°)
        {VideoProjection.FLAT_WORLD, 1},             // 5 Estereoscópico vertical: flat TB 3D screen
        {180, 1},                                    // 6 Estereoscópico vertical (180°)
        {VideoProjection.STEREO_FISHEYE_180, 0},     // 7 Ojo de pez horizontal
        {VideoProjection.STEREO_FISHEYE_180, 1},     // 8 Ojo de pez vertical
        {VideoProjection.CINEMA_WORLD, 2},           // 9 Modo cine: big screen fixed in the room
        {VideoProjection.CINEMA_HEAD, 2},            // 10 Modo cine (posición fija): big screen fixed to your view
    };

    public static int count() { return MODES.length; }
    public static int projection(int index) { return MODES[index][0]; }
    public static int layout(int index) { return MODES[index][1]; }

    /** Menu index of a saved projection/layout pair, or -1 when it is not one of the ten options. */
    public static int index(int projection, int layout) {
        for (int i = 0; i < MODES.length; i++)
            if (MODES[i][0] == projection && MODES[i][1] == layout) return i;
        return -1;
    }

    public static final float FLAT_DISTANCE_M = 2.5f;
    public static final float CINEMA_DISTANCE_M = 3f;
    public static final float FLAT_WIDTH_DEGREES = 55f;
    public static final float CINEMA_WIDTH_DEGREES = 80f;

    /**
     * Shape of one eye's picture. Stereo frames are "full" (each eye keeps its real width) or
     * "half" (squeezed into half the frame); half frames are shown at the whole frame's shape.
     */
    public static float screenAspect(int layout, int width, int height) {
        if (width <= 0 || height <= 0) return 16f / 9f;
        float ratio = width / (float) height;
        if (layout == 0) return ratio >= 3f ? ratio / 2f : ratio;
        if (layout == 1) return ratio <= 1.2f ? ratio * 2f : ratio;
        return ratio;
    }

    /** {half width m (arc length when curved), half height m, distance / radius m, curved 0|1}. */
    public static float[] screen(int projection, int layout, int width, int height) {
        boolean cinema = VideoProjection.isCinema(projection);
        float distance = cinema ? CINEMA_DISTANCE_M : FLAT_DISTANCE_M;
        float aspect = screenAspect(layout, width, height);
        float halfWidth, maxHalfHeight;
        if (cinema) {
            halfWidth = distance * (float) Math.toRadians(CINEMA_WIDTH_DEGREES / 2f);
            maxHalfHeight = distance * (float) Math.tan(Math.toRadians(30));
        } else {
            halfWidth = distance * (float) Math.tan(Math.toRadians(FLAT_WIDTH_DEGREES / 2f));
            maxHalfHeight = distance * (float) Math.tan(Math.toRadians(24));
        }
        float halfHeight = halfWidth / aspect;
        if (halfHeight > maxHalfHeight) { halfHeight = maxHalfHeight; halfWidth = halfHeight * aspect; }
        return new float[]{halfWidth, halfHeight, distance, cinema ? 1f : 0f};
    }
}
