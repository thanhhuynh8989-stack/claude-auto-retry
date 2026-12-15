package com.autoretry.claude

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Toast
import java.util.Calendar
import java.util.regex.Pattern

class ClaudeAutoClickService : AccessibilityService() {

    companion object {
        @Volatile
        private var instance: ClaudeAutoClickService? = null

        @Volatile
        var isRetryActive = false

        @Volatile
        var retryDeadline = 0L

        fun activateRetryMode() {
            isRetryActive = true
            retryDeadline = System.currentTimeMillis() + 30_000L // Quét tối đa 30 giây
            instance?.startPollingRetry()
        }

        fun requestSwipeUnlock() {
            instance?.performSwipeUp()
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private var lastAutoScheduledResetTime = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (isRetryActive) {
            startPollingRetry()
            return
        }

        // Chế độ tự động đọc giờ reset khi đang mở app Claude
        if (AlarmScheduler.isAutoDetectEnabled(this)) {
            val root = rootInActiveWindow ?: return
            detectResetMessageAndSchedule(root)
        }
    }

    private fun startPollingRetry() {
        handler.removeCallbacks(pollingRunnable)
        handler.postDelayed(pollingRunnable, 1200L)
    }

    private val pollingRunnable = object : Runnable {
        override fun run() {
            if (!isRetryActive) return

            if (System.currentTimeMillis() > retryDeadline) {
                isRetryActive = false
                return
            }

            val root = rootInActiveWindow
            if (root != null && findAndClickRetry(root)) {
                isRetryActive = false
                Toast.makeText(applicationContext, "Đã tự động bấm Retry Claude!", Toast.LENGTH_SHORT).show()
                return
            }

            // Thử lại mỗi 1.5 giây nếu trang chưa tải xong
            handler.postDelayed(this, 1500L)
        }
    }

    private fun findAndClickRetry(node: AccessibilityNodeInfo?): Boolean {
        if (node == null) return false

        val text = node.text?.toString()?.trim()?.lowercase() ?: ""
        val desc = node.contentDescription?.toString()?.trim()?.lowercase() ?: ""

        val isTargetLabel = text == "retry" || text == "thử lại" ||
                text == "regenerate" || text == "tạo lại" ||
                desc.contains("retry") || desc.contains("thử lại") ||
                desc.contains("regenerate")

        if (isTargetLabel && clickNodeOrParent(node)) {
            return true
        }

        for (i in 0 until node.childCount) {
            if (findAndClickRetry(node.getChild(i))) {
                return true
            }
        }
        return false
    }

    private fun clickNodeOrParent(node: AccessibilityNodeInfo): Boolean {
        var current: AccessibilityNodeInfo? = node
        while (current != null) {
            if (current.isClickable && current.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                return true
            }
            current = current.parent
        }
        // Fallback: Bấm theo tọa độ tâm của nút nếu hệ thống chặn ACTION_CLICK trực tiếp
        val rect = Rect()
        node.getBoundsInScreen(rect)
        if (!rect.isEmpty) {
            performTap(rect.exactCenterX(), rect.exactCenterY())
            return true
        }
        return false
    }

    private fun detectResetMessageAndSchedule(root: AccessibilityNodeInfo) {
        val allTexts = mutableListOf<String>()
        collectTexts(root, allTexts)
        val joined = allTexts.joinToString(" | ")

        // Kiểm tra xem trên màn hình có thông báo giới hạn của Claude không
        val lower = joined.lowercase()
        val isLimitNotice = lower.contains("limit") || lower.contains("reset") ||
                lower.contains("available at") || lower.contains("try again") ||
                lower.contains("giới hạn") || lower.contains("thử lại lúc")

        if (!isLimitNotice) return

        val parsedTargetMillis = parseResetTimeFromText(joined) ?: return

        // Tránh đặt trùng lặp liên tục cho cùng 1 mốc thời gian (chênh lệch dưới 2 phút)
        if (kotlin.math.abs(parsedTargetMillis - lastAutoScheduledResetTime) < 120_000L) return

        // Cộng thêm 1 phút dự phòng (buffer) để chắc chắn Claude đã mở khóa token
        val safeTargetMillis = parsedTargetMillis + 60_000L
        if (AlarmScheduler.scheduleAt(this, safeTargetMillis)) {
            lastAutoScheduledResetTime = parsedTargetMillis
            val timeStr = AlarmScheduler.formatTime(safeTargetMillis)
            Toast.makeText(this, "Tự động hẹn bấm Retry lúc: $timeStr", Toast.LENGTH_LONG).show()
        }
    }

    private fun collectTexts(node: AccessibilityNodeInfo?, list: MutableList<String>) {
        if (node == null) return
        node.text?.toString()?.let { if (it.isNotBlank()) list.add(it) }
        for (i in 0 until node.childCount) {
            collectTexts(node.getChild(i), list)
        }
    }

    private fun parseResetTimeFromText(text: String): Long? {
        // Mẫu 1: Giờ cụ thể như "4:30 PM", "11:15 AM", "16:45"
        val timePattern = Pattern.compile("\\b(\\d{1,2}):(\\d{2})\\s*(AM|PM|am|pm)?\\b")
        val matcher = timePattern.matcher(text)
        if (matcher.find()) {
            var hour = matcher.group(1)?.toIntOrNull() ?: return null
            val minute = matcher.group(2)?.toIntOrNull() ?: return null
            val ampm = matcher.group(3)?.uppercase()

            if (ampm == "PM" && hour < 12) hour += 12
            if (ampm == "AM" && hour == 12) hour = 0
            if (hour !in 0..23 || minute !in 0..59) return null

            val cal = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, hour)
                set(Calendar.MINUTE, minute)
                set(Calendar.SECOND, 0)
                if (timeInMillis <= System.currentTimeMillis()) {
                    add(Calendar.DAY_OF_YEAR, 1)
                }
            }
            return cal.timeInMillis
        }

        // Mẫu 2: Khoảng thời gian tương đối như "in 2 hours", "in 45 minutes"
        val relPattern = Pattern.compile("\\bin\\s+(\\d+)\\s+(hour|hours|minute|minutes|min|mins)\\b", Pattern.CASE_INSENSITIVE)
        val relMatcher = relPattern.matcher(text)
        if (relMatcher.find()) {
            val amount = relMatcher.group(1)?.toLongOrNull() ?: return null
            val unit = relMatcher.group(2)?.lowercase() ?: return null
            val addMillis = if (unit.startsWith("hour")) amount * 3_600_000L else amount * 60_000L
            return System.currentTimeMillis() + addMillis
        }

        return null
    }

    private fun performSwipeUp() {
        val metrics = resources.displayMetrics
        val x = metrics.widthPixels / 2f
        val startY = metrics.heightPixels * 0.85f
        val endY = metrics.heightPixels * 0.25f

        val path = Path().apply {
            moveTo(x, startY)
            lineTo(x, endY)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 300))
            .build()
        dispatchGesture(gesture, null, null)
    }

    private fun performTap(x: Float, y: Float) {
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 80))
            .build()
        dispatchGesture(gesture, null, null)
    }

    override fun onInterrupt() {
        isRetryActive = false
        handler.removeCallbacks(pollingRunnable)
    }

    override fun onDestroy() {
        super.onDestroy()
        instance = null
    }
}
