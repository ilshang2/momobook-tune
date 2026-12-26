package io.github.ilshang2.hyreadbatch.app

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import io.github.ilshang2.hyreadbatch.core.BatchListener
import io.github.ilshang2.hyreadbatch.core.BatchMachine
import io.github.ilshang2.hyreadbatch.core.BatchState
import io.github.ilshang2.hyreadbatch.core.CredentialProvider
import io.github.ilshang2.hyreadbatch.core.Ids
import io.github.ilshang2.hyreadbatch.core.LibProgress
import io.github.ilshang2.hyreadbatch.core.LibStatus
import io.github.ilshang2.hyreadbatch.core.Library
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * 批次控制：建立狀態機、在背景執行緒跑、轉發事件給畫面與浮動列。
 * SharedPreferences 只存「試跑已通過」與「登入失敗過的館名」，絕不存帳密。
 */
object BatchController {
    interface UiListener { fun onBatchChanged() }

    private const val PREFS = "hyread_batch"
    private const val KEY_TRIAL = "trialPassed"
    private const val KEY_REJECTED = "rejectedLibs"
    private const val PAUSE_CHECK_MS = 30_000L

    private val main = Handler(Looper.getMainLooper())
    private lateinit var appContext: Context

    @Volatile var machine: BatchMachine? = null
        private set
    /** 單一執行緒排隊執行：不會同時跑兩個批次，也不會因為前一個還在收尾就漏跑。 */
    private val worker = java.util.concurrent.Executors.newSingleThreadExecutor { Thread(it, "hyread-batch") }
    /** 計時用開機後經過時間，不受使用者改系統時間影響。 */
    private val clock = object : io.github.ilshang2.hyreadbatch.core.Clock {
        override fun now() = android.os.SystemClock.elapsedRealtime()
        override fun sleep(ms: Long) = Thread.sleep(ms)
    }
    var uiListener: UiListener? = null
    val logLines = ArrayList<String>()
    var lastDumpPath: String? = null
        private set

    /** 各館最近一次的狀態（館名 → 狀態、備註）。只在記憶體。 */
    val libStatus = ConcurrentHashMap<String, Pair<LibStatus, String>>()
    @Volatile private var scanning = false

    fun init(ctx: Context) {
        if (::appContext.isInitialized) return
        appContext = ctx.applicationContext
        CardStore.init(appContext)
    }

    val serviceEnabled get() = HyReadService.instance != null
    val running get() = machine?.let { !it.state.terminal && it.state != BatchState.IDLE } ?: false

