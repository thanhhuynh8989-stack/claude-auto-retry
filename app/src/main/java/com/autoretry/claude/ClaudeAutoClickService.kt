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
            retryDeadline = System.currentTimeMillis() + 30_000L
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
                Toast.makeText(applicationContext, "Đã tự động bấm Thử lại (Retry)!", Toast.LENGTH_SHORT).show()
                return
            }

            handler.postDelayed(this, 1500L)
        }
    }

    private fun findAndClickRetry(node: AccessibilityNodeInfo?): Boolean {
        if (node == null) return false

        val text = node.text?.toString()?.trim()?.lowercase() ?: ""
        val desc = node.contentDescription?.toString()?.trim()?.lowercase() ?: ""

        val isTargetLabel = text == "retry" || text == "thử lại" ||
                text == "regenerate" || text == "tạo lại" ||
                text == "gửi lại" ||
                desc.contains("retry") || desc.contains("thử lại") ||
                desc.contains("regenerate") || desc.contains("tạo lại")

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
        val lower = joined.lowercase()

        // Nhận diện thông báo giới hạn bằng cả tiếng Việt và tiếng Anh
        val limitKeywords = listOf(
            "limit", "reset", "available at", "try again", "usage",
            "giới hạn", "hết lượt", "thử lại lúc", "thử lại sau",
            "đặt lại", "khôi phục", "quay lại sau", "vượt quá"
        )
        if (limitKeywords.none { lower.contains(it) }) return

        val parsedTargetMillis = parseResetTimeFromText(joined) ?: return

        if (kotlin.math.abs(parsedTargetMillis - lastAutoScheduledResetTime) < 120_000L) return

        // Cộng thêm 1 phút dự phòng (buffer)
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
        // 1. Giờ cụ thể: "4:30 PM", "4:30 CH", "11:15 SA", "16:45"
        val timePattern = Pattern.compile(
            "\\b(\\d{1,2}):(\\d{2})\\s*(AM|PM|SA|CH)?\\b",
            Pattern.CASE_INSENSITIVE
        )
        val matcher = timePattern.matcher(text)
        if (matcher.find()) {
            var hour = matcher.group(1)?.toIntOrNull() ?: return null
            val minute = matcher.group(2)?.toIntOrNull() ?: return null
            val period = matcher.group(3)?.uppercase()

            if ((period == "PM" || period == "CH") && hour < 12) hour += 12
            if ((period == "AM" || period == "SA") && hour == 12) hour = 0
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

        // 2. Thời gian tương đối tiếng Việt: "sau 2 giờ", "2 tiếng nữa", "sau 45 phút", "30 phút nữa"
        val viRelPattern = Pattern.compile(
            "(?:sau|trong)\\s+(\\d+)\\s+(giờ|tiếng|phút)|\\b(\\d+)\\s+(giờ|tiếng|phút)\\s+nữa\\b",
            Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE
        )
        val viMatcher = viRelPattern.matcher(text)
        if (viMatcher.find()) {
            val amount = (viMatcher.group(1) ?: viMatcher.group(3))?.toLongOrNull() ?: return null
            val unit = (viMatcher.group(2) ?: viMatcher.group(4))?.lowercase() ?: return null
            val addMillis = if (unit == "giờ" || unit == "tiếng") {
                amount * 3_600_000L
            } else {
                amount * 60_000L
            }
            return System.currentTimeMillis() + addMillis
        }

        // 3. Thời gian tương đối tiếng Anh: "in 2 hours", "in 45 minutes"
        val enRelPattern = Pattern.compile(
            "\\bin\\s+(\\d+)\\s+(hour|hours|minute|minutes|min|mins)\\b",
            Pattern.CASE_INSENSITIVE
        )
        val enMatcher = enRelPattern.matcher(text)
        if (enMatcher.find()) {
            val amount = enMatcher.group(1)?.toLongOrNull() ?: return null
            val unit = enMatcher.group(2)?.lowercase() ?: return null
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