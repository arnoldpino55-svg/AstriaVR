package dev.astriavr.player;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import dev.astriavr.player.GamepadState.Action;

/**
 * Which controller button runs which action. A ready-made profile (built around the physical
 * MOCUTE-052F buttons) is the starting point; the user's per-button changes sit on top of it and
 * any button the user did not touch keeps the profile's action. Buttons are Android key codes;
 * joystick / hat directions arrive as D-pad codes and analog triggers as L2 / R2.
 */
public final class ControllerMapping {
    public static final int KEY_BACK = 4, DPAD_UP = 19, DPAD_DOWN = 20, DPAD_LEFT = 21, DPAD_RIGHT = 22,
        DPAD_CENTER = 23, VOLUME_UP = 24, VOLUME_DOWN = 25, ENTER = 66, KEY_MENU = 82,
        MEDIA_PLAY_PAUSE = 85, MEDIA_NEXT = 87, MEDIA_PREVIOUS = 88, MEDIA_REWIND = 89, MEDIA_FAST_FORWARD = 90,
        BUTTON_A = 96, BUTTON_B = 97, BUTTON_C = 98, BUTTON_X = 99, BUTTON_Y = 100, BUTTON_Z = 101,
        BUTTON_L1 = 102, BUTTON_R1 = 103, BUTTON_L2 = 104, BUTTON_R2 = 105, BUTTON_THUMBL = 106,
        BUTTON_THUMBR = 107, BUTTON_START = 108, BUTTON_SELECT = 109, BUTTON_MODE = 110,
        MEDIA_PLAY = 126, MEDIA_PAUSE = 127;

    /**
     * The physical MOCUTE-052F controls (A, B, X, Y, Menu "@", front OK trigger, Back/Power,
     * one analog joystick, KEY/GAME switch) and the key codes each one can send. GAME codes
     * follow Android's standard gamepad layout; the trigger and Menu codes vary by firmware, so
     * every plausible code is listed. KEY codes are the media / volume keys of music mode.
     */
    public enum Physical {
        JOY_LEFT(new int[]{DPAD_LEFT}, new int[]{MEDIA_REWIND}),
        JOY_RIGHT(new int[]{DPAD_RIGHT}, new int[]{MEDIA_FAST_FORWARD}),
        JOY_UP(new int[]{DPAD_UP}, new int[]{MEDIA_NEXT}),
        JOY_DOWN(new int[]{DPAD_DOWN}, new int[]{MEDIA_PREVIOUS}),
        TRIGGER(new int[]{BUTTON_R1, BUTTON_R2, BUTTON_L1, BUTTON_L2}, new int[]{MEDIA_PLAY_PAUSE, MEDIA_PLAY, MEDIA_PAUSE, DPAD_CENTER}),
        A(new int[]{BUTTON_A}, new int[]{VOLUME_DOWN}),
        B(new int[]{BUTTON_B}, new int[]{ENTER}),
        X(new int[]{BUTTON_X}, new int[]{VOLUME_UP}),
        Y(new int[]{BUTTON_Y}, new int[]{KEY_MENU}),
        MENU(new int[]{BUTTON_START, KEY_MENU, BUTTON_SELECT}, new int[]{}),
        BACK(new int[]{KEY_BACK, BUTTON_MODE}, new int[]{KEY_BACK});
        final int[] game, key;
        Physical(int[] game, int[] key) { this.game = game; this.key = key; }
        public int[] codes(boolean keyMode) { return keyMode ? key : game; }
        public String label(boolean keyMode) {
            switch (this) {
                case JOY_LEFT: return keyMode ? AppText.PHYS_JOYSTICK.text("(" + buttonName(MEDIA_REWIND, null) + ")") : AppText.PHYS_JOYSTICK.text("←");
                case JOY_RIGHT: return keyMode ? AppText.PHYS_JOYSTICK.text("(" + buttonName(MEDIA_FAST_FORWARD, null) + ")") : AppText.PHYS_JOYSTICK.text("→");
                case JOY_UP: return keyMode ? AppText.PHYS_JOYSTICK.text("(" + buttonName(MEDIA_NEXT, null) + ")") : AppText.PHYS_JOYSTICK.text("↑");
                case JOY_DOWN: return keyMode ? AppText.PHYS_JOYSTICK.text("(" + buttonName(MEDIA_PREVIOUS, null) + ")") : AppText.PHYS_JOYSTICK.text("↓");
                case TRIGGER: return AppText.PHYS_TRIGGER.text();
                case MENU: return AppText.PHYS_MENU.text();
                case BACK: return AppText.PHYS_BACK.text();
                default: return AppText.BUTTON_NAME.text(name());
            }
        }
    }

