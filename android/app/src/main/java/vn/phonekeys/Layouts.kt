package vn.phonekeys

/** Một phím trên màn hình. x, y, w, h tính theo ô lưới của bố cục. */
data class Key(
    val label: String,
    val code: Int,          // HID usage code (bảng Keyboard/Keypad, page 0x07)
    val x: Float,
    val y: Float,
    val w: Float = 1f,
    val h: Float = 1f,
)

class KeyLayout(val name: String, val cols: Float, val rows: Float, val keys: List<Key>)

/** Mã HID chuẩn (USB HID Usage Tables, page 0x07). */
object Hid {
    fun letter(c: Char) = 0x04 + (c.uppercaseChar() - 'A')
    fun digit(d: Int) = if (d == 0) 0x27 else 0x1D + d   // '1'=0x1E … '9'=0x26, '0'=0x27
    fun f(n: Int) = 0x39 + n                               // F1=0x3A … F12=0x45

    const val ENTER = 0x28
    const val ESC = 0x29
    const val BKSP = 0x2A
    const val TAB = 0x2B
    const val SPACE = 0x2C
    const val MINUS = 0x2D
    const val EQUAL = 0x2E
    const val LBRACKET = 0x2F
    const val RBRACKET = 0x30
    const val BACKSLASH = 0x31
    const val SEMICOLON = 0x33
    const val QUOTE = 0x34
    const val GRAVE = 0x35
    const val COMMA = 0x36
    const val DOT = 0x37
    const val SLASH = 0x38
    const val CAPS = 0x39
    const val DELETE = 0x4C
    const val RIGHT = 0x4F
    const val LEFT = 0x50
    const val DOWN = 0x51
    const val UP = 0x52

    // Phím bổ trợ: 0xE0–0xE7 → bit 0–7 của byte modifier
    const val LCTRL = 0xE0
    const val LSHIFT = 0xE1
    const val LALT = 0xE2
    const val LGUI = 0xE3
    const val RSHIFT = 0xE5

    fun isModifier(code: Int) = code in 0xE0..0xE7
}

private class Row(val y: Float, var x: Float = 0f) {
    val keys = mutableListOf<Key>()
    fun k(label: String, code: Int, w: Float = 1f, h: Float = 1f): Row {
        keys += Key(label, code, x, y, w, h); x += w; return this
    }
    fun letters(s: String): Row { s.forEach { k(it.toString(), Hid.letter(it)) }; return this }
    fun at(newX: Float): Row { x = newX; return this }
}

object Layouts {

    /** Bố cục chơi game: cụm WASD bên trái, chữ/số/mũi tên bên phải, giữa để trống. 16 × 6 ô. */
    val game: KeyLayout = run {
        val keys = mutableListOf<Key>()
        // Cụm trái (cột 0–5)
        keys += Row(0f).k("Esc", Hid.ESC).apply { (1..5).forEach { k("$it", Hid.digit(it)) } }.keys
        keys += Row(1f).k("Tab", Hid.TAB).letters("QWERT").keys
        keys += Row(2f).k("Shift", Hid.LSHIFT).letters("ASDFG").keys
        keys += Row(3f).k("Ctrl", Hid.LCTRL).letters("ZXCVB").keys
        keys += Row(4f).k("Alt", Hid.LALT).k("Space", Hid.SPACE, w = 5f, h = 2f).keys
        keys += Row(5f).k("~", Hid.GRAVE).keys
        // Cụm phải (cột 10–15)
        keys += Row(0f, 10f).apply { (1..6).forEach { k("F$it", Hid.f(it)) } }.keys
        keys += Row(1f, 10f).apply { listOf(6, 7, 8, 9, 0).forEach { k("$it", Hid.digit(it)) } }
            .k("⌫", Hid.BKSP).keys
        keys += Row(2f, 10f).letters("YUIOP").k("Enter", Hid.ENTER, h = 2f).keys
        keys += Row(3f, 10f).letters("HJKLM").keys
        keys += Row(4f, 10f).letters("N").at(13f).k("↑", Hid.UP).keys
        keys += Row(5f, 12f).k("←", Hid.LEFT).k("↓", Hid.DOWN).k("→", Hid.RIGHT).keys
        KeyLayout("Game", 16f, 6f, keys)
    }

    /** Bàn phím đầy đủ để gõ chữ / chat. 15 × 5 ô. */
    val full: KeyLayout = run {
        val keys = mutableListOf<Key>()
        keys += Row(0f).k("`", Hid.GRAVE)
            .apply { listOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 0).forEach { k("$it", Hid.digit(it)) } }
            .k("-", Hid.MINUS).k("=", Hid.EQUAL).k("⌫", Hid.BKSP, 2f).keys
        keys += Row(1f).k("Tab", Hid.TAB, 1.5f).letters("QWERTYUIOP")
            .k("[", Hid.LBRACKET).k("]", Hid.RBRACKET).k("\\", Hid.BACKSLASH, 1.5f).keys
        keys += Row(2f).k("Caps", Hid.CAPS, 1.75f).letters("ASDFGHJKL")
            .k(";", Hid.SEMICOLON).k("'", Hid.QUOTE).k("Enter", Hid.ENTER, 2.25f).keys
        keys += Row(3f).k("Shift", Hid.LSHIFT, 2.25f).letters("ZXCVBNM")
            .k(",", Hid.COMMA).k(".", Hid.DOT).k("/", Hid.SLASH).k("Shift", Hid.RSHIFT, 2.75f).keys
        keys += Row(4f).k("Ctrl", Hid.LCTRL, 1.5f).k("Win", Hid.LGUI, 1.25f).k("Alt", Hid.LALT, 1.25f)
            .k("Space", Hid.SPACE, 6f).k("Esc", Hid.ESC)
            .k("←", Hid.LEFT).k("↑", Hid.UP).k("↓", Hid.DOWN).k("→", Hid.RIGHT).keys
        KeyLayout("Full", 15f, 5f, keys)
    }

    val all = listOf(game, full)
}

/** Gom các phím đang giữ thành report 8 byte: [modifier, 0, k1..k6]. */
class KeyState {
    private val held = LinkedHashMap<Int, Int>()   // code -> số ngón đang giữ

    fun press(code: Int) { held[code] = (held[code] ?: 0) + 1 }
    fun release(code: Int) {
        val n = (held[code] ?: return) - 1
        if (n <= 0) held.remove(code) else held[code] = n
    }
    fun clear() = held.clear()
    fun isHeld(code: Int) = held.containsKey(code)

    fun report(): ByteArray {
        val r = ByteArray(8)
        var mods = 0
        var i = 2
        for (code in held.keys) {
            if (Hid.isModifier(code)) mods = mods or (1 shl (code - 0xE0))
            else if (i < 8) r[i++] = code.toByte()
        }
        r[0] = mods.toByte()
        return r
    }
}
