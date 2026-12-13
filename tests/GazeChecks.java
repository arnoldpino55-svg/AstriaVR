import dev.astriavr.player.GazeClick;

public class GazeChecks {
    private static int checks;
    private static void check(boolean ok, String name) { checks++; if (!ok) throw new AssertionError(name); }
    public static void main(String[] args) {
        GazeClick g = new GazeClick(1500);
        check(g.update(3, 0) == -1, "first hover starts timer");
        check(g.update(3, 1000) == -1, "not yet");
        check(Math.abs(g.progress(750) - .5f) < .001f, "half ring");
        check(g.update(3, 1500) == 3, "click at dwell");
        check(g.update(3, 4000) == -1, "only once while staying");
        check(g.progress(4000) == 0f, "ring empty after click");
        check(g.update(-1, 4100) == -1, "leave");
        check(g.update(3, 4200) == -1, "re-enter restarts");
        check(g.update(3, 5700) == 3, "clicks again after leaving");
        check(g.update(5, 5800) == -1 && g.update(4, 7000) == -1, "switching targets resets");
        g.setDwell(0);
        check(g.update(4, 99999) == -1 && g.progress(99999) == 0f, "off never clicks");
        check(GazeClick.nextDwell(1000) == 1500 && GazeClick.nextDwell(1500) == 2000 && GazeClick.nextDwell(2000) == 0
            && GazeClick.nextDwell(0) == 1000 && GazeClick.nextDwell(777) == 1500, "dwell cycle");
        GazeClick.TiltBack t = new GazeClick.TiltBack();
        check(!t.update(80, 0), "starts timing");
        check(!t.update(80, 200), "hold");
        check(t.update(85, 400), "back after hold");
        check(!t.update(85, 2000), "once while up");
        check(!t.update(60, 2100) && !t.update(85, 2200) && !t.update(85, 3000), "no re-arm above 45");
        check(!t.update(10, 3100) && !t.update(80, 3200) && t.update(80, 3600), "re-armed after lowering");
        check(!t.update(20, 3700) && !t.update(75, 3800) && !t.update(65, 4000) && !t.update(75, 4100) && t.update(75, 4500), "dip resets hold");
        t.disarm();
        check(!t.update(80, 5000) && !t.update(80, 6000), "disarmed");
        check(!t.update(Float.NaN, 6100), "NaN safe");
        System.out.println("PASS: " + checks + " gaze click / tilt back checks");
    }
}
