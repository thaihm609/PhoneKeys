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
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

@SuppressLint("MissingPermission")
class MainActivity : Activity() {

    private lateinit var hid: HidKeyboard
    private lateinit var keyboard: KeyboardView
    private lateinit var statusText: TextView
    private var layoutIndex = 0

    private var onFound: ((BluetoothDevice) -> Unit)? = null
    private var pendingBond: BluetoothDevice? = null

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

        hid = HidKeyboard(this) { text, connected ->
            statusText.text = text
            statusText.setTextColor(if (connected) Color.parseColor("#6EE7A0") else Color.parseColor("#C9CED8"))
        }
        keyboard = KeyboardView(this) { report -> hid.send(report) }
        setContentView(buildUi())
        hideSystemBars()

        registerReceiver(btReceiver, IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_FOUND)
            addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
        })

        if (hasPermissions()) hid.start() else requestPermissions(neededPermissions(), 1)
    }

    override fun onDestroy() {
        unregisterReceiver(btReceiver)
        hid.stop()
        super.onDestroy()
    }

    override fun onPause() {
        super.onPause()
        keyboard.releaseAll()   // tránh kẹt phím khi chuyển app
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    // ---------- Giao diện ----------

    private fun buildUi(): View {
        val dp = resources.displayMetrics.density
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#0E1015"))
            setPadding((8 * dp).toInt(), 0, (8 * dp).toInt(), 0)
        }
        statusText = TextView(this).apply {
            text = "Đang khởi động…"
            setTextColor(Color.parseColor("#C9CED8"))
            textSize = 13f
            maxLines = 1
        }
        bar.addView(statusText, LinearLayout.LayoutParams(0, -2, 1f))

        fun button(label: String, action: () -> Unit) = Button(this).apply {
            text = label
            textSize = 12f
            isAllCaps = false
            setOnClickListener { action() }
            bar.addView(this, LinearLayout.LayoutParams(-2, (40 * dp).toInt()))
        }
        button("Kết nối") { showDevicePicker() }
        button("Cho tìm thấy") { makeDiscoverable() }
        button("Ngắt") { hid.disconnect() }
        val layoutBtn = button("Bố cục: Game") {}
        layoutBtn.setOnClickListener {
            layoutIndex = (layoutIndex + 1) % Layouts.all.size
            keyboard.layout = Layouts.all[layoutIndex]
            layoutBtn.text = "Bố cục: ${keyboard.layout.name}"
        }

        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(bar, LinearLayout.LayoutParams(-1, (48 * dp).toInt()))
            addView(keyboard, LinearLayout.LayoutParams(-1, 0, 1f))
        }
    }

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

    // ---------- Chọn máy chơi game ----------

    private fun showDevicePicker() {
        if (!hasPermissions()) return requestPermissions(neededPermissions(), 1)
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
            .setNegativeButton("Đóng", null)
            .setOnDismissListener { onFound = null; hid.adapter?.cancelDiscovery() }
            .show()
        hid.adapter?.startDiscovery()
    }

    private fun makeDiscoverable() {
        startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE)
            .putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 180))
    }

    // ---------- Quyền ----------

    private fun neededPermissions(): Array<String> =
        if (Build.VERSION.SDK_INT >= 31) arrayOf(
            Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.BLUETOOTH_SCAN,
            Manifest.permission.BLUETOOTH_ADVERTISE,
        ) else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)

    private fun hasPermissions() = neededPermissions().all {
        checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, results)
        if (hasPermissions()) hid.start()
        else statusText.text = "Cần cấp quyền Bluetooth để dùng app"
    }
}

private fun Intent.device(): BluetoothDevice? =
    if (Build.VERSION.SDK_INT >= 33) getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
    else @Suppress("DEPRECATION") getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
