import UIKit
import SwiftUI

/// Vẽ một trang điều khiển và xử lý đa chạm (giữ nhiều nút, trượt ngón, cần analog, touchpad…).
final class ControlView: UIView {

    var panel: Panel = Panels.gameKeyboard {
        didSet { if panel !== oldValue { releaseAll(); relayout(); setNeedsDisplay() } }
    }
    var input: InputState!
    var link: BLEBridge!
    var touchSpeed: CGFloat = 1.5
    var haptics = true

    private final class Track {
        var el: Element?
        let downX: CGFloat, downY: CGFloat
        let downT = CACurrentMediaTime()
        var lastX: CGFloat, lastY: CGFloat
        var originX: CGFloat, originY: CGFloat
        var knobX: CGFloat = 0, knobY: CGFloat = 0
        var dirMask = 0
        init(_ el: Element?, _ p: CGPoint) {
            self.el = el; downX = p.x; downY = p.y; lastX = p.x; lastY = p.y; originX = p.x; originY = p.y
        }
    }

    private var tracks: [ObjectIdentifier: Track] = [:]
    private var scrollAcc: CGFloat = 0
    private var tpFingers = 0
    private var tpMoved = false
    private var tpStart: CFTimeInterval = 0
    private let slop: CGFloat = 10
    private let scrollStep: CGFloat = 26
    private let haptic = UIImpactFeedbackGenerator(style: .light)

    private let cKey = UIColor(red: 0.17, green: 0.18, blue: 0.23, alpha: 1)
    private let cMod = UIColor(red: 0.21, green: 0.20, blue: 0.28, alpha: 1)
    private let cRound = UIColor(red: 0.18, green: 0.23, blue: 0.32, alpha: 1)
    private let cDown = UIColor(red: 0.31, green: 0.55, blue: 1.0, alpha: 1)
    private let cArea = UIColor(red: 0.12, green: 0.13, blue: 0.17, alpha: 1)
    private let cLine = UIColor(red: 0.23, green: 0.25, blue: 0.31, alpha: 1)
    private let cHint = UIColor(red: 0.48, green: 0.52, blue: 0.59, alpha: 1)

    override init(frame: CGRect) {
        super.init(frame: frame)
        isMultipleTouchEnabled = true
        contentMode = .redraw
        backgroundColor = UIColor(red: 0.08, green: 0.09, blue: 0.11, alpha: 1)
        haptic.prepare()
    }
    required init?(coder: NSCoder) { fatalError() }

    // ================= Bố cục =================

    private var cur: Panel {
        bounds.height > bounds.width ? (panel.portraitVariant ?? panel) : panel
    }
    private var cw: CGFloat { bounds.width / cur.cols }
    private var ch: CGFloat { bounds.height / cur.rows }
    private var ux: CGFloat = 1, uy: CGFloat = 1
    private var origins: [Anchor: CGPoint] = [:]
    private var lastSize = CGSize.zero

    private var unit: CGFloat { origins.isEmpty ? min(cw, ch) : min(ux, uy) }

    override func layoutSubviews() {
        super.layoutSubviews()
        if bounds.size != lastSize {
            lastSize = bounds.size
            releaseAll()
            relayout()
            setNeedsDisplay()
        }
    }

    private func relayout() {
        origins = [:]
        let p = cur
        let W = bounds.width, H = bounds.height
        guard W > 0, H > 0 else { return }
        if H > W && (p.square || p.stack) {
            let boxes: [(Anchor, CGRect)] = p.portraitOrder.compactMap { a in
                let els = p.elements.filter { $0.anchor == a }
                guard !els.isEmpty else { return nil }
                let minX = els.map { $0.x }.min()!, minY = els.map { $0.y }.min()!
                let maxX = els.map { $0.x + $0.w }.max()!, maxY = els.map { $0.y + $0.h }.max()!
                return (a, CGRect(x: minX, y: minY, width: maxX - minX, height: maxY - minY))
            }
            guard !boxes.isEmpty else { return }
            let gap: CGFloat = 0.35, bottom: CGFloat = 0.35
            let totalH = boxes.reduce(0) { $0 + $1.1.height } + gap * CGFloat(boxes.count - 1) + bottom
            let maxW = boxes.map { $0.1.width }.max()! + 0.2
            var x = W / maxW, y = H / totalH
            if p.square { let u = min(x, y); x = u; y = u } else { y = min(y, x * 1.3) }
            ux = x; uy = y
            var top = H - totalH * uy
            for (a, b) in boxes {
                origins[a] = CGPoint(x: (W - b.width * ux) / 2 - b.minX * ux, y: top - b.minY * uy)
                top += (b.height + gap) * uy
            }
            return
        }
        if p.square {
            let u = min(W / p.cols, H / p.rows)
            ux = u; uy = u
            let y0 = (H - p.rows * u) / 2
            origins[.left] = CGPoint(x: 0, y: y0)
            origins[.center] = CGPoint(x: W / 2, y: y0)
            origins[.right] = CGPoint(x: W - p.side * u, y: y0)
        }
    }

