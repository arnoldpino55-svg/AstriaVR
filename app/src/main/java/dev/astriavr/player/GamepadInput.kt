package dev.astriavr.player

import android.content.Context
import android.hardware.input.InputManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Choreographer
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import kotlin.math.abs
import kotlin.math.max

/**
 * Android's standard gamepad mapping, routed through the user's ControllerMapping. Joystick / hat
 * directions and analog triggers become the same D-pad / L2 / R2 codes as digital buttons, so one
 * table decides what every input does. No pairing SDK or Bluetooth permissions needed.
 */
class GamepadInput(
    context: Context,
    private val onAction: (GamepadState.Action, Boolean) -> Unit,
    private val onLook: (Float, Float) -> Unit,
    private val onAdjust: (Int, Float, Float) -> Unit,
    private val getSpeedIndex: () -> Int,
    private val onConnectionChanged: () -> Unit,
    private val mapping: () -> ControllerMapping,
) : InputManager.InputDeviceListener, Choreographer.FrameCallback {
    private val inputManager = context.getSystemService(Context.INPUT_SERVICE) as InputManager
    private val choreographer = Choreographer.getInstance()
    private val states = mutableMapOf<Int, GamepadState>()
    /** Per device: which virtual key each analog input (hat X/Y, stick, triggers) is holding. */
    private val virtualHeld = mutableMapOf<Int, IntArray>()
    private val actions = GamepadState.Action.values()
    private var active = false
    private var stickDevice: Int? = null
    private var scheduled = false
    private var previousFrame = 0L

    fun hasConnectedController(): Boolean = inputManager.inputDeviceIds.any { id ->
        inputManager.getInputDevice(id)?.let {
            it.supportsSource(InputDevice.SOURCE_GAMEPAD) || it.supportsSource(InputDevice.SOURCE_JOYSTICK) || isMocute(it)
        } == true
    }

    fun start() {
        if (active) return
        active = true
        inputManager.registerInputDeviceListener(this, Handler(Looper.getMainLooper()))
    }

    fun stop() {
        if (!active) { clearInput(); return }
        active = false
        inputManager.unregisterInputDeviceListener(this)
        clearInput()
    }

    fun clearInput() {
        states.clear()
        virtualHeld.clear()
        stickDevice = null
        choreographer.removeFrameCallback(this)
        scheduled = false
        previousFrame = 0
    }

    /** True when this key, from this device, belongs to the controller table. */
    fun mapsKey(event: KeyEvent): Boolean = mapping().isMapped(event.keyCode) && acceptsDevice(event)

    fun handleKey(event: KeyEvent): Boolean {
        if (!active) return false
        val controller = isController(event)
        val action = mapping().actionFor(event.keyCode)
        if (action == null) {
            // Unmapped controller buttons stay inert instead of operating focused Android widgets.
            return controller && event.keyCode != KeyEvent.KEYCODE_BACK && isGamepadButton(event.keyCode)
        }
        if (!controller && !externalKeyboard(event)) return false
        if (event.action == KeyEvent.ACTION_DOWN || event.action == KeyEvent.ACTION_UP)
            press(event.deviceId, action, event.action == KeyEvent.ACTION_DOWN && !event.isCanceled, event.repeatCount > 0, event.eventTime)
        return true
    }

    private fun press(device: Int, action: GamepadState.Action, down: Boolean, repeated: Boolean, time: Long) {
        val state = states.getOrPut(device) { GamepadState() }
        fire(if (action == GamepadState.Action.SPEED_DOWN || action == GamepadState.Action.SPEED_UP)
            state.speedKey(action, down, repeated, getSpeedIndex(), time)
        else state.key(action, down, repeated))
        scheduleFrame()
    }

    /** Moves an analog slot to a new virtual key (0 = released), sending up/down through the table. */
    private fun virtual(device: Int, slot: Int, code: Int, time: Long) {
        val held = virtualHeld.getOrPut(device) { IntArray(SLOTS) }
        val old = held[slot]
        if (old == code) return
        held[slot] = code
        val table = mapping()
        if (old != 0) table.actionFor(old)?.let { press(device, it, false, false, time) }
        if (code != 0) table.actionFor(code)?.let { press(device, it, true, false, time) }
    }

    fun handleMotion(event: MotionEvent): Boolean {
        if (!active || !event.isFromSource(InputDevice.SOURCE_JOYSTICK)) return false
        if (event.actionMasked == MotionEvent.ACTION_CANCEL) { clearInput(); return true }
        if (event.actionMasked != MotionEvent.ACTION_MOVE) return false
        val device = event.device ?: return false
        val id = event.deviceId
        val time = event.eventTime
        val xRange = device.getMotionRange(MotionEvent.AXIS_X, event.source)
        val yRange = device.getMotionRange(MotionEvent.AXIS_Y, event.source)
        val hatRange = device.getMotionRange(MotionEvent.AXIS_HAT_X, event.source)
        val hatYRange = device.getMotionRange(MotionEvent.AXIS_HAT_Y, event.source)
        val rightAxisX = if (device.getMotionRange(MotionEvent.AXIS_Z, event.source) != null) MotionEvent.AXIS_Z else MotionEvent.AXIS_RX
        val rightAxisY = if (device.getMotionRange(MotionEvent.AXIS_RZ, event.source) != null) MotionEvent.AXIS_RZ else MotionEvent.AXIS_RY
        val rightRangeX = device.getMotionRange(rightAxisX, event.source)
        val rightRangeY = device.getMotionRange(rightAxisY, event.source)
        val leftTrigger = device.getMotionRange(MotionEvent.AXIS_LTRIGGER, event.source)
        val brake = device.getMotionRange(MotionEvent.AXIS_BRAKE, event.source)
        val rightTrigger = device.getMotionRange(MotionEvent.AXIS_RTRIGGER, event.source)
        val gas = device.getMotionRange(MotionEvent.AXIS_GAS, event.source)
        if (xRange == null && yRange == null && hatRange == null && hatYRange == null && rightRangeX == null &&
            rightRangeY == null && leftTrigger == null && brake == null && rightTrigger == null && gas == null) return false
        val state = states.getOrPut(id) { GamepadState() }
        val held = virtualHeld.getOrPut(id) { IntArray(SLOTS) }
        fun norm(axis: Int, range: InputDevice.MotionRange?, history: Int): Float {
            if (range == null || range.range <= 0f) return 0f
            val value = if (history < 0) event.getAxisValue(axis) else event.getHistoricalAxisValue(axis, history)
            return ((value - range.min) / range.range).coerceIn(0f, 1f)
        }
        fun trigger(slot: Int, code: Int, value: Float) {
            val down = if (held[slot] != 0) value > TRIGGER_RELEASE else value >= TRIGGER_PRESS
            virtual(id, slot, if (down) code else 0, time)
        }
        // Process history to keep quick press/release transitions in batched events.
        for (i in 0..event.historySize) {
            val at = if (i == event.historySize) -1 else i
            if (leftTrigger != null || brake != null)
                trigger(SLOT_LT, ControllerMapping.BUTTON_L2, max(norm(MotionEvent.AXIS_LTRIGGER, leftTrigger, at), norm(MotionEvent.AXIS_BRAKE, brake, at)))
            if (rightTrigger != null || gas != null)
                trigger(SLOT_RT, ControllerMapping.BUTTON_R2, max(norm(MotionEvent.AXIS_RTRIGGER, rightTrigger, at), norm(MotionEvent.AXIS_GAS, gas, at)))
            if (hatRange != null || hatYRange != null) {
                val hx = if (at < 0) event.getAxisValue(MotionEvent.AXIS_HAT_X) else event.getHistoricalAxisValue(MotionEvent.AXIS_HAT_X, at)
                val hy = if (at < 0) event.getAxisValue(MotionEvent.AXIS_HAT_Y) else event.getHistoricalAxisValue(MotionEvent.AXIS_HAT_Y, at)
                virtual(id, SLOT_HAT_X, if (hx < -.5f) ControllerMapping.DPAD_LEFT else if (hx > .5f) ControllerMapping.DPAD_RIGHT else 0, time)
                virtual(id, SLOT_HAT_Y, if (hy < -.5f) ControllerMapping.DPAD_UP else if (hy > .5f) ControllerMapping.DPAD_DOWN else 0, time)
            }
        }
        if (xRange != null || yRange != null) {
            val x = if (xRange != null) event.getAxisValue(MotionEvent.AXIS_X) else 0f
            val y = if (yRange != null) event.getAxisValue(MotionEvent.AXIS_Y) else 0f
            if (mapping().stickLooks()) {
                virtual(id, SLOT_STICK, 0, time)
                state.stick(x, y, max(xRange?.flat ?: 0f, yRange?.flat ?: 0f))
            } else {
                state.stick(0f, 0f, 0f)
                virtual(id, SLOT_STICK, stickDirection(held[SLOT_STICK], x, y), time)
            }
        }
        if (rightRangeX != null || rightRangeY != null)
            state.rightStick(if (rightRangeX != null) event.getAxisValue(rightAxisX) else 0f,
                if (rightRangeY != null) event.getAxisValue(rightAxisY) else 0f,
                max(rightRangeX?.flat ?: 0f, rightRangeY?.flat ?: 0f))
        if (state.isMoving()) stickDevice = id
        else if (stickDevice == id) stickDevice = null
        scheduleFrame()
        return true
    }

    override fun doFrame(frameTimeNanos: Long) {
        scheduled = false
        if (!active) return
        val seconds = ((frameTimeNanos - previousFrame) / 1_000_000_000f).coerceIn(0f, .05f)
        previousFrame = frameTimeNanos
        for (pad in states.values) fire(pad.repeatFov(seconds) or pad.repeatSeek(seconds) or pad.repeatTuning(seconds), false)
        val state = stickDevice?.let(states::get)
        // Rate control: full deflection = 90 degrees/second, independent of event or refresh rate.
        if (state != null && (state.stickX != 0f || state.stickY != 0f))
            onLook(state.stickX * 90f * seconds, -state.stickY * 90f * seconds)
        val volumeSteps = state?.volumeSteps(seconds) ?: 0
        if (state != null && (volumeSteps != 0 || state.rightX != 0f))
            onAdjust(volumeSteps, state.rightX, seconds)
        scheduleFrame(false)
    }

    private fun scheduleFrame(resetClock: Boolean = true) {
        if (!active || scheduled || (stickDevice == null && states.values.none { it.hasFovRepeat() || it.hasSeekRepeat() || it.hasTuningRepeat() })) return
        if (resetClock) previousFrame = System.nanoTime()
        scheduled = true
        choreographer.postFrameCallback(this)
    }

    private fun isController(event: KeyEvent): Boolean =
        event.isFromSource(InputDevice.SOURCE_GAMEPAD) || event.isFromSource(InputDevice.SOURCE_JOYSTICK) ||
            event.device?.let { it.supportsSource(InputDevice.SOURCE_GAMEPAD) || it.supportsSource(InputDevice.SOURCE_JOYSTICK) || isMocute(it) } == true

    /** KEY-mode controllers look like keyboards; accept their mapped keys, never the phone's own buttons. */
    private fun externalKeyboard(event: KeyEvent): Boolean {
        val device = event.device ?: return false
        if (device.isVirtual) return false
        return isMocute(device) || (Build.VERSION.SDK_INT >= 29 && device.isExternal)
    }

    private fun acceptsDevice(event: KeyEvent) = isController(event) || externalKeyboard(event)

    private fun fire(mask: Int, freshPress: Boolean = true) {
        if (mask == 0) return
        for (action in actions) if (mask and (1 shl action.ordinal) != 0) onAction(action, freshPress)
    }

    override fun onInputDeviceAdded(deviceId: Int) { onConnectionChanged() }
    override fun onInputDeviceChanged(deviceId: Int) { onInputDeviceRemoved(deviceId) }
    override fun onInputDeviceRemoved(deviceId: Int) {
        states.remove(deviceId)
        virtualHeld.remove(deviceId)
        if (stickDevice == deviceId) stickDevice = null
        onConnectionChanged()
    }

    companion object {
        private const val SLOT_HAT_X = 0
        private const val SLOT_HAT_Y = 1
        private const val SLOT_STICK = 2
        private const val SLOT_LT = 3
        private const val SLOT_RT = 4
        private const val SLOTS = 5
        const val TRIGGER_PRESS = .55f
        const val TRIGGER_RELEASE = .25f
        const val STICK_PRESS = .6f
        const val STICK_RELEASE = .35f

        fun isMocute(device: InputDevice): Boolean = device.name?.contains("MOCUTE", ignoreCase = true) == true

        fun isGamepadButton(code: Int) = KeyEvent.isGamepadButton(code) ||
            code in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_CENTER

        /** Joystick used as a D-pad: the dominant axis wins; hysteresis keeps a held direction steady. */
        fun stickDirection(current: Int, x: Float, y: Float): Int {
            if (!x.isFinite() || !y.isFinite()) return 0
            if (current != 0) {
                val still = when (current) {
                    ControllerMapping.DPAD_LEFT -> -x
                    ControllerMapping.DPAD_RIGHT -> x
                    ControllerMapping.DPAD_UP -> -y
                    else -> y
                }
                if (still > STICK_RELEASE) return current
            }
            return if (max(abs(x), abs(y)) < STICK_PRESS) 0
            else if (abs(x) >= abs(y)) (if (x < 0) ControllerMapping.DPAD_LEFT else ControllerMapping.DPAD_RIGHT)
            else (if (y < 0) ControllerMapping.DPAD_UP else ControllerMapping.DPAD_DOWN)
        }

        /** Describes a motion event for the test area / capture: a virtual code or 0. */
        fun motionCode(event: MotionEvent): Int {
            if (!event.isFromSource(InputDevice.SOURCE_JOYSTICK)) return 0
            val lt = max(event.getAxisValue(MotionEvent.AXIS_LTRIGGER), event.getAxisValue(MotionEvent.AXIS_BRAKE))
            val rt = max(event.getAxisValue(MotionEvent.AXIS_RTRIGGER), event.getAxisValue(MotionEvent.AXIS_GAS))
            if (lt >= TRIGGER_PRESS) return ControllerMapping.BUTTON_L2
            if (rt >= TRIGGER_PRESS) return ControllerMapping.BUTTON_R2
            val hx = event.getAxisValue(MotionEvent.AXIS_HAT_X); val hy = event.getAxisValue(MotionEvent.AXIS_HAT_Y)
            if (hx < -.5f) return ControllerMapping.DPAD_LEFT
            if (hx > .5f) return ControllerMapping.DPAD_RIGHT
            if (hy < -.5f) return ControllerMapping.DPAD_UP
            if (hy > .5f) return ControllerMapping.DPAD_DOWN
            return stickDirection(0, event.getAxisValue(MotionEvent.AXIS_X), event.getAxisValue(MotionEvent.AXIS_Y))
        }
    }
}
