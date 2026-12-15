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

        @Volatile
        var hasOpenedTopChat = false

        @Volatile
        var hasClickedMenu = false

        fun activateRetryMode() {
            isRetryActive = true
            hasOpenedTopChat = false
            hasClickedMenu = false
            retryDeadline = System.currentTimeMillis() + 40_000L
            instance?.startPollingRetry()
        }

        fun requestUnlockWithPin(pin: String) {
            instance?.unlockSequence(pin)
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

        val pkg = event?.packageName?.toString() ?: rootInActiveWindow?.packageName?.toString() ?: ""
        if (pkg == "com.anthropic.claude" && AlarmScheduler.isAutoDetectEnabled(this)) {
            val root = rootInActiveWindow ?: return
            detectResetMessageAndSchedule(root)
        }
    }

    private fun unlockSequence(pin: String) {
        performSwipeUp()

        if (pin.isEmpty()) return

        handler.postDelayed({
            enterPinDigits(pin, 0)
        }, 800L)
    }

    private fun enterPinDigits(pin: String, index: Int) {
        if (index >= pin.length) {
            handler.postDelayed({
                val root = rootInActiveWindow
                if (root != null) {
                    clickPinConfirmButton(root)
                }
            }, 300L)
            return
        }

        val digit = pin[index].toString()
        val root = rootInActiveWindow
        if (root != null) {
            clickKeypadDigit(root, digit)
        }

        handler.postDelayed({
            enterPinDigits(pin, index + 1)
        }, 320L)
    }

    private fun clickKeypadDigit(node: AccessibilityNodeInfo?, digit: String): Boolean {
        if (node == null) return false

        val text = node.text?.toString()?.trim() ?: ""
        val desc = node.contentDescription?.toString()?.trim() ?: ""

        val isMatch = text == digit || desc == digit || desc.startsWith("$digit,")

        if (isMatch && clickNodeOrParent(node)) {
            return true
        }

        for (i in 0 until node.childCount) {
            if (clickKeypadDigit(node.getChild(i), digit)) {
                return true
            }
        }
        return false
    }

    private fun clickPinConfirmButton(node: AccessibilityNodeInfo?): Boolean {
        if (node == null) return false

        val desc = node.contentDescription?.toString()?.lowercase() ?: ""
        val viewId = node.viewIdResourceName?.lowercase() ?: ""

        val isEnter = desc.contains("enter") || desc.contains("ok") || desc.contains("xác nhận") ||
                viewId.contains("key_enter") || viewId.contains("ok")

        if (isEnter && clickNodeOrParent(node)) {
            return true
        }

        for (i in 0 until node.childCount) {
            if (clickPinConfirmButton(node.getChild(i))) {
                return true
            }
        }
        return false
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
            val pkg = root?.packageName?.toString() ?: ""

            if (root == null || pkg != "com.anthropic.claude") {
                handler.postDelayed(this, 1000L)
                return
            }

            if (findAndClickRetry(root)) {
                isRetryActive = false
                Toast.makeText(applicationContext, "Đã tự động bấm Thử lại (Retry)!", Toast.LENGTH_SHORT).show()
                return
            }

            if (!hasOpenedTopChat) {
                if (findAndClickTopConversation(root)) {
                    hasOpenedTopChat = true
                    handler.postDelayed(this, 1800L)
                    return
                } else if (!hasClickedMenu) {
                    if (findAndClickSidebarMenu(root)) {
                        hasClickedMenu = true
                        handler.postDelayed(this, 1200L)
                        return
                    }
                }
            }

            handler.postDelayed(this, 1500L)
        }
    }

    private fun findAndClickSidebarMenu(root: AccessibilityNodeInfo): Boolean {
        val screenHeight = resources.displayMetrics.heightPixels
        val screenWidth = resources.displayMetrics.widthPixels

        fun searchMenu(node: AccessibilityNodeInfo?): Boolean {
            if (node == null) return false
            val desc = node.contentDescription?.toString()?.lowercase() ?: ""
            val rect = Rect()
            node.getBoundsInScreen(rect)

            val isTopLeft = rect.top in 0..(screenHeight * 0.20).toInt() &&
                    rect.left in 0..(screenWidth * 0.25).toInt() &&
                    !rect.isEmpty

            val isMenuKeyword = desc.contains("menu") || desc.contains("sidebar") ||
                    desc.contains("drawer") || desc.contains("history") ||
                    desc.contains("trò chuyện") || desc.contains("lịch sử")

            if ((isMenuKeyword || (isTopLeft && node.isClickable)) && clickNodeOrParent(node)) {
                return true
            }

            for (i in 0 until node.childCount) {
                if (searchMenu(node.getChild(i))) return true
            }
            return false
        }

        return searchMenu(root)
    }

    private fun findAndClickTopConversation(root: AccessibilityNodeInfo): Boolean {
        val screenHeight = resources.displayMetrics.heightPixels
        var topMostChatNode: AccessibilityNodeInfo? = null
        var minTopY = Int.MAX_VALUE

        fun scanChatItems(node: AccessibilityNodeInfo?) {
            if (node == null) return

            val text = node.text?.toString()?.trim() ?: ""
            val lower = text.lowercase()

            val isExcludedLabel = lower.isEmpty() ||
                    lower == "claude" || lower == "new chat" || lower == "cuộc trò chuyện mới" ||
                    lower == "recents" || lower == "gần đây" || lower == "today" || lower == "hôm nay" ||
                    lower == "yesterday" || lower == "hôm qua" || lower == "projects" || lower == "dự án" ||
                    lower == "chats" || lower == "trò chuyện" || lower == "star" || lower == "gắn sao" ||
                    lower.startsWith("claude ") || lower.contains("sonnet") || lower.contains("haiku") || lower.contains("opus") ||
                    lower.contains("ask claude") || lower.contains("hỏi claude") || lower.contains("nhắn tin")

            if (!isExcludedLabel && text.length >= 2) {
                val rect = Rect()
                node.getBoundsInScreen(rect)
                if (rect.top in (screenHeight * 0.14).toInt()..(screenHeight * 0.75).toInt() && rect.height() > 20) {
                    var clickableAncestor: AccessibilityNodeInfo? = node
                    while (clickableAncestor != null && !clickableAncestor.isClickable) {
                        clickableAncestor = clickableAncestor.parent
                    }
                    if (clickableAncestor != null && rect.top < minTopY) {
                        minTopY = rect.top
                        topMostChatNode = clickableAncestor
                    }
                }
            }

            for (i in 0 until node.childCount) {
                scanChatItems(node.getChild(i))
            }
        }

        scanChatItems(root)

        val target = topMostChatNode
        if (target != null) {
            return clickNodeOrParent(target)
        }
        return false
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

        val limitKeywords = listOf(
            "limit", "reset", "available at", "try again", "usage",
            "giới hạn", "hết lượt", "thử lại lúc", "thử lại sau",
            "đặt lại", "khôi phục", "quay lại sau", "vượt quá"
        )
        if (limitKeywords.none { lower.contains(it) }) return

        val parsedTargetMillis = parseResetTimeFromText(joined) ?: return

        if (kotlin.math.abs(parsedTargetMillis - lastAutoScheduledResetTime) < 120_000L) return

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