    private func rect(_ e: Element, pad: CGFloat? = nil) -> CGRect {
        let pd = pad ?? unit * 0.05
        if let o = origins[e.anchor] {
            return CGRect(x: o.x + e.x * ux + pd, y: o.y + e.y * uy + pd,
                          width: e.w * ux - 2 * pd, height: e.h * uy - 2 * pd)
        }
        return CGRect(x: e.x * cw + pd, y: e.y * ch + pd, width: e.w * cw - 2 * pd, height: e.h * ch - 2 * pd)
    }

    private func hit(_ p: CGPoint) -> Element? {
        cur.elements.last { rect($0, pad: 0).contains(p) }
    }

    // ================= Vẽ =================

    private func faceColor(_ a: Action) -> UIColor? {
        guard case .pad(let b) = a else { return nil }
        switch b {
        case Hid.padA: return UIColor(red: 0.18, green: 0.49, blue: 0.31, alpha: 1)
        case Hid.padB: return UIColor(red: 0.62, green: 0.23, blue: 0.23, alpha: 1)
        case Hid.padX: return UIColor(red: 0.18, green: 0.37, blue: 0.66, alpha: 1)
        case Hid.padY: return UIColor(red: 0.66, green: 0.54, blue: 0.16, alpha: 1)
        default: return nil
        }
    }

    override func draw(_ r: CGRect) {
        let u = unit
        let radius = u * 0.18
        for e in cur.elements {
            let rc = rect(e)
            switch e.kind {
            case .button(let label, let action, let style):
                let held = tracks.values.contains { $0.el === e }
                let color = held ? cDown : (style == 2 ? (faceColor(action) ?? cRound) : (style == 1 ? cMod : cKey))
                color.setFill()
                if style == 2 {
                    let d = min(rc.width, rc.height)
                    UIBezierPath(ovalIn: CGRect(x: rc.midX - d / 2, y: rc.midY - d / 2, width: d, height: d)).fill()
                } else {
                    UIBezierPath(roundedRect: rc, cornerRadius: radius).fill()
                }
                let size = min(min(rc.width, rc.height) * 0.36, u * 0.4)
                drawLabel(label, in: rc, size: size, color: .white)
            case .touchpad:
                cArea.setFill(); UIBezierPath(roundedRect: rc, cornerRadius: radius).fill()
                drawLabel("1 ngón: di chuột · chạm: click · 2 ngón: cuộn / chạm = chuột phải",
                          in: rc.insetBy(dx: rc.width * 0.15, dy: 0), size: u * 0.3, color: cHint)
            case .scroll:
                cArea.setFill(); UIBezierPath(roundedRect: rc, cornerRadius: radius).fill()
                cLine.setStroke()
                var y = rc.minY + (scrollAcc.truncatingRemainder(dividingBy: scrollStep) + scrollStep)
                    .truncatingRemainder(dividingBy: scrollStep)
                while y < rc.maxY {
                    let path = UIBezierPath()
                    path.move(to: CGPoint(x: rc.minX + rc.width * 0.3, y: y))
                    path.addLine(to: CGPoint(x: rc.maxX - rc.width * 0.3, y: y))
                    path.lineWidth = 2; path.stroke()
                    y += scrollStep
                }
                drawLabel("⇕", in: rc, size: u * 0.3, color: cHint)
            case .stick(let right):
                let t = tracks.values.first { $0.el === e }
                let m = min(rc.width, rc.height)
                let base = m * 0.36
                cArea.setFill()
                UIBezierPath(ovalIn: CGRect(x: rc.midX - m * 0.48, y: rc.midY - m * 0.48, width: m * 0.96, height: m * 0.96)).fill()
                let cx = t?.originX ?? rc.midX, cy = t?.originY ?? rc.midY
                cLine.setStroke()
                let ring = UIBezierPath(ovalIn: CGRect(x: cx - base, y: cy - base, width: base * 2, height: base * 2))
                ring.lineWidth = 2; ring.stroke()
                let kx = cx + (t?.knobX ?? 0) * base, ky = cy + (t?.knobY ?? 0) * base
                cDown.setFill()
                UIBezierPath(ovalIn: CGRect(x: kx - base * 0.45, y: ky - base * 0.45, width: base * 0.9, height: base * 0.9)).fill()
                if t == nil { drawLabel(right ? "R" : "L", in: rc, size: u * 0.28, color: cHint) }
            case .dpad:
                let mask = tracks.values.filter { $0.el === e }.reduce(0) { $0 | $1.dirMask }
                drawDpad(rc, mask: mask, radius: radius)
            }
        }
    }

