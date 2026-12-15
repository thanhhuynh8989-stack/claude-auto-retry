package com.autoretry.claude

import android.Manifest
import android.app.Activity
import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.TimePicker
import android.widget.Toast
import java.util.Calendar

class MainActivity : Activity() {

    private lateinit var tvStatus: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val scroll = ScrollView(this)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(48, 48, 48, 48)
        }

        tvStatus = TextView(this).apply {
            textSize = 15f
            setPadding(0, 0, 0, 24)
        }

        val btnAccessibility = Button(this).apply {
            text = "1. Bật quyền Trợ năng (Accessibility)"
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        }

        val btnBattery = Button(this).apply {
            text = "2. Tắt giới hạn Pin (Chạy ngầm)"
            setOnClickListener {
                val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                if (!pm.isIgnoringBatteryOptimizations(packageName)) {
                    val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                        data = Uri.parse("package:$packageName")
                    }
                    startActivity(intent)
                } else {
                    Toast.makeText(this@MainActivity, "Đã tắt tối ưu hóa pin!", Toast.LENGTH_SHORT).show()
                }
            }
        }

        // Khu vực nhập mã PIN mở khóa màn hình
        val tvPinLabel = TextView(this).apply {
            text = "Mã PIN mở khóa màn hình (để trống nếu không dùng):"
            textSize = 14f
            setPadding(0, 24, 0, 8)
        }

        val etPin = EditText(this).apply {
            hint = "Nhập 4 hoặc 6 số PIN..."
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            setText(AlarmScheduler.getUnlockPin(this@MainActivity))
        }

        val btnSavePin = Button(this).apply {
            text = "LƯU MÃ PIN MỞ KHÓA"
            setOnClickListener {
                val pin = etPin.text.toString().trim()
                AlarmScheduler.setUnlockPin(this@MainActivity, pin)
                val msg = if (pin.isEmpty()) "Đã xóa mã PIN mở khóa" else "Đã lưu mã PIN (${pin.length} số)"
                Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
            }
        }

        val cbAutoDetect = CheckBox(this).apply {
            text = "Tự động đọc giờ reset khi mở Claude"
            isChecked = AlarmScheduler.isAutoDetectEnabled(this@MainActivity)
            setPadding(0, 24, 0, 16)
            setOnCheckedChangeListener { _, isChecked ->
                AlarmScheduler.setAutoDetectEnabled(this@MainActivity, isChecked)
            }
        }

        val timePicker = TimePicker(this).apply {
            setIs24HourView(true)
        }

        val btnSchedule = Button(this).apply {
            text = "ĐẶT LỊCH THỦ CÔNG"
            setOnClickListener {
                scheduleManual(timePicker.hour, timePicker.minute)
            }
        }

        val btnCancel = Button(this).apply {
            text = "HỦY LỊCH HẸN"
            setOnClickListener {
                AlarmScheduler.cancel(this@MainActivity)
                updateStatus()
                Toast.makeText(this@MainActivity, "Đã hủy lịch hẹn", Toast.LENGTH_SHORT).show()
            }
        }

        val btnTestNow = Button(this).apply {
            text = "TEST NGAY SAU 5 GIÂY"
            setOnClickListener {
                val target = System.currentTimeMillis() + 5_000L
                if (AlarmScheduler.scheduleAt(this@MainActivity, target)) {
                    updateStatus()
                    Toast.makeText(this@MainActivity, "Tắt màn hình ngay để test mở khóa PIN & bấm Retry!", Toast.LENGTH_LONG).show()
                } else {
                    Toast.makeText(this@MainActivity, "Chưa có quyền đặt báo thức chính xác!", Toast.LENGTH_LONG).show()
                }
            }
        }

        layout.addView(tvStatus)
        layout.addView(btnAccessibility)
        layout.addView(btnBattery)
        layout.addView(tvPinLabel)
        layout.addView(etPin)
        layout.addView(btnSavePin)
        layout.addView(cbAutoDetect)
        layout.addView(timePicker)
        layout.addView(btnSchedule)
        layout.addView(btnCancel)
        layout.addView(btnTestNow)

        scroll.addView(layout)
        setContentView(scroll)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 101)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        updateStatus()
    }

    private fun scheduleManual(hour: Int, minute: Int) {
        val alarmManager = getSystemService(Context.ALARM_SERVICE) as AlarmManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !alarmManager.canScheduleExactAlarms()) {
            Toast.makeText(this, "Chưa có quyền đặt báo thức chính xác!", Toast.LENGTH_LONG).show()
            return
        }

        val cal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            if (timeInMillis <= System.currentTimeMillis()) {
                add(Calendar.DAY_OF_YEAR, 1)
            }
        }

        if (AlarmScheduler.scheduleAt(this, cal.timeInMillis)) {
            updateStatus()
            Toast.makeText(this, "Đã đặt lịch thành công!", Toast.LENGTH_SHORT).show()
        }
    }

    private fun updateStatus() {
        val scheduled = AlarmScheduler.getScheduledTime(this)
        tvStatus.text = "Lịch hẹn tiếp theo: ${AlarmScheduler.formatTime(scheduled)}"
    }
}