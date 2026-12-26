package io.github.ilshang2.hyreadbatch.app

import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import io.github.ilshang2.hyreadbatch.R
import io.github.ilshang2.hyreadbatch.core.BatchState
import io.github.ilshang2.hyreadbatch.core.LibStatus
import io.github.ilshang2.hyreadbatch.core.Libraries
import io.github.ilshang2.hyreadbatch.core.Library

/**
 * 主畫面（純 android.widget，電子紙友善：黑白、無動畫、只在事件時更新變動的文字）。
 * 帳密欄不保存狀態、不自動填入；按「存入」後立刻清空，帳密只留在 CardStore 的記憶體。
 */
class MainActivity : Activity(), BatchController.UiListener {

    private class Row(val check: CheckBox, val status: TextView)

    private lateinit var serviceText: TextView
    private lateinit var serviceHelp: LinearLayout
    private lateinit var account: EditText
    private lateinit var password: EditText
    private lateinit var cardText: TextView
    private lateinit var modeText: TextView
    private lateinit var scanBtn: Button
    private lateinit var startBtn: Button
    private lateinit var pauseBtn: Button
    private lateinit var stopBtn: Button
    private lateinit var stateText: TextView
    private lateinit var reportText: TextView
    private val rows = LinkedHashMap<Library, Row>()
    private var backupReminded = false
    /** 按鈕被拒絕的原因；下次狀態變化就消失。 */
    private var hint: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 一律禁止截圖，沒有除錯例外（momotune 發布的是 debug build type）
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        window.setWindowAnimations(0)
        BatchController.init(this)
        setContentView(buildUi())
    }

    override fun onResume() {
        super.onResume()
        BatchController.uiListener = this
        if (CardStore.loaded) CardService.sync(this)
        onBatchChanged()
    }

    override fun onPause() {
        if (BatchController.uiListener === this) BatchController.uiListener = null
        super.onPause()
    }

    // ── 元件 ──────────────────────────────────────────

    private fun dp(v: Int) = (v * resources.displayMetrics.density + 0.5f).toInt()

    private fun tv(text: String = "", size: Float = 16f, bold: Boolean = false) = TextView(this).apply {
        this.text = text
        textSize = size
        setTextColor(Color.BLACK)
        if (bold) setTypeface(typeface, Typeface.BOLD)
        setPadding(0, dp(4), 0, dp(4))
    }

    private fun btn(text: String, onClick: () -> Unit) = Button(this).apply {
        this.text = text
        textSize = 16f
        isAllCaps = false
        stateListAnimator = null
        minHeight = dp(48); minimumHeight = dp(48)
        minWidth = 0; minimumWidth = 0
        setPadding(dp(8), 0, dp(8), 0)
        background = GradientDrawable().apply {
            setColor(Color.WHITE); setStroke(dp(1), Color.BLACK); cornerRadius = dp(6).toFloat()
        }
        setTextColor(ColorStateList(
            arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()), intArrayOf(Color.LTGRAY, Color.BLACK)))
        setOnClickListener { onClick() }
    }

    private fun field(hint: String, type: Int) = EditText(this).apply {
        this.hint = hint
        contentDescription = hint
        inputType = InputType.TYPE_CLASS_TEXT or type
        isSaveEnabled = false
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        textSize = 18f
        setTextColor(Color.BLACK)
        minHeight = dp(48)
    }

    private fun buttonRow(vararg b: Button) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        b.forEachIndexed { i, v ->
            addView(v, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { if (i > 0) marginStart = dp(8) })
        }
        setPadding(0, dp(6), 0, dp(6))
    }

    private fun LinearLayout.section(title: String) {
        addView(View(context).apply { setBackgroundColor(Color.BLACK) },
            LinearLayout.LayoutParams(MATCH_PARENT, dp(1)).apply { topMargin = dp(14); bottomMargin = dp(6) })
        addView(tv(title, 18f, true))
    }

    // ── 版面 ──────────────────────────────────────────

    private fun buildUi(): View {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(24))
        }
        col.addView(buttonRow(btn("◀ 返回") { finish() }))
        col.addView(tv("圖書館一鍵登入（HyRead）", 22f, true))
        col.addView(tv("每館每次最多登入一次，任一館失敗就整批停止、不重試。各館要用同一組帳號密碼。每館最多 3 台裝置，不要為了重來而重裝 HyRead。非官方工具，與 HyRead 無關。", 14f))
        col.addView(tv("帳密只放在記憶體，不存檔。momotune 因無線傳書有網路權限；登入助手的程式碼本身不連網、不傳送帳密。想要完全沒有網路權限，請改用獨立版：https://github.com/ilshang2/hyread-batch", 14f))
        col.addView(tv("獨立版在實機跑過；併入 momotune 後的版本還沒有在實機驗證。", 14f))

        serviceText = tv(bold = true)
        col.addView(serviceText)
        serviceHelp = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        if (Build.VERSION.SDK_INT >= 33) serviceHelp.addView(tv(
            "如果開關是灰色的：先按「應用程式資訊」，點右上角 ⋮ →「允許受限設定」，再回來開啟。", 14f))
        serviceHelp.addView(buttonRow(
            btn("開啟無障礙設定") { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
            btn("應用程式資訊") {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            }))
        col.addView(serviceHelp)

        col.section("帳號密碼卡")
        col.addView(tv("按「清除」、重新開機、更新 momotune、按原廠「清除記憶體」，或到中午 12:00 就消失。", 14f))
        account = field("共用帳號", InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
        password = field("共用密碼", InputType.TYPE_TEXT_VARIATION_PASSWORD)
        col.addView(account)
        col.addView(password)
        col.addView(buttonRow(btn("存入") { onSaveCard() }, btn("清除") { onClearCard() }))
        cardText = tv(bold = true)
        col.addView(cardText)

        col.section("館別")
        modeText = tv(size = 14f)
        col.addView(modeText)
        scanBtn = btn("檢查登入狀態") { hint = BatchController.scan(Libraries.ALL); onBatchChanged() }
        col.addView(buttonRow(scanBtn))
        col.addView(buttonRow(btn("勾選未登入") { selectUnlogged() }, btn("全不選") { rows.values.forEach { it.check.isChecked = false } }))
        for (lib in Libraries.ALL) col.addView(libraryRow(lib))

        col.section("結果與紀錄")
        reportText = tv("還沒有紀錄", 14f)
        reportText.setTextIsSelectable(true)
        col.addView(reportText)

        val scroll = ScrollView(this).apply {
            overScrollMode = View.OVER_SCROLL_NEVER
            isScrollbarFadingEnabled = false
            addView(col)
        }

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), 0, dp(16), dp(8))
        }
        stateText = tv(bold = true).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END }
        bar.addView(stateText)
        startBtn = btn("開始") { onStartBatch() }
        pauseBtn = btn("暫停") { BatchController.togglePause() }
        stopBtn = btn("停止") { BatchController.stop() }
        bar.addView(buttonRow(startBtn, pauseBtn, stopBtn))

        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
            // 讓第一個輸入欄不會一開啟就搶焦點、跳出鍵盤
            isFocusable = true; isFocusableInTouchMode = true
            addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            addView(View(context).apply { setBackgroundColor(Color.BLACK) }, LinearLayout.LayoutParams(MATCH_PARENT, dp(2)))
            addView(bar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
    }

    private fun libraryRow(lib: Library): View {
        val check = CheckBox(this).apply {
            text = lib.name + if (lib.captcha) "\n需自己輸入驗證碼" else ""
            textSize = 16f
            setTextColor(Color.BLACK)
            buttonTintList = ColorStateList.valueOf(Color.BLACK)
            isSaveEnabled = false
            minHeight = dp(44)
        }
        val status = tv(size = 14f).apply { gravity = Gravity.END }
        rows[lib] = Row(check, status)
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(check, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(status, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(8) })
        }
    }

    // ── 動作 ──────────────────────────────────────────

    private fun readAndClear(e: EditText): CharArray {
        val t = e.text
        val out = CharArray(t.length)
        t.getChars(0, t.length, out, 0)
        t.clear()
        return out
    }

    private fun onSaveCard() {
        if (account.text.isEmpty() || password.text.isEmpty()) { cardText.text = "帳號和密碼都要填"; return }
        CardStore.set(readAndClear(account), readAndClear(password))
        onBatchChanged()
    }

    private fun onClearCard() {
        account.text.clear(); password.text.clear()
        CardStore.wipe()
        onBatchChanged()
    }

    /** 已登入、需要驗證碼、本次失敗或交人工的館不勾；還沒通過試跑時只勾第一間。 */
    private fun selectUnlogged() {
        val rejected = BatchController.rejected()
        val targets = Libraries.ALL.filter { lib ->
            !lib.captcha && lib.name !in rejected && BatchController.libStatus[lib.name]?.first !in
                setOf(LibStatus.SKIPPED, LibStatus.SUCCESS, LibStatus.FAILED, LibStatus.MANUAL)
        }.let { if (BatchController.trialPassed()) it else it.take(1) }
        rows.forEach { (lib, row) -> row.check.isChecked = lib in targets }
        hint = (if (targets.isEmpty()) "沒有需要登入的館" else "已勾選 ${targets.size} 間") +
            if (rejected.isEmpty()) "" else "；${rejected.size} 間曾被館方拒絕，沒有勾"
        onBatchChanged()
    }

    private fun onStartBatch() {
        if (!backupReminded) {
            AlertDialog.Builder(this)
                .setTitle("開始前提醒")
                .setMessage("建議先備份 HyRead 資料，保留還原點。\n是否備份由你決定，本助手不代勞。")
                .setPositiveButton("繼續") { _, _ -> backupReminded = true; onStartBatch() }
                .setNegativeButton("取消", null)
                .show()
            return
        }
        hint = BatchController.start(rows.filter { it.value.check.isChecked }.keys.toList(), CardStore.provider())
        onBatchChanged()
    }

    // ── 更新（只改變動的文字） ────────────────────────

    private fun setIfChanged(v: TextView, s: String) { if (v.text.toString() != s) v.text = s }

    /** 系統設定裡是否已開啟本服務（不代表已連上）。 */
    private fun enabledInSettings(): Boolean {
        val me = ComponentName(this, HyReadService::class.java)
        return Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
            .split(':').any { ComponentName.unflattenFromString(it) == me }
    }

    override fun onBatchChanged() {
        val connected = BatchController.serviceEnabled
        setIfChanged(serviceText, "無障礙服務：" + when {
            connected -> "已開啟"
            enabledInSettings() -> "已在設定開啟，等待連線…（太久沒連上，請關掉再開一次）"
            else -> "未開啟，請到設定開啟「${getString(R.string.service_label)}」"
        })
        serviceHelp.visibility = if (connected) View.GONE else View.VISIBLE
        setIfChanged(cardText, CardStore.status())
        setIfChanged(modeText, if (BatchController.trialPassed()) "可以一次勾多間。已登入的館會自動跳過。"
            else "第一次使用請先只勾 1 間試跑，成功後才開放多間。")

        val m = BatchController.machine
        val running = BatchController.running
        startBtn.isEnabled = !running
        scanBtn.isEnabled = !running
        pauseBtn.isEnabled = running
        stopBtn.isEnabled = running
        setIfChanged(pauseBtn, if (m?.state == BatchState.PAUSED_HUMAN) "繼續" else "暫停")
        val rejected = BatchController.rejected()
        rows.forEach { (lib, row) ->
            row.check.isEnabled = !running
            setIfChanged(row.status, (BatchController.libStatus[lib.name]?.first?.zh ?: "") + if (lib.name in rejected) "\n館方拒絕過" else "")
        }

        val h = hint
        hint = null
        setIfChanged(stateText, h ?: if (m == null) "待命" else BatchController.stateText(m.state, m.message))
        if (m == null) return

        val sb = StringBuilder()
        if (m.state.terminal || m.state == BatchState.PAUSED_HUMAN) {
            sb.append("結果：").append(m.message).append('\n')
            sb.append(m.progress.groupingBy { it.status.zh }.eachCount().entries.joinToString("、") { "${it.key} ${it.value}" }).append('\n')
            sb.append("「我的」總數：").append(m.baseline ?: "—").append(" → ").append(m.finalCount ?: "—").append('\n')
            m.progress.filter { it.status == LibStatus.FAILED || it.status == LibStatus.MANUAL }
                .forEach { sb.append("・").append(it.lib.name).append("：").append(it.note).append('\n') }
            if (m.lastSummary.isNotEmpty()) {
                sb.append("\n停下時的畫面（已遮蔽帳號）：\n")
                m.lastSummary.forEach { sb.append("  ").append(it).append('\n') }
            }
        }
        val lines = synchronized(BatchController.logLines) { BatchController.logLines.toList() }
        if (lines.isNotEmpty()) {
            sb.append("\n紀錄：\n")
            lines.takeLast(40).forEach { sb.append(it).append('\n') }
        }
        BatchController.lastDumpPath?.let { sb.append("\n登入頁結構檔：").append(it).append('\n') }
        setIfChanged(reportText, sb.toString().trim())
    }
}
