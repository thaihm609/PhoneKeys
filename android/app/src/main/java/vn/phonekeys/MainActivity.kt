package vn.phonekeys

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView

@SuppressLint("MissingPermission")
class MainActivity : Activity() {

    private lateinit var prefs: SharedPreferences
    private lateinit var hid: HidDevice
    private lateinit var input: InputState
    private lateinit var controls: ControlView
    private lateinit var air: AirMouse
    private lateinit var statusText: TextView
    private val tabButtons = mutableListOf<Button>()
    private lateinit var rotateButton: Button
    private var panelIndex = 0
    private var resumed = false

    private var onFound: ((BluetoothDevice) -> Unit)? = null
    private var pendingBond: BluetoothDevice? = null

    private val dp get() = resources.displayMetrics.density

    private val btReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val d = i.device() ?: return
            when (i.action) {
                BluetoothDevice.ACTION_FOUND -> onFound?.invoke(d)
                BluetoothDevice.ACTION_BOND_STATE_CHANGED ->
                    if (d.address == pendingBond?.address && d.bondState == BluetoothDevice.BOND_BONDED) {
                        pendingBond = null
                        hid.connect(d)
                    }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        prefs = getSharedPreferences("phonekeys", MODE_PRIVATE)

        hid = Hub.hid(this)
        input = InputState(hid)
        controls = ControlView(this, input, hid)
        air = AirMouse(this, hid, { input.airPaused }, { displayRotation() })
        applySettings()

        setContentView(buildUi())
        statusText.text = hid.lastStatus
        hid.onStatus = { text, connected ->
            statusText.text = text
            statusText.setTextColor(if (connected) Color.parseColor("#6EE7A0") else Color.parseColor("#C9CED8"))
        }
        hideSystemBars()
        selectPanel(prefs.getInt("panel", 0).coerceIn(0, Panels.all.size - 1))

        registerReceiver(btReceiver, IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_FOUND)
            addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
        })
        // Bấm "Thoát" trên thông báo → đóng app
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(stopReceiver, IntentFilter(HidService.ACTION_STOPPED), RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(stopReceiver, IntentFilter(HidService.ACTION_STOPPED))
        }

        if (hasPermissions()) startHid() else requestPermissions(requestedPermissions(), 1)
    }

    private val stopReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) { finish() }
    }

    private fun startHid() {
        HidService.start(this)   // chạy nền để không rớt khi tắt màn hình
        hid.start()
    }

    override fun onDestroy() {
        unregisterReceiver(btReceiver)
        unregisterReceiver(stopReceiver)
        air.stop()
        hid.onStatus = null
        // Chỉ tắt hẳn khi người dùng thoát app (nút Back), không phải khi hệ thống đóng màn hình
        if (isFinishing) HidService.stop(this)
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        updateAir()
        if (hasPermissions()) hid.ensureConnected()
    }

    override fun onPause() {
        super.onPause()
        resumed = false
        air.stop()
        controls.releaseAll()   // tránh kẹt phím khi chuyển app
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        air.updateRotation()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    // Chuột bay: nút âm lượng của điện thoại = click trái / phải (như nút trên điều khiển LG)
    private val volumeAsClick get() = Panels.all[panelIndex].airMouse && prefs.getBoolean("volClick", true)

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (volumeAsClick && (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || keyCode == KeyEvent.KEYCODE_VOLUME_UP)) {
            if (event.repeatCount == 0) input.press(volumeAction(keyCode))
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (volumeAsClick && (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || keyCode == KeyEvent.KEYCODE_VOLUME_UP)) {
            input.release(volumeAction(keyCode))
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    private val leftClick = Action.Mouse(Hid.MOUSE_LEFT)
    private val rightClick = Action.Mouse(Hid.MOUSE_RIGHT)
    private fun volumeAction(keyCode: Int) = if (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) leftClick else rightClick

    // ================= Giao diện =================

    private fun buildUi(): View {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#0E1015"))
            setPadding((8 * dp).toInt(), 0, (4 * dp).toInt(), 0)
        }
        statusText = TextView(this).apply {
            text = "Đang khởi động…"
            setTextColor(Color.parseColor("#C9CED8"))
            textSize = 13f
            maxLines = 1
        }
        bar.addView(statusText, LinearLayout.LayoutParams(0, -2, 1f))
        rotateButton = smallButton(rotationLabel()) { cycleRotation() }
        bar.addView(rotateButton)
        bar.addView(smallButton("⚙") { showSettings() })
        bar.addView(smallButton("Kết nối") { showDevicePicker() })

        val tabs = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        Panels.all.forEachIndexed { i, p ->
            val b = smallButton(p.name) { selectPanel(i) }
            tabButtons += b
            tabs.addView(b)
        }
        val tabScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setBackgroundColor(Color.parseColor("#0E1015"))
            addView(tabs)
        }

        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(bar, LinearLayout.LayoutParams(-1, (42 * dp).toInt()))
            addView(tabScroll, LinearLayout.LayoutParams(-1, (40 * dp).toInt()))
            addView(controls, LinearLayout.LayoutParams(-1, 0, 1f))
        }
    }

    private fun smallButton(label: String, action: () -> Unit) = Button(this).apply {
        text = label
        textSize = 12f
        isAllCaps = false
        minWidth = 0
        minimumWidth = 0
        setPadding((12 * dp).toInt(), 0, (12 * dp).toInt(), 0)
        setOnClickListener { action() }
        layoutParams = LinearLayout.LayoutParams(-2, (38 * dp).toInt())
    }

    private fun selectPanel(i: Int) {
        panelIndex = i
        prefs.edit().putInt("panel", i).apply()
        val p = Panels.all[i]
        controls.panel = p
        tabButtons.forEachIndexed { j, b ->
            b.setTextColor(if (j == i) Color.parseColor("#4F8CFF") else Color.WHITE)
        }
        applyOrientation()
        updateAir()
        if (p.airMouse && !air.available) statusText.text = "Máy không có con quay hồi chuyển – chuột bay không dùng được"
    }

    // ----- Xoay màn hình: 0 theo trang, 1 luôn ngang, 2 luôn dọc, 3 tự xoay -----
    private val rotationNames = arrayOf("⟳ Theo trang", "▭ Ngang", "▯ Dọc", "⟳ Tự xoay")
    private fun rotationMode() = prefs.getInt("rotation", 0).coerceIn(0, 3)
    private fun rotationLabel() = rotationNames[rotationMode()]

    private fun cycleRotation() {
        prefs.edit().putInt("rotation", (rotationMode() + 1) % 4).apply()
        rotateButton.text = rotationLabel()
        applyOrientation()
    }

    private fun applyOrientation() {
        requestedOrientation = when (rotationMode()) {
            1 -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            2 -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            3 -> ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
            else -> if (Panels.all[panelIndex].portrait) ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                    else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
    }

    private fun updateAir() {
        if (resumed && Panels.all[panelIndex].airMouse) air.start() else air.stop()
    }

    @Suppress("DEPRECATION")
    private fun displayRotation(): Int =
        if (Build.VERSION.SDK_INT >= 30) display?.rotation ?: 0 else windowManager.defaultDisplay.rotation

    private fun hideSystemBars() {
        if (Build.VERSION.SDK_INT >= 30) {
            window.insetsController?.let {
                it.hide(WindowInsets.Type.systemBars())
                it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_STABLE)
        }
    }

    // ================= Cài đặt =================

    private fun applySettings() {
        controls.touchSpeed = prefs.getFloat("touchSpeed", 1.5f)
        controls.haptics = prefs.getBoolean("haptics", true)
        air.speed = prefs.getFloat("airSpeed", 1f)
        hid.fastLink = prefs.getBoolean("fastLink", true)
    }

    private fun showSettings() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((20 * dp).toInt(), (12 * dp).toInt(), (20 * dp).toInt(), 0)
        }
        fun slider(title: String, key: String, def: Float) {
            val label = TextView(this)
            val bar = SeekBar(this).apply {
                max = 50   // 0.2 … 5.2
                progress = ((prefs.getFloat(key, def) - 0.2f) * 10).toInt().coerceIn(0, 50)
            }
            fun show() { label.text = "$title: ${"%.1f".format(0.2f + bar.progress / 10f)}×" }
            show()
            bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) {
                    show(); prefs.edit().putFloat(key, 0.2f + p / 10f).apply(); applySettings()
                }
                override fun onStartTrackingTouch(s: SeekBar) {}
                override fun onStopTrackingTouch(s: SeekBar) {}
            })
            box.addView(label); box.addView(bar)
        }
        fun check(title: String, key: String, def: Boolean) {
            box.addView(CheckBox(this).apply {
                text = title
                isChecked = prefs.getBoolean(key, def)
                setOnCheckedChangeListener { _, v -> prefs.edit().putBoolean(key, v).apply(); applySettings() }
            })
        }
        slider("Tốc độ touchpad", "touchSpeed", 1.5f)
        slider("Tốc độ chuột bay", "airSpeed", 1f)
        check("Phản hồi nhanh (giữ Bluetooth luôn thức, tốn pin hơn chút)", "fastLink", true)
        check("Rung khi bấm", "haptics", true)
        check("Chuột bay: nút âm lượng = click trái/phải", "volClick", true)
        val pm = getSystemService(android.os.PowerManager::class.java)
        if (pm != null && !pm.isIgnoringBatteryOptimizations(packageName)) {
            box.addView(Button(this).apply {
                text = "Tắt tối ưu pin (chống rớt khi tắt màn hình)"
                isAllCaps = false
                setOnClickListener {
                    @SuppressLint("BatteryLife")
                    val i = Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        android.net.Uri.parse("package:$packageName"))
                    try { startActivity(i) } catch (_: Exception) {
                        startActivity(Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                    }
                }
            })
        }

        AlertDialog.Builder(this)
            .setTitle("Cài đặt")
            .setView(box)
            .setPositiveButton("Xong", null)
            .show()
    }

    // ================= Chọn máy =================

    private fun showDevicePicker() {
        if (!hasPermissions()) return requestPermissions(requestedPermissions(), 1)
        val devices = mutableListOf<BluetoothDevice>()
        val names = ArrayAdapter<String>(this, android.R.layout.simple_list_item_1)
        fun add(d: BluetoothDevice) {
            if (devices.any { it.address == d.address }) return
            devices += d
            val tag = if (d.bondState == BluetoothDevice.BOND_BONDED) " · đã ghép" else " · mới"
            names.add((d.name ?: d.address) + tag)
        }
        hid.bondedDevices().forEach(::add)
        onFound = { if (it.name != null) runOnUiThread { add(it) } }

        AlertDialog.Builder(this)
            .setTitle("Chọn TV / iPad (đang quét thêm…)")
            .setAdapter(names) { _, which ->
                val d = devices[which]
                hid.adapter?.cancelDiscovery()
                if (d.bondState == BluetoothDevice.BOND_BONDED) hid.connect(d)
                else { pendingBond = d; d.createBond() }
            }
            .setNeutralButton("Cho tìm thấy") { _, _ -> makeDiscoverable() }
            .setPositiveButton("Ngắt kết nối") { _, _ -> hid.disconnect() }
            .setNegativeButton("Đóng", null)
            .setOnDismissListener { onFound = null; hid.adapter?.cancelDiscovery() }
            .show()
        hid.adapter?.startDiscovery()
    }

    private fun makeDiscoverable() {
        startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE)
            .putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 180))
    }

    // ================= Quyền =================

    private fun neededPermissions(): Array<String> =
        if (Build.VERSION.SDK_INT >= 31) arrayOf(
            Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.BLUETOOTH_SCAN,
            Manifest.permission.BLUETOOTH_ADVERTISE,
        ) else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)

    private fun requestedPermissions(): Array<String> =
        if (Build.VERSION.SDK_INT >= 33) neededPermissions() + Manifest.permission.POST_NOTIFICATIONS
        else neededPermissions()

    private fun hasPermissions() = neededPermissions().all {
        checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, results)
        if (hasPermissions()) startHid()
        else statusText.text = "Cần cấp quyền Bluetooth để dùng app"
    }
}

private fun Intent.device(): BluetoothDevice? =
    if (Build.VERSION.SDK_INT >= 33) getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
    else @Suppress("DEPRECATION") getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
