package vn.phonekeys

// ================= Hành động của một nút =================

sealed class Action {
    /** Một phím hoặc tổ hợp phím (vd Alt+Tab) – giữ tất cả khi bấm. */
    class Keys(vararg val codes: Int) : Action()
    /** Phím media / hệ thống: Home, Back, âm lượng… */
    class Consumer(val usage: Int) : Action()
    /** Nút chuột (bit 0 trái, 1 phải, 2 giữa). */
    class Mouse(val bit: Int) : Action()
    /** Nút tay cầm (1-based, xem Hid.PAD_*). */
    class Pad(val button: Int) : Action()
    /** Hướng D-pad tay cầm: 0 lên, 1 phải, 2 xuống, 3 trái. */
    class Dir(val dir: Int) : Action()
    /** Chuột bay: giữ để tạm dừng con trỏ (như nhấc chuột lên). */
    object AirHold : Action()

    companion object {
        val DIRS = Array(4) { Dir(it) }
    }
}

// ================= Thành phần trên màn hình (toạ độ theo ô lưới) =================

sealed class Element(val x: Float, val y: Float, val w: Float, val h: Float) {
    /** Chỉ dùng cho trang "square": bám mép trái / giữa / mép phải màn hình. */
    var anchor = ANCHOR_L
}

const val ANCHOR_L = 0
const val ANCHOR_C = 1
const val ANCHOR_R = 2

fun <T : Element> T.anchor(a: Int): T { anchor = a; return this }

/** style: 0 thường, 1 phụ (modifier/chức năng), 2 nút tròn (tay cầm) */
class Btn(val label: String, val action: Action, x: Float, y: Float, w: Float = 1f, h: Float = 1f, val style: Int = 0) :
    Element(x, y, w, h)

/** Cần analog nổi: chạm ở đâu thì tâm cần ở đó. */
class Stick(val right: Boolean, x: Float, y: Float, w: Float, h: Float) : Element(x, y, w, h)

/** D-pad 8 hướng của tay cầm. */
class DPad(x: Float, y: Float, w: Float, h: Float) : Element(x, y, w, h)

/** Bàn di chuột: 1 ngón di, chạm = click trái, 2 ngón chạm = click phải, 2 ngón kéo = cuộn. */
class Touchpad(x: Float, y: Float, w: Float, h: Float) : Element(x, y, w, h)

/** Dải cuộn: kéo lên/xuống = lăn chuột. */
class ScrollStrip(x: Float, y: Float, w: Float, h: Float) : Element(x, y, w, h)

class Panel(
    val name: String,
    val cols: Float,
    val rows: Float,
    val elements: List<Element>,
    val portrait: Boolean = false,
    val airMouse: Boolean = false,
    /** Ô vuông (nút tròn không méo); cụm trái bám mép trái, cụm phải rộng [side] ô bám mép phải. */
    val square: Boolean = false,
    val side: Float = 6f,
    /** Màn dọc: xếp các cụm chồng lên nhau theo thứ tự này (dùng cho trang square hoặc stack). */
    val stack: Boolean = false,
    val portraitOrder: List<Int> = listOf(ANCHOR_L, ANCHOR_C, ANCHOR_R),
    /** Bố cục riêng cho màn dọc (nếu có). */
    val portraitVariant: Panel? = null,
)

// ================= Trình dựng hàng phím =================

private class Row(val y: Float, var x: Float = 0f) {
    val out = mutableListOf<Element>()

    fun k(label: String, vararg codes: Int, w: Float = 1f, h: Float = 1f, style: Int = -1): Row {
        val s = if (style >= 0) style else if (codes.all { Hid.isModifier(it) }) 1 else 0
        out += Btn(label, Action.Keys(*codes), x, y, w, h, s); x += w; return this
    }
    fun c(label: String, usage: Int, w: Float = 1f, h: Float = 1f): Row {
        out += Btn(label, Action.Consumer(usage), x, y, w, h, 1); x += w; return this
    }
    fun letters(s: String, w: Float = 1f): Row { s.forEach { k(it.toString(), Hid.letter(it), w = w) }; return this }
    fun digits(ds: List<Int>, w: Float = 1f): Row { ds.forEach { k("$it", Hid.digit(it), w = w) }; return this }
    fun fkeys(r: IntRange, w: Float = 1f): Row { r.forEach { k("F$it", Hid.f(it), w = w, style = 1) }; return this }
    fun at(nx: Float): Row { x = nx; return this }
}

private fun rows(vararg r: Row) = r.flatMap { it.out }
private fun List<Element>.anchorAll(a: Int) = onEach { it.anchor = a }

