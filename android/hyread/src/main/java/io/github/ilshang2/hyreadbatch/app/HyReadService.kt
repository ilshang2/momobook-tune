package io.github.ilshang2.hyreadbatch.app

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import io.github.ilshang2.hyreadbatch.core.Bounds
import io.github.ilshang2.hyreadbatch.core.Ids
import io.github.ilshang2.hyreadbatch.core.UiNode
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * 無障礙服務：只處理 HyRead（設定檔限定 packageNames）。
 * 不監聽事件做任何決策；狀態機以輪詢 snapshot() 取得畫面。
 * 不用 root、不讀寫 HyRead 私有資料、不碰剪貼簿或輸入法。
 */
class HyReadService : AccessibilityService() {

    companion object {
        @Volatile var instance: HyReadService? = null
            private set

        private const val MAX_DEPTH = 80
        private const val MAX_NODES = 6000
    }

    private val main = Handler(Looper.getMainLooper())
    var overlay: ControlOverlay? = null
        private set

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        runCatching { BatchController.notifyUi() }
        overlay = ControlOverlay(this)
        BatchController.onServiceChanged()
    }

    /** 記錄 HyRead 的 Toast（登入錯誤可能只用 Toast 顯示，不在節點樹裡）。只在記憶體、最多 30 則。 */
    private val toasts = ArrayList<String>()

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || event.eventType != AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED) return
        if (event.parcelableData is android.app.Notification) return   // 只要 Toast，不要通知
        val t = event.text?.joinToString(" ")?.trim().orEmpty()
        if (t.isEmpty()) return
        synchronized(toasts) { toasts += t; while (toasts.size > 30) toasts.removeAt(0) }
    }

    /** 取出並清空尚未讀過的 Toast。 */
    fun drainToasts(): List<String> = synchronized(toasts) { val l = toasts.toList(); toasts.clear(); l }
    override fun onInterrupt() {}

    override fun onDestroy() {
        runOnMain { overlay?.hide() }
        overlay = null
        instance = null
        BatchController.onServiceChanged()
        super.onDestroy()
    }

    // ── 畫面 ──────────────────────────────────────────

    /** 實際螢幕尺寸（像素）。 */
    fun screenBounds(): Bounds {
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        return if (android.os.Build.VERSION.SDK_INT >= 30) {
            val r = wm.currentWindowMetrics.bounds
            Bounds(r.left, r.top, r.right, r.bottom)
        } else {
            val dm = android.util.DisplayMetrics()
            @Suppress("DEPRECATION") wm.defaultDisplay.getRealMetrics(dm)
            Bounds(0, 0, dm.widthPixels, dm.heightPixels)
        }
    }

    private fun hyreadRoot(): AccessibilityNodeInfo? {
        val active = try { rootInActiveWindow } catch (e: Exception) { null }
        if (active?.packageName?.toString() == Ids.HYREAD_PACKAGE) return active
        val ws = try { windows } catch (e: Exception) { emptyList<AccessibilityWindowInfo>() }
        return ws.asSequence()
            .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            .sortedByDescending { it.isActive }
            .mapNotNull { w -> try { w.root } catch (e: Exception) { null } }
            .firstOrNull { it.packageName?.toString() == Ids.HYREAD_PACKAGE }
    }

    /** HyRead 視窗目前是否在前景（可讀）。 */
    fun hyreadVisible(): Boolean = hyreadRoot() != null

    /**
     * 清掉系統的節點快取，確保讀到最新畫面。
     * 2026-12-26 momoBOOK（Android 11）實機：搜尋結果已顯示，快取裡的清單仍是空的。
     * Android 13+ 有 clearCache()；更舊的版本沒有公開函式，但 setServiceInfo 會順便清快取。
     */
    private fun clearNodeCache() {
        try {
            if (android.os.Build.VERSION.SDK_INT >= 33) clearCache() else serviceInfo?.let { serviceInfo = it }
        } catch (e: RuntimeException) {}
    }

    fun snapshot(): UiNode? {
        clearNodeCache()
        val root = hyreadRoot() ?: return null
        val counter = intArrayOf(0)
        return convert(root, 0, counter)
    }

    private fun convert(n: AccessibilityNodeInfo, depth: Int, counter: IntArray): UiNode {
        counter[0]++
        val kids = ArrayList<UiNode>()
        if (depth < MAX_DEPTH) {
            for (i in 0 until n.childCount) {
                if (counter[0] >= MAX_NODES) break
                val c = try { n.getChild(i) } catch (e: Exception) { null } ?: continue
                kids += convert(c, depth + 1, counter)
            }
        }
        val r = Rect()
        n.getBoundsInScreen(r)
        return UiNode(
            className = n.className?.toString() ?: "",
            text = n.text?.toString() ?: "",
            desc = n.contentDescription?.toString() ?: "",
            resId = n.viewIdResourceName ?: "",
            bounds = Bounds(r.left, r.top, r.right, r.bottom),
            clickable = n.isClickable,
            enabled = n.isEnabled,
            password = n.isPassword,
            editable = n.isEditable,
            children = kids,
            ref = n,
        )
    }

    // ── 動作 ──────────────────────────────────────────

    /** 節點 ACTION_CLICK 優先；不可點或失敗才以 bounds 中心 gesture（呼叫端已確認可見）。 */
    fun click(node: UiNode): Boolean {
        val info = node.ref as? AccessibilityNodeInfo
        // 2026-12-25 實機：HyRead WebView 內的按鈕對 ACTION_CLICK 回報成功但沒有反應，
        // 真實觸控才有效 → WebView 內節點直接用 bounds 中心 gesture；原生節點維持 ACTION_CLICK 優先。
        val inWebView = generateSequence(node.parent) { it.parent }.any { it.className.endsWith("WebView") }
        if (info != null && info.isClickable && !inWebView) {
            // 失敗也不改用手勢補點：系統可能只是回覆逾時、其實已經點到，補點會變成點兩次
            return try { info.performAction(AccessibilityNodeInfo.ACTION_CLICK) } catch (e: Exception) { false }
        }
        val b = node.bounds
        val scr = screenBounds()
        if (!b.isVisibleOn(scr)) return false
        return tap(b.centerX.toFloat(), b.centerY.toFloat())
    }

    /** 垂直滑動（捲動 HyRead 頁面）。浮動列暫時隱藏以免擋到。 */
    fun swipe(x: Int, fromY: Int, toY: Int): Boolean {
        val ov = overlay
        if (ov != null) runOnMainSync { ov.setTemporarilyHidden(true) }
        try {
            val path = Path().apply { moveTo(x.toFloat(), fromY.toFloat()); lineTo(x.toFloat(), toY.toFloat()) }
            val gesture = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, 400))
                .build()
            val latch = CountDownLatch(1)
            var result = false
            val cb = object : GestureResultCallback() {
                override fun onCompleted(g: GestureDescription?) { result = true; latch.countDown() }
                override fun onCancelled(g: GestureDescription?) { result = false; latch.countDown() }
            }
            val dispatched = runOnMainSyncResult { dispatchGesture(gesture, cb, main) }
            if (!dispatched) return false
            latch.await(3, TimeUnit.SECONDS)
            Thread.sleep(500)   // 等捲動慣性停止
            return result
        } finally {
            if (ov != null) runOnMainSync { ov.setTemporarilyHidden(false) }
        }
    }

    private fun tap(x: Float, y: Float): Boolean {
        val ov = overlay
        val hideOverlay = ov != null && ov.covers(x.toInt(), y.toInt())
        if (hideOverlay) runOnMainSync { ov!!.setTemporarilyHidden(true) }
        try {
            val path = Path().apply { moveTo(x, y) }
            val gesture = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, 60))
                .build()
            val latch = CountDownLatch(1)
            var result = false
            val cb = object : GestureResultCallback() {
                override fun onCompleted(g: GestureDescription?) { result = true; latch.countDown() }
                override fun onCancelled(g: GestureDescription?) { result = false; latch.countDown() }
            }
            val dispatched = runOnMainSyncResult { dispatchGesture(gesture, cb, main) }
            if (!dispatched) return false
            latch.await(3, TimeUnit.SECONDS)
            return result
        } finally {
            if (hideOverlay) runOnMainSync { ov!!.setTemporarilyHidden(false) }
        }
    }

    /** ACTION_SET_TEXT：不經鍵盤、輸入法或剪貼簿。 */
    fun setText(node: UiNode, text: String): Boolean {
        val info = node.ref as? AccessibilityNodeInfo ?: return false
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        return try { info.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args) } catch (e: Exception) { false }
    }

    fun back(): Boolean = performGlobalAction(GLOBAL_ACTION_BACK)

    // ── 主執行緒工具 ──────────────────────────────────

    fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post(block)
    }

    private fun runOnMainSync(block: () -> Unit) {
        runOnMainSyncResult { block(); true }
    }

    private fun runOnMainSyncResult(block: () -> Boolean): Boolean {
        if (Looper.myLooper() == Looper.getMainLooper()) return block()
        val latch = CountDownLatch(1)
        var r = false
        main.post { try { r = block() } finally { latch.countDown() } }
        latch.await(3, TimeUnit.SECONDS)
        return r
    }
}
