import Foundation
import CoreMotion
import UIKit

/// Chuột bay kiểu LG Magic Remote dựa trên con quay hồi chuyển.
/// Tốc độ quay chiếu lên trục thẳng đứng → lia trái/phải; lên trục ngang vuông góc hướng chĩa → hất lên/xuống.
final class AirMouse {
    private let motion = CMMotionManager()
    private let opQueue: OperationQueue = {
        let q = OperationQueue()
        q.name = "phonekeys.air"
        q.maxConcurrentOperationCount = 1
        q.qualityOfService = .userInteractive
        return q
    }()
    private let link: BLEBridge
    private let paused: () -> Bool

    var speed: Double = 1
    /// Hướng giao diện hiện tại (cập nhật khi xoay màn hình).
    var orientation: UIInterfaceOrientation = .portrait

    var available: Bool { motion.isDeviceMotionAvailable }
    private var running = false
    private var lastT: TimeInterval = 0

    init(link: BLEBridge, paused: @escaping () -> Bool) {
        self.link = link
        self.paused = paused
    }

    func start() {
        guard !running, motion.isDeviceMotionAvailable else { return }
        running = true
        lastT = 0
        motion.deviceMotionUpdateInterval = 1.0 / 200.0
        motion.startDeviceMotionUpdates(using: .xArbitraryZVertical, to: opQueue) { [weak self] m, _ in
            if let m { self?.handle(m) }
        }
    }

    func stop() {
        guard running else { return }
        running = false
        motion.stopDeviceMotionUpdates()
    }

    private func handle(_ m: CMDeviceMotion) {
        let dt = lastT == 0 ? 0 : m.timestamp - lastT
        lastT = m.timestamp
        if dt <= 0 || dt > 0.1 || paused() { return }

        // iOS: gravity hướng xuống đất → trục "lên" là -gravity (toạ độ máy)
        guard let up = norm([-m.gravity.x, -m.gravity.y, -m.gravity.z]) else { return }

        // Hướng chĩa = cạnh trên giao diện; nếu máy đang dựng đứng thì dùng mặt lưng máy
        var p: [Double]
        switch orientation {
        case .landscapeRight: p = [1, 0, 0]
        case .landscapeLeft: p = [-1, 0, 0]
        case .portraitUpsideDown: p = [0, -1, 0]
        default: p = [0, 1, 0]
        }
        if abs(dot(p, up)) > 0.75 { p = [0, 0, -1] }
        let pu = dot(p, up)
        guard let ph = norm([p[0] - pu * up[0], p[1] - pu * up[1], p[2] - pu * up[2]]) else { return }
        let right = cross(ph, up)

        let w = [m.rotationRate.x, m.rotationRate.y, m.rotationRate.z]
        let yaw = soft(dot(w, up))       // dương = quay sang trái
        let pitch = soft(dot(w, right))  // dương = hất lên

        let k = 1100 * speed
        let ax = 0.85 + 0.25 * min(abs(yaw) / 1.5, 2)
        let ay = 0.85 + 0.25 * min(abs(pitch) / 1.5, 2)
        link.mouseMove(dx: -yaw * dt * k * ax, dy: -pitch * dt * k * ay)
    }

    private func soft(_ v: Double) -> Double {
        let dead = 0.012
        return abs(v) < dead ? 0 : v - (v > 0 ? dead : -dead)
    }

    private func dot(_ a: [Double], _ b: [Double]) -> Double { a[0] * b[0] + a[1] * b[1] + a[2] * b[2] }

    private func cross(_ a: [Double], _ b: [Double]) -> [Double] {
        [a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]]
    }

    private func norm(_ a: [Double]) -> [Double]? {
        let l = dot(a, a).squareRoot()
        return l < 1e-3 ? nil : [a[0] / l, a[1] / l, a[2] / l]
    }
}
