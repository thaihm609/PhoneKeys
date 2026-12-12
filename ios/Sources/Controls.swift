import CoreGraphics

// ================= Hành động của một nút =================

enum Action {
    case keys([Int])          // phím hoặc tổ hợp (Alt+Tab)
    case consumer(Int)        // Home, Back, âm lượng…
    case mouse(Int)           // bit nút chuột
    case pad(Int)             // nút tay cầm (1-based)
    case dir(Int)             // D-pad: 0 lên, 1 phải, 2 xuống, 3 trái
    case airHold              // chuột bay: giữ để dừng con trỏ
}

// ================= Thành phần (toạ độ theo ô lưới) =================

enum Anchor { case left, center, right }

enum Kind {
    case button(label: String, action: Action, style: Int)   // style: 0 thường, 1 phụ, 2 tròn
    case stick(right: Bool)
    case dpad
    case touchpad
    case scroll
}

final class Element {
    let kind: Kind
    let x: CGFloat, y: CGFloat, w: CGFloat, h: CGFloat
    var anchor: Anchor = .left

    init(_ kind: Kind, _ x: CGFloat, _ y: CGFloat, _ w: CGFloat = 1, _ h: CGFloat = 1, anchor: Anchor = .left) {
        self.kind = kind; self.x = x; self.y = y; self.w = w; self.h = h; self.anchor = anchor
    }

    var isButton: Bool { if case .button = kind { return true }; return false }
}

func btn(_ label: String, _ action: Action, _ x: CGFloat, _ y: CGFloat, _ w: CGFloat = 1, _ h: CGFloat = 1,
         style: Int = 0, anchor: Anchor = .left) -> Element {
    Element(.button(label: label, action: action, style: style), x, y, w, h, anchor: anchor)
}

final class Panel {
    let name: String
    let cols: CGFloat, rows: CGFloat
    let elements: [Element]
    var portrait = false          // trang ưu tiên cầm dọc
    var airMouse = false
    var square = false            // ô vuông, cụm bám mép
    var side: CGFloat = 6
    var stack = false             // màn dọc: xếp chồng các cụm
    var portraitOrder: [Anchor] = [.left, .center, .right]
    var portraitVariant: Panel?

    init(_ name: String, _ cols: CGFloat, _ rows: CGFloat, _ elements: [Element]) {
        self.name = name; self.cols = cols; self.rows = rows; self.elements = elements
    }

    func with(_ f: (Panel) -> Void) -> Panel { f(self); return self }
}

// ================= Trình dựng hàng phím =================

private final class Row {
    let y: CGFloat
    var x: CGFloat
    var out: [Element] = []
    init(_ y: CGFloat, _ x: CGFloat = 0) { self.y = y; self.x = x }

    @discardableResult
    func k(_ label: String, _ codes: Int..., w: CGFloat = 1, h: CGFloat = 1, style: Int = -1) -> Row {
        let s = style >= 0 ? style : (codes.allSatisfy(Hid.isModifier) ? 1 : 0)
        out.append(btn(label, .keys(codes), x, y, w, h, style: s)); x += w; return self
    }
    @discardableResult func letters(_ s: String, w: CGFloat = 1) -> Row {
        s.forEach { k(String($0), Hid.letter($0), w: w) }; return self
    }
    @discardableResult func digits(_ ds: [Int], w: CGFloat = 1) -> Row {
        ds.forEach { k("\($0)", Hid.digit($0), w: w) }; return self
    }
    @discardableResult func fkeys(_ r: ClosedRange<Int>, w: CGFloat = 1) -> Row {
        r.forEach { k("F\($0)", Hid.f($0), w: w, style: 1) }; return self
    }
    @discardableResult func at(_ nx: CGFloat) -> Row { x = nx; return self }
}

private func rows(_ r: Row...) -> [Element] { r.flatMap { $0.out } }
private func anchored(_ els: [Element], _ a: Anchor) -> [Element] { els.forEach { $0.anchor = a }; return els }

