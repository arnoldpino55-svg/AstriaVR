import dev.astriavr.player.AppText;
import dev.astriavr.player.OpticsModes;
import dev.astriavr.player.VideoProjection;

public class OpticsModeChecks {
    private static int checks;
    private static void check(boolean condition, String message) {
        checks++;
        if (!condition) throw new AssertionError(message);
    }
    private static void near(double actual, double expected, double tolerance, String message) {
        check(Math.abs(actual - expected) <= tolerance, message + ": " + actual + " != " + expected);
    }
    public static void main(String[] args) {
        check(OpticsModes.count() == 10, "ten optics options");
        for (int i = 0; i < OpticsModes.count(); i++) {
            int projection = OpticsModes.projection(i), layout = OpticsModes.layout(i);
            check(OpticsModes.index(projection, layout) == i, "option " + (i + 1) + " round trip");
            check(VideoProjection.valid(projection), "option " + (i + 1) + " is a valid saved projection");
            VideoProjection.Selection selection = VideoProjection.resolve(projection, layout, 0, -1, "clip.mp4", 3840, 1080, 1f);
            check(selection.projection == projection && selection.layout == layout, "option " + (i + 1) + " resolves unchanged");
        }
        int[] flat = {0, 2, 4, 8, 9};
        for (int i : flat) check(VideoProjection.isFlat(OpticsModes.projection(i)), "option " + (i + 1) + " is a flat screen");
        check(VideoProjection.isHeadLocked(OpticsModes.projection(0)), "Desactivar follows the view");
        check(!VideoProjection.isHeadLocked(OpticsModes.projection(2)) && !VideoProjection.isHeadLocked(OpticsModes.projection(4)), "3D flat screens stay in the room");
        check(!VideoProjection.isHeadLocked(OpticsModes.projection(8)) && VideoProjection.isCinema(OpticsModes.projection(8)), "Modo cine is fixed in the room");
        check(VideoProjection.isHeadLocked(OpticsModes.projection(9)) && VideoProjection.isCinema(OpticsModes.projection(9)), "Modo cine (posición fija) follows the view");
        check(OpticsModes.index(180, -1) == -1 && OpticsModes.index(0, -1) == -1, "auto choices are not menu options");
        // A flat screen saved as mono must stay mono, even for a stereo-looking file name.
        check(VideoProjection.resolve(VideoProjection.FLAT_HEAD, -1, 0, -1, "clip_SBS.mp4", 3840, 1080, 1f).layout == 2, "flat 2D stays mono");
        check(VideoProjection.resolve(VideoProjection.FLAT_WORLD, -1, 0, -1, "clip_TB.mp4", 1920, 2160, 1f).layout == 1, "flat 3D auto layout from name");
        near(OpticsModes.screenAspect(0, 3840, 1080), 16 / 9.0, 1e-4, "full SBS eye aspect");
        near(OpticsModes.screenAspect(0, 1920, 1080), 16 / 9.0, 1e-4, "half SBS shown at frame shape");
        near(OpticsModes.screenAspect(1, 1920, 2160), 16 / 9.0, 1e-4, "full TB eye aspect");
        near(OpticsModes.screenAspect(1, 1920, 1080), 16 / 9.0, 1e-4, "half TB shown at frame shape");
        near(OpticsModes.screenAspect(2, 1080, 1920), 9 / 16.0, 1e-4, "portrait mono");
        float[] screen = OpticsModes.screen(VideoProjection.FLAT_HEAD, 2, 1920, 1080);
        near(screen[2], 2.5, 1e-6, "flat screen distance");
        near(screen[0] / screen[1], 16 / 9.0, 1e-3, "flat screen keeps the video shape");
        float[] portrait = OpticsModes.screen(VideoProjection.FLAT_HEAD, 2, 1080, 1920);
        check(portrait[1] <= 2.5 * Math.tan(Math.toRadians(24)) + 1e-4, "portrait video height is limited");
        float[] cinema = OpticsModes.screen(VideoProjection.CINEMA_WORLD, 2, 1920, 1080);
        check(cinema[3] == 1f && cinema[2] == 3f && cinema[0] > screen[0], "cinema is larger, curved, 3 m away");
        for (int language : new int[]{AppText.ZH, AppText.EN, AppText.ES}) {
            AppText.setLanguage(language);
            for (int i : flat) check(!VideoProjection.label(OpticsModes.projection(i)).isEmpty(), "flat labels exist");
        }
        System.out.println("PASS: " + checks + " optics mode / flat screen checks");
    }
}
