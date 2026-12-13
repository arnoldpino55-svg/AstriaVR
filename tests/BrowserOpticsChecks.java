import dev.astriavr.player.BrowserOptics;
import dev.astriavr.player.OpticsModes;
import dev.astriavr.player.VideoProjection;

public class BrowserOpticsChecks {
    private static int checks;
    private static void expect(int projection, int layout, String name, String... texts) {
        checks++;
        int[] got = BrowserOptics.pick(texts);
        if (got[0] != projection || got[1] != layout)
            throw new AssertionError(name + ": got " + got[0] + "/" + got[1] + " expected " + projection + "/" + layout);
    }
    public static void main(String[] args) {
        int cinema = VideoProjection.CINEMA_WORLD, flat = VideoProjection.FLAT_WORLD;
        expect(180, 0, "180 LR", "https://cdn.example.com/v/clip_180_LR.mp4");
        expect(180, 0, "180 sbs", "https://x.example/stream/master.m3u8", "My trip 180 SBS");
        expect(180, 0, "_3dh 180", "video_180x180_3dh.mp4");
        expect(180, 0, "vr180 alone", "https://x.example/vr180/demo.mp4");
        expect(180, 1, "180 TB", "demo_180_TB.mp4");
        expect(360, 1, "360 TB", "city_360_TB.mp4");
        expect(360, 1, "360 OU", "https://x.example/360/ou/index.m3u8");
        expect(360, 2, "360 mono", "beach-360.mp4");
        expect(360, 2, "360 title", "https://x.example/a.mp4", "Paseo 360 por Santiago");
        expect(flat, 0, "SBS 3D flat", "movie.SBS.mp4");
        expect(flat, 0, "3D flat", "Película 3D", "https://x.example/p.mp4");
        expect(flat, 1, "TB flat", "movie_tb.mkv");
        expect(cinema, 2, "plain", "https://x.example/video/1080p/clip.mp4", "Un video normal");
        expect(cinema, 2, "1080 is not 180", "clip_1080.mp4");
        expect(cinema, 2, "3600 is not 360", "file3600.mp4");
        expect(cinema, 2, "nulls", (String) null);
        expect(VideoProjection.STEREO_FISHEYE_180, 0, "fisheye", "clip_fisheye190.mp4");
        // Map to the menu numbers where one exists.
        checks++; if (OpticsModes.index(cinema, 2) != 8) throw new AssertionError("cinema is mode 9");
        checks++; if (OpticsModes.index(flat, 0) != 2) throw new AssertionError("flat SBS is mode 3");
        checks++; if (OpticsModes.index(180, 0) != 3) throw new AssertionError("180 SBS is mode 4");
        checks++; if (OpticsModes.index(360, 2) != 1) throw new AssertionError("360 is mode 2");
        for (int[] c : BrowserOptics.CHOICES) { checks++; if (!VideoProjection.valid(c[0])) throw new AssertionError("valid " + c[0]); }
        checks++; if (BrowserOptics.choiceIndex(360, 1) != 6 || BrowserOptics.choiceIndex(1, 1) != -1) throw new AssertionError("choiceIndex");
        System.out.println("PASS: " + checks + " browser optic heuristic checks");
    }
}