// ================= Các trang =================

enum Panels {

    static let gameKeyboard = Panel("Phím game", 16, 6,
        anchored(rows(
            Row(0).k("Esc", Hid.esc).digits([1, 2, 3, 4, 5]),
            Row(1).k("Tab", Hid.tab).letters("QWERT"),
            Row(2).k("Shift", Hid.lshift).letters("ASDFG"),
            Row(3).k("Ctrl", Hid.lctrl).letters("ZXCVB"),
            Row(4).k("Alt", Hid.lalt).k("Space", Hid.space, w: 5, h: 2),
            Row(5).k("~", Hid.grave)
        ), .left) + anchored(rows(
            Row(0, 10).fkeys(1...6),
            Row(1, 10).digits([6, 7, 8, 9, 0]).k("⌫", Hid.bksp),
            Row(2, 10).letters("YUIOP").k("Enter", Hid.enter, h: 2),
            Row(3, 10).letters("HJKLM"),
            Row(4, 10).letters("N").at(13).k("↑", Hid.up),
            Row(5, 12).k("←", Hid.left).k("↓", Hid.down).k("→", Hid.right)
        ), .right)
    ).with { $0.stack = true; $0.portraitOrder = [.right, .left] }

    private static let fullKeyboardPortrait = Panel("Bàn phím", 10, 7, rows(
        Row(0).digits([1, 2, 3, 4, 5, 6, 7, 8, 9, 0]),
        Row(1).letters("QWERTYUIOP"),
        Row(2).k("Tab", Hid.tab, style: 1).letters("ASDFGHJKL"),
        Row(3).k("Shift", Hid.lshift, w: 1.5).letters("ZXCVBNM").k("⌫", Hid.bksp, w: 1.5, style: 1),
        Row(4).k("Esc", Hid.esc, style: 1).k("`", Hid.grave).k("-", Hid.minus).k("=", Hid.equal)
            .k("[", Hid.lbracket).k("]", Hid.rbracket).k("\\", Hid.backslash).k(";", Hid.semicolon)
            .k("'", Hid.quote).k("/", Hid.slash),
        Row(5).k("Ctrl", Hid.lctrl, w: 1.2).k("Win", Hid.lgui, w: 1.1).k("Alt", Hid.lalt, w: 1.1)
            .k("Space", Hid.space, w: 4.6).k(",", Hid.comma).k(".", Hid.dot),
        Row(6).k("Caps", Hid.caps, w: 2, style: 1).k("←", Hid.left, w: 1.5).k("↑", Hid.up, w: 1.5)
            .k("↓", Hid.down, w: 1.5).k("→", Hid.right, w: 1.5).k("Enter", Hid.enter, w: 2, style: 1)
    )).with { $0.stack = true }

    static let fullKeyboard = Panel("Bàn phím", 15, 5, rows(
        Row(0).k("`", Hid.grave).digits([1, 2, 3, 4, 5, 6, 7, 8, 9, 0])
            .k("-", Hid.minus).k("=", Hid.equal).k("⌫", Hid.bksp, w: 2),
        Row(1).k("Tab", Hid.tab, w: 1.5).letters("QWERTYUIOP")
            .k("[", Hid.lbracket).k("]", Hid.rbracket).k("\\", Hid.backslash, w: 1.5),
        Row(2).k("Caps", Hid.caps, w: 1.75, style: 1).letters("ASDFGHJKL")
            .k(";", Hid.semicolon).k("'", Hid.quote).k("Enter", Hid.enter, w: 2.25),
        Row(3).k("Shift", Hid.lshift, w: 2.25).letters("ZXCVBNM")
            .k(",", Hid.comma).k(".", Hid.dot).k("/", Hid.slash).k("Shift", Hid.rshift, w: 2.75),
        Row(4).k("Ctrl", Hid.lctrl, w: 1.5).k("Win", Hid.lgui, w: 1.25).k("Alt", Hid.lalt, w: 1.25)
            .k("Space", Hid.space, w: 6).k("Esc", Hid.esc)
            .k("←", Hid.left).k("↑", Hid.up).k("↓", Hid.down).k("→", Hid.right)
    )).with { $0.portraitVariant = fullKeyboardPortrait }