// ================= Các trang =================

object Panels {

    val gameKeyboard = Panel(
        "Phím game", 16f, 6f,
        rows(
            Row(0f).k("Esc", Hid.ESC).digits(listOf(1, 2, 3, 4, 5)),
            Row(1f).k("Tab", Hid.TAB).letters("QWERT"),
            Row(2f).k("Shift", Hid.LSHIFT).letters("ASDFG"),
            Row(3f).k("Ctrl", Hid.LCTRL).letters("ZXCVB"),
            Row(4f).k("Alt", Hid.LALT).k("Space", Hid.SPACE, w = 5f, h = 2f),
            Row(5f).k("~", Hid.GRAVE),
        ).anchorAll(ANCHOR_L) + rows(
            Row(0f, 10f).fkeys(1..6),
            Row(1f, 10f).digits(listOf(6, 7, 8, 9, 0)).k("⌫", Hid.BKSP),
            Row(2f, 10f).letters("YUIOP").k("Enter", Hid.ENTER, h = 2f),
            Row(3f, 10f).letters("HJKLM"),
            Row(4f, 10f).letters("N").at(13f).k("↑", Hid.UP),
            Row(5f, 12f).k("←", Hid.LEFT).k("↓", Hid.DOWN).k("→", Hid.RIGHT),
        ).anchorAll(ANCHOR_R),
        // Màn dọc: cụm chữ/số/mũi tên ở trên, cụm WASD ở dưới gần ngón cái
        stack = true, portraitOrder = listOf(ANCHOR_R, ANCHOR_L),
    )

