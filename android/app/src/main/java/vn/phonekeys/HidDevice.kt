package vn.phonekeys

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHidDevice
import android.bluetooth.BluetoothHidDeviceAppQosSettings
import android.bluetooth.BluetoothHidDeviceAppSdpSettings
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import java.util.concurrent.Executor
import kotlin.math.abs

/**
 * Điện thoại đóng vai thiết bị Bluetooth HID tổng hợp: bàn phím + chuột + phím media + tay cầm.
 *
 * Giảm độ trễ:
 *  - Gửi trên một luồng riêng ưu tiên cao (không chờ luồng giao diện).
 *  - QoS độ trễ thấp khi đăng ký với Bluetooth stack.
 *  - Gộp chuyển động chuột / cần analog theo chu kỳ 8 ms (125 Hz) để không dồn hàng đợi.
 *  - "Kết nối nhanh": gửi gói giữ kết nối để Bluetooth không rơi vào chế độ ngủ (sniff),
 *    tránh phím đầu tiên bị trễ sau lúc ngồi yên.
 */
@SuppressLint("MissingPermission")
class HidDevice(private val ctx: Context) {

    /** Giao diện đăng ký để nhận trạng thái; null khi không có màn hình nào mở. */
    @Volatile var onStatus: ((String, Boolean) -> Unit)? = null
    @Volatile var lastStatus = "Đang khởi động…"
        private set

    private val prefs = ctx.getSharedPreferences("phonekeys", Context.MODE_PRIVATE)
    @Volatile private var userDisconnected = false
    private var reconnectTries = 0

    companion object {
        private const val MOVE_INTERVAL_MS = 8L
        private const val KEEPALIVE_MS = 200L
    }

    val adapter: BluetoothAdapter? = ctx.getSystemService(BluetoothManager::class.java)?.adapter

    @Volatile private var hid: BluetoothHidDevice? = null
    @Volatile private var host: BluetoothDevice? = null

    private val thread = HandlerThread("hid-send", Process.THREAD_PRIORITY_URGENT_DISPLAY).apply { start() }
    private val h = Handler(thread.looper)
    private val executor = Executor { h.post(it) }
    private val main = Handler(Looper.getMainLooper())

    /** Bật gói giữ kết nối (phản hồi nhanh hơn, tốn pin hơn một chút). */
    @Volatile var fastLink = true

    // Mọi biến dưới đây chỉ dùng trên luồng gửi
    private var lastSend = 0L
    private var lastKeyboard = ByteArray(Hid.KEYBOARD_LEN)
    private var mouseButtons = 0
    private var accX = 0f
    private var accY = 0f
    private var accWheel = 0f
    private var accPan = 0f
    private var mouseScheduled = false
    private var lastMouse = 0L
    private var pad = bytes(0, 0, 8, 0, 0, 0, 0)
    private var padScheduled = false
    private var lastPad = 0L

    val isConnected get() = host != null

    private fun now() = SystemClock.uptimeMillis()

    private fun status(text: String, connected: Boolean = isConnected) {
        lastStatus = text
        main.post { onStatus?.invoke(text, connected) }
    }

    /** Thử nối lại máy đã dùng lần trước (TV/iPad thường không tự nối lại sau khi điện thoại ngủ). */
    private fun reconnectLast() {
        if (userDisconnected || host != null || stopping) return
        val addr = prefs.getString("lastHost", null) ?: return
        val d = adapter?.bondedDevices?.firstOrNull { it.address == addr } ?: return
        hid?.connect(d)
    }

    // ================= Đăng ký & kết nối =================

    fun start() {
        if (hid != null) return
        val a = adapter ?: return status("Máy không có Bluetooth", false)
        if (!a.isEnabled) return status("Hãy bật Bluetooth rồi mở lại app", false)
        if (!a.getProfileProxy(ctx, proxyListener, BluetoothProfile.HID_DEVICE)) {
            status("Máy này không hỗ trợ chế độ thiết bị Bluetooth HID", false)
        }
    }

    private val proxyListener = object : BluetoothProfile.ServiceListener {
        override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
            hid = proxy as BluetoothHidDevice
            register()
        }