    static let functionKeys = Panel("F1–F12", 12, 5, rows(
        Row(0).fkeys(1...6, w: 2),
        Row(1).fkeys(7...12, w: 2),
        Row(2).k("Esc", Hid.esc, w: 2).k("Tab", Hid.tab, w: 2).k("Insert", Hid.insert, w: 2)
            .k("Home", Hid.home, w: 2).k("PgUp", Hid.pgup, w: 2).k("PrtSc", Hid.prtsc, w: 2),
        Row(3).k("Ctrl", Hid.lctrl, w: 2).k("Shift", Hid.lshift, w: 2).k("Delete", Hid.delete, w: 2)
            .k("End", Hid.end, w: 2).k("PgDn", Hid.pgdn, w: 2).k("Alt", Hid.lalt, w: 2),
        Row(4).k("Win", Hid.lgui, w: 2).k("Alt+Tab", Hid.lalt, Hid.tab, w: 2, style: 1)
            .k("Alt+F4", Hid.lalt, Hid.f(4), w: 2, style: 1).k("Space", Hid.space, w: 2)
            .k("⌫", Hid.bksp, w: 2).k("Enter", Hid.enter, w: 2)
    )).with { $0.stack = true }

    static let shortcuts: Panel = {
        func cc(_ l: String, _ u: Int, _ x: CGFloat, _ y: CGFloat, _ w: CGFloat = 2.4) -> Element {
            btn(l, .consumer(u), x, y, w, 1.4, style: 1)
        }
        func key(_ l: String, _ c: Int, _ x: CGFloat, _ y: CGFloat, _ w: CGFloat, _ h: CGFloat, _ s: Int = 0) -> Element {
            btn(l, .keys([c]), x, y, w, h, style: s, anchor: .right)
        }
        return Panel("Phím tắt", 16, 6, [
            cc("⌂ Home", Hid.ccHome, 0.1, 0.1), cc("↩ Back", Hid.ccBack, 2.6, 0.1),
            cc("☰ Menu", Hid.ccMenu, 5.1, 0.1),
            btn("Đa nhiệm", .keys([Hid.lalt, Hid.tab]), 7.6, 0.1, 2.4, 1.4, style: 1),
            cc("🔉 Vol −", Hid.ccVolDown, 0.1, 1.6), cc("🔇 Tắt tiếng", Hid.ccMute, 2.6, 1.6),
            cc("🔊 Vol +", Hid.ccVolUp, 5.1, 1.6), cc("⏻ Nguồn", Hid.ccPower, 7.6, 1.6),
            cc("⏮", Hid.ccPrev, 0.1, 3.1, 1.9), cc("⏪", Hid.ccRewind, 2.1, 3.1, 1.9),
            cc("⏯", Hid.ccPlayPause, 4.1, 3.1, 1.9), cc("⏩", Hid.ccFastForward, 6.1, 3.1, 1.9),
            cc("⏭", Hid.ccNext, 8.1, 3.1, 1.9),
            cc("🔍 Tìm", Hid.ccSearch, 0.1, 4.6), cc("⏹ Dừng", Hid.ccStop, 2.6, 4.6),
            cc("🔅 Sáng −", Hid.ccBrightDown, 5.1, 4.6), cc("🔆 Sáng +", Hid.ccBrightUp, 7.6, 4.6),
            key("Esc", Hid.esc, 0.1, 0.1, 1.8, 1.8, 1),
            key("▲", Hid.up, 2.0, 0.1, 2.0, 1.9),
            key("⌫", Hid.bksp, 4.1, 0.1, 1.8, 1.8, 1),
            key("◀", Hid.left, 0.1, 2.05, 1.9, 1.9),
            key("OK", Hid.enter, 2.05, 2.05, 1.9, 1.9, 2),
            key("▶", Hid.right, 4.0, 2.05, 1.9, 1.9),
            btn("↩", .consumer(Hid.ccBack), 0.1, 4.1, 1.8, 1.8, style: 1, anchor: .right),
            key("▼", Hid.down, 2.0, 4.0, 2.0, 1.9),
            btn("⌂", .consumer(Hid.ccHome), 4.1, 4.1, 1.8, 1.8, style: 1, anchor: .right),
        ]).with { $0.square = true; $0.side = 6 }
    }()

