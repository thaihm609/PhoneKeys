import CoreGraphics

/// Một phím. x, y, w, h tính theo ô lưới. Giống hệt bố cục bên app Android.
struct Key {
    let label: String
    let code: UInt8          // HID usage code (page 0x07)
    let x: CGFloat, y: CGFloat
    var w: CGFloat = 1, h: CGFloat = 1
}

struct KeyLayout {
    let name: String
    let cols: CGFloat, rows: CGFloat
    let keys: [Key]
}

enum Hid {
    static func letter(_ c: Character) -> UInt8 { 0x04 + (Character(c.uppercased()).asciiValue! - 65) }
    static func digit(_ d: Int) -> UInt8 { d == 0 ? 0x27 : UInt8(0x1D + d) }
    static func f(_ n: Int) -> UInt8 { UInt8(0x39 + n) }

    static let enter: UInt8 = 0x28, esc: UInt8 = 0x29, bksp: UInt8 = 0x2A, tab: UInt8 = 0x2B
    static let space: UInt8 = 0x2C, minus: UInt8 = 0x2D, equal: UInt8 = 0x2E
    static let lbracket: UInt8 = 0x2F, rbracket: UInt8 = 0x30, backslash: UInt8 = 0x31
    static let semicolon: UInt8 = 0x33, quote: UInt8 = 0x34, grave: UInt8 = 0x35
    static let comma: UInt8 = 0x36, dot: UInt8 = 0x37, slash: UInt8 = 0x38, caps: UInt8 = 0x39
    static let right: UInt8 = 0x4F, left: UInt8 = 0x50, down: UInt8 = 0x51, up: UInt8 = 0x52
    static let lctrl: UInt8 = 0xE0, lshift: UInt8 = 0xE1, lalt: UInt8 = 0xE2, lgui: UInt8 = 0xE3
    static let rshift: UInt8 = 0xE5

    static func isModifier(_ c: UInt8) -> Bool { c >= 0xE0 && c <= 0xE7 }
}

private final class Row {
    let y: CGFloat
    var x: CGFloat
    var keys: [Key] = []
    init(_ y: CGFloat, _ x: CGFloat = 0) { self.y = y; self.x = x }

    @discardableResult func k(_ label: String, _ code: UInt8, w: CGFloat = 1, h: CGFloat = 1) -> Row {
        keys.append(Key(label: label, code: code, x: x, y: y, w: w, h: h)); x += w; return self
    }
    @discardableResult func letters(_ s: String) -> Row { s.forEach { k(String($0), Hid.letter($0)) }; return self }
    @discardableResult func digits(_ ds: [Int]) -> Row { ds.forEach { k("\($0)", Hid.digit($0)) }; return self }
    @discardableResult func fkeys(_ ns: ClosedRange<Int>) -> Row { ns.forEach { k("F\($0)", Hid.f($0)) }; return self }
    @discardableResult func at(_ nx: CGFloat) -> Row { x = nx; return self }
}

enum Layouts {
    /// Bố cục chơi game, 16 × 6 ô.
    static let game: KeyLayout = {
        var keys: [Key] = []
        keys += Row(0).k("Esc", Hid.esc).digits([1, 2, 3, 4, 5]).keys
        keys += Row(1).k("Tab", Hid.tab).letters("QWERT").keys
        keys += Row(2).k("Shift", Hid.lshift).letters("ASDFG").keys
        keys += Row(3).k("Ctrl", Hid.lctrl).letters("ZXCVB").keys
        keys += Row(4).k("Alt", Hid.lalt).k("Space", Hid.space, w: 5, h: 2).keys
        keys += Row(5).k("~", Hid.grave).keys

        keys += Row(0, 10).fkeys(1...6).keys
        keys += Row(1, 10).digits([6, 7, 8, 9, 0]).k("⌫", Hid.bksp).keys
        keys += Row(2, 10).letters("YUIOP").k("Enter", Hid.enter, h: 2).keys
        keys += Row(3, 10).letters("HJKLM").keys
        keys += Row(4, 10).letters("N").at(13).k("↑", Hid.up).keys
        keys += Row(5, 12).k("←", Hid.left).k("↓", Hid.down).k("→", Hid.right).keys
        return KeyLayout(name: "Game", cols: 16, rows: 6, keys: keys)
    }()

    /// Bàn phím đầy đủ để gõ chữ, 15 × 5 ô.
    static let full: KeyLayout = {
        var keys: [Key] = []
        keys += Row(0).k("`", Hid.grave).digits([1, 2, 3, 4, 5, 6, 7, 8, 9, 0])
            .k("-", Hid.minus).k("=", Hid.equal).k("⌫", Hid.bksp, w: 2).keys
        keys += Row(1).k("Tab", Hid.tab, w: 1.5).letters("QWERTYUIOP")
            .k("[", Hid.lbracket).k("]", Hid.rbracket).k("\\", Hid.backslash, w: 1.5).keys
        keys += Row(2).k("Caps", Hid.caps, w: 1.75).letters("ASDFGHJKL")
            .k(";", Hid.semicolon).k("'", Hid.quote).k("Enter", Hid.enter, w: 2.25).keys
        keys += Row(3).k("Shift", Hid.lshift, w: 2.25).letters("ZXCVBNM")
            .k(",", Hid.comma).k(".", Hid.dot).k("/", Hid.slash).k("Shift", Hid.rshift, w: 2.75).keys
        keys += Row(4).k("Ctrl", Hid.lctrl, w: 1.5).k("Win", Hid.lgui, w: 1.25).k("Alt", Hid.lalt, w: 1.25)
            .k("Space", Hid.space, w: 6).k("Esc", Hid.esc)
            .k("←", Hid.left).k("↑", Hid.up).k("↓", Hid.down).k("→", Hid.right).keys
        return KeyLayout(name: "Full", cols: 15, rows: 5, keys: keys)
    }()

    static let all = [game, full]
}

/// Gom phím đang giữ thành report 8 byte: [modifier, 0, k1..k6].
struct KeyState {
    private var counts: [UInt8: Int] = [:]
    private var order: [UInt8] = []

    mutating func press(_ c: UInt8) {
        if counts[c] == nil { order.append(c) }
        counts[c, default: 0] += 1
    }
    mutating func release(_ c: UInt8) {
        guard let n = counts[c] else { return }
        if n <= 1 { counts[c] = nil; order.removeAll { $0 == c } } else { counts[c] = n - 1 }
    }
    mutating func clear() { counts = [:]; order = [] }
    func isHeld(_ c: UInt8) -> Bool { counts[c] != nil }

    func report() -> [UInt8] {
        var r = [UInt8](repeating: 0, count: 8)
        var i = 2
        for c in order {
            if Hid.isModifier(c) { r[0] |= 1 << (c - 0xE0) }
            else if i < 8 { r[i] = c; i += 1 }
        }
        return r
    }
}
