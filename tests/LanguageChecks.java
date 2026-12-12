import dev.astriavr.player.AppText;
import dev.astriavr.player.VideoProjection;
import java.util.*;
import java.util.regex.*;

public class LanguageChecks {
    private static int checks;
    private static void check(boolean condition, String message) {
        checks++;
        if (!condition) throw new AssertionError(message);
    }
    private static List<String> tokens(String text, String regex) {
        List<String> result = new ArrayList<>();
        Matcher matcher = Pattern.compile(regex).matcher(text);
        while (matcher.find()) result.add(matcher.group());
        Collections.sort(result);
        return result;
    }
    public static void main(String[] args) {
        check(AppText.isSpanish(), "Initial catalog language is Spanish");
        Object[] values = {"片名 $1 \\ {1}.mp4", "720", "30", "4", "5", "6", "7", "8", "9"};
        for (AppText key : AppText.values()) {
            AppText.setLanguage(AppText.ZH); String zh = key.text();
            AppText.setLanguage(AppText.EN); String en = key.text();
            AppText.setLanguage(AppText.ES); String es = key.text();
            check(!zh.isBlank() && !en.isBlank() && !es.isBlank(), key + " must have all three translations");
            check(!Pattern.compile("[\\p{IsHan}]").matcher(en).find(), key + " contains untranslated Chinese");
            check(!Pattern.compile("[\\p{IsHan}]").matcher(es).find(), key + " (Spanish) contains Chinese");
            check(tokens(zh, "\\{\\d+\\}").equals(tokens(en, "\\{\\d+\\}")), key + " argument mismatch");
            check(tokens(zh, "\\{\\d+\\}").equals(tokens(es, "\\{\\d+\\}")), key + " Spanish argument mismatch");
            check(tokens(zh, "%[.0-9]*[dfs]").equals(tokens(en, "%[.0-9]*[dfs]")), key + " format mismatch");
            check(tokens(zh, "%[.0-9]*[dfs]").equals(tokens(es, "%[.0-9]*[dfs]")), key + " Spanish format mismatch");
            for (int language : new int[]{AppText.ZH, AppText.EN, AppText.ES}) {
                AppText.setLanguage(language);
                String result = key.text(values);
                if (key.text().contains("{0}"))
                    check(result.contains(values[0].toString()), key + " must not re-parse or translate inserted filenames");
            }
        }
        AppText.setLanguage(AppText.ES);
        check(AppText.SPEED_X.text(0.25f).equals("Velocidad 0,25x"), "Spanish decimals use a comma");
        AppText.setLanguage(AppText.EN);
        check(AppText.SPEED_X.text(0.25f).equals("Speed 0.25x"), "English decimals use a dot");
        for (int language : new int[]{AppText.ZH, AppText.EN, AppText.ES}) {
            AppText.setLanguage(language);
            boolean english = language == AppText.EN;
            check(VideoProjection.namedProjection("双鱼眼180.mp4") == VideoProjection.STEREO_FISHEYE_180,
                "Chinese filename detection must be independent of UI language");
            check(VideoProjection.namedProjection("VR360_TB.mp4") == 360, "English filename detection");
            check(VideoProjection.isVrVideo("recording.mp4", false, -1, 3840, 1920, 1), "Untagged 2:1 VR detection is language independent");
            check(VideoProjection.namedProjection("clip_VR180SBS.mp4") == 180, "Compact filename detection is language independent");
            check(VideoProjection.label(180).equals(language == AppText.EN ? "EQ 180°" : language == AppText.ES ? "Equirrectangular 180°" : "等距柱状 180°"), "Projection labels");
        }
        AppText.setLanguage(AppText.ZH);
        check(AppText.SETTINGS.text().equals("设置"), "Switch back to Chinese");
        AppText.setLanguage(AppText.ES);
        check(AppText.SETTINGS.text().equals("Ajustes"), "Spanish settings label");
        System.out.println("PASS: " + checks + " trilingual catalog / placeholder / filename checks; " + AppText.values().length + " entries");
    }
}
