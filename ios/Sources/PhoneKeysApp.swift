import SwiftUI

@main
struct PhoneKeysApp: App {
    var body: some Scene {
        WindowGroup { ContentView() }
    }
}

struct ContentView: View {
    @StateObject private var ble = BLEBridge()
    @State private var layoutIndex = 0
    @Environment(\.scenePhase) private var phase

    private var dotColor: Color {
        ble.hostConnected ? .green : (ble.bridgeConnected ? .orange : .red)
    }

    var body: some View {
        VStack(spacing: 0) {
            HStack(spacing: 10) {
                Circle().fill(dotColor).frame(width: 9, height: 9)
                Text(ble.status)
                    .font(.footnote)
                    .foregroundColor(.white.opacity(0.85))
                    .lineLimit(1)
                Spacer()
                Button("Tìm lại") { ble.reconnect() }
                Button("Bố cục: \(Layouts.all[layoutIndex].name)") {
                    layoutIndex = (layoutIndex + 1) % Layouts.all.count
                }
            }
            .font(.footnote.weight(.semibold))
            .padding(.horizontal, 14)
            .frame(height: 40)
            .background(Color(red: 0.05, green: 0.06, blue: 0.08))

            KeyboardRepresentable(layout: Layouts.all[layoutIndex]) { report in
                ble.send(report)
            }
        }
        .background(Color(red: 0.08, green: 0.09, blue: 0.11).ignoresSafeArea())
        .statusBarHidden(true)
        .persistentSystemOverlays(.hidden)
        .defersSystemGestures(on: .all)       // vuốt ở mép màn hình không thoát game
        .onChange(of: phase) { p in
            if p != .active { ble.releaseAll() }
        }
    }
}