    private func drawLabel(_ text: String, in rc: CGRect, size: CGFloat, color: UIColor) {
        let style = NSMutableParagraphStyle()
        style.alignment = .center
        style.lineBreakMode = .byWordWrapping
        let attrs: [NSAttributedString.Key: Any] = [
            .font: UIFont.systemFont(ofSize: size, weight: .medium),
            .foregroundColor: color, .paragraphStyle: style,
        ]
        let s = text as NSString
        let bound = s.boundingRect(with: CGSize(width: rc.width * 0.94, height: rc.height),
                                   options: [.usesLineFragmentOrigin], attributes: attrs, context: nil)
        s.draw(with: CGRect(x: rc.minX + rc.width * 0.03, y: rc.midY - bound.height / 2,
                            width: rc.width * 0.94, height: bound.height),
               options: [.usesLineFragmentOrigin], attributes: attrs, context: nil)
    }

    private func drawDpad(_ rc: CGRect, mask: Int, radius: CGFloat) {
        let s = min(rc.width, rc.height)
        let cx = rc.midX, cy = rc.midY, arm = s / 3
        let cells: [(Int, CGRect)] = [
            (0, CGRect(x: cx - arm / 2, y: cy - arm * 1.5, width: arm, height: arm)),
            (1, CGRect(x: cx + arm / 2, y: cy - arm / 2, width: arm, height: arm)),
            (2, CGRect(x: cx - arm / 2, y: cy + arm / 2, width: arm, height: arm)),
            (3, CGRect(x: cx - arm * 1.5, y: cy - arm / 2, width: arm, height: arm)),
        ]
        cKey.setFill()
        UIRectFill(CGRect(x: cx - arm / 2, y: cy - arm / 2, width: arm, height: arm))
        let arrows = ["▲", "▶", "▼", "◀"]
        for (d, cell) in cells {
            (mask & (1 << d) != 0 ? cDown : cKey).setFill()
            UIBezierPath(roundedRect: cell, cornerRadius: radius).fill()
            drawLabel(arrows[d], in: cell, size: arm * 0.4, color: .white)
        }
    }

    // ================= Chạm =================

    private func tick() { if haptics { haptic.impactOccurred() } }

    override func touchesBegan(_ touches: Set<UITouch>, with event: UIEvent?) {
        for t in touches {
            let p = t.location(in: self)
            let tr = Track(hit(p), p)
            tracks[ObjectIdentifier(t)] = tr
            begin(tr)
        }
        setNeedsDisplay()
    }

    override func touchesMoved(_ touches: Set<UITouch>, with event: UIEvent?) {
        for t in touches {
            guard let tr = tracks[ObjectIdentifier(t)] else { continue }
            move(tr, t.location(in: self))
        }
        setNeedsDisplay()
    }

    override func touchesEnded(_ touches: Set<UITouch>, with event: UIEvent?) {
        for t in touches {
            if let tr = tracks.removeValue(forKey: ObjectIdentifier(t)) { end(tr) }
        }
        setNeedsDisplay()
    }

    override func touchesCancelled(_ touches: Set<UITouch>, with event: UIEvent?) {
        touchesEnded(touches, with: event)
    }

    private func isTouchpad(_ e: Element?) -> Bool {
        if let e, case .touchpad = e.kind { return true }
        return false
    }

    private func begin(_ t: Track) {
        guard let el = t.el else { return }
        switch el.kind {
        case .button(_, let a, _): input.press(a); tick()
        case .stick(let right): input.setStick(right: right, x: 0, y: 0)
        case .dpad: updateDpad(t, el, CGPoint(x: t.downX, y: t.downY))
        case .touchpad:
            let n = tracks.values.filter { isTouchpad($0.el) }.count
            if n <= 1 { tpFingers = 1; tpMoved = false; tpStart = t.downT } else { tpFingers = max(tpFingers, n) }
        case .scroll: break
        }
    }

