package dev.astriavr.player

import android.app.Activity
import android.graphics.Typeface
import android.util.TypedValue
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import dev.astriavr.player.GamepadState.Action as PadAction

/**
 * "Configurar control": pick a ready-made profile, see what each MOCUTE-052F button does, test any
 * button, and reassign single actions (tap an action, then press the new button).
 */
class ControllerSetupDialog(
    private val host: Activity,
    private val mapping: ControllerMapping,
    private val onChanged: (profileChanged: Boolean) -> Unit,
    onRestore: () -> Unit,
    private val list: LinearLayout = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL },
) : SettingsDialog(host, AppText.CONTROLLER_SETUP.text(), list, listOf(
    Action(AppText.RESTORE_FACTORY.text(), accepted = onRestore),
    Action(AppText.CONTROLLER_DONE.text(), true))) {

    private var capturing: PadAction? = null
    private var swallowUp = 0
    private var lastMotion = 0
    private var status = AppText.TEST_HINT.text()
    private var statusView: TextView? = null
    private val rowViews = mutableMapOf<PadAction, Button>()

    init { render() }

    private fun dp(value: Int) = UiStyle.dp(host, value)
    private fun text(value: String, size: Float, color: Int = UiStyle.TEXT, bold: Boolean = false) =
        UiStyle.label(host, value, size, color, bold).apply { setLineSpacing(dp(2).toFloat(), 1f) }
    private fun section(title: String) = list.addView(text(title, 15f, UiStyle.ACCENT, true),
        LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14); bottomMargin = dp(6) })
    private fun button(value: String, color: Int = UiStyle.RAISED, click: () -> Unit) = Button(host).apply {
        text = value; isAllCaps = false; gravity = Gravity.START or Gravity.CENTER_VERTICAL
        setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f); setTextColor(UiStyle.TEXT)
        minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0
        setPadding(dp(12), dp(8), dp(12), dp(8))
        backgroundTintList = null; stateListAnimator = null; elevation = 0f
        background = UiStyle.ripple(host, color, 12)
        setOnClickListener { click() }
    }

    private fun render() {
        list.removeAllViews(); rowViews.clear()
        val profile = mapping.profile()
        section(AppText.CONTROLLER_PROFILE.text())
        for (option in ControllerMapping.Profile.values()) {
            val selected = option == profile
            val title = option.title.text() + if (option == ControllerMapping.DEFAULT_PROFILE) AppText.DEFAULT.text() else ""
            val label = (if (selected) "● " else "○ ") + title + "\n" + option.description.text() + "\n" + AppText.REQUIRED_MODE.text(option.modeText())
            list.addView(button(label, if (selected) UiStyle.LINE else UiStyle.RAISED) {
                mapping.selectProfile(option); onChanged(true)
                status = AppText.BUTTON_ASSIGNED.text(AppText.CONTROLLER_PROFILE.text(), option.title.text()); render()
            }.apply { if (selected) setTypeface(typeface, Typeface.BOLD) }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
        }
        if (mapping.isCustomized()) list.addView(text(AppText.PROFILE_CUSTOMIZED.text(profile.title.text()), 12f, UiStyle.MUTED))

        section(AppText.WHAT_EACH_BUTTON_DOES.text())
        list.addView(text(AppText.REQUIRED_MODE.text(profile.modeText()), 12f, UiStyle.MUTED))
        val keyMode = profile.keyMode
        if (!keyMode) list.addView(button(AppText.JOYSTICK_ROLE.text(
                if (mapping.stickLooks()) AppText.JOYSTICK_LOOKS.text() else AppText.JOYSTICK_BUTTONS.text())) {
            mapping.setStickLooks(!mapping.stickLooks()); onChanged(false); render()
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6); bottomMargin = dp(4) })
        for (physical in ControllerMapping.Physical.values()) {
            val joystick = physical.ordinal <= ControllerMapping.Physical.JOY_DOWN.ordinal
            val value = if (joystick && !keyMode && mapping.stickLooks()) AppText.JOYSTICK_LOOKS.text()
                else if (physical.codes(keyMode).isEmpty()) "—"
                else ControllerMapping.actionName(mapping.actionFor(physical))
            val row = LinearLayout(host).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            row.addView(text(physical.label(keyMode), 13f, UiStyle.MUTED), LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(text(value, 13f, UiStyle.TEXT, true), LinearLayout.LayoutParams(0, -2, 1.2f))
            list.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(3) })
        }

        section(AppText.TEST_CONTROLLER.text())
        statusView = text(status, 13f, UiStyle.TEXT, true).apply {
            background = UiStyle.shape(host, UiStyle.SURFACE, 12); setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        list.addView(statusView, LinearLayout.LayoutParams(-1, -2))
        list.addView(text(AppText.MOCUTE_HINT.text(), 11f, UiStyle.MUTED), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })

        section(AppText.ALL_ACTIONS.text())
        for (action in ControllerMapping.actions()) {
            val row = LinearLayout(host).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val main = button(rowText(action)) { startCapture(action) }
            rowViews[action] = main
            row.addView(main, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(button(AppText.CLEAR_MAPPING.text()) {
                mapping.clear(action); onChanged(false); capturing = null; render()
            }.apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(dp(78), -1).apply { marginStart = dp(6) })
            list.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
        }
    }

    private fun rowText(action: PadAction): String {
        if (capturing == action) return AppText.PRESS_BUTTON_FOR.text(ControllerMapping.actionName(action)) + " …"
        val buttons = mapping.buttonsFor(action)
        val names = if (buttons.isEmpty()) AppText.NO_BUTTON.text()
            else buttons.joinToString(", ") { ControllerMapping.buttonName(it, null) }
        return ControllerMapping.actionName(action) + "\n" + names
    }

    private fun startCapture(action: PadAction) {
        val previous = capturing
        capturing = if (previous == action) null else action
        previous?.let { rowViews[it]?.text = rowText(it) }
        rowViews[action]?.text = rowText(action)
        setStatus(if (capturing != null) AppText.PRESS_BUTTON_FOR.text(ControllerMapping.actionName(action)) else AppText.TEST_HINT.text())
    }

    private fun setStatus(value: String) { status = value; statusView?.text = value }

    private fun describe(code: Int, fallback: String?): String = AppText.TEST_RESULT.text(
        ControllerMapping.buttonName(code, fallback), code, ControllerMapping.actionName(mapping.actionFor(code)))

    private fun capture(target: PadAction, code: Int, fallback: String?) {
        val name = ControllerMapping.buttonName(code, fallback)
        val previous = mapping.assign(target, code)
        capturing = null
        status = if (previous != null) AppText.BUTTON_MOVED.text(name, ControllerMapping.actionName(previous), ControllerMapping.actionName(target))
            else AppText.BUTTON_ASSIGNED.text(name, ControllerMapping.actionName(target))
        onChanged(false)
        render()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        if (code == KeyEvent.KEYCODE_HOME || code == KeyEvent.KEYCODE_POWER || code == KeyEvent.KEYCODE_UNKNOWN) return super.dispatchKeyEvent(event)
        val fallback = KeyEvent.keyCodeToString(code).removePrefix("KEYCODE_")
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            val target = capturing
            if (target != null) { swallowUp = code; capture(target, code, fallback); return true }
            setStatus(describe(code, fallback))
        }
        if (capturing != null) return true
        if (event.action == KeyEvent.ACTION_UP && swallowUp == code) { swallowUp = 0; return true }
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (!event.isFromSource(InputDevice.SOURCE_JOYSTICK)) return super.dispatchGenericMotionEvent(event)
        val code = GamepadInput.motionCode(event)
        if (code != lastMotion) {
            lastMotion = code
            if (code != 0) {
                val target = capturing
                if (target != null) capture(target, code, null) else setStatus(describe(code, null))
            }
        }
        return true
    }

}
