package com.example.myapplication

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Vibrator
import android.text.Editable
import android.text.TextWatcher
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import kotlin.math.sqrt
import java.nio.charset.StandardCharsets
import java.util.UUID

class MainActivity : AppCompatActivity() {
    // BLE 服务、特征值
    private val SERVICE_UUID = UUID.fromString("0000ffe0-0000-1000-8000-00805f9b34fb")
    private val TRANS_CHAR_UUID = UUID.fromString("0000ffe1-0000-1000-8000-00805f9b34fb")
    private val CCCD_UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    private val TARGET_NAME = "HC-04BLE"

    private var transChar: BluetoothGattCharacteristic? = null
    private var tofDistance: Int = 0
    private var lastAlarmTime: Long = 0

    private lateinit var tvTof: TextView
    private lateinit var vibrator: Vibrator
    private var LV = 0
    private var RH = 0

    //====输入框指令相关====
    private lateinit var btnVoice: Button
    private lateinit var etCommand: EditText
    // 语音指令状态：null=无指令；"forward"前进 "back"后退 "left"左拐 "right"右拐
    private var voiceCmdMode: String? = null
    private val voiceStopRunnable = Runnable {
        voiceCmdMode = null
        Toast.makeText(this@MainActivity, "指令前进结束", Toast.LENGTH_SHORT).show()
    }

    private val maxRange = 75f
    private lateinit var tvInfo: TextView
    private lateinit var tvState: TextView
    private lateinit var btnConnect: Button

    private var bluetoothAdapter: BluetoothAdapter? = null
    private var bluetoothGatt: BluetoothGatt? = null
    private var isConnected = false