    /** Ready-made profiles. Order of actions: Physical order (joy ← → ↑ ↓, trigger, A, B, X, Y, menu, back). */
    public enum Profile {
        CINEMA(AppText.PROFILE_CINEMA, AppText.PROFILE_CINEMA_DESC, false, false,
            Action.SEEK_BACK, Action.SEEK_FORWARD, Action.VOLUME_UP, Action.VOLUME_DOWN, Action.PLAY_PAUSE,
            Action.RECENTER, Action.TOGGLE_CONTROLS, Action.SPEED_MENU, Action.OPTICS_MENU, Action.OPEN_PLAYLIST, Action.BACK),
        ONE_HAND(AppText.PROFILE_ONE_HAND, AppText.PROFILE_ONE_HAND_DESC, false, false,
            Action.SEEK_BACK, Action.SEEK_FORWARD, Action.NEXT_VIDEO, Action.PREVIOUS_VIDEO, Action.PLAY_PAUSE,
            Action.SPEED_UP, Action.SPEED_DOWN, Action.RECENTER, Action.TOGGLE_CONTROLS, Action.OPEN_SETTINGS, Action.BACK),
        CLASSIC(AppText.PROFILE_CLASSIC, AppText.PROFILE_CLASSIC_DESC, false, true,
            Action.SEEK_BACK, Action.SEEK_FORWARD, Action.FOV_DOWN, Action.FOV_UP, Action.PLAY_PAUSE,
            Action.RECENTER, Action.TOGGLE_GYRO, Action.IPD_DOWN, Action.IPD_UP, Action.OPEN_PLAYLIST, Action.BACK),
        MOCUTE_VR(AppText.PROFILE_MOCUTE_VR, AppText.PROFILE_MOCUTE_VR_DESC, true, false,
            Action.SEEK_BACK, Action.SEEK_FORWARD, Action.NEXT_VIDEO, Action.PREVIOUS_VIDEO, Action.PLAY_PAUSE,
            Action.VOLUME_DOWN, Action.TOGGLE_CONTROLS, Action.VOLUME_UP, Action.OPTICS_MENU, null, Action.BACK),
        IMAGE(AppText.PROFILE_IMAGE, AppText.PROFILE_IMAGE_DESC, false, false,
            Action.IPD_DOWN, Action.IPD_UP, Action.FOV_DOWN, Action.FOV_UP, Action.PLAY_PAUSE,
            Action.RECENTER, Action.OPTICS_MENU, Action.SPEED_DOWN, Action.SPEED_UP, Action.OPEN_SETTINGS, Action.BACK);

        public final AppText title, description;
        public final boolean keyMode, stickLooks;
        private final Action[] actions;
        Profile(AppText title, AppText description, boolean keyMode, boolean stickLooks, Action... actions) {
            this.title = title; this.description = description; this.keyMode = keyMode; this.stickLooks = stickLooks;
            this.actions = actions;
        }
        public Action action(Physical physical) { return actions[physical.ordinal()]; }
        public String modeText() { return keyMode ? AppText.MODE_KEY.text() : AppText.MODE_GAME.text(); }
        /** Key code -> action. Every code a physical control can send gets that control's action. */
        Map<Integer, Action> table() {
            LinkedHashMap<Integer, Action> map = new LinkedHashMap<>();
            for (Physical physical : Physical.values()) {
                Action action = action(physical);
                if (action != null) for (int code : physical.codes(keyMode)) map.put(code, action);
            }
            return map;
        }
    }

    /** Best fit for the MOCUTE-052F with its switch on GAME: trigger pauses, joystick seeks, head looks. */
    public static final Profile DEFAULT_PROFILE = Profile.CINEMA;

    private Profile profile = DEFAULT_PROFILE;
    /** User changes: key code -> action, or null when the user removed what the profile gave it. */
    private final LinkedHashMap<Integer, Action> overrides = new LinkedHashMap<>();
    private Boolean stickLooksOverride;
    private Map<Integer, Action> effective;

