import Foundation
import CoreGraphics

/// Gom mọi nút đang giữ thành report HID, chỉ gửi khi trạng thái đổi. Dùng trên luồng chính.
final class InputState {
    private let link: BLEBridge

    private var keys: [Int: Int] = [:]
    private var keyOrder: [Int] = []
    private var consumers: [Int: Int] = [:]
    private var consumerOrder: [Int] = []
    private var mouse = [Int](repeating: 0, count: 5)
    private var padButtons = [Int](repeating: 0, count: 16)
    private var dirs = [Int](repeating: 0, count: 4)
    private var axes = [Int](repeating: 0, count: 4)   // LX LY RX RY
    private var airHold = 0

    private var lastKeyboard = [UInt8](repeating: 0, count: 8)
    private var lastConsumer = 0
    private var lastMouse = 0
    private var lastPadButtons = 0
    private var lastHat = 8
    private var lastAxes = [Int](repeating: 0, count: 4)

    var airPaused: Bool { airHold > 0 }

    init(link: BLEBridge) { self.link = link }

    func press(_ a: Action) { change(a, 1) }
    func release(_ a: Action) { change(a, -1) }

    func click(_ bit: Int) { press(.mouse(bit)); release(.mouse(bit)) }

    private func bump(_ map: inout [Int: Int], _ order: inout [Int], _ code: Int, _ d: Int) {
        let n = (map[code] ?? 0) + d
        if n <= 0 {
            map[code] = nil
            order.removeAll { $0 == code }
        } else {
            if map[code] == nil { order.append(code) }
            map[code] = n
        }
    }

    private func change(_ a: Action, _ d: Int) {
        switch a {
        case .keys(let codes):
            codes.forEach { bump(&keys, &keyOrder, $0, d) }; syncKeyboard()
        case .consumer(let u):
            bump(&consumers, &consumerOrder, u, d); syncConsumer()
        case .mouse(let bit):
            mouse[bit] = max(0, mouse[bit] + d); syncMouse()
        case .pad(let b):
            padButtons[b - 1] = max(0, padButtons[b - 1] + d); syncPad()
        case .dir(let i):
            dirs[i] = max(0, dirs[i] + d); syncPad()
        case .airHold:
            airHold = max(0, airHold + d)
        }
    }

    /// x, y trong -1…1 (y dương = xuống).
    func setStick(right: Bool, x: CGFloat, y: CGFloat) {
        let ix = max(-127, min(127, Int((x * 127).rounded())))
        let iy = max(-127, min(127, Int((y * 127).rounded())))
        if right { axes[2] = ix; axes[3] = iy } else { axes[0] = ix; axes[1] = iy }
        syncPad()
    }

    func releaseAll() {
        keys = [:]; keyOrder = []; consumers = [:]; consumerOrder = []
        mouse = mouse.map { _ in 0 }; padButtons = padButtons.map { _ in 0 }; dirs = dirs.map { _ in 0 }
        axes = [0, 0, 0, 0]; airHold = 0
        syncKeyboard(); syncConsumer(); syncMouse(); syncPad()
    }

    private func syncKeyboard() {
        var r = [UInt8](repeating: 0, count: 8)
        var mods = 0
        var i = 2
        for c in keyOrder {
            if Hid.isModifier(c) { mods |= 1 << (c - 0xE0) }
            else if i < 8 { r[i] = UInt8(c & 0xFF); i += 1 }
        }
        r[0] = UInt8(mods)
        if r != lastKeyboard { lastKeyboard = r; link.keyboard(r) }
    }

    private func syncConsumer() {
        let u = consumerOrder.last ?? 0
        if u != lastConsumer { lastConsumer = u; link.consumer(u) }
    }

    private func syncMouse() {
        var b = 0
        for i in 0..<mouse.count where mouse[i] > 0 { b |= 1 << i }
        if b != lastMouse { lastMouse = b; link.mouseButtons(b) }
    }

    private func syncPad() {
        var b = 0
        for i in 0..<padButtons.count where padButtons[i] > 0 { b |= 1 << i }
        let up = dirs[0] > 0, right = dirs[1] > 0, down = dirs[2] > 0, left = dirs[3] > 0
        let hat: Int
        switch (up, right, down, left) {
        case (true, true, _, _): hat = 1
        case (_, true, true, _): hat = 3
        case (_, _, true, true): hat = 5
        case (true, _, _, true): hat = 7
        case (true, _, _, _): hat = 0
        case (_, true, _, _): hat = 2
        case (_, _, true, _): hat = 4
        case (_, _, _, true): hat = 6
        default: hat = 8
        }
        let buttonsChanged = b != lastPadButtons || hat != lastHat
        if !buttonsChanged && axes == lastAxes { return }
        lastPadButtons = b; lastHat = hat; lastAxes = axes
        let r: [UInt8] = [UInt8(b & 0xFF), UInt8((b >> 8) & 0xFF), UInt8(hat),
                          UInt8(bitPattern: Int8(axes[0])), UInt8(bitPattern: Int8(axes[1])),
                          UInt8(bitPattern: Int8(axes[2])), UInt8(bitPattern: Int8(axes[3]))]
        link.gamepad(r, urgent: buttonsChanged)
    }
}