    private func move(_ t: Track, _ p: CGPoint) {
        let dx = p.x - t.lastX, dy = p.y - t.lastY
        t.lastX = p.x; t.lastY = p.y
        let el = t.el
        if el == nil || el!.isButton {
            // Trượt ngón sang nút khác
            let n = hit(p)
            if n !== el && ((el?.isButton ?? false) || (n?.isButton ?? false)) {
                if let el, case .button(_, let a, _) = el.kind { input.release(a) }
                if let n, case .button(_, let a, _) = n.kind { input.press(a); tick(); t.el = n } else { t.el = nil }
            }
            return
        }
        switch el!.kind {
        case .stick(let right):
            let rc = rect(el!)
            let base = min(rc.width, rc.height) * 0.36
            var vx = (p.x - t.originX) / base, vy = (p.y - t.originY) / base
            let len = (vx * vx + vy * vy).squareRoot()
            if len > 1 {
                t.originX = p.x - vx / len * base; t.originY = p.y - vy / len * base
                vx /= len; vy /= len
            }
            t.knobX = vx; t.knobY = vy
            input.setStick(right: right, x: vx, y: vy)
        case .dpad: updateDpad(t, el!, p)
        case .touchpad:
            if hypot(p.x - t.downX, p.y - t.downY) > slop { tpMoved = true }
            let fingers = tracks.values.filter { isTouchpad($0.el) }.count
            if fingers >= 2 {
                scroll(dy / CGFloat(fingers))
            } else {
                let accel = 1 + min(hypot(dx, dy) / 25, 1.5)
                link.mouseMove(dx: Double(dx * touchSpeed * accel), dy: Double(dy * touchSpeed * accel))
            }
        case .scroll: scroll(dy)
        case .button: break
        }
    }

    private func scroll(_ dy: CGFloat) {
        scrollAcc += dy
        let ticks = Int(scrollAcc / scrollStep)
        if ticks != 0 {
            scrollAcc -= CGFloat(ticks) * scrollStep
            link.mouseScroll(Double(ticks))
            tick()
        }
    }

    private func end(_ t: Track) {
        guard let el = t.el else { return }
        switch el.kind {
        case .button(_, let a, _): input.release(a)
        case .stick(let right): input.setStick(right: right, x: 0, y: 0)
        case .dpad: setDirs(t, 0)
        case .touchpad:
            let remaining = tracks.values.filter { isTouchpad($0.el) }.count
            if remaining == 0 && !tpMoved && CACurrentMediaTime() - tpStart < 0.25 {
                input.click(tpFingers >= 2 ? Hid.mouseRight : Hid.mouseLeft)
                tick()
            }
        case .scroll: break
        }
    }

    private func updateDpad(_ t: Track, _ el: Element, _ p: CGPoint) {
        let rc = rect(el)
        let vx = p.x - rc.midX, vy = p.y - rc.midY
        let dead = min(rc.width, rc.height) * 0.12
        var mask = 0
        if hypot(vx, vy) >= dead {
            let sector = Int(((atan2(vy, vx) + .pi / 8 + 2 * .pi) / (.pi / 4))) % 8
            // 0 phải, 1 phải-xuống, 2 xuống, 3 xuống-trái, 4 trái, 5 trái-lên, 6 lên, 7 lên-phải
            mask = [0b0010, 0b0110, 0b0100, 0b1100, 0b1000, 0b1001, 0b0001, 0b0011][sector]
        }
        setDirs(t, mask)
    }

    private func setDirs(_ t: Track, _ mask: Int) {
        if mask == t.dirMask { return }
        for d in 0..<4 {
            let was = t.dirMask & (1 << d) != 0, now = mask & (1 << d) != 0
            if was && !now { input.release(.dir(d)) }
            if !was && now { input.press(.dir(d)) }
        }
        if mask != 0 { tick() }
        t.dirMask = mask
    }

    func releaseAll() {
        tracks = [:]
        scrollAcc = 0
        input?.releaseAll()
        setNeedsDisplay()
    }
}

struct ControlRepresentable: UIViewRepresentable {
    let panel: Panel
    let input: InputState
    let link: BLEBridge
    let touchSpeed: Double
    let haptics: Bool

    func makeUIView(context: Context) -> ControlView {
        let v = ControlView()
        v.input = input
        v.link = link
        v.panel = panel
        return v
    }

    func updateUIView(_ v: ControlView, context: Context) {
        v.touchSpeed = CGFloat(touchSpeed)
        v.haptics = haptics
        v.panel = panel
    }
}
