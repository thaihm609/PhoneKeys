import Foundation

/// Mã HID dùng chung với app Android và firmware ESP32.
enum Hid {
    static let idKeyboard: UInt8 = 1
    static let idMouse: UInt8 = 2
    static let idConsumer: UInt8 = 3
    static let idGamepad: UInt8 = 4

    // ---------- Bàn phím ----------
    static func letter(_ c: Character) -> Int { 0x04 + Int(Character(c.uppercased()).asciiValue! - 65) }
    static func digit(_ d: Int) -> Int { d == 0 ? 0x27 : 0x1D + d }
    static func f(_ n: Int) -> Int { 0x39 + n }

    static let enter = 0x28, esc = 0x29, bksp = 0x2A, tab = 0x2B, space = 0x2C
    static let minus = 0x2D, equal = 0x2E, lbracket = 0x2F, rbracket = 0x30, backslash = 0x31
    static let semicolon = 0x33, quote = 0x34, grave = 0x35, comma = 0x36, dot = 0x37, slash = 0x38
    static let caps = 0x39, prtsc = 0x46, insert = 0x49, home = 0x4A, pgup = 0x4B
    static let delete = 0x4C, end = 0x4D, pgdn = 0x4E
    static let right = 0x4F, left = 0x50, down = 0x51, up = 0x52
    static let lctrl = 0xE0, lshift = 0xE1, lalt = 0xE2, lgui = 0xE3, rshift = 0xE5

    static func isModifier(_ c: Int) -> Bool { (0xE0...0xE7).contains(c) }

    // ---------- Phím media / hệ thống ----------
    static let ccPower = 0x30, ccMenu = 0x40, ccBrightUp = 0x6F, ccBrightDown = 0x70
    static let ccFastForward = 0xB3, ccRewind = 0xB4, ccNext = 0xB5, ccPrev = 0xB6, ccStop = 0xB7
    static let ccPlayPause = 0xCD, ccMute = 0xE2, ccVolUp = 0xE9, ccVolDown = 0xEA
    static let ccSearch = 0x221, ccHome = 0x223, ccBack = 0x224

    // ---------- Tay cầm (1-based) ----------
    static let padA = 1, padB = 2, padX = 4, padY = 5, padL1 = 7, padR1 = 8, padL2 = 9, padR2 = 10
    static let padSelect = 11, padStart = 12, padMode = 13, padL3 = 14, padR3 = 15

    // ---------- Chuột ----------
    static let mouseLeft = 0, mouseRight = 1, mouseMiddle = 2
}
