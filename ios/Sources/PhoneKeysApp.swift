import SwiftUI
import UIKit

final class AppDelegate: NSObject, UIApplicationDelegate {
    static var orientationMask: UIInterfaceOrientationMask = .landscape

    func application(_ application: UIApplication,
                     supportedInterfaceOrientationsFor window: UIWindow?) -> UIInterfaceOrientationMask {
        Self.orientationMask
    }
}

/// Giữ các đối tượng dùng chung suốt vòng đời app.
final class AppModel {
    let link = BLEBridge()
    lazy var input = InputState(link: link)
    lazy var air = AirMouse(link: link, paused: { [unowned self] in self.input.airPaused })
}

@main
struct PhoneKeysApp: App {
    @UIApplicationDelegateAdaptor(AppDelegate.self) private var delegate
    private let model = AppModel()

    var body: some Scene {
        WindowGroup { ContentView(model: model, link: model.link) }
    }
}

struct ContentView: View {
    let model: AppModel
    @ObservedObject var link: BLEBridge

    @AppStorage("panel") private var panelIndex = 0
    @AppStorage("rotation") private var rotation = 0          // 0 theo trang, 1 ngang, 2 dọc, 3 tự xoay
    @AppStorage("touchSpeed") private var touchSpeed = 1.5
    @AppStorage("airSpeed") private var airSpeed = 1.0
    @AppStorage("haptics") private var haptics = true
    @State private var showSettings = false
    @Environment(\.scenePhase) private var phase

    init(model: AppModel, link: BLEBridge) {
        self.model = model
        self._link = ObservedObject(wrappedValue: link)
    }

    private let rotationNames = ["⟳ Theo trang", "▭ Ngang", "▯ Dọc", "⟳ Tự xoay"]
    private var panel: Panel { Panels.all[min(max(panelIndex, 0), Panels.all.count - 1)] }

    private var dotColor: Color {
        link.hostConnected ? .green : (link.bridgeConnected ? .orange : .red)
    }

    var body: some View {
        VStack(spacing: 0) {
            HStack(spacing: 8) {
                Circle().fill(dotColor).frame(width: 9, height: 9)
                Text(statusText)
                    .font(.footnote)
                    .foregroundColor(.white.opacity(0.85))
                    .lineLimit(1)
                Spacer(minLength: 4)
                barButton(rotationNames[min(max(rotation, 0), 3)]) {
                    rotation = (rotation + 1) % 4
                    applyOrientation()
                }
                barButton("⚙") { showSettings = true }
                barButton("Tìm lại") { link.reconnect() }
            }
            .padding(.horizontal, 12)
            .frame(height: 40)

            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 6) {
                    ForEach(Panels.all.indices, id: \.self) { i in
                        barButton(Panels.all[i].name, selected: i == panelIndex) { panelIndex = i }
                    }
                }
                .padding(.horizontal, 10)
            }
            .frame(height: 38)

            ControlRepresentable(panel: panel, input: model.input, link: model.link,
                                 touchSpeed: touchSpeed, haptics: haptics)
        }
        .background(Color(red: 0.055, green: 0.063, blue: 0.08).ignoresSafeArea())
        .statusBarHidden(true)
        .persistentSystemOverlays(.hidden)
        .defersSystemGestures(on: .all)
        .onAppear {
            model.air.speed = airSpeed
            applyOrientation()
            updateAir()
        }
        .onChange(of: panelIndex) { _ in applyOrientation(); updateAir() }
        .onChange(of: airSpeed) { v in model.air.speed = v }
        .onChange(of: phase) { p in
            if p == .active { updateAir() } else { model.input.releaseAll(); model.air.stop() }
        }
        .onReceive(NotificationCenter.default.publisher(for: UIDevice.orientationDidChangeNotification)) { _ in
            model.air.orientation = currentInterfaceOrientation()
        }
        .sheet(isPresented: $showSettings) {
            SettingsView(touchSpeed: $touchSpeed, airSpeed: $airSpeed, haptics: $haptics)
        }
    }

    private var statusText: String {
        if panel.airMouse && !model.air.available { return "Máy không có con quay – chuột bay không dùng được" }
        return link.status
    }

    private func barButton(_ title: String, selected: Bool = false, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(title)
                .font(.footnote.weight(.semibold))
                .foregroundColor(selected ? Color(red: 0.31, green: 0.55, blue: 1) : .white)
                .padding(.horizontal, 10)
                .padding(.vertical, 6)
                .background(Color.white.opacity(0.12))
                .cornerRadius(6)
        }
    }

    private func updateAir() {
        if panel.airMouse && phase == .active {
            model.air.orientation = currentInterfaceOrientation()
            model.air.start()
        } else {
            model.air.stop()
        }
    }

    private func currentInterfaceOrientation() -> UIInterfaceOrientation {
        (UIApplication.shared.connectedScenes.first as? UIWindowScene)?.interfaceOrientation ?? .portrait
    }

    private func applyOrientation() {
        let mask: UIInterfaceOrientationMask
        switch rotation {
        case 1: mask = .landscape
        case 2: mask = .portrait
        case 3: mask = .allButUpsideDown
        default: mask = panel.portrait ? .portrait : .landscape
        }
        AppDelegate.orientationMask = mask
        guard let scene = UIApplication.shared.connectedScenes.first as? UIWindowScene else { return }
        scene.windows.first?.rootViewController?.setNeedsUpdateOfSupportedInterfaceOrientations()
        scene.requestGeometryUpdate(.iOS(interfaceOrientations: mask)) { _ in }
    }
}

struct SettingsView: View {
    @Binding var touchSpeed: Double
    @Binding var airSpeed: Double
    @Binding var haptics: Bool
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            Form {
                Section("Tốc độ") {
                    VStack(alignment: .leading) {
                        Text("Touchpad: \(String(format: "%.1f", touchSpeed))×")
                        Slider(value: $touchSpeed, in: 0.2...5, step: 0.1)
                    }
                    VStack(alignment: .leading) {
                        Text("Chuột bay: \(String(format: "%.1f", airSpeed))×")
                        Slider(value: $airSpeed, in: 0.2...5, step: 0.1)
                    }
                }
                Section {
                    Toggle("Rung khi bấm", isOn: $haptics)
                }
                Section("Ghi chú") {
                    Text("iPhone gửi phím qua mạch ESP32 \"PhoneKeys Bridge\". Tay cầm chỉ dùng được trên Android TV; iPad không nhận tay cầm loại này.")
                        .font(.footnote)
                        .foregroundColor(.secondary)
                }
            }
            .navigationTitle("Cài đặt")
            .toolbar {
                ToolbarItem(placement: .confirmationAction) { Button("Xong") { dismiss() } }
            }
        }
    }
}
