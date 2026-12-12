import Foundation
import CoreBluetooth

/// Kết nối tới mạch ESP32 "PhoneKeys Bridge" và gửi report HID.
/// (iOS không cho app tự làm thiết bị Bluetooth HID, nên ESP32 đóng vai thay.)
///
/// Giảm độ trễ: CoreBluetooth chạy trên hàng đợi riêng ưu tiên cao; nút bấm gửi ngay theo
/// thứ tự; chuyển động chuột / cần analog được gộp theo nhịp kết nối BLE (15 ms) để không dồn hàng.
final class BLEBridge: NSObject, ObservableObject {
    // Phải trùng với firmware ESP32 (src/main.cpp)
    static let serviceUUID = CBUUID(string: "7F1E0001-5B6A-4C1E-9D3A-6B1F2C3D4E5F")
    static let reportUUID  = CBUUID(string: "7F1E0002-5B6A-4C1E-9D3A-6B1F2C3D4E5F")
    static let statusUUID  = CBUUID(string: "7F1E0003-5B6A-4C1E-9D3A-6B1F2C3D4E5F")

    @Published private(set) var status = "Đang bật Bluetooth…"
    @Published private(set) var bridgeConnected = false
    @Published private(set) var hostConnected = false

    private let q = DispatchQueue(label: "phonekeys.ble", qos: .userInteractive)
    private var central: CBCentralManager!
    private var peripheral: CBPeripheral?
    private var reportChar: CBCharacteristic?
    private var connectedFlag = false

    // ----- Chỉ dùng trên hàng đợi q -----
    private var queue: [Data] = []
    private var lastKeyboard = [UInt8](repeating: 0, count: 8)
    private var mouseBits = 0
    private var accX = 0.0, accY = 0.0, accWheel = 0.0
    private var mouseDirty = false
    private var mouseScheduled = false
    private var lastMouseAt = DispatchTime.now()
    private var pad: [UInt8] = [0, 0, 8, 0, 0, 0, 0]
    private var padDirty = false
    private var padScheduled = false
    private var lastPadAt = DispatchTime.now()
    private var lastSendAt = DispatchTime.now()
    private var keepAlive: DispatchSourceTimer?

    private let moveInterval: DispatchTimeInterval = .milliseconds(15)

    override init() {
        super.init()
        central = CBCentralManager(delegate: self, queue: q)
        let t = DispatchSource.makeTimerSource(queue: q)
        t.schedule(deadline: .now() + 1, repeating: 1)
        t.setEventHandler { [weak self] in self?.tickKeepAlive() }
        t.resume()
        keepAlive = t
    }

    // ================= API (gọi từ luồng chính) =================

    func keyboard(_ r: [UInt8]) { q.async { self.lastKeyboard = r; self.enqueue(Hid.idKeyboard, r) } }

    func consumer(_ usage: Int) {
        q.async { self.enqueue(Hid.idConsumer, [UInt8(usage & 0xFF), UInt8((usage >> 8) & 0xFF)]) }
    }

    func mouseButtons(_ bits: Int) {
        q.async {
            self.mouseBits = bits
            self.queue.append(self.mousePacket())   // nút chuột: gửi ngay, kèm chuyển động đang dồn
            self.pump()
        }
    }

    func mouseMove(dx: Double, dy: Double) {
        q.async { self.accX += dx; self.accY += dy; self.scheduleMouse() }
    }

    func mouseScroll(_ wheel: Double) {
        q.async { self.accWheel += wheel; self.scheduleMouse() }
    }

    /// urgent = nút/D-pad đổi (gửi ngay); không urgent = cần analog (gộp).
    func gamepad(_ r: [UInt8], urgent: Bool) {
        q.async {
            self.pad = r
            if urgent {
                self.padDirty = false
                self.enqueue(Hid.idGamepad, r)
            } else {
                self.padDirty = true
                self.schedulePad()
            }
        }
    }

    func releaseAll() {
        keyboard([0, 0, 0, 0, 0, 0, 0, 0])
        consumer(0)
        mouseButtons(0)
        gamepad([0, 0, 8, 0, 0, 0, 0], urgent: true)
    }