    fun trialPassed(): Boolean =
        appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_TRIAL, false)

    private fun setTrialPassed() =
        appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_TRIAL, true).apply()

    /** 館方拒絕過這組帳密的館（例：沒辦過借書證）。只存館名，避免「勾選未登入」每次都勾到而整批停下。 */
    fun rejected(): Set<String> =
        appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getStringSet(KEY_REJECTED, emptySet()).orEmpty()

    private fun setRejected(name: String, on: Boolean) {
        val old = rejected()
        if ((name in old) == on) return
        appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putStringSet(KEY_REJECTED, if (on) old + name else old - name).apply()
    }

    private fun screenLocked(): Boolean =
        !appContext.getSystemService(android.os.PowerManager::class.java).isInteractive ||
            appContext.getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked

    private object NoCredentials : CredentialProvider {
        override fun account(): String? = null
        override fun password(): String? = null
        override fun clear() {}
    }

    /** 只讀「我的」頁、回報各館登入狀態。不需要帳密，也不受單館試跑限制。 */
    fun scan(libs: List<Library>): String? = start(libs, NoCredentials, scanOnly = true)
    /** 只新增館別並記錄登入頁形狀，不填帳密。 */
    fun probe(libs: List<Library>): String? = start(libs, NoCredentials, probe = true)

    /** 回傳錯誤訊息；null 表示已開始。creds 交出後由這裡負責撤銷。 */
    fun start(libs: List<Library>, creds: CredentialProvider, probe: Boolean = false, scanOnly: Boolean = false): String? {
        val needCreds = !probe && !scanOnly
        val err = when {
            !serviceEnabled -> "無障礙服務尚未連上"
            running -> "批次正在進行中"
            screenLocked() -> "螢幕是關的或還沒解鎖"
            libs.isEmpty() -> "請至少勾選一間館"
            needCreds && !trialPassed() && libs.size != 1 -> "首次使用必須先單館試跑：只能勾選 1 間"
            needCreds && (creds.account() == null || creds.password() == null) -> "請先在帳號密碼卡存入帳號與密碼"
            else -> null
        }
        if (err != null) { creds.clear(); return err }
        val launch = appContext.packageManager.getLaunchIntentForPackage(Ids.HYREAD_PACKAGE)
        if (launch == null) { creds.clear(); return "找不到 HyRead App（${Ids.HYREAD_PACKAGE}）" }

        synchronized(logLines) { logLines.clear() }
        lastDumpPath = null
        val m = BatchMachine(libs, AndroidDriver(), creds, listener, clock, reviewLoginForm = needCreds && !trialPassed(),
            probeOnly = probe, scanOnly = scanOnly)
        scanning = scanOnly
        m.progress.forEach { libStatus[it.lib.name] = it.status to it.note }
        machine = m
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        appContext.startActivity(launch)
        HyReadService.instance?.runOnMain { HyReadService.instance?.overlay?.show() }
        updateOverlay(m.state, "準備中…")
        runWorker(m)
        notifyUi()
        return null
    }

    fun togglePause() {
        val m = machine ?: return
        if (m.state == BatchState.PAUSED_HUMAN) {
            // 從助手畫面按「繼續」時 HyRead 不在前景，先叫回來
            if (HyReadService.instance?.hyreadVisible() == false)
                appContext.packageManager.getLaunchIntentForPackage(Ids.HYREAD_PACKAGE)
                    ?.let { appContext.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            m.resume()
            if (m.state != BatchState.PAUSED_HUMAN && !m.state.terminal) runWorker(m)
        } else if (!m.state.terminal) {
            m.requestPause()
            addLog("已要求暫停（會在安全的步驟間停下）")
        }
        notifyUi()
    }

    fun resumeIfPaused() {
        if (machine?.state == BatchState.PAUSED_HUMAN) togglePause()
    }

    fun stop() {
        val m = machine ?: return
        m.requestStop()
        // 暫停中停止：狀態機當場轉 STOPPED，沒有背景執行緒會回報，這裡收尾
        if (m.state.terminal) { main.post { HyReadService.instance?.overlay?.hide() }; worker.execute { m.leaveFormsIfFilled() } }
        notifyUi()
    }

    fun onServiceChanged() {
        if (HyReadService.instance == null) machine?.let { if (!it.state.terminal) it.requestStop() }
        notifyUi()
    }

    private fun runWorker(m: BatchMachine) {
        worker.execute { m.run(); onRunReturned(m) }
    }

    private fun onRunReturned(m: BatchMachine) {
        when {
            m.state == BatchState.PAUSED_HUMAN -> schedulePauseCheck(m)
            m.state.terminal -> {
                if (!scanning && m.state == BatchState.DONE && m.progress.size == 1 &&
                    m.progress[0].status == LibStatus.SUCCESS) setTrialPassed()
                main.post {
                    if (machine !== m) return@post      // 使用者已經開始下一批
                    HyReadService.instance?.overlay?.hide()
                    bringAppToFront()
                }
            }
        }
        notifyUi()
    }

    private fun schedulePauseCheck(m: BatchMachine) {
        main.postDelayed(object : Runnable {
            override fun run() {
                if (machine !== m || m.state != BatchState.PAUSED_HUMAN) return
                if (m.checkPauseTimeout()) {
                    worker.execute { m.leaveFormsIfFilled() }
                    HyReadService.instance?.overlay?.hide()
                    notifyUi()
                } else main.postDelayed(this, PAUSE_CHECK_MS)
            }
        }, PAUSE_CHECK_MS)
    }

    private fun bringAppToFront() {
        try {
            appContext.startActivity(Intent(appContext, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
        } catch (e: Exception) {}
    }

    private val listener = object : BatchListener {
        override fun onState(state: BatchState, message: String) {
            val text = stateText(state, message)
            updateOverlay(state, text)
            if (state == BatchState.PAUSED_HUMAN || state.terminal) addLog(text)
            notifyUi()
        }
        override fun onLibrary(p: LibProgress) {
            libStatus[p.lib.name] = p.status to p.note
            if (p.status == LibStatus.SUCCESS || p.status == LibStatus.SKIPPED) setRejected(p.lib.name, false)
            if (p.status == LibStatus.FAILED && p.note.startsWith("登入失敗")) setRejected(p.lib.name, true)
            notifyUi()
        }
        override fun onLog(message: String) { addLog(message); notifyUi() }
        override fun onDump(libName: String, content: String) {
            try {
                val dir = appContext.getExternalFilesDir("dumps") ?: File(appContext.filesDir, "dumps")
                dir.mkdirs()
                val safe = libName.replace(Regex("""[\\/:*?"<>|()\s]"""), "_")
                val ts = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
                dir.listFiles { x -> x.name.startsWith("login-$safe-") }?.forEach { it.delete() }   // 每館只留最新一份
                val f = File(dir, "login-$safe-$ts.txt")
                f.writeText(content, Charsets.UTF_8)
                lastDumpPath = f.absolutePath
                addLog("已存登入頁節點形狀（去識別化）：${f.absolutePath}")
            } catch (e: Exception) {
                addLog("登入頁 dump 存檔失敗")
            }
            notifyUi()
        }
    }

    fun stateText(state: BatchState, message: String): String = when (state) {
        BatchState.IDLE -> "待命"
        BatchState.OPEN_MY -> "開啟「我的」"
        BatchState.RECORD_BASELINE -> "記錄總數"
        BatchState.OPEN_ADD_DIALOG -> "開啟新增圖書館"
        BatchState.SELECT_LIBRARY -> "搜尋館別 $message"
        BatchState.CONFIRM_ADD -> "確認新增 $message"
        BatchState.WAIT_LOGIN_FORM -> "等待登入頁 $message"
        BatchState.FILL_CREDENTIALS -> "填寫帳密 $message"
        BatchState.SUBMIT_LOGIN -> message
        BatchState.VERIFY_RESULT -> "確認登入結果 $message"
        BatchState.VERIFY_TOTAL -> "核對總數"
        BatchState.DONE -> "完成 $message"
        BatchState.PAUSED_HUMAN -> "暫停：$message"
        BatchState.STOPPED -> "已停止：$message"
    }.trim()

    private fun updateOverlay(state: BatchState, text: String) {
        main.post { HyReadService.instance?.overlay?.update(state, text) }
    }

    fun addLog(s: String) {
        val ts = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        synchronized(logLines) {
            logLines += "$ts $s"
            if (logLines.size > 300) logLines.removeAt(0)
        }
    }

    fun notifyUi() { main.post { uiListener?.onBatchChanged(); Host.changed() } }
}