        override fun onServiceDisconnected(profile: Int) {
            hid = null; host = null
            status("Dịch vụ Bluetooth HID bị ngắt", false)
        }
    }

    @Volatile private var stopping = false
    private var retries = 0

    private fun register() {
            val p = hid ?: return
            if (stopping) return
            val sdp = BluetoothHidDeviceAppSdpSettings(
                "PhoneKeys", "Keyboard, mouse & gamepad", "PhoneKeys",
                BluetoothHidDevice.SUBCLASS1_COMBO, Hid.DESCRIPTOR
            )
            val qos = BluetoothHidDeviceAppQosSettings(
                BluetoothHidDeviceAppQosSettings.SERVICE_BEST_EFFORT,
                800, 9, 0, 11250, BluetoothHidDeviceAppQosSettings.MAX
            )
            if (!p.registerApp(sdp, null, qos, executor, callback)) {
                status("Đăng ký thất bại – ROM có thể đã chặn HID Device", false)
            }
    }

    private val callback = object : BluetoothHidDevice.Callback() {
        override fun onAppStatusChanged(pluggedDevice: BluetoothDevice?, registered: Boolean) {
            if (registered) {
                retries = 0
                status("Sẵn sàng – bấm “Kết nối” để chọn TV/iPad")
                if (pluggedDevice != null) hid?.connect(pluggedDevice) else reconnectLast()
            } else {
                host = null
                // Bị hệ thống gỡ (vd app khác chiếm, Bluetooth khởi động lại) → tự đăng ký lại
                if (!stopping && retries++ < 3) {
                    status("Đang khởi động lại thiết bị ảo…", false)
                    h.postDelayed({ register() }, 1500)
                } else if (!stopping) {
                    status("Thiết bị ảo đã tắt – mở lại app", false)
                }
            }
        }

        override fun onConnectionStateChanged(device: BluetoothDevice, state: Int) {
            when (state) {
                BluetoothProfile.STATE_CONNECTED -> {
                    host = device
                    reconnectTries = 0
                    userDisconnected = false
                    prefs.edit().putString("lastHost", device.address).apply()
                    status("Đã kết nối: ${device.name ?: device.address}", true)
                }
                BluetoothProfile.STATE_CONNECTING -> status("Đang kết nối ${device.name ?: ""}…")
                BluetoothProfile.STATE_DISCONNECTED -> {
                    val wasHost = host?.address == device.address
                    if (wasHost) host = null
                    if (wasHost && !userDisconnected && !stopping && reconnectTries < 5) {
                        // Rớt kết nối ngoài ý muốn → tự nối lại
                        reconnectTries++
                        status("Mất kết nối, đang nối lại (lần $reconnectTries)…", false)
                        h.postDelayed({ reconnectLast() }, 1500L * reconnectTries)
                    } else {
                        status("Đã ngắt kết nối", false)
                    }
                }
            }
        }

        override fun onGetReport(device: BluetoothDevice, type: Byte, id: Byte, bufferSize: Int) {
            val data = when (id.toInt()) {
                Hid.ID_KEYBOARD -> lastKeyboard
                Hid.ID_MOUSE -> ByteArray(Hid.MOUSE_LEN)
                Hid.ID_CONSUMER -> ByteArray(Hid.CONSUMER_LEN)
                Hid.ID_GAMEPAD -> pad
                else -> lastKeyboard
            }
            hid?.replyReport(device, type, id, data)
        }

        override fun onSetReport(device: BluetoothDevice, type: Byte, id: Byte, data: ByteArray) {
            hid?.reportError(device, BluetoothHidDevice.ERROR_RSP_SUCCESS)
        }
    }

    fun bondedDevices(): List<BluetoothDevice> = adapter?.bondedDevices?.toList() ?: emptyList()

    fun connect(device: BluetoothDevice) {
        userDisconnected = false
        reconnectTries = 0
        val p = hid ?: return status("Chưa sẵn sàng, đợi vài giây", false)
        host?.let { if (it.address != device.address) p.disconnect(it) }
        if (!p.connect(device)) status("Không nối được ${device.name ?: device.address}")
    }

    fun disconnect() { userDisconnected = true; host?.let { hid?.disconnect(it) } }

    /** Gọi khi mở lại app: nếu đang rớt thì nối lại ngay. */
    fun ensureConnected() { h.post { reconnectTries = 0; reconnectLast() } }

    fun stop() {
        stopping = true
        h.post {
            sendNow(Hid.ID_KEYBOARD, ByteArray(Hid.KEYBOARD_LEN))
            sendNow(Hid.ID_MOUSE, ByteArray(Hid.MOUSE_LEN))
            sendNow(Hid.ID_CONSUMER, ByteArray(Hid.CONSUMER_LEN))
            sendNow(Hid.ID_GAMEPAD, bytes(0, 0, 8, 0, 0, 0, 0))
            hid?.let {
                host?.let { d -> it.disconnect(d) }
                it.unregisterApp()
                adapter?.closeProfileProxy(BluetoothProfile.HID_DEVICE, it)
            }
            hid = null; host = null
            thread.quitSafely()
        }
    }

    // ================= Gửi report =================

    private fun sendNow(id: Int, data: ByteArray) {
        val p = hid ?: return
        val d = host ?: return
        p.sendReport(d, id, data)
        lastSend = now()
    }

    fun keyboard(report: ByteArray) {
        h.post { lastKeyboard = report; sendNow(Hid.ID_KEYBOARD, report) }
    }

    fun consumer(usage: Int) {
        h.post { sendNow(Hid.ID_CONSUMER, bytes(usage and 0xFF, (usage shr 8) and 0xFF)) }
    }

    fun mouseButtons(bits: Int) {
        h.post { mouseButtons = bits; flushMouse() }
    }

    fun mouseMove(dx: Float, dy: Float) {
        h.post { accX += dx; accY += dy; scheduleMouse() }
    }

    fun mouseScroll(wheel: Float, pan: Float = 0f) {
        h.post { accWheel += wheel; accPan += pan; scheduleMouse() }
    }

    /** urgent = nút/D-pad đổi (gửi ngay); không urgent = cần analog (gộp 8 ms). */
    fun gamepad(report: ByteArray, urgent: Boolean) {
        h.post {
            pad = report
            if (urgent) {
                h.removeCallbacks(padTask); padScheduled = false
                sendPad()
            } else if (!padScheduled) {
                padScheduled = true
                h.postDelayed(padTask, (lastPad + MOVE_INTERVAL_MS - now()).coerceAtLeast(0))
            }
        }
    }

    private fun scheduleMouse() {
        if (mouseScheduled) return
        mouseScheduled = true
        h.postDelayed(mouseTask, (lastMouse + MOVE_INTERVAL_MS - now()).coerceAtLeast(0))
    }

    private val mouseTask = Runnable {
        mouseScheduled = false
        flushMouse()
        if (abs(accX) >= 1 || abs(accY) >= 1 || abs(accWheel) >= 1 || abs(accPan) >= 1) scheduleMouse()
    }

    private fun flushMouse() {
        val x = accX.toInt().coerceIn(-32767, 32767); accX -= x
        val y = accY.toInt().coerceIn(-32767, 32767); accY -= y
        val w = accWheel.toInt().coerceIn(-127, 127); accWheel -= w
        val p = accPan.toInt().coerceIn(-127, 127); accPan -= p
        sendNow(
            Hid.ID_MOUSE,
            bytes(mouseButtons, x and 0xFF, (x shr 8) and 0xFF, y and 0xFF, (y shr 8) and 0xFF, w and 0xFF, p and 0xFF)
        )
        lastMouse = now()
    }

    private val padTask = Runnable { padScheduled = false; sendPad() }

    private fun sendPad() {
        sendNow(Hid.ID_GAMEPAD, pad)
        lastPad = now()
    }

    // Gửi lại trạng thái bàn phím hiện tại (không gây thao tác nào) để giữ liên kết luôn "thức".
    private val keepAlive = object : Runnable {
        override fun run() {
            if (fastLink && host != null && now() - lastSend >= KEEPALIVE_MS) {
                sendNow(Hid.ID_KEYBOARD, lastKeyboard)
            }
            h.postDelayed(this, KEEPALIVE_MS)
        }
    }

    init { h.postDelayed(keepAlive, KEEPALIVE_MS) }
}