    public static Action[] actions() { return Action.values(); }
    public Profile profile() { return profile; }
    public boolean isCustomized() { return !overrides.isEmpty() || stickLooksOverride != null; }

    public void selectProfile(Profile chosen) {
        profile = chosen == null ? DEFAULT_PROFILE : chosen;
        overrides.clear(); stickLooksOverride = null; effective = null;
    }

    /** "Restaurar valores de fábrica": back to the default profile with no changes. */
    public void reset() { selectProfile(DEFAULT_PROFILE); }

    public boolean stickLooks() { return stickLooksOverride != null ? stickLooksOverride : profile.stickLooks; }
    public void setStickLooks(boolean looks) { stickLooksOverride = looks == profile.stickLooks ? null : looks; }

    public Action actionFor(int button) { return table().get(button); }
    public boolean isMapped(int button) { return table().get(button) != null; }

    /** What the physical control does now (its first code that has an action, else its first code). */
    public Action actionFor(Physical physical) {
        for (int code : physical.codes(profile.keyMode)) { Action action = actionFor(code); if (action != null) return action; }
        return null;
    }

    public List<Integer> buttonsFor(Action action) {
        List<Integer> result = new ArrayList<>();
        for (Map.Entry<Integer, Action> entry : table().entrySet())
            if (entry.getValue() == action) result.add(entry.getKey());
        return result;
    }

    /** Gives the button to this action (the action keeps its other buttons). Returns the action that had it, or null. */
    public Action assign(Action action, int button) {
        if (action == null || button <= 0) return null;
        Action previous = actionFor(button);
        overrides.put(button, action);
        effective = null;
        return previous == action ? null : previous;
    }

    /** Removes every button from the action. */
    public void clear(Action action) {
        for (int button : buttonsFor(action)) overrides.put(button, null);
        effective = null;
    }

    private Map<Integer, Action> table() {
        if (effective != null) return effective;
        Map<Integer, Action> map = new LinkedHashMap<>(profile.table());
        for (Map.Entry<Integer, Action> entry : overrides.entrySet()) {
            if (entry.getValue() == null) map.remove(entry.getKey());
            else map.put(entry.getKey(), entry.getValue());
        }
        return effective = map;
    }

    /** "v2;profile=CINEMA;stick=1;96=RECENTER;97=-" (- = removed). Unknown names are ignored. */
    public String serialize() {
        StringBuilder text = new StringBuilder("v2;profile=").append(profile.name());
        if (stickLooksOverride != null) text.append(";stick=").append(stickLooksOverride ? 1 : 0);
        for (Map.Entry<Integer, Action> entry : overrides.entrySet())
            text.append(';').append(entry.getKey()).append('=').append(entry.getValue() == null ? "-" : entry.getValue().name());
        return text.toString();
    }

    public static ControllerMapping parse(String text) {
        ControllerMapping mapping = new ControllerMapping();
        if (text == null || !text.startsWith("v2;")) return mapping;
        for (String pair : text.substring(3).split(";")) {
            int split = pair.indexOf('=');
            if (split <= 0) continue;
            String key = pair.substring(0, split).trim(), value = pair.substring(split + 1).trim();
            try {
                if (key.equals("profile")) mapping.profile = Profile.valueOf(value);
                else if (key.equals("stick")) mapping.stickLooksOverride = value.equals("1");
                else {
                    int button = Integer.parseInt(key);
                    if (button <= 0) continue;
                    mapping.overrides.put(button, value.equals("-") ? null : Action.valueOf(value));
                }
            } catch (IllegalArgumentException ignored) { }
        }
        if (mapping.stickLooksOverride != null && mapping.stickLooksOverride == mapping.profile.stickLooks) mapping.stickLooksOverride = null;
        mapping.effective = null;
        return mapping;
    }