    /** Bàn phím đầy đủ cho màn dọc: 10 phím mỗi hàng như bàn phím điện thoại. */
    private val fullKeyboardPortrait = Panel(
        "Bàn phím", 10f, 7f, rows(
            Row(0f).digits(listOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 0)),
            Row(1f).letters("QWERTYUIOP"),
            Row(2f).k("Tab", Hid.TAB, style = 1).letters("ASDFGHJKL"),
            Row(3f).k("Shift", Hid.LSHIFT, w = 1.5f).letters("ZXCVBNM").k("⌫", Hid.BKSP, w = 1.5f, style = 1),
            Row(4f).k("Esc", Hid.ESC, style = 1).k("`", Hid.GRAVE).k("-", Hid.MINUS).k("=", Hid.EQUAL)
                .k("[", Hid.LBRACKET).k("]", Hid.RBRACKET).k("\\", Hid.BACKSLASH).k(";", Hid.SEMICOLON)
                .k("'", Hid.QUOTE).k("/", Hid.SLASH),
            Row(5f).k("Ctrl", Hid.LCTRL, w = 1.2f).k("Win", Hid.LGUI, w = 1.1f).k("Alt", Hid.LALT, w = 1.1f)
                .k("Space", Hid.SPACE, w = 4.6f).k(",", Hid.COMMA).k(".", Hid.DOT),
            Row(6f).k("Caps", Hid.CAPS, w = 2f, style = 1).k("←", Hid.LEFT, w = 1.5f).k("↑", Hid.UP, w = 1.5f)
                .k("↓", Hid.DOWN, w = 1.5f).k("→", Hid.RIGHT, w = 1.5f).k("Enter", Hid.ENTER, w = 2f, style = 1),
        ),
        stack = true,
    )

    val fullKeyboard = Panel(
        "Bàn phím", 15f, 5f, rows(
            Row(0f).k("`", Hid.GRAVE).digits(listOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 0))
                .k("-", Hid.MINUS).k("=", Hid.EQUAL).k("⌫", Hid.BKSP, w = 2f),
            Row(1f).k("Tab", Hid.TAB, w = 1.5f).letters("QWERTYUIOP")
                .k("[", Hid.LBRACKET).k("]", Hid.RBRACKET).k("\\", Hid.BACKSLASH, w = 1.5f),
            Row(2f).k("Caps", Hid.CAPS, w = 1.75f, style = 1).letters("ASDFGHJKL")
                .k(";", Hid.SEMICOLON).k("'", Hid.QUOTE).k("Enter", Hid.ENTER, w = 2.25f),
            Row(3f).k("Shift", Hid.LSHIFT, w = 2.25f).letters("ZXCVBNM")
                .k(",", Hid.COMMA).k(".", Hid.DOT).k("/", Hid.SLASH).k("Shift", Hid.RSHIFT, w = 2.75f),
            Row(4f).k("Ctrl", Hid.LCTRL, w = 1.5f).k("Win", Hid.LGUI, w = 1.25f).k("Alt", Hid.LALT, w = 1.25f)
                .k("Space", Hid.SPACE, w = 6f).k("Esc", Hid.ESC)
                .k("←", Hid.LEFT).k("↑", Hid.UP).k("↓", Hid.DOWN).k("→", Hid.RIGHT),
        ),
        portraitVariant = fullKeyboardPortrait,
    )

    val functionKeys = Panel(
        "F1–F12", 12f, 5f, rows(
            Row(0f).fkeys(1..6, w = 2f),
            Row(1f).fkeys(7..12, w = 2f),
            Row(2f).k("Esc", Hid.ESC, w = 2f).k("Tab", Hid.TAB, w = 2f).k("Insert", Hid.INSERT, w = 2f)
                .k("Home", Hid.HOME, w = 2f).k("PgUp", Hid.PGUP, w = 2f).k("PrtSc", Hid.PRTSC, w = 2f),
            Row(3f).k("Ctrl", Hid.LCTRL, w = 2f).k("Shift", Hid.LSHIFT, w = 2f).k("Delete", Hid.DELETE, w = 2f)
                .k("End", Hid.END, w = 2f).k("PgDn", Hid.PGDN, w = 2f).k("Alt", Hid.LALT, w = 2f),
            Row(4f).k("Win", Hid.LGUI, w = 2f).k("Alt+Tab", Hid.LALT, Hid.TAB, w = 2f, style = 1)
                .k("Alt+F4", Hid.LALT, Hid.f(4), w = 2f, style = 1).k("Space", Hid.SPACE, w = 2f)
                .k("⌫", Hid.BKSP, w = 2f).k("Enter", Hid.ENTER, w = 2f),
        ),
        stack = true,
    )

    /** Phím tắt: nút hệ thống/media bên trái, cụm điều hướng chữ thập như điều khiển TV bên phải. */
    val shortcuts = run {
        fun cc(label: String, usage: Int, x: Float, y: Float, w: Float = 2.4f) =
            Btn(label, Action.Consumer(usage), x, y, w, 1.4f, 1)
        fun key(label: String, code: Int, x: Float, y: Float, w: Float, h: Float, style: Int = 0) =
            Btn(label, Action.Keys(code), x, y, w, h, style).anchor(ANCHOR_R)
        Panel(
            "Phím tắt", 16f, 6f, listOf(
                // Cụm trái: hệ thống & media
                cc("⌂ Home", Hid.CC_HOME, 0.1f, 0.1f), cc("↩ Back", Hid.CC_BACK, 2.6f, 0.1f),
                cc("☰ Menu", Hid.CC_MENU, 5.1f, 0.1f),
                Btn("Đa nhiệm", Action.Keys(Hid.LALT, Hid.TAB), 7.6f, 0.1f, 2.4f, 1.4f, 1),
                cc("🔉 Vol −", Hid.CC_VOL_DOWN, 0.1f, 1.6f), cc("🔇 Tắt tiếng", Hid.CC_MUTE, 2.6f, 1.6f),
                cc("🔊 Vol +", Hid.CC_VOL_UP, 5.1f, 1.6f), cc("⏻ Nguồn", Hid.CC_POWER, 7.6f, 1.6f),
                cc("⏮", Hid.CC_PREV, 0.1f, 3.1f, 1.9f), cc("⏪", Hid.CC_REWIND, 2.1f, 3.1f, 1.9f),
                cc("⏯", Hid.CC_PLAY_PAUSE, 4.1f, 3.1f, 1.9f), cc("⏩", Hid.CC_FAST_FORWARD, 6.1f, 3.1f, 1.9f),
                cc("⏭", Hid.CC_NEXT, 8.1f, 3.1f, 1.9f),
                cc("🔍 Tìm", Hid.CC_SEARCH, 0.1f, 4.6f), cc("⏹ Dừng", Hid.CC_STOP, 2.6f, 4.6f),
                cc("🔅 Sáng −", Hid.CC_BRIGHT_DOWN, 5.1f, 4.6f), cc("🔆 Sáng +", Hid.CC_BRIGHT_UP, 7.6f, 4.6f),
                // Cụm phải: điều hướng chữ thập
                key("Esc", Hid.ESC, 0.1f, 0.1f, 1.8f, 1.8f, 1),
                key("▲", Hid.UP, 2.0f, 0.1f, 2.0f, 1.9f),
                key("⌫", Hid.BKSP, 4.1f, 0.1f, 1.8f, 1.8f, 1),
                key("◀", Hid.LEFT, 0.1f, 2.05f, 1.9f, 1.9f),
                key("OK", Hid.ENTER, 2.05f, 2.05f, 1.9f, 1.9f, 2),
                key("▶", Hid.RIGHT, 4.0f, 2.05f, 1.9f, 1.9f),
                Btn("↩", Action.Consumer(Hid.CC_BACK), 0.1f, 4.1f, 1.8f, 1.8f, 1).anchor(ANCHOR_R),
                key("▼", Hid.DOWN, 2.0f, 4.0f, 2.0f, 1.9f),
                Btn("⌂", Action.Consumer(Hid.CC_HOME), 4.1f, 4.1f, 1.8f, 1.8f, 1).anchor(ANCHOR_R),
            ),
            square = true, side = 6f,
        )
    }

    val touchpad = Panel(
        "Touchpad", 16f, 6f, listOf(
            Touchpad(0f, 0f, 14f, 5f),
            ScrollStrip(14f, 0f, 2f, 6f),
            Btn("Chuột trái", Action.Mouse(Hid.MOUSE_LEFT), 0f, 5f, 6f, 1f, 1),
            Btn("Giữa", Action.Mouse(Hid.MOUSE_MIDDLE), 6f, 5f, 2f, 1f, 1),
            Btn("Chuột phải", Action.Mouse(Hid.MOUSE_RIGHT), 8f, 5f, 6f, 1f, 1),
        )
    )

    /** Chuột bay kiểu LG Magic Remote: cầm dọc như điều khiển, chĩa vào TV và lia tay. */
    val airMouse = Panel(
        "Chuột bay", 4f, 9f, listOf(
            Btn("● Click", Action.Mouse(Hid.MOUSE_LEFT), 0f, 0f, 3f, 3f, 2),
            ScrollStrip(3f, 0f, 1f, 3f),
            Btn("Chuột phải", Action.Mouse(Hid.MOUSE_RIGHT), 0f, 3f, 2f, 1f, 1),
            Btn("✋ Giữ = dừng", Action.AirHold, 2f, 3f, 2f, 1f, 1),
            Btn("↩ Back", Action.Consumer(Hid.CC_BACK), 0f, 4f, 1f, 1f, 1),
            Btn("⌂ Home", Action.Consumer(Hid.CC_HOME), 1f, 4f, 1f, 1f, 1),
            Btn("☰ Menu", Action.Consumer(Hid.CC_MENU), 2f, 4f, 1f, 1f, 1),
            Btn("⏯", Action.Consumer(Hid.CC_PLAY_PAUSE), 3f, 4f, 1f, 1f, 1),
            Btn("🔉", Action.Consumer(Hid.CC_VOL_DOWN), 0f, 5f, 1f, 1f, 1),
            Btn("🔇", Action.Consumer(Hid.CC_MUTE), 1f, 5f, 1f, 1f, 1),
            Btn("🔊", Action.Consumer(Hid.CC_VOL_UP), 2f, 5f, 1f, 1f, 1),
            Btn("⏻", Action.Consumer(Hid.CC_POWER), 3f, 5f, 1f, 1f, 1),
            Btn("↑", Action.Keys(Hid.UP), 1f, 6f),
            Btn("←", Action.Keys(Hid.LEFT), 0f, 7f),
            Btn("OK", Action.Keys(Hid.ENTER), 1f, 7f, style = 2),
            Btn("→", Action.Keys(Hid.RIGHT), 2f, 7f),
            Btn("↓", Action.Keys(Hid.DOWN), 1f, 8f),
            Btn("Esc", Action.Keys(Hid.ESC), 3f, 6f, style = 1),
            Btn("⌫", Action.Keys(Hid.BKSP), 3f, 7f, style = 1),
            Btn("Space", Action.Keys(Hid.SPACE), 3f, 8f, style = 1),
        ),
        portrait = true, airMouse = true,
    )

    /** Tay cầm cho màn dọc (cầm như Game Boy). */
    private val gamepadPortrait = Panel(
        "Tay cầm", 10f, 13.6f, listOf(
            Btn("L2", Action.Pad(Hid.PAD_L2), 0.2f, 0.2f, 2.3f, 1f, 1),
            Btn("L1", Action.Pad(Hid.PAD_L1), 2.6f, 0.2f, 2.3f, 1f, 1),
            Btn("R1", Action.Pad(Hid.PAD_R1), 5.1f, 0.2f, 2.3f, 1f, 1),
            Btn("R2", Action.Pad(Hid.PAD_R2), 7.5f, 0.2f, 2.3f, 1f, 1),
            DPad(0.2f, 1.5f, 4.4f, 4.4f),
            Btn("Y", Action.Pad(Hid.PAD_Y), 6.68f, 1.5f, 1.45f, 1.45f, 2),
            Btn("X", Action.Pad(Hid.PAD_X), 5.2f, 2.98f, 1.45f, 1.45f, 2),
            Btn("B", Action.Pad(Hid.PAD_B), 8.16f, 2.98f, 1.45f, 1.45f, 2),
            Btn("A", Action.Pad(Hid.PAD_A), 6.68f, 4.46f, 1.45f, 1.45f, 2),
            Btn("Select", Action.Pad(Hid.PAD_SELECT), 0.3f, 6.35f, 2.3f, 0.9f, 1),
            Btn("L3", Action.Pad(Hid.PAD_L3), 2.75f, 6.35f, 1.45f, 0.9f, 1),
            Btn("⌂", Action.Consumer(Hid.CC_HOME), 4.35f, 6.15f, 1.3f, 1.3f, 2),
            Btn("R3", Action.Pad(Hid.PAD_R3), 5.8f, 6.35f, 1.45f, 0.9f, 1),
            Btn("Start", Action.Pad(Hid.PAD_START), 7.4f, 6.35f, 2.3f, 0.9f, 1),
            Btn("↩ Back", Action.Consumer(Hid.CC_BACK), 3.9f, 7.65f, 2.2f, 0.9f, 1),
            Stick(false, 0.2f, 8.8f, 4.6f, 4.6f),
            Stick(true, 5.2f, 8.8f, 4.6f, 4.6f),
        ),
        square = true, side = 10f,
    )

    /**
     * Tay cầm cho giả lập (RetroArch, Lemuroid, PPSSPP, Dolphin…) trên Android TV.
     * Bố cục kiểu PlayStation: D-pad bên trái, A/B/X/Y bên phải, 2 cần analog ở giữa phía dưới.
     */
    val gamepad = Panel(
        "Tay cầm", 21f, 8f, listOf(
            // Cụm trái
            Btn("L2", Action.Pad(Hid.PAD_L2), 0.3f, 0.2f, 2.7f, 1f, 1),
            Btn("L1", Action.Pad(Hid.PAD_L1), 3.1f, 0.2f, 2.7f, 1f, 1),
            DPad(0.6f, 1.6f, 4.6f, 4.6f),
            // Cụm giữa
            Btn("Select", Action.Pad(Hid.PAD_SELECT), -3.9f, 0.5f, 2.2f, 0.9f, 1).anchor(ANCHOR_C),
            Btn("⌂", Action.Consumer(Hid.CC_HOME), -0.65f, 0.35f, 1.3f, 1.3f, 2).anchor(ANCHOR_C),
            Btn("Start", Action.Pad(Hid.PAD_START), 1.7f, 0.5f, 2.2f, 0.9f, 1).anchor(ANCHOR_C),
            Btn("L3", Action.Pad(Hid.PAD_L3), -3.9f, 1.95f, 2.2f, 0.9f, 1).anchor(ANCHOR_C),
            Btn("R3", Action.Pad(Hid.PAD_R3), 1.7f, 1.95f, 2.2f, 0.9f, 1).anchor(ANCHOR_C),
            Btn("↩ Back", Action.Consumer(Hid.CC_BACK), -1.1f, 1.95f, 2.2f, 0.9f, 1).anchor(ANCHOR_C),
            Stick(false, -4.4f, 3.2f, 4.2f, 4.6f).anchor(ANCHOR_C),
            Stick(true, 0.2f, 3.2f, 4.2f, 4.6f).anchor(ANCHOR_C),
            // Cụm phải
            Btn("R1", Action.Pad(Hid.PAD_R1), 0.2f, 0.2f, 2.7f, 1f, 1).anchor(ANCHOR_R),
            Btn("R2", Action.Pad(Hid.PAD_R2), 3.0f, 0.2f, 2.7f, 1f, 1).anchor(ANCHOR_R),
            Btn("Y", Action.Pad(Hid.PAD_Y), 2.2f, 1.55f, 1.55f, 1.55f, 2).anchor(ANCHOR_R),
            Btn("X", Action.Pad(Hid.PAD_X), 0.6f, 3.15f, 1.55f, 1.55f, 2).anchor(ANCHOR_R),
            Btn("B", Action.Pad(Hid.PAD_B), 3.8f, 3.15f, 1.55f, 1.55f, 2).anchor(ANCHOR_R),
            Btn("A", Action.Pad(Hid.PAD_A), 2.2f, 4.75f, 1.55f, 1.55f, 2).anchor(ANCHOR_R),
        ),
        square = true, side = 6f,
        portraitVariant = gamepadPortrait,
    )

    val all = listOf(gameKeyboard, fullKeyboard, functionKeys, shortcuts, touchpad, airMouse, gamepad)
}