    func reconnect() {
        q.async {
            if let p = self.peripheral {
                self.central.cancelPeripheralConnection(p)   // didDisconnect sẽ tự quét lại
            } else {
                self.central.stopScan()
                self.startScan()
            }
        }
    }

    // ================= Gửi =================

    private func enqueue(_ id: UInt8, _ payload: [UInt8]) {
        queue.append(Data([id] + payload))
        pump()
    }

    private func canSend() -> Bool {
        guard let p = peripheral, connectedFlag, reportChar != nil, p.state == .connected else { return false }
        return p.canSendWriteWithoutResponse
    }

    private func write(_ d: Data) {
        guard let p = peripheral, let ch = reportChar else { return }
        let type: CBCharacteristicWriteType = ch.properties.contains(.writeWithoutResponse) ? .withoutResponse : .withResponse
        p.writeValue(d, for: ch, type: type)
        lastSendAt = .now()
    }

    /// Đẩy hàng đợi; gói chuột / tay cầm dồn lại chỉ gửi khi hàng đợi trống.
    private func pump() {
        guard connectedFlag else { queue.removeAll(); return }
        while !queue.isEmpty && canSend() { write(queue.removeFirst()) }
        if queue.isEmpty && mouseDirty && canSend() { mouseDirty = false; write(mousePacket()); lastMouseAt = .now() }
        if queue.isEmpty && padDirty && canSend() { padDirty = false; write(Data([Hid.idGamepad] + pad)); lastPadAt = .now() }
    }

    private func mousePacket() -> Data {
        let x = Int(max(-32767, min(32767, accX.rounded(.towardZero))))
        let y = Int(max(-32767, min(32767, accY.rounded(.towardZero))))
        let w = Int(max(-127, min(127, accWheel.rounded(.towardZero))))
        accX -= Double(x); accY -= Double(y); accWheel -= Double(w)
        let bytes: [UInt8] = [Hid.idMouse, UInt8(mouseBits & 0xFF),
                              UInt8(x & 0xFF), UInt8((x >> 8) & 0xFF),
                              UInt8(y & 0xFF), UInt8((y >> 8) & 0xFF),
                              UInt8(bitPattern: Int8(w)), 0]
        return Data(bytes)
    }

    private func scheduleMouse() {
        if mouseScheduled { return }
        mouseScheduled = true
        q.asyncAfter(deadline: max(.now(), lastMouseAt + moveInterval)) {
            self.mouseScheduled = false
            if abs(self.accX) >= 1 || abs(self.accY) >= 1 || abs(self.accWheel) >= 1 {
                self.mouseDirty = true
                self.pump()
                if !self.mouseDirty { self.lastMouseAt = .now() }
            }
        }
    }

    private func schedulePad() {
        if padScheduled { return }
        padScheduled = true
        q.asyncAfter(deadline: max(.now(), lastPadAt + moveInterval)) {
            self.padScheduled = false
            self.pump()
        }
    }

    /// Gói giữ kết nối mỗi giây: để ESP32 biết app còn sống (nếu im > 3 giây nó sẽ nhả hết phím).
    private func tickKeepAlive() {
        guard connectedFlag else { return }
        if DispatchTime.now().uptimeNanoseconds - lastSendAt.uptimeNanoseconds > 800_000_000 {
            enqueue(Hid.idKeyboard, lastKeyboard)
        }
    }

    // ================= Kết nối =================

    private func setStatus(_ s: String, bridge: Bool? = nil, host: Bool? = nil) {
        DispatchQueue.main.async {
            if let b = bridge { self.bridgeConnected = b }
            if let h = host { self.hostConnected = h }
            if let b = bridge, !b { self.hostConnected = false }
            self.status = s
        }
    }

    private func startScan() {
        guard central.state == .poweredOn else { return }
        if let p = central.retrieveConnectedPeripherals(withServices: [Self.serviceUUID]).first {
            connect(p); return
        }
        setStatus("Đang tìm mạch PhoneKeys Bridge…", bridge: false)
        central.scanForPeripherals(withServices: nil, options: nil)
    }

