package io.github.ilshang2.hyreadbatch.app

import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import io.github.ilshang2.hyreadbatch.core.BatchState

/**
 * HyRead 在前景時的浮動控制列（TYPE_ACCESSIBILITY_OVERLAY，不需額外權限、不搶焦點）。
 * 放在螢幕左上角；電子紙友善：黑白、無動畫，只在狀態變化時更新文字。
 * 所有方法都在主執行緒呼叫。
 */
class ControlOverlay(private val service: HyReadService) {
    private val wm = service.getSystemService(WindowManager::class.java)
    private var root: LinearLayout? = null
    private lateinit var status: TextView
    private lateinit var pauseBtn: Button
    private var lastText: String? = null
    private var lastPaused: Boolean? = null
    private lateinit var params: WindowManager.LayoutParams

    private companion object { const val BTN_DP = 72 }

    fun show() {
        if (root != null) return
        val ctx = service
        val dm = ctx.resources.displayMetrics
        fun dp(v: Int) = (v * dm.density).toInt()
        val bar = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Color.WHITE)
            setPadding(dp(8), dp(4), dp(8), dp(4))
            gravity = Gravity.CENTER_VERTICAL
        }
        status = TextView(ctx).apply {
            setTextColor(Color.BLACK)
            textSize = 15f
            maxWidth = minOf(dp(420), dm.widthPixels - dp(16 + 2 * BTN_DP))
            maxLines = 3
        }
        pauseBtn = Button(ctx).apply {
            text = "暫停"
            isAllCaps = false
            stateListAnimator = null
            minWidth = 0; minimumWidth = 0; setPadding(0, 0, 0, 0); maxLines = 1
            setOnClickListener { BatchController.togglePause() }
        }
        val stopBtn = Button(ctx).apply {
            text = "停止"
            isAllCaps = false
            stateListAnimator = null
            minWidth = 0; minimumWidth = 0; setPadding(0, 0, 0, 0); maxLines = 1
            setOnClickListener { BatchController.stop() }
        }
        bar.addView(status)
        bar.addView(pauseBtn, LinearLayout.LayoutParams(dp(BTN_DP), dp(48)))
        bar.addView(stopBtn, LinearLayout.LayoutParams(dp(BTN_DP), dp(48)))
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0; y = 0
            windowAnimations = 0
        }
        params = lp
        try { wm.addView(bar, lp); root = bar } catch (e: Exception) { root = null }
        lastText = null; lastPaused = null
    }

    fun hide() {
        root?.let { try { wm.removeView(it) } catch (e: Exception) {} }
        root = null
    }

    fun update(state: BatchState, text: String) {
        if (root == null) return
        if (text != lastText) { status.text = text; lastText = text }
        val paused = state == BatchState.PAUSED_HUMAN
        if (paused != lastPaused) {
            pauseBtn.text = if (paused) "繼續" else "暫停"
            lastPaused = paused
            // 進行中螢幕保持開啟；暫停等人時照系統設定休眠
            val keep = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
            params.flags = if (paused) params.flags and keep.inv() else params.flags or keep
            try { wm.updateViewLayout(root, params) } catch (e: Exception) {}
        }
    }

    fun setTemporarilyHidden(hidden: Boolean) {
        root?.visibility = if (hidden) View.INVISIBLE else View.VISIBLE
    }

    /** 座標是否落在浮動列上（gesture 前用來決定要不要暫時隱藏）。 */
    fun covers(x: Int, y: Int): Boolean {
        val v = root ?: return false
        if (v.visibility != View.VISIBLE) return false
        val loc = IntArray(2)
        v.getLocationOnScreen(loc)
        return Rect(loc[0], loc[1], loc[0] + v.width, loc[1] + v.height).contains(x, y)
    }
}
