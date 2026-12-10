import UIKit
import SwiftUI

/// Vẽ bàn phím + xử lý đa chạm (giữ nhiều phím, trượt ngón giữa các phím).
final class KeyboardTouchView: UIView {
    var layout: KeyLayout = Layouts.game {
        didSet { releaseAll(); setNeedsDisplay() }
    }
    var onReport: (([UInt8]) -> Void)?

    private var state = KeyState()
    private var touchKeys: [ObjectIdentifier: Int] = [:]   // ngón tay -> chỉ số phím
    private var lastReport = [UInt8](repeating: 0, count: 8)
    private let haptic = UIImpactFeedbackGenerator(style: .light)

    private let keyColor = UIColor(red: 0.17, green: 0.18, blue: 0.23, alpha: 1)
    private let modColor = UIColor(red: 0.23, green: 0.20, blue: 0.31, alpha: 1)
    private let downColor = UIColor(red: 0.31, green: 0.55, blue: 1.0, alpha: 1)

    override init(frame: CGRect) {
        super.init(frame: frame)
        isMultipleTouchEnabled = true
        isExclusiveTouch = false
        contentMode = .redraw
        backgroundColor = UIColor(red: 0.08, green: 0.09, blue: 0.11, alpha: 1)
        haptic.prepare()
    }
    required init?(coder: NSCoder) { fatalError() }

    private var cellW: CGFloat { bounds.width / layout.cols }
    private var cellH: CGFloat { bounds.height / layout.rows }

    override func draw(_ rect: CGRect) {
        let cw = cellW, ch = cellH
        let pad = min(cw, ch) * 0.06
        let font = UIFont.systemFont(ofSize: min(cw, ch) * 0.32, weight: .medium)
        let style = NSMutableParagraphStyle(); style.alignment = .center
        let attrs: [NSAttributedString.Key: Any] = [.font: font, .foregroundColor: UIColor.white, .paragraphStyle: style]

        for k in layout.keys {
            let r = CGRect(x: k.x * cw + pad, y: k.y * ch + pad, width: k.w * cw - 2 * pad, height: k.h * ch - 2 * pad)
            let color = state.isHeld(k.code) ? downColor : (Hid.isModifier(k.code) ? modColor : keyColor)
            color.setFill()
            UIBezierPath(roundedRect: r, cornerRadius: min(cw, ch) * 0.18).fill()
            let textH = font.lineHeight
            (k.label as NSString).draw(in: CGRect(x: r.minX, y: r.midY - textH / 2, width: r.width, height: textH),
                                       withAttributes: attrs)
        }
    }

    private func keyIndex(at p: CGPoint) -> Int? {
        let gx = p.x / cellW, gy = p.y / cellH
        return layout.keys.firstIndex { gx >= $0.x && gx < $0.x + $0.w && gy >= $0.y && gy < $0.y + $0.h }
    }

    override func touchesBegan(_ touches: Set<UITouch>, with event: UIEvent?) {
        touches.forEach { set($0, keyIndex(at: $0.location(in: self))) }
    }
    override func touchesMoved(_ touches: Set<UITouch>, with event: UIEvent?) {
        touches.forEach { set($0, keyIndex(at: $0.location(in: self))) }
    }
    override func touchesEnded(_ touches: Set<UITouch>, with event: UIEvent?) {
        touches.forEach { set($0, nil) }
    }
    override func touchesCancelled(_ touches: Set<UITouch>, with event: UIEvent?) {
        touches.forEach { set($0, nil) }
    }

    private func set(_ t: UITouch, _ idx: Int?) {
        let id = ObjectIdentifier(t)
        let old = touchKeys[id]
        if old == idx { return }
        if let o = old { state.release(layout.keys[o].code) }
        if let i = idx {
            touchKeys[id] = i
            state.press(layout.keys[i].code)
            haptic.impactOccurred()
        } else {
            touchKeys[id] = nil
        }
        emit()
    }

    func releaseAll() {
        touchKeys = [:]; state.clear(); emit()
    }

    private func emit() {
        let r = state.report()
        if r != lastReport {
            lastReport = r
            onReport?(r)
        }
        setNeedsDisplay()
    }
}

struct KeyboardRepresentable: UIViewRepresentable {
    let layout: KeyLayout
    let onReport: ([UInt8]) -> Void

    func makeUIView(context: Context) -> KeyboardTouchView {
        let v = KeyboardTouchView()
        v.layout = layout
        v.onReport = onReport
        return v
    }

    func updateUIView(_ v: KeyboardTouchView, context: Context) {
        v.onReport = onReport
        if v.layout.name != layout.name { v.layout = layout }
    }
}