    private func connect(_ p: CBPeripheral) {
        central.stopScan()
        peripheral = p
        p.delegate = self
        setStatus("Đang kết nối \(p.name ?? "bridge")…")
        central.connect(p)
    }

    private func reset() {
        connectedFlag = false
        peripheral = nil; reportChar = nil
        queue.removeAll(); mouseDirty = false; padDirty = false
    }

    private var hostOn = false

    private func updateStatusText() {
        guard connectedFlag else { return }
        setStatus(hostOn ? "Sẵn sàng · TV/iPad đã nhận thiết bị"
                         : "Đã nối ESP32 · hãy ghép “PhoneKeys Bridge” trên TV/iPad",
                  bridge: true, host: hostOn)
    }
}

extension BLEBridge: CBCentralManagerDelegate {
    func centralManagerDidUpdateState(_ c: CBCentralManager) {
        switch c.state {
        case .poweredOn: startScan()
        case .poweredOff: reset(); setStatus("Bluetooth đang tắt", bridge: false)
        case .unauthorized: setStatus("Chưa cấp quyền Bluetooth (Cài đặt › PhoneKeys)", bridge: false)
        case .unsupported: setStatus("Máy không hỗ trợ BLE", bridge: false)
        default: break
        }
    }

    func centralManager(_ c: CBCentralManager, didDiscover p: CBPeripheral,
                        advertisementData ad: [String: Any], rssi: NSNumber) {
        let uuids = (ad[CBAdvertisementDataServiceUUIDsKey] as? [CBUUID] ?? [])
                  + (ad[CBAdvertisementDataOverflowServiceUUIDsKey] as? [CBUUID] ?? [])
        let name = (ad[CBAdvertisementDataLocalNameKey] as? String) ?? p.name ?? ""
        if uuids.contains(Self.serviceUUID) || name.hasPrefix("PhoneKeys") { connect(p) }
    }

    func centralManager(_ c: CBCentralManager, didConnect p: CBPeripheral) {
        setStatus("Đang đọc dịch vụ…")
        p.discoverServices([Self.serviceUUID])
    }

    func centralManager(_ c: CBCentralManager, didFailToConnect p: CBPeripheral, error: Error?) {
        reset(); setStatus("Kết nối thất bại, thử lại…", bridge: false)
        q.asyncAfter(deadline: .now() + 1) { self.startScan() }
    }

    func centralManager(_ c: CBCentralManager, didDisconnectPeripheral p: CBPeripheral, error: Error?) {
        reset(); setStatus("Mất kết nối ESP32, đang tìm lại…", bridge: false)
        q.asyncAfter(deadline: .now() + 1) { self.startScan() }
    }
}

extension BLEBridge: CBPeripheralDelegate {
    func peripheral(_ p: CBPeripheral, didDiscoverServices error: Error?) {
        guard let s = p.services?.first(where: { $0.uuid == Self.serviceUUID }) else {
            setStatus("Thiết bị này không phải PhoneKeys Bridge", bridge: false)
            central.cancelPeripheralConnection(p)
            return
        }
        p.discoverCharacteristics([Self.reportUUID, Self.statusUUID], for: s)
    }

    func peripheral(_ p: CBPeripheral, didDiscoverCharacteristicsFor s: CBService, error: Error?) {
        for ch in s.characteristics ?? [] {
            if ch.uuid == Self.reportUUID { reportChar = ch }
            if ch.uuid == Self.statusUUID {
                p.setNotifyValue(true, for: ch)
                p.readValue(for: ch)
            }
        }
        connectedFlag = reportChar != nil
        updateStatusText()
    }

    func peripheral(_ p: CBPeripheral, didUpdateValueFor ch: CBCharacteristic, error: Error?) {
        if ch.uuid == Self.statusUUID, let v = ch.value?.first {
            hostOn = v == 1
            updateStatusText()
        }
    }

    func peripheralIsReady(toSendWriteWithoutResponse p: CBPeripheral) {
        pump()
    }
}