    static let touchpad = Panel("Touchpad", 16, 6, [
        Element(.touchpad, 0, 0, 14, 5),
        Element(.scroll, 14, 0, 2, 6),
        btn("Chuột trái", .mouse(Hid.mouseLeft), 0, 5, 6, 1, style: 1),
        btn("Giữa", .mouse(Hid.mouseMiddle), 6, 5, 2, 1, style: 1),
        btn("Chuột phải", .mouse(Hid.mouseRight), 8, 5, 6, 1, style: 1),
    ])

    /// Chuột bay kiểu LG Magic Remote: cầm dọc như điều khiển, chĩa vào TV và lia tay.
    static let airMouse = Panel("Chuột bay", 4, 9, [
        btn("● Click", .mouse(Hid.mouseLeft), 0, 0, 3, 3, style: 2),
        Element(.scroll, 3, 0, 1, 3),
        btn("Chuột phải", .mouse(Hid.mouseRight), 0, 3, 2, 1, style: 1),
        btn("✋ Giữ = dừng", .airHold, 2, 3, 2, 1, style: 1),
        btn("↩ Back", .consumer(Hid.ccBack), 0, 4, 1, 1, style: 1),
        btn("⌂ Home", .consumer(Hid.ccHome), 1, 4, 1, 1, style: 1),
        btn("☰ Menu", .consumer(Hid.ccMenu), 2, 4, 1, 1, style: 1),
        btn("⏯", .consumer(Hid.ccPlayPause), 3, 4, 1, 1, style: 1),
        btn("🔉", .consumer(Hid.ccVolDown), 0, 5, 1, 1, style: 1),
        btn("🔇", .consumer(Hid.ccMute), 1, 5, 1, 1, style: 1),
        btn("🔊", .consumer(Hid.ccVolUp), 2, 5, 1, 1, style: 1),
        btn("⏻", .consumer(Hid.ccPower), 3, 5, 1, 1, style: 1),
        btn("↑", .keys([Hid.up]), 1, 6),
        btn("←", .keys([Hid.left]), 0, 7),
        btn("OK", .keys([Hid.enter]), 1, 7, style: 2),
        btn("→", .keys([Hid.right]), 2, 7),
        btn("↓", .keys([Hid.down]), 1, 8),
        btn("Esc", .keys([Hid.esc]), 3, 6, style: 1),
        btn("⌫", .keys([Hid.bksp]), 3, 7, style: 1),
        btn("Space", .keys([Hid.space]), 3, 8, style: 1),
    ]).with { $0.portrait = true; $0.airMouse = true }

