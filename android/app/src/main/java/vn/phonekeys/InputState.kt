package vn.phonekeys

import kotlin.math.roundToInt

/**
 * Gom mọi nút đang giữ (nhiều ngón, nhiều nút cùng mã) thành report HID và
 * chỉ gửi khi trạng thái thật sự thay đổi. Gọi trên luồng giao diện.
 */
class InputState(private val hid: HidDevice) {

    private val keys = LinkedHashMap<Int, Int>()
    private val consumers = LinkedHashMap<Int, Int>()
    private val mouse = IntArray(5)
    private val padButtons = IntArray(16)
    private val dirs = IntArray(4)
    private var lx = 0; private var ly = 0; private var rx = 0; private var ry = 0
    private var airHold = 0

    private var lastKeyboard = ByteArray(Hid.KEYBOARD_LEN)
    private var lastConsumer = 0
    private var lastMouse = 0
    private var lastPadButtons = 0
    private var lastHat = 8
    private var lastAxes = IntArray(4)

    /** Chuột bay đang bị giữ dừng? */
    val airPaused get() = airHold > 0

    fun press(a: Action) = change(a, 1)
    fun release(a: Action) = change(a, -1)

    /** Click nhanh (chạm touchpad). */
    fun click(bit: Int) {
        val a = Action.Mouse(bit)
        press(a); release(a)
    }

    private fun bump(map: MutableMap<Int, Int>, code: Int, d: Int) {
        val n = (map[code] ?: 0) + d
        if (n <= 0) map.remove(code) else map[code] = n
    }

    private fun change(a: Action, d: Int) {
        when (a) {
            is Action.Keys -> { a.codes.forEach { bump(keys, it, d) }; syncKeyboard() }
            is Action.Consumer -> { bump(consumers, a.usage, d); syncConsumer() }
            is Action.Mouse -> { mouse[a.bit] = (mouse[a.bit] + d).coerceAtLeast(0); syncMouse() }
            is Action.Pad -> { padButtons[a.button - 1] = (padButtons[a.button - 1] + d).coerceAtLeast(0); syncPad() }
            is Action.Dir -> { dirs[a.dir] = (dirs[a.dir] + d).coerceAtLeast(0); syncPad() }
            Action.AirHold -> airHold = (airHold + d).coerceAtLeast(0)
        }
    }

    /** x, y trong khoảng -1..1 (y dương = xuống). */
    fun setStick(right: Boolean, x: Float, y: Float) {
        val ix = (x * 127).roundToInt().coerceIn(-127, 127)
        val iy = (y * 127).roundToInt().coerceIn(-127, 127)
        if (right) { rx = ix; ry = iy } else { lx = ix; ly = iy }
        syncPad()
    }

    fun releaseAll() {
        keys.clear(); consumers.clear(); mouse.fill(0); padButtons.fill(0); dirs.fill(0)
        lx = 0; ly = 0; rx = 0; ry = 0; airHold = 0
        syncKeyboard(); syncConsumer(); syncMouse(); syncPad()
    }

    private fun syncKeyboard() {
        val r = ByteArray(Hid.KEYBOARD_LEN)
        var mods = 0
        var i = 2
        for (code in keys.keys) {
            if (Hid.isModifier(code)) mods = mods or (1 shl (code - 0xE0))
            else if (i < 8) r[i++] = code.toByte()
        }
        r[0] = mods.toByte()
        if (!r.contentEquals(lastKeyboard)) { lastKeyboard = r; hid.keyboard(r) }
    }

    private fun syncConsumer() {
        val u = consumers.keys.lastOrNull() ?: 0
        if (u != lastConsumer) { lastConsumer = u; hid.consumer(u) }
    }

    private fun syncMouse() {
        var b = 0
        for (i in mouse.indices) if (mouse[i] > 0) b = b or (1 shl i)
        if (b != lastMouse) { lastMouse = b; hid.mouseButtons(b) }
    }

    private fun syncPad() {
        var b = 0
        for (i in padButtons.indices) if (padButtons[i] > 0) b = b or (1 shl i)
        val up = dirs[0] > 0; val right = dirs[1] > 0; val down = dirs[2] > 0; val left = dirs[3] > 0
        val hat = when {
            up && right -> 1
            right && down -> 3
            down && left -> 5
            left && up -> 7
            up -> 0
            right -> 2
            down -> 4
            left -> 6
            else -> 8
        }
        val axes = intArrayOf(lx, ly, rx, ry)
        val buttonsChanged = b != lastPadButtons || hat != lastHat
        if (!buttonsChanged && axes.contentEquals(lastAxes)) return
        lastPadButtons = b; lastHat = hat; lastAxes = axes
        hid.gamepad(
            bytes(b and 0xFF, (b shr 8) and 0xFF, hat, lx and 0xFF, ly and 0xFF, rx and 0xFF, ry and 0xFF),
            urgent = buttonsChanged
        )
    }
}
