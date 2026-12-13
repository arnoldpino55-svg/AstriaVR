package dev.astriavr.player;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Picks the player's optic (projection + layout) for a video found in the browser from words in
 * its address, file name and page title, e.g. "_180_LR", "360_TB", "SBS". Android independent so
 * it can be unit-checked. Layout: 0 SBS, 1 TB, 2 mono.
 */
public final class BrowserOptics {
    private BrowserOptics() {}

    /** Choices offered when the user wants to pick the optic by hand, in menu order. */
    public static final int[][] CHOICES = {
        {VideoProjection.CINEMA_WORLD, 2},       // mode 9 cinema
        {VideoProjection.FLAT_WORLD, 0},         // mode 3 flat SBS 3D
        {VideoProjection.FLAT_WORLD, 1},         // mode 5 flat TB 3D
        {180, 0},                                // mode 4 180° SBS
        {180, 1},                                // mode 6 180° TB
        {360, 2},                                // mode 2 360° mono
        {360, 1},                                // 360° top/bottom 3D
        {VideoProjection.STEREO_FISHEYE_180, 0}, // mode 7 fisheye SBS
    };

    private static final String[] SBS = {"sbs", "lr", "3dh", "hsbs", "halfsbs", "fullsbs", "sidebyside"};
    private static final String[] TB = {"tb", "ou", "3dv", "htb", "overunder", "topbottom"};

    public static int[] pick(String... texts) {
        Set<String> tokens = new HashSet<>();
        StringBuilder joined = new StringBuilder();
        for (String text : texts) {
            if (text == null) continue;
            String lower = text.toLowerCase(Locale.ROOT);
            joined.append(' ').append(lower);
            for (String token : lower.split("[^a-z0-9]+")) if (!token.isEmpty()) tokens.add(token);
        }
        boolean is180 = tokens.contains("180") || tokens.contains("vr180") || tokens.contains("180x180") || tokens.contains("180vr")
            || tokens.contains("180sbs") || tokens.contains("180lr") || tokens.contains("180tb");
        boolean is360 = tokens.contains("360") || tokens.contains("vr360") || tokens.contains("360vr") || tokens.contains("360tb")
            || tokens.contains("360ou") || tokens.contains("mono360");
        boolean fisheye = tokens.contains("fisheye") || tokens.contains("fisheye190") || tokens.contains("fisheye200") || tokens.contains("mkx200");
        boolean sbs = any(tokens, SBS) || tokens.contains("180sbs") || tokens.contains("180lr");
        boolean tb = any(tokens, TB) || tokens.contains("360tb") || tokens.contains("360ou") || tokens.contains("180tb");
        boolean threeD = tokens.contains("3d") || joined.indexOf("3d") >= 0 && (sbs || tb);
        if (fisheye) return new int[]{VideoProjection.STEREO_FISHEYE_180, 0};
        if (is180) return new int[]{180, tb && !sbs ? 1 : 0};
        if (is360) return new int[]{360, tb ? 1 : sbs ? 0 : 2};
        if (tb) return new int[]{VideoProjection.FLAT_WORLD, 1};
        if (sbs || threeD) return new int[]{VideoProjection.FLAT_WORLD, 0};
        return new int[]{VideoProjection.CINEMA_WORLD, 2};
    }

    private static boolean any(Set<String> tokens, String[] words) {
        for (String w : words) if (tokens.contains(w)) return true;
        return false;
    }

    /** Index in {@link #CHOICES}, or -1. */
    public static int choiceIndex(int projection, int layout) {
        for (int i = 0; i < CHOICES.length; i++) if (CHOICES[i][0] == projection && CHOICES[i][1] == layout) return i;
        return -1;
    }
}