    private val handler = Handler(Looper.getMainLooper())
    // 修改发送间隔80ms，减少BLE丢包
    private val sendRunnable = object : Runnable {
        override fun run() {
            sendJoystickData()
            handler.postDelayed(this, 80)
        }
    }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult?) {
            super.onScanResult(callbackType, result)
            val dev = result?.device ?: return
            val name = dev.name ?: return
            if (name.contains(TARGET_NAME, ignoreCase = true)) {
                stopScan()
                connectDevice(dev)
            }
        }
    }

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt?, status: Int, newState: Int) {
            super.onConnectionStateChange(gatt, status, newState)
            if (newState == BluetoothGatt.STATE_CONNECTED) {
                bluetoothGatt = gatt
                gatt?.discoverServices()
            } else {
                closeBle()
                runOnUiThread {
                    tvState.text = "已断开"
                    tvState.setTextColor(0xFFFF5555.toInt())
                    btnConnect.text = "连接蓝牙"
                    isConnected = false
                    handler.removeCallbacks(sendRunnable)
                }
            }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt?, status: Int) {
            super.onServicesDiscovered(gatt, status)
            if (status != BluetoothGatt.GATT_SUCCESS) {
                runOnUiThread { Toast.makeText(this@MainActivity, "服务发现失败", Toast.LENGTH_SHORT).show() }
                closeBle()
                return
            }
            val service = gatt?.getService(SERVICE_UUID)
            transChar = service?.getCharacteristic(TRANS_CHAR_UUID)
            if (transChar == null) {
                runOnUiThread { Toast.makeText(this@MainActivity, "找不到FFE1透传特征值", Toast.LENGTH_SHORT).show() }
                closeBle()
                return
            }
            // 开启Notify接收TOF
            gatt?.setCharacteristicNotification(transChar, true)
            val cccdDesc = transChar!!.getDescriptor(CCCD_UUID)
            cccdDesc.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
            gatt?.writeDescriptor(cccdDesc)

            runOnUiThread {
                tvState.text = "BLE已连接 HC‑04BLE"
                tvState.setTextColor(0xFF55FF55.toInt())
                btnConnect.text = "断开连接"
                isConnected = true
                handler.post(sendRunnable)
            }
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt?,
            characteristic: BluetoothGattCharacteristic?
        ) {
            super.onCharacteristicChanged(gatt, characteristic)
            characteristic ?: return
            if (characteristic.uuid != TRANS_CHAR_UUID) return
            val byteArray = characteristic.value
            val recvText = String(byteArray, StandardCharsets.UTF_8)
            parsePlotMessage(recvText)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        vibrator = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator

        tvTof = findViewById(R.id.tvTof)
        tvInfo = findViewById(R.id.tvInfo)
        tvState = findViewById(R.id.tvState)
        btnConnect = findViewById(R.id.btnConnect)
        btnVoice = findViewById(R.id.btnVoice)
        etCommand = findViewById(R.id.etCommand)

        //按钮仅提示，不做动作
        btnVoice.setOnClickListener {}

        //监听输入框文本变化
        etCommand.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}

            override fun afterTextChanged(s: Editable?) {
                val text = s.toString().trim()
                if(text.isEmpty()) return

                //识别关键词
                when{
                    text.contains("前进") -> triggerVoiceCommand("forward")
                    text.contains("后退") -> triggerVoiceCommand("back")
                    text.contains("左拐") || text.contains("左转") -> triggerVoiceCommand("left")
                    text.contains("右拐") || text.contains("右转") -> triggerVoiceCommand("right")
                    else -> {
                        Toast.makeText(this@MainActivity,"未识别指令，请说：前进、后退、左拐、右拐",Toast.LENGTH_SHORT).show()
                    }
                }
                //延迟下一帧清空输入框，避免TextWatcher递归循环
                handler.post {
                    etCommand.setText("")
                    hideKeyboard(etCommand)
                }
            }
        })


        val bluetoothManager = getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
        bluetoothAdapter = bluetoothManager.adapter

        initJoystick()
        checkPermissions()

        btnConnect.setOnClickListener {
            if (isConnected) {
                closeBle()
            } else {
                startScan()
            }
        }
    }

    private fun initJoystick() {
        val stickLeft = findViewById<View>(R.id.stickLeft)
        val stickRight = findViewById<View>(R.id.stickRight)

        stickLeft.setOnTouchListener { v, event ->
            voiceCmdMode = null //手动操作打断指令前进
            val centerX = v.width / 2f
            val centerY = v.height / 2f
            val x = event.x - centerX
            val y = event.y - centerY
            val dist = sqrt(x * x + y * y)
            if (dist > maxRange) {
                val scale = maxRange / dist
                LV = (-y * scale / maxRange * 100).toInt()
            } else {
                LV = (-y / maxRange * 100).toInt()
            }
            if (event.action == MotionEvent.ACTION_UP) LV = 0
            updateText()
            true
        }

        stickRight.setOnTouchListener { v, event ->
            voiceCmdMode = null //手动操作打断指令前进
            val centerX = v.width / 2f
            val centerY = v.height / 2f
            val x = event.x - centerX
            val y = event.y - centerY
            val dist = sqrt(x * x + y * y)
            if (dist > maxRange) {
                val scale = maxRange / dist
                RH = (x * scale / maxRange * 100).toInt()
            } else {
                RH = (x / maxRange * 100).toInt()
            }
            if (event.action == MotionEvent.ACTION_UP) RH = 0
            updateText()
            true
        }
    }

    private fun sendJoystickData() {
        if (!isConnected || transChar == null) return
        try {
            var sendLV = LV
            var sendRH = RH

            // 如果语音指令激活，覆盖摇杆值
            voiceCmdMode?.let { cmd ->
                when(cmd){
                    "forward" -> { sendLV = 100; sendRH = 0 }
                    "back"    -> { sendLV = -100; sendRH = 0 }
                    "left"   -> { sendLV = 0;  sendRH = -100 }
                    "right"  -> { sendLV = 0;  sendRH = 100 }
                }
            }

            val frame = "[joystick,0,$sendLV,$sendRH,0]"
            val bytes = frame.toByteArray(StandardCharsets.UTF_8)
            transChar!!.value = bytes
            bluetoothGatt?.writeCharacteristic(transChar)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }


    private fun parsePlotMessage(str: String) {
        val pattern = Regex("\\[plot,(\\d+)]")
        val matches = pattern.findAll(str)
        for (m in matches) {
            val dist = m.groupValues[1].toInt()
            tofDistance = dist
            runOnUiThread {
                tvTof.text = "TOF距离：$tofDistance mm"
            }
            val now = System.currentTimeMillis()
            if (dist <= 200 && now - lastAlarmTime > 1000) {
                lastAlarmTime = now
                triggerShake()
            }
        }
    }

    private fun triggerShake() {
        @Suppress("DEPRECATION")
        vibrator.vibrate(200)
    }
    //收起软键盘
    private fun hideKeyboard(view: View){
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
        imm.hideSoftInputFromWindow(view.windowToken,0)
    }


    /**
     * cmd: forward 前进3s，back后退3s，left左拐1s，right右拐1s
     */
    private fun triggerVoiceCommand(cmd: String) {
        if (!isConnected) {
            Toast.makeText(this@MainActivity, "请先连接蓝牙！", Toast.LENGTH_SHORT).show()
            return
        }
        voiceCmdMode = cmd
        handler.removeCallbacks(voiceStopRunnable)

        //分配时间：前进后退3秒；左拐右拐1秒
        val delayMs = when(cmd){
            "forward","back" -> 3000L
            "left","right" -> 1000L
            else -> 3000L
        }

        handler.postDelayed(voiceStopRunnable, delayMs)
        val tip = when(cmd){
            "forward" -> "语音：前进3秒"
            "back" -> "语音：后退3秒"
            "left" -> "语音：左拐1秒"
            "right" -> "语音：右拐1秒"
            else -> ""
        }
        Toast.makeText(this@MainActivity, tip, Toast.LENGTH_SHORT).show()
    }


    private fun startScan() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED
                || checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
            ) {
                checkPermissions()
                return
            }
        }
        if (bluetoothAdapter == null || !bluetoothAdapter!!.isEnabled) {
            val intent = Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)
            startActivityForResult(intent, 1001)
            return
        }
        val setting = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        bluetoothAdapter?.bluetoothLeScanner?.startScan(null, setting, scanCallback)
        Toast.makeText(this, "正在扫描 HC‑04BLE", Toast.LENGTH_SHORT).show()
    }

    private fun stopScan() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED) return
        }
        bluetoothAdapter?.bluetoothLeScanner?.stopScan(scanCallback)
    }

    private fun connectDevice(device: BluetoothDevice) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) return
        }
        device.connectGatt(this, false, gattCallback)
    }

    private fun closeBle() {
        handler.removeCallbacks(sendRunnable)
        handler.removeCallbacks(voiceStopRunnable)
        voiceCmdMode = null //清空语音指令
        stopScan()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) return
        }
        bluetoothGatt?.close()
        bluetoothGatt = null
        transChar = null
        isConnected = false
        runOnUiThread {
            tvState.text = "未连接"
            tvState.setTextColor(0xFFFF5555.toInt())
            btnConnect.text = "连接蓝牙"
        }
    }

    private fun checkPermissions() {
        val list = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            list.add(Manifest.permission.BLUETOOTH_SCAN)
            list.add(Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            list.add(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        list.add(Manifest.permission.VIBRATE)
        ActivityCompat.requestPermissions(this, list.toTypedArray(), 100)
    }

    private fun updateText() {
        tvInfo.text = "LV: $LV    RH: $RH"
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacks(voiceStopRunnable)
        voiceCmdMode = null //清空语音指令
        closeBle()
    }
}
