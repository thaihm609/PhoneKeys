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

// ================= Các trang =================

object Panels {

    val gameKeyboard = Panel(
        "Phím game", 16f, 6f, rows(
            Row(0f).k("Esc", Hid.ESC).digits(listOf(1, 2, 3, 4, 5)),
            Row(1f).k("Tab", Hid.TAB).letters("QWERT"),
            Row(2f).k("Shift", Hid.LSHIFT).letters("ASDFG"),
            Row(3f).k("Ctrl", Hid.LCTRL).letters("ZXCVB"),
            Row(4f).k("Alt", Hid.LALT).k("Space", Hid.SPACE, w = 5f, h = 2f),
            Row(5f).k("~", Hid.GRAVE),
            Row(0f, 10f).fkeys(1..6),
            Row(1f, 10f).digits(listOf(6, 7, 8, 9, 0)).k("⌫", Hid.BKSP),
            Row(2f, 10f).letters("YUIOP").k("Enter", Hid.ENTER, h = 2f),
            Row(3f, 10f).letters("HJKLM"),
            Row(4f, 10f).letters("N").at(13f).k("↑", Hid.UP),
            Row(5f, 12f).k("←", Hid.LEFT).k("↓", Hid.DOWN).k("→", Hid.RIGHT),
        )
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
        )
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
        )
    )

    val shortcuts = Panel(
        "Phím tắt", 6f, 4f, rows(
            Row(0f).c("⌂ Home", Hid.CC_HOME).c("↩ Back", Hid.CC_BACK).c("☰ Menu", Hid.CC_MENU)
                .c("🔍 Tìm", Hid.CC_SEARCH).k("Đa nhiệm", Hid.LALT, Hid.TAB, style = 1).c("⏻ Nguồn", Hid.CC_POWER),
            Row(1f).c("🔉 Vol −", Hid.CC_VOL_DOWN).c("🔇 Tắt tiếng", Hid.CC_MUTE).c("🔊 Vol +", Hid.CC_VOL_UP)
                .c("🔅 Sáng −", Hid.CC_BRIGHT_DOWN).c("🔆 Sáng +", Hid.CC_BRIGHT_UP).k("Esc", Hid.ESC),
            Row(2f).c("⏮", Hid.CC_PREV).c("⏪", Hid.CC_REWIND).c("⏯", Hid.CC_PLAY_PAUSE)
                .c("⏩", Hid.CC_FAST_FORWARD).c("⏭", Hid.CC_NEXT).c("⏹", Hid.CC_STOP),
            Row(3f).k("←", Hid.LEFT).k("↑", Hid.UP).k("↓", Hid.DOWN).k("→", Hid.RIGHT)
                .k("OK", Hid.ENTER).k("⌫", Hid.BKSP),
        )
    )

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
            Btn("⌂", Action.Pad(Hid.PAD_MODE), -0.65f, 0.35f, 1.3f, 1.3f, 2).anchor(ANCHOR_C),
            Btn("Start", Action.Pad(Hid.PAD_START), 1.7f, 0.5f, 2.2f, 0.9f, 1).anchor(ANCHOR_C),
            Btn("L3", Action.Pad(Hid.PAD_L3), -3.9f, 1.95f, 2.2f, 0.9f, 1).anchor(ANCHOR_C),
            Btn("R3", Action.Pad(Hid.PAD_R3), 1.7f, 1.95f, 2.2f, 0.9f, 1).anchor(ANCHOR_C),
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
    )

    val all = listOf(gameKeyboard, fullKeyboard, functionKeys, shortcuts, touchpad, airMouse, gamepad)
}