    private static let gamepadPortrait = Panel("Tay cầm", 10, 13.6, [
        btn("L2", .pad(Hid.padL2), 0.2, 0.2, 2.3, 1, style: 1),
        btn("L1", .pad(Hid.padL1), 2.6, 0.2, 2.3, 1, style: 1),
        btn("R1", .pad(Hid.padR1), 5.1, 0.2, 2.3, 1, style: 1),
        btn("R2", .pad(Hid.padR2), 7.5, 0.2, 2.3, 1, style: 1),
        Element(.dpad, 0.2, 1.5, 4.4, 4.4),
        btn("Y", .pad(Hid.padY), 6.68, 1.5, 1.45, 1.45, style: 2),
        btn("X", .pad(Hid.padX), 5.2, 2.98, 1.45, 1.45, style: 2),
        btn("B", .pad(Hid.padB), 8.16, 2.98, 1.45, 1.45, style: 2),
        btn("A", .pad(Hid.padA), 6.68, 4.46, 1.45, 1.45, style: 2),
        btn("Select", .pad(Hid.padSelect), 0.3, 6.35, 2.3, 0.9, style: 1),
        btn("L3", .pad(Hid.padL3), 2.75, 6.35, 1.45, 0.9, style: 1),
        btn("⌂", .consumer(Hid.ccHome), 4.35, 6.15, 1.3, 1.3, style: 2),
        btn("R3", .pad(Hid.padR3), 5.8, 6.35, 1.45, 0.9, style: 1),
        btn("Start", .pad(Hid.padStart), 7.4, 6.35, 2.3, 0.9, style: 1),
        btn("↩ Back", .consumer(Hid.ccBack), 3.9, 7.65, 2.2, 0.9, style: 1),
        Element(.stick(right: false), 0.2, 8.8, 4.6, 4.6),
        Element(.stick(right: true), 5.2, 8.8, 4.6, 4.6),
    ]).with { $0.square = true; $0.side = 10 }

    /// Tay cầm cho giả lập trên Android TV (iPad không nhận tay cầm loại này).
    static let gamepad = Panel("Tay cầm", 21, 8, [
        btn("L2", .pad(Hid.padL2), 0.3, 0.2, 2.7, 1, style: 1),
        btn("L1", .pad(Hid.padL1), 3.1, 0.2, 2.7, 1, style: 1),
        Element(.dpad, 0.6, 1.6, 4.6, 4.6),
        btn("Select", .pad(Hid.padSelect), -3.9, 0.5, 2.2, 0.9, style: 1, anchor: .center),
        btn("⌂", .consumer(Hid.ccHome), -0.65, 0.35, 1.3, 1.3, style: 2, anchor: .center),
        btn("Start", .pad(Hid.padStart), 1.7, 0.5, 2.2, 0.9, style: 1, anchor: .center),
        btn("L3", .pad(Hid.padL3), -3.9, 1.95, 2.2, 0.9, style: 1, anchor: .center),
        btn("R3", .pad(Hid.padR3), 1.7, 1.95, 2.2, 0.9, style: 1, anchor: .center),
        btn("↩ Back", .consumer(Hid.ccBack), -1.1, 1.95, 2.2, 0.9, style: 1, anchor: .center),
        Element(.stick(right: false), -4.4, 3.2, 4.2, 4.6, anchor: .center),
        Element(.stick(right: true), 0.2, 3.2, 4.2, 4.6, anchor: .center),
        btn("R1", .pad(Hid.padR1), 0.2, 0.2, 2.7, 1, style: 1, anchor: .right),
        btn("R2", .pad(Hid.padR2), 3.0, 0.2, 2.7, 1, style: 1, anchor: .right),
        btn("Y", .pad(Hid.padY), 2.2, 1.55, 1.55, 1.55, style: 2, anchor: .right),
        btn("X", .pad(Hid.padX), 0.6, 3.15, 1.55, 1.55, style: 2, anchor: .right),
        btn("B", .pad(Hid.padB), 3.8, 3.15, 1.55, 1.55, style: 2, anchor: .right),
        btn("A", .pad(Hid.padA), 2.2, 4.75, 1.55, 1.55, style: 2, anchor: .right),
    ]).with { $0.square = true; $0.side = 6; $0.portraitVariant = gamepadPortrait }

    static let all: [Panel] = [gameKeyboard, fullKeyboard, functionKeys, shortcuts, touchpad, airMouse, gamepad]
}