    /** Readable button name; fallback is Android's own name for codes this table doesn't know. */
    public static String buttonName(int button, String fallback) {
        switch (button) {
            case DPAD_UP: return AppText.DPAD_UP_NAME.text();
            case DPAD_DOWN: return AppText.DPAD_DOWN_NAME.text();
            case DPAD_LEFT: return AppText.DPAD_LEFT_NAME.text();
            case DPAD_RIGHT: return AppText.DPAD_RIGHT_NAME.text();
            case DPAD_CENTER: return AppText.DPAD_CENTER_NAME.text();
            case BUTTON_A: return AppText.BUTTON_NAME.text("A");
            case BUTTON_B: return AppText.BUTTON_NAME.text("B");
            case BUTTON_C: return AppText.BUTTON_NAME.text("C");
            case BUTTON_X: return AppText.BUTTON_NAME.text("X");
            case BUTTON_Y: return AppText.BUTTON_NAME.text("Y");
            case BUTTON_Z: return AppText.BUTTON_NAME.text("Z");
            case BUTTON_L1: return "L1";
            case BUTTON_R1: return "R1";
            case BUTTON_L2: return "L2";
            case BUTTON_R2: return "R2";
            case BUTTON_THUMBL: return AppText.STICK_PRESS_NAME.text("L3");
            case BUTTON_THUMBR: return AppText.STICK_PRESS_NAME.text("R3");
            case BUTTON_START: return "Start";
            case BUTTON_SELECT: return "Select";
            case BUTTON_MODE: return "Mode / Home";
            case KEY_BACK: return AppText.KEY_BACK_NAME.text();
            case KEY_MENU: return AppText.KEY_MENU_NAME.text();
            case VOLUME_UP: return AppText.KEY_VOLUME_UP_NAME.text();
            case VOLUME_DOWN: return AppText.KEY_VOLUME_DOWN_NAME.text();
            case MEDIA_PLAY_PAUSE: return AppText.KEY_PLAY_PAUSE_NAME.text();
            case MEDIA_PLAY: return AppText.KEY_PLAY_NAME.text();
            case MEDIA_PAUSE: return AppText.KEY_PAUSE_NAME.text();
            case MEDIA_NEXT: return AppText.KEY_NEXT_NAME.text();
            case MEDIA_PREVIOUS: return AppText.KEY_PREVIOUS_NAME.text();
            case MEDIA_FAST_FORWARD: return AppText.KEY_FAST_FORWARD_NAME.text();
            case MEDIA_REWIND: return AppText.KEY_REWIND_NAME.text();
            case ENTER: return "Enter / OK";
            default: return fallback == null || fallback.isEmpty() ? String.valueOf(button) : fallback;
        }
    }

    public static String actionName(Action action) {
        if (action == null) return AppText.NOTHING_ASSIGNED.text();
        switch (action) {
            case SEEK_BACK: return AppText.ACTION_SEEK_BACK.text();
            case SEEK_FORWARD: return AppText.ACTION_SEEK_FORWARD.text();
            case PLAY_PAUSE: return AppText.ACTION_PLAY_PAUSE.text();
            case RECENTER: return AppText.RECENTER.text();
            case TOGGLE_GYRO: return AppText.ACTION_TOGGLE_GYRO.text();
            case SPEED_DOWN: return AppText.ACTION_SPEED_DOWN.text();
            case SPEED_UP: return AppText.ACTION_SPEED_UP.text();
            case VOLUME_DOWN: return AppText.ACTION_VOLUME_DOWN.text();
            case VOLUME_UP: return AppText.ACTION_VOLUME_UP.text();
            case FOV_DOWN: return AppText.ACTION_FOV_DOWN.text();
            case FOV_UP: return AppText.ACTION_FOV_UP.text();
            case IPD_DOWN: return AppText.ACTION_IPD_DOWN.text();
            case IPD_UP: return AppText.ACTION_IPD_UP.text();
            case SPEED_RESET: return AppText.ACTION_SPEED_RESET.text();
            case TOGGLE_CONTROLS: return AppText.ACTION_TOGGLE_CONTROLS.text();
            case SPEED_MENU: return AppText.ACTION_SPEED_MENU.text();
            case OPTICS_MENU: return AppText.ACTION_OPTICS_MENU.text();
            case NEXT_VIDEO: return AppText.ACTION_NEXT_VIDEO.text();
            case PREVIOUS_VIDEO: return AppText.ACTION_PREVIOUS_VIDEO.text();
            case OPEN_PLAYLIST: return AppText.ACTION_OPEN_PLAYLIST.text();
            case OPEN_SETTINGS: return AppText.ACTION_OPEN_SETTINGS.text();
            case BACK: return AppText.ACTION_BACK.text();
            case TOGGLE_VIEW_MODE: return AppText.ACTION_TOGGLE_VIEW_MODE.text();
            case CONTROLLER_SETUP: return AppText.CONTROLLER_SETUP.text();
            default: return action.name();
        }
    }
}
