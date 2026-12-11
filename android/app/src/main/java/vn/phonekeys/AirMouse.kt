package vn.phonekeys

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.view.Surface
import kotlin.math.abs
import kotlin.math.sign
import kotlin.math.sqrt

/**
 * Chuột bay kiểu LG Magic Remote dựa trên con quay hồi chuyển (gyroscope).
 *
 * Tốc độ quay được chiếu lên trục thẳng đứng (lấy từ cảm biến trọng lực) → lia trái/phải,
 * và lên trục ngang vuông góc hướng chĩa → hất lên/xuống. Nhờ vậy cầm máy nằm ngang như
 * điều khiển hay dựng đứng như chụp ảnh đều điều khiển đúng hướng.
 */
class AirMouse(
    ctx: Context,
    private val hid: HidDevice,
    private val paused: () -> Boolean,
    private val rotation: () -> Int,
) : SensorEventListener {

    private val sm = ctx.getSystemService(SensorManager::class.java)
    private val gyro: Sensor? = sm?.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
    private val gravSensor: Sensor? = sm?.getDefaultSensor(Sensor.TYPE_GRAVITY)
        ?: sm?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

    /** Hệ số tốc độ (cài đặt). */
    var speed = 1f

    val available get() = gyro != null
    private var running = false
    private val g = floatArrayOf(0f, 0f, 9.81f)
    private var lastT = 0L

    // Cảm biến chạy trên luồng riêng ưu tiên cao, không bị giao diện làm chậm
    private val thread = HandlerThread("air-mouse", Process.THREAD_PRIORITY_URGENT_DISPLAY).apply { start() }
    private val handler = Handler(thread.looper)

    @Volatile private var rot = 0

    fun start() {
        if (running || gyro == null) return
        running = true
        lastT = 0L
        rot = rotation()
        sm?.registerListener(this, gyro, SensorManager.SENSOR_DELAY_FASTEST, handler)
        gravSensor?.let { sm?.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME, handler) }
    }

    /** Gọi khi xoay màn hình. */
    fun updateRotation() { rot = rotation() }

    fun stop() {
        if (!running) return
        running = false
        sm?.unregisterListener(this)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    override fun onSensorChanged(e: SensorEvent) {
        when (e.sensor.type) {
            Sensor.TYPE_GRAVITY -> { g[0] = e.values[0]; g[1] = e.values[1]; g[2] = e.values[2]; return }
            Sensor.TYPE_ACCELEROMETER -> {
                for (i in 0..2) g[i] = g[i] * 0.85f + e.values[i] * 0.15f
                return
            }
            Sensor.TYPE_GYROSCOPE -> {}
            else -> return
        }

        val dt = if (lastT == 0L) 0f else (e.timestamp - lastT) / 1e9f
        lastT = e.timestamp
        if (dt <= 0f || dt > 0.1f || paused()) return

        // Trục "lên" của thế giới, theo toạ độ máy
        val up = norm(g) ?: return

        // Hướng chĩa: cạnh trên màn hình; nếu máy đang dựng đứng thì dùng mặt lưng máy
        var p = when (rot) {
            Surface.ROTATION_90 -> floatArrayOf(-1f, 0f, 0f)
            Surface.ROTATION_180 -> floatArrayOf(0f, -1f, 0f)
            Surface.ROTATION_270 -> floatArrayOf(1f, 0f, 0f)
            else -> floatArrayOf(0f, 1f, 0f)
        }
        if (abs(dot(p, up)) > 0.75f) p = floatArrayOf(0f, 0f, -1f)
        val pu = dot(p, up)
        p = norm(floatArrayOf(p[0] - pu * up[0], p[1] - pu * up[1], p[2] - pu * up[2])) ?: return
        val right = cross(p, up)

        val w = e.values
        val yaw = soft(dot(w, up))       // rad/s, dương = quay sang trái
        val pitch = soft(dot(w, right))  // rad/s, dương = hất lên

        // Gia tốc nhẹ: lia chậm vẫn bám tay, lia nhanh thì đi xa hơn
        val k = 1100f * speed
        val ax = 0.85f + 0.25f * (abs(yaw) / 1.5f).coerceAtMost(2f)
        val ay = 0.85f + 0.25f * (abs(pitch) / 1.5f).coerceAtMost(2f)
        hid.mouseMove(-yaw * dt * k * ax, -pitch * dt * k * ay)
    }

    /** Vùng chết mềm để con trỏ không rung khi cầm yên. */
    private fun soft(v: Float): Float {
        val dead = 0.012f
        return if (abs(v) < dead) 0f else v - sign(v) * dead
    }

    private fun dot(a: FloatArray, b: FloatArray) = a[0] * b[0] + a[1] * b[1] + a[2] * b[2]

    private fun cross(a: FloatArray, b: FloatArray) = floatArrayOf(
        a[1] * b[2] - a[2] * b[1],
        a[2] * b[0] - a[0] * b[2],
        a[0] * b[1] - a[1] * b[0],
    )

    private fun norm(a: FloatArray): FloatArray? {
        val l = sqrt(dot(a, a))
        if (l < 1e-3f) return null
        return floatArrayOf(a[0] / l, a[1] / l, a[2] / l)
    }
}
