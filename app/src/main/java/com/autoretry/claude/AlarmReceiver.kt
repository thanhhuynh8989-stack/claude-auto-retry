package com.autoretry.claude

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.widget.Toast

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // 1. Bật sáng màn hình 
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        @Suppress("DEPRECATION")
        val wakeLock = pm.newWakeLock(
            PowerManager.FULL_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP or PowerManager.ON_AFTER_RELEASE,
            "ClaudeAutoRetry::WakeLock"
        )
        wakeLock.acquire(35_000L)

        // 2. Xóa lịch đã hoàn thành
        AlarmScheduler.cancel(context)

        // 3. Kích hoạt trạng thái chờ mở chat trên cùng & bấm nút Retry
        ClaudeAutoClickService.activateRetryMode()

        // 4. Kiểm tra trạng thái khóa màn hình
        val km = context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        val savedPin = AlarmScheduler.getUnlockPin(context)

        if (km.isKeyguardLocked) {
            ClaudeAutoClickService.requestUnlockWithPin(savedPin)
            // Nếu có mã PIN, chờ khoảng 3.5 giây để vuốt và bấm đủ các phím số rồi mới mở Claude
            val launchDelay = if (savedPin.isNotEmpty()) 3800L else 1200L
            launchClaudeDelayed(context, launchDelay)
        } else {
            launchClaudeDelayed(context, 300L)
        }
    }

    private fun launchClaudeDelayed(context: Context, delayMillis: Long) {
        Handler(Looper.getMainLooper()).postDelayed({
            val launchIntent = context.packageManager.getLaunchIntentForPackage("com.anthropic.claude")
            if (launchIntent != null) {
                launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                context.startActivity(launchIntent)
            } else {
                Toast.makeText(context, "Chưa cài đặt ứng dụng Claude!", Toast.LENGTH_LONG).show()
            }
        }, delayMillis)
    }
}