import Foundation
import CoreBluetooth

/// Kết nối tới mạch ESP32 "PhoneKeys Bridge" và gửi report bàn phím 8 byte.
/// (iOS không cho app tự làm bàn phím Bluetooth, nên ESP32 đóng vai bàn phím thay.)
final class BLEBridge: NSObject, ObservableObject {
    // Phải trùng với firmware ESP32 (src/main.cpp)
    static let serviceUUID = CBUUID(string: "7F1E0001-5B6A-4C1E-9D3A-6B1F2C3D4E5F")
    static let reportUUID  = CBUUID(string: "7F1E0002-5B6A-4C1E-9D3A-6B1F2C3D4E5F")
    static let statusUUID  = CBUUID(string: "7F1E0003-5B6A-4C1E-9D3A-6B1F2C3D4E5F")

    @Published private(set) var status = "Đang bật Bluetooth…"
    @Published private(set) var bridgeConnected = false
    @Published private(set) var hostConnected = false

    private var central: CBCentralManager!
    private var peripheral: CBPeripheral?
    private var reportChar: CBCharacteristic?
    private var lastReport = [UInt8](repeating: 0, count: 8)
    private var pending: [UInt8]?          // report chờ gửi khi hàng đợi BLE đầy
    private var keepAlive: Timer?

    override init() {
        super.init()
        central = CBCentralManager(delegate: self, queue: .main)
    }

    /// Gửi report. Khi còn giữ phím, gửi lại mỗi giây để ESP32 biết iPhone còn sống.
    func send(_ r: [UInt8]) {
        lastReport = r
        write(r)
        keepAlive?.invalidate()
        keepAlive = nil
        if r.contains(where: { $0 != 0 }) {
            keepAlive = Timer.scheduledTimer(withTimeInterval: 1.0, repeats: true) { [weak self] _ in
                guard let self else { return }
                self.write(self.lastReport)
            }
        }
    }

    func releaseAll() { send([UInt8](repeating: 0, count: 8)) }

    func reconnect() {
        if let p = peripheral {
            central.cancelPeripheralConnection(p)   // didDisconnect sẽ tự quét lại
        } else {
            central.stopScan()
            startScan()
        }
    }

    private func write(_ r: [UInt8]) {
        guard let p = peripheral, let ch = reportChar, p.state == .connected else { return }
        if ch.properties.contains(.writeWithoutResponse) {
            if p.canSendWriteWithoutResponse {
                p.writeValue(Data(r), for: ch, type: .withoutResponse)
                pending = nil
            } else {
                pending = r   // gửi sau ở peripheralIsReady(...)
            }
        } else {
            p.writeValue(Data(r), for: ch, type: .withResponse)
        }
    }

    private func startScan() {
        guard central.state == .poweredOn else { return }
        // Nếu hệ thống đã nối sẵn với bridge thì dùng luôn
        if let p = central.retrieveConnectedPeripherals(withServices: [Self.serviceUUID]).first {
            connect(p); return
        }
        status = "Đang tìm mạch PhoneKeys Bridge…"
        central.scanForPeripherals(withServices: nil, options: nil)
    }

    private func connect(_ p: CBPeripheral) {
        central.stopScan()
        peripheral = p
        p.delegate = self
        status = "Đang kết nối \(p.name ?? "bridge")…"
        central.connect(p)
    }

    private func reset() {
        keepAlive?.invalidate(); keepAlive = nil
        peripheral = nil; reportChar = nil; pending = nil
        bridgeConnected = false; hostConnected = false
    }

    private func updateStatus() {
        if !bridgeConnected { return }
        status = hostConnected
            ? "Sẵn sàng · TV/iPad đã nhận bàn phím"
            : "Đã nối ESP32 · hãy ghép “PhoneKeys Bridge” trên TV/iPad"
    }
}

extension BLEBridge: CBCentralManagerDelegate {
    func centralManagerDidUpdateState(_ c: CBCentralManager) {
        switch c.state {
        case .poweredOn: startScan()
        case .poweredOff: reset(); status = "Bluetooth đang tắt"
        case .unauthorized: status = "Chưa cấp quyền Bluetooth (Cài đặt › PhoneKeys)"
        case .unsupported: status = "Máy không hỗ trợ BLE"
        default: break
        }
    }

    func centralManager(_ c: CBCentralManager, didDiscover p: CBPeripheral,
                        advertisementData ad: [String: Any], rssi: NSNumber) {
        let uuids = (ad[CBAdvertisementDataServiceUUIDsKey] as? [CBUUID] ?? [])
                  + (ad[CBAdvertisementDataOverflowServiceUUIDsKey] as? [CBUUID] ?? [])
        let name = (ad[CBAdvertisementDataLocalNameKey] as? String) ?? p.name ?? ""
        if uuids.contains(Self.serviceUUID) || name.hasPrefix("PhoneKeys") {
            connect(p)
        }
    }

    func centralManager(_ c: CBCentralManager, didConnect p: CBPeripheral) {
        status = "Đang đọc dịch vụ…"
        p.discoverServices([Self.serviceUUID])
    }

    func centralManager(_ c: CBCentralManager, didFailToConnect p: CBPeripheral, error: Error?) {
        reset(); status = "Kết nối thất bại, thử lại…"
        DispatchQueue.main.asyncAfter(deadline: .now() + 1) { [weak self] in self?.startScan() }
    }

    func centralManager(_ c: CBCentralManager, didDisconnectPeripheral p: CBPeripheral, error: Error?) {
        reset(); status = "Mất kết nối ESP32, đang tìm lại…"
        DispatchQueue.main.asyncAfter(deadline: .now() + 1) { [weak self] in self?.startScan() }
    }
}

extension BLEBridge: CBPeripheralDelegate {
    func peripheral(_ p: CBPeripheral, didDiscoverServices error: Error?) {
        guard let s = p.services?.first(where: { $0.uuid == Self.serviceUUID }) else {
            status = "Thiết bị này không phải PhoneKeys Bridge"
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
        bridgeConnected = reportChar != nil
        updateStatus()
    }

    func peripheral(_ p: CBPeripheral, didUpdateValueFor ch: CBCharacteristic, error: Error?) {
        if ch.uuid == Self.statusUUID, let v = ch.value?.first {
            hostConnected = v == 1
            updateStatus()
        }
    }

    func peripheralIsReady(toSendWriteWithoutResponse p: CBPeripheral) {
        if let r = pending { write(r) }
    }
}
