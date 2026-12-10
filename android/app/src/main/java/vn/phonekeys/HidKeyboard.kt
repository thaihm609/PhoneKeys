package vn.phonekeys

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHidDevice
import android.bluetooth.BluetoothHidDeviceAppSdpSettings
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Handler
import android.os.Looper
import java.util.concurrent.Executors

/**
 * Biến điện thoại Android thành bàn phím Bluetooth (HID Device profile, Android 9+).
 * Máy nhận (Android TV, iPad, PC…) thấy điện thoại như một bàn phím thật, không cần cài gì.
 */
@SuppressLint("MissingPermission")
class HidKeyboard(private val ctx: Context, private val onStatus: (String, Boolean) -> Unit) {

    companion object {
        const val REPORT_ID = 1

        /** HID report descriptor: bàn phím 6 phím + 8 phím bổ trợ + đèn LED, report ID 1. */
        val DESCRIPTOR = byteArrayOf(
            0x05, 0x01,                   // Usage Page (Generic Desktop)
            0x09, 0x06,                   // Usage (Keyboard)
            0xA1.toByte(), 0x01,          // Collection (Application)
            0x85.toByte(), 0x01,          //   Report ID (1)
            0x05, 0x07,                   //   Usage Page (Keyboard/Keypad)
            0x19, 0xE0.toByte(),          //   Usage Min (Left Ctrl)
            0x29, 0xE7.toByte(),          //   Usage Max (Right GUI)
            0x15, 0x00, 0x25, 0x01,       //   Logical 0..1
            0x75, 0x01, 0x95.toByte(), 0x08, // 8 × 1 bit
            0x81.toByte(), 0x02,          //   Input (Data, Var, Abs)  — modifier
            0x95.toByte(), 0x01, 0x75, 0x08,
            0x81.toByte(), 0x01,          //   Input (Const)           — reserved
            0x95.toByte(), 0x05, 0x75, 0x01,
            0x05, 0x08,                   //   Usage Page (LEDs)
            0x19, 0x01, 0x29, 0x05,
            0x91.toByte(), 0x02,          //   Output (Data, Var, Abs) — LED
            0x95.toByte(), 0x01, 0x75, 0x03,
            0x91.toByte(), 0x01,          //   Output (Const)          — padding
            0x95.toByte(), 0x06, 0x75, 0x08,
            0x15, 0x00, 0x25, 0x65,
            0x05, 0x07,
            0x19, 0x00, 0x29, 0x65,
            0x81.toByte(), 0x00,          //   Input (Data, Array)     — 6 phím
            0xC0.toByte()                 // End Collection
        )
    }

    val adapter: BluetoothAdapter? = ctx.getSystemService(BluetoothManager::class.java)?.adapter
    private var hid: BluetoothHidDevice? = null
    private var host: BluetoothDevice? = null
    private var lastReport = ByteArray(8)
    private val executor = Executors.newSingleThreadExecutor()   // giữ đúng thứ tự gửi
    private val main = Handler(Looper.getMainLooper())

    val isConnected get() = host != null
    val hostName: String? get() = host?.name

    private fun status(text: String, connected: Boolean = isConnected) {
        main.post { onStatus(text, connected) }
    }

    fun start() {
        if (hid != null) return
        val a = adapter ?: return status("Máy không có Bluetooth", false)
        if (!a.isEnabled) return status("Hãy bật Bluetooth rồi mở lại app", false)
        if (!a.getProfileProxy(ctx, proxyListener, BluetoothProfile.HID_DEVICE)) {
            status("Máy này không hỗ trợ chế độ bàn phím Bluetooth (HID Device)", false)
        }
    }

    private val proxyListener = object : BluetoothProfile.ServiceListener {
        override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
            hid = proxy as BluetoothHidDevice
            val sdp = BluetoothHidDeviceAppSdpSettings(
                "PhoneKeys", "Virtual game keyboard", "PhoneKeys",
                BluetoothHidDevice.SUBCLASS1_KEYBOARD, DESCRIPTOR
            )
            val ok = hid?.registerApp(sdp, null, null, executor, callback) ?: false
            if (!ok) status("Đăng ký bàn phím thất bại – ROM có thể đã chặn HID Device", false)
        }

        override fun onServiceDisconnected(profile: Int) {
            hid = null; host = null
            status("Dịch vụ Bluetooth HID bị ngắt", false)
        }
    }

    private val callback = object : BluetoothHidDevice.Callback() {
        override fun onAppStatusChanged(pluggedDevice: BluetoothDevice?, registered: Boolean) {
            if (registered) {
                status("Sẵn sàng – bấm “Kết nối” hoặc ghép đôi từ TV/iPad")
                // Tự nối lại máy cũ nếu có
                pluggedDevice?.let { hid?.connect(it) }
            } else {
                host = null
                status("Bàn phím ảo đã tắt", false)
            }
        }

        override fun onConnectionStateChanged(device: BluetoothDevice, state: Int) {
            when (state) {
                BluetoothProfile.STATE_CONNECTED -> {
                    host = device
                    status("Đã kết nối: ${device.name ?: device.address}", true)
                }
                BluetoothProfile.STATE_CONNECTING -> status("Đang kết nối ${device.name ?: ""}…")
                BluetoothProfile.STATE_DISCONNECTED -> {
                    if (host?.address == device.address) host = null
                    status("Đã ngắt kết nối", false)
                }
            }
        }

        override fun onGetReport(device: BluetoothDevice, type: Byte, id: Byte, bufferSize: Int) {
            hid?.replyReport(device, type, id, lastReport)
        }

        override fun onSetReport(device: BluetoothDevice, type: Byte, id: Byte, data: ByteArray) {
            // Máy nhận gửi trạng thái đèn Caps/Num Lock – chỉ cần xác nhận
            hid?.reportError(device, BluetoothHidDevice.ERROR_RSP_SUCCESS)
        }
    }

    fun bondedDevices(): List<BluetoothDevice> = adapter?.bondedDevices?.toList() ?: emptyList()

    fun connect(device: BluetoothDevice) {
        val h = hid ?: return status("Chưa sẵn sàng, đợi vài giây", false)
        host?.let { if (it.address != device.address) h.disconnect(it) }
        if (!h.connect(device)) status("Không nối được ${device.name ?: device.address}")
    }

    fun disconnect() { host?.let { hid?.disconnect(it) } }

    fun send(report: ByteArray) {
        lastReport = report
        val h = hid ?: return
        val d = host ?: return
        executor.execute { h.sendReport(d, REPORT_ID, report) }
    }

    fun stop() {
        send(ByteArray(8))   // nhả hết phím trước khi thoát
        executor.execute {
            hid?.let {
                host?.let { d -> it.disconnect(d) }
                it.unregisterApp()
                adapter?.closeProfileProxy(BluetoothProfile.HID_DEVICE, it)
            }
            hid = null; host = null
        }
    }
}
