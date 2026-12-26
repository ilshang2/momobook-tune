package io.github.ilshang2.hyreadbatch.core

/** 操作 HyRead 的抽象層。Android 端用 AccessibilityService 實作；測試端用假 HyRead。 */
interface Driver {
    /** HyRead 視窗的節點樹快照；HyRead 不在前景時回 null。 */
    fun snapshot(): UiNode?
    val screen: Bounds
    /** 螢幕密度（dp → px）。 */
    val density: Float get() = 1.5f
    /** 節點 ACTION_CLICK 優先，不可點時才用 bounds 中心 gesture（呼叫前已確認可見）。 */
    fun click(node: UiNode): Boolean
    /** ACTION_SET_TEXT，不經鍵盤／輸入法／剪貼簿。 */
    fun setText(node: UiNode, text: String): Boolean
    fun back(): Boolean
    /** 垂直滑動（捲動「我的」頁找卡片用）；預設不支援。 */
    fun swipe(x: Int, fromY: Int, toY: Int): Boolean = false
    /** 取出並清空 HyRead 新跳出的 Toast 文字。 */
    fun drainToasts(): List<String> = emptyList()
}

interface Clock {
    fun now(): Long
    fun sleep(ms: Long)

    object System : Clock {
        override fun now() = java.lang.System.currentTimeMillis()
        override fun sleep(ms: Long) = Thread.sleep(ms)
    }
}

/** 憑證只在填寫當下取得；clear() 後一律回 null（紅線 2）。 */
interface CredentialProvider {
    fun account(): String?
    fun password(): String?
    fun clear()
}

enum class BatchState {
    IDLE, OPEN_MY, RECORD_BASELINE, OPEN_ADD_DIALOG, SELECT_LIBRARY, CONFIRM_ADD,
    WAIT_LOGIN_FORM, FILL_CREDENTIALS, SUBMIT_LOGIN, VERIFY_RESULT, VERIFY_TOTAL,
    DONE, PAUSED_HUMAN, STOPPED;

    val terminal get() = this == DONE || this == STOPPED
}

enum class LibStatus(val zh: String) {
    PENDING("待處理"), RUNNING("進行中"), SKIPPED("已登入"), SUCCESS("成功"),
    FAILED("失敗"), MANUAL("人工處理"), PROBED("已新增，登入頁已探測"),
    NEED_LOGIN("已新增未登入"), NOT_ADDED("未新增")
}

class LibProgress(val lib: Library) {
    @Volatile var status: LibStatus = LibStatus.PENDING
    @Volatile var note: String = ""
}

interface BatchListener {
    fun onState(state: BatchState, message: String) {}
    fun onLibrary(p: LibProgress) {}
    fun onLog(message: String) {}
    /** 去識別化的節點形狀 dump（登入頁）。 */
    fun onDump(libName: String, content: String) {}
}

data class Timing(
    val stepTimeoutMs: Long = 20_000,      // 電子紙裝置放寬（規格建議 15 秒）
    val loginTimeoutMs: Long = 40_000,     // 送出登入後等結果
    val pollMs: Long = 400,
    val pauseTimeoutMs: Long = 10 * 60_000, // 暫停超過即清除憑證並停止
)

/**
 * 批次狀態機（對應原型 state_machine.py）。所有安全紅線寫死在這裡，沒有可關閉的設定：
 * 1. 每館每輪最多送出登入一次；失敗整批停止，永不重試。
 * 2. 憑證只在 FILL_CREDENTIALS 當下取得；結束／停止／暫停逾時即 clear()。
 * 4. 驗證碼、SSO、未知畫面 → PAUSED_HUMAN。
 * 5. 已加入只跳過；登出／移除等節點拒絕點擊。
 * 6. 開始記錄「我的」總數，結束核對，不自動修正。
 * 8. 辨識不到預期畫面 → 停止並附畫面摘要。
 */
class BatchMachine(
    libraries: List<Library>,
    private val driver: Driver,
    private val creds: CredentialProvider,
    private val listener: BatchListener = object : BatchListener {},
    private val clock: Clock = Clock.System,
    private val timing: Timing = Timing(),
    /** 單館試跑：登入頁出現且形狀合格時，先存 dump 並暫停，使用者確認後按「繼續」才填帳密。 */
    private val reviewLoginForm: Boolean = false,
    /** 探測模式：只新增館別、記錄登入頁形狀後按「取消」離開，不填帳密、不送出登入。 */
    private val probeOnly: Boolean = false,
    /** 只讀「我的」頁的卡片狀態，不新增、不登入、不需要帳密。 */
    private val scanOnly: Boolean = false,
) {
    /** 有驗證碼的館排最後：等人工時不會擋住其他館。 */
    val progress: List<LibProgress> = libraries.sortedBy { it.captcha }.map { LibProgress(it) }
    private val redactor = Redactor { listOfNotNull(creds.account(), creds.password()) }

    @Volatile var state: BatchState = BatchState.IDLE
        private set
    @Volatile var message: String = ""
        private set
    var baseline: Int? = null
        private set
    var finalCount: Int? = null
        private set
    /** 停止／暫停當下的畫面摘要（去識別化）。 */
    var lastSummary: List<String> = emptyList()
        private set

    private var index = 0
    /** 「我的」頁掃到的卡片（正規化館名 → 已登入）。 */
    private val cards = LinkedHashMap<String, Boolean>()
    private var resumeTo: BatchState = BatchState.OPEN_MY
    private var pausedAt = 0L
    private val attempted = HashSet<String>()   // 本輪已送出（或交人工）登入的館
    private var confirmedAdds = 0                // 已按下新增確認的館數
    private var preSubmitLabels: Set<String> = emptySet()
    /** 送出後看過 HyRead「登入成功」提示（實機：提示框按鈕是「確認」）。 */
    private var sawLoginSuccess = false
    /** HyRead 登入頁上可能還留著填好的帳密。 */
    @Volatile private var credsOnScreen = false

    @Volatile private var stopRequested = false
    @Volatile private var pauseRequested = false

    private class Stop(val reason: String, val root: UiNode?) : Exception(reason)
    private class Pause(
        val reason: String, val root: UiNode?, val manual: Boolean,
        val resumeTo: BatchState = BatchState.OPEN_MY,
    ) : Exception(reason)
    private var reviewedFor: String? = null

    private val current get() = progress.getOrNull(index)

    // ── 外部控制 ──────────────────────────────────────────

    @Synchronized fun requestStop() {
        stopRequested = true
        if (state == BatchState.PAUSED_HUMAN || state == BatchState.IDLE) finishStopped("使用者停止", null)
    }

    /** 使用者暫停：只在安全點生效（不會卡在填帳密到送出之間）。 */
    fun requestPause() { pauseRequested = true }

    @Synchronized fun resume() {
        if (state != BatchState.PAUSED_HUMAN) return
        if (checkPauseTimeout()) return
        pauseRequested = false
        setState(resumeTo, "繼續")
    }

    /** 由控制器定期呼叫；暫停逾時 → 清憑證並停止。回傳是否已逾時停止。 */
    fun checkPauseTimeout(): Boolean {
        if (state == BatchState.PAUSED_HUMAN && clock.now() - pausedAt > timing.pauseTimeoutMs) {
            finishStopped("暫停超過 ${timing.pauseTimeoutMs / 60_000} 分鐘，這一輪已結束；要繼續請重新按「開始」", null)
            return true
        }
        return false
    }

    /** 執行到 DONE／STOPPED／PAUSED_HUMAN 為止（阻塞，請在背景執行緒呼叫）。 */
    fun run() {
        if (state == BatchState.IDLE) {
            if (progress.isEmpty()) { finishStopped("沒有勾選任何館別", null); return }
            setState(BatchState.OPEN_MY, "開始")
        }
        while (!state.terminal && state != BatchState.PAUSED_HUMAN) {
            if (stopRequested) { finishStopped("使用者停止", driver.snapshot(), leave = true); return }
            if (pauseRequested && state in SAFE_PAUSE) {
                pauseRequested = false
                enterPause("使用者暫停", null, resumeTarget = BatchState.OPEN_MY)   // 暫停期間畫面可能被切走
                return
            }
            try {
                val next = step(state)
                setState(next, describe(next))
            } catch (s: Stop) {
                current?.takeIf { it.status == LibStatus.RUNNING }?.let {
                    if (s.reason == "使用者停止" && it.lib.name !in attempted) mark(it, LibStatus.PENDING, "使用者停止")
                    else mark(it, LibStatus.FAILED, s.reason)
                }
                finishStopped(s.reason, s.root, leave = true)
            } catch (p: Pause) {
                current?.let { cur ->
                    if (p.manual) {
                        attempted += cur.lib.name
                        mark(cur, LibStatus.MANUAL, p.reason)
                        index++
                    }
                }
                enterPause(p.reason, p.root, resumeTarget = p.resumeTo)
            } catch (e: InterruptedException) {
                finishStopped("執行緒中斷", null, leave = true)
            } catch (e: RuntimeException) {
                // 不把例外訊息原文放進報告（可能含節點文字）
                finishStopped("內部錯誤：${e.javaClass.simpleName}", null, leave = true)
            }
        }
    }

    // ── 各步驟 ──────────────────────────────────────────

    private fun step(s: BatchState): BatchState = when (s) {
        BatchState.OPEN_MY -> openMy()
        BatchState.RECORD_BASELINE -> recordBaseline()
        BatchState.OPEN_ADD_DIALOG -> openAddDialog()
        BatchState.SELECT_LIBRARY -> selectLibrary()
        BatchState.CONFIRM_ADD -> confirmAdd()
        BatchState.WAIT_LOGIN_FORM -> waitLoginForm()
        BatchState.FILL_CREDENTIALS -> fillAndSubmit()
        BatchState.SUBMIT_LOGIN -> throw Stop("狀態錯誤：SUBMIT_LOGIN 只能緊接在填寫帳密之後", null)
        BatchState.VERIFY_RESULT -> verifyResult()
        BatchState.VERIFY_TOTAL -> verifyTotal()
        else -> throw Stop("狀態錯誤：$s", null)
    }

    private fun afterMy(): BatchState = if (baseline == null) BatchState.RECORD_BASELINE else nextStep()

    /** 下一間還沒處理的館：卡片已在「我的」→ 直接點卡片登入；否則開新增對話框。 */
    private fun nextStep(): BatchState {
        while (current?.status?.let { it != LibStatus.PENDING && it != LibStatus.RUNNING } == true) index++
        val cur = current ?: return BatchState.VERIFY_TOTAL
        return if (cards[LibName.norm(cur.lib.name)] == false) BatchState.WAIT_LOGIN_FORM else BatchState.OPEN_ADD_DIALOG
    }

    /** 回到「我的」頁。上次留下的新增對話框、登入頁、其他分頁都先關掉；還在載入就等。 */
    private fun openMy(): BatchState {
        val scr = driver.screen
        var closes = 0
        val end = clock.now() + timing.stepTimeoutMs * 2
        while (true) {
            val root = try { waitFor("HyRead 視窗", timeout = 12_000) { it } } catch (s: Stop) {
                checkStop()
                throw Pause("$BLOCKED，處理完再按「繼續」", null, manual = false)
            }
            when (Screens.classify(root, scr)) {
                Screen.MY -> return afterMy()
                Screen.MY_OTHER_TAB -> { click(Screens.myTab(root, scr)!!, root); settle { it == Screen.MY } }
                Screen.BOOKSHELF, Screen.LIBRARY_HOME, Screen.LIBRARY_LIST -> {
                    val tab = Find.visibleById(root, Ids.TAB_PERSONAL, scr) ?: throw Stop("找不到底欄「我的」", root)
                    click(tab, root); settle { it == Screen.MY || it == Screen.MY_OTHER_TAB }
                }
                Screen.ADD_DIALOG -> { if (++closes > 3) throw Stop("關不掉新增圖書館對話框", root); closeDialog(root) }
                Screen.LOGIN -> {
                    if (++closes > 3) throw Stop("關不掉登入頁", root)
                    closeLogin(root); log("已關閉留在畫面上的登入頁")
                }
                Screen.UNKNOWN -> clock.sleep(timing.pollMs)
            }
            if (clock.now() >= end) throw Stop("目前畫面無法辨識，請回到 HyRead 書櫃或「我的」頁再開始", root)
        }
    }

    /** 等畫面變成預期（最多 7 秒）；沒等到也不報錯，由呼叫端重新判斷。 */
    private fun settle(ok: (Screen) -> Boolean) {
        try { waitFor("", timeout = 7_000) { r -> r.takeIf { ok(Screens.classify(it, driver.screen)) } } }
        catch (s: Stop) { checkStop() }
    }

    private fun recordBaseline(): BatchState {
        // 實機：HyRead 剛啟動時卡片一張張載入（一開始讀到的總數偏少）→ 總數穩定、且與掃到的張數一致才採用
        var n = 0
        var complete = false
        val end = clock.now() + timing.stepTimeoutMs * 2
        do {
            n = stableCount()
            complete = scanCards(n) && cards.size == n
            if (complete && stableCount() == n) break
            complete = false
            log("「我的」頁還在載入（總數 $n、讀到 ${cards.size} 張），重新讀取")
            clock.sleep(timing.pollMs * 3)
        } while (clock.now() < end)
        baseline = n
        log("「我的」目前共 $n 個條目（基準），讀到 ${cards.size} 張卡片")
        for (p in progress) when (cards[LibName.norm(p.lib.name)]) {
            true -> mark(p, LibStatus.SKIPPED, "")
            false -> if (scanOnly) mark(p, LibStatus.NEED_LOGIN, "")
            null -> if (scanOnly) mark(p, LibStatus.NOT_ADDED, if (complete) "" else "卡片沒讀全，僅供參考")
        }
        if (scanOnly) {
            fun c(s: LibStatus) = progress.count { it.status == s }
            finalCount = n
            message = "檢查完成：已登入 ${c(LibStatus.SKIPPED)} 館、已新增未登入 ${c(LibStatus.NEED_LOGIN)} 館、未新增 ${c(LibStatus.NOT_ADDED)} 館"
            return BatchState.DONE
        }
        return nextStep()
    }

    /** 連續 4 次讀到相同總數才算穩定（最多等一個步驟的時間）。 */
    private fun stableCount(): Int {
        var last = -1
        var same = 0
        return waitFor("「我的」總數") { r ->
            val c = if (Screens.classify(r, driver.screen) == Screen.MY) Screens.myCount(r) else null
            same = if (c != null && c == last) same + 1 else 0
            last = c ?: -1
            c?.takeIf { same >= 3 }
        }
    }

    /**
     * 捲動「我的」頁收集所有卡片。節點樹只含目前位置附近的卡片，所以往下捲到底，還不夠再往上捲到頂。
     * 回傳是否讀到與總數相同的張數。
     */
    private fun scanCards(count: Int): Boolean {
        cards.clear()
        var down = true
        var last = ""
        repeat(MAX_SWIPES) {
            checkStop()
            val root = driver.snapshot()
            if (root != null && dismissKnownDialog(root)) { clock.sleep(timing.pollMs); return@repeat }
            if (root == null || Screens.classify(root, driver.screen) != Screen.MY) { clock.sleep(timing.pollMs); return@repeat }
            cards.putAll(Screens.cards(root))
            if (cards.size >= count) return true
            val sig = cardPositions(root)
            if (sig == last) { if (!down) return false; down = false }   // 捲不動了 → 換方向，兩頭都到就結束
            last = sig
            scroll(down)
        }
        return cards.size >= count
    }

    private fun cardPositions(root: UiNode) = Find.visible(root, driver.screen)
        .filter { it.label.endsWith(Texts.LOGIN_SUFFIX) || it.label.endsWith(Texts.LOGOUT_SUFFIX) }
        .joinToString { it.label + it.bounds.top }

    private fun scroll(down: Boolean, short: Boolean = false) {
        val scr = driver.screen
        val lo = scr.top + scr.height * 7 / 10
        val hi = lo - scr.height * (if (short) 20 else 40) / 100
        if (down) driver.swipe(scr.centerX, lo, hi) else driver.swipe(scr.centerX, hi, lo)
    }

    private fun openAddDialog(): BatchState {
        if (current == null) return BatchState.VERIFY_TOTAL
        val root = waitFor("HyRead 視窗") { it }
        when (Screens.classify(root, driver.screen)) {
            Screen.ADD_DIALOG -> return BatchState.SELECT_LIBRARY
            Screen.MY -> {}
            else -> return BatchState.OPEN_MY
        }
        navClick("新增圖書館對話框", Screen.ADD_DIALOG) { r ->
            Find.visibleByDesc(r, Texts.ADD_LIBRARY, driver.screen).firstOrNull()
                ?.takeIf { Screens.classify(r, driver.screen) == Screen.MY }
        }
        return BatchState.SELECT_LIBRARY
    }

    private fun selectLibrary(): BatchState {
        val cur = current ?: return BatchState.VERIFY_TOTAL
        mark(cur, LibStatus.RUNNING, "搜尋中")
        var root = requireScreen(Screen.ADD_DIALOG, "新增圖書館對話框")
        val name = cur.lib.name
        // 先直接搜全名（多半只剩一列，省掉每次重設的兩個篩選）；沒有才套篩選、改搜縣市名
        search(root, name)
        var row = try {
            waitFor("", timeout = 5_000) { r -> LibName.findRow(r, name, driver.screen)?.takeIf { it.alreadyAdded || !coveredByFooter(r, it.node) } }
        } catch (s: Stop) { checkStop(); null }
        if (row == null) {
            root = requireScreen(Screen.ADD_DIALOG, "新增圖書館對話框")
            ensureFilter(root, setOf(Texts.TYPE_DEFAULT), Texts.TYPE_PUBLIC, "類型")
            root = requireScreen(Screen.ADD_DIALOG, "新增圖書館對話框")
            ensureFilter(root, setOf(Texts.REGION_DEFAULT), Texts.REGION_TAIWAN, "地區")
            root = requireScreen(Screen.ADD_DIALOG, "新增圖書館對話框")
            search(root, cur.lib.keyword)
            row = try {
                waitFor("搜尋結果出現「$name」") { r -> LibName.findRow(r, name, driver.screen) }
            } catch (s: Stop) {
                checkStop()
                val extra = if (s.root != null && LibName.hasOffscreenRow(s.root, name, driver.screen))
                    "（有找到但不在可視範圍，清單捲不動）" else "（館名可能與 HyRead 寫法不同，請看畫面摘要）"
                throw Stop("搜尋結果找不到「$name」$extra", s.root)
            }
        }
        if (row.alreadyAdded) {
            // 已加入不代表已登入（2026-12-25 實機：新增後卡片顯示「館名_登入」）→ 關對話框到「我的」看卡片
            log("${cur.lib.name}：HyRead 顯示已加入，到「我的」頁確認是否已登入")
            closeDialog(driver.snapshot() ?: root)
            mark(cur, LibStatus.RUNNING, "已加入，確認登入狀態")
            return BatchState.WAIT_LOGIN_FORM
        }
        // 實機：搜尋結果還在刷新時點下去會點空→ 位置連續兩次相同才點
        var fresh: LibName.Row = row
        for (i in 0 until 6) {
            clock.sleep(timing.pollMs)
            val again = driver.snapshot()?.let { LibName.findRow(it, cur.lib.name, driver.screen) } ?: continue
            val same = again.node.bounds == fresh.node.bounds
            fresh = again
            if (same) break
        }
        // 實機：清單底部幾列被「全部清除／新增圖書館」按鈕蓋住，點下去會按到確認鈕 → 只點完全露出的列
        if (coveredByFooter(driver.snapshot() ?: root, fresh.node))
            throw Stop("「$name」那一列被對話框底部按鈕遮住，為避免誤按確認鈕而停止", root)
        click(fresh.node, null)
        return BatchState.CONFIRM_ADD
    }

    private fun search(root: UiNode, keyword: String) {
        val edits = Find.visibleEditTexts(root, driver.screen)
        if (edits.size != 1) throw Stop("對話框內可見輸入欄數量為 ${edits.size}，預期只有搜尋欄 1 個", root)
        if (!driver.setText(edits[0], keyword)) throw Stop("搜尋欄 ACTION_SET_TEXT 失敗", root)
        log("${current?.lib?.name}：搜尋「$keyword」")
    }

    private fun coveredByFooter(root: UiNode, row: UiNode): Boolean {
        val top = Find.visible(root, driver.screen).filter { it.label == Texts.CLEAR_ALL }.minOfOrNull { it.bounds.top }
        return top != null && row.bounds.bottom > top
    }

    private fun ensureFilter(root: UiNode, defaults: Set<String>, target: String, what: String) {
        val scr = driver.screen
        // 實機：清單裡有「台灣」分組標題（TextView），所以只看可點的篩選按鈕本身
        fun isFilterBtn(n: UiNode) = n.isButton || n.clickable
        if (Find.visible(root, scr).any { isFilterBtn(it) && it.text == target }) return
        val btn = Find.visible(root, scr).firstOrNull { isFilterBtn(it) && it.text in defaults }
            ?: throw Stop("找不到「$what」篩選按鈕（目前值不是預期的 ${defaults + target}）", root)
        click(btn, root)
        val opt = waitFor("「$what」選項「$target」") { r ->
            Find.visible(r, scr).firstOrNull { it.desc == target && it.text != target }
        }
        click(opt, null)
        waitFor("「$what」篩選變成「$target」") { r ->
            r.takeIf { Find.visible(it, scr).any { n -> isFilterBtn(n) && n.text == target } && Screens.classify(it, scr) == Screen.ADD_DIALOG }
        }
        log("篩選$what＝$target")
    }

    private fun confirmAdd(): BatchState {
        val cur = current ?: return BatchState.VERIFY_TOTAL
        val scr = driver.screen
        // 實機：選取後列的 desc 變「選擇加入 館名」、底部多「取消選擇加入 館名」；確認鈕 desc 不變。
        // 沒選到就重點那一列（最多 2 次）；選到別的館一律停止。
        for (attempt in 0..2) {
            val sel = waitFor("選取狀態", timeout = 4_000) { r -> r }.let { r -> selectedNames(r) }
            val others = sel.filter { !LibName.same(it, cur.lib.name) }
            if (others.isNotEmpty()) throw Stop("對話框裡選到了其他館（${others.joinToString("、")}），為安全停止", driver.snapshot())
            if (sel.isNotEmpty()) break
            val probeEnd = clock.now() + 3_000
            var picked = false
            while (clock.now() < probeEnd) {
                clock.sleep(timing.pollMs)
                if (driver.snapshot()?.let { selectedNames(it) }?.isNotEmpty() == true) { picked = true; break }
            }
            if (picked) break
            if (attempt == 2) throw Stop("點了「${cur.lib.name}」三次都沒有選取成功", driver.snapshot())
            val root = driver.snapshot() ?: continue
            val row = LibName.findRow(root, cur.lib.name, scr) ?: throw Stop("找不到「${cur.lib.name}」那一列", root)
            if (row.alreadyAdded) throw Stop("「${cur.lib.name}」突然變成已加入，為安全停止", root)
            log("${cur.lib.name}：沒有選取成功，重點一次")
            click(row.node, root)
        }
        val btn = waitFor("新增確認鈕（可能被鍵盤遮住）") { r ->
            if (Screens.classify(r, scr) != Screen.ADD_DIALOG) return@waitFor null
            val clear = Find.visibleByLabel(r, Texts.CLEAR_ALL, scr).firstOrNull() ?: return@waitFor null
            Find.visible(r, scr)
                .filter { n -> listOf(n.text.trim(), n.desc.trim()).any { it == Texts.ADD_LIBRARY || Texts.CONFIRM_N.matches(it) } }
                .onEach { n -> if (listOf(n.text, n.desc).any { l -> Texts.CONFIRM_N.matches(l) && l.filter(Char::isDigit).toInt() > 1 })
                    throw Stop("對話框選到不只一館，為安全停止", r) }
                .filter { kotlin.math.abs(it.bounds.centerY - clear.bounds.centerY) <= 100 * driver.density }
                .minByOrNull { kotlin.math.abs(it.bounds.centerY - clear.bounds.centerY) }
        }
        click(btn, null)
        confirmedAdds++
        log("${cur.lib.name}：已按新增確認（「${btn.label}」）")
        mark(cur, LibStatus.RUNNING, "等待登入頁")
        return BatchState.WAIT_LOGIN_FORM
    }

    private var dumpedFor: String? = null

    private fun waitLoginForm(): BatchState {
        val cur = current ?: return BatchState.VERIFY_TOTAL
        if (cur.status == LibStatus.PENDING) mark(cur, LibStatus.RUNNING, "已加入，尚未登入")
        var lastShape: String? = null
        var lastRoot: UiNode? = null
        var cardClicked = false
        var lastBtn: Bounds? = null
        var clickedAt = 0L
        var clicks = 0
        var swipes = 0
        var down = true
        var lastPos = ""
        var end = clock.now() + timing.stepTimeoutMs * 2
        while (true) {
            checkStop()
            val root = driver.snapshot()
            lastRoot = root ?: lastRoot
            val scr = driver.screen
            if (root != null && clock.now() < end && dismissKnownDialog(root)) { clock.sleep(timing.pollMs); continue }
            val screenNow = root?.let { Screens.classify(it, scr) }
            // 實機：頁面還在載入時點「登入」會點空。仍停在「我的」就再點（只是打開登入頁，不送出任何東西）
            if (cardClicked && clicks < 3 && screenNow == Screen.MY && clock.now() - clickedAt > 8_000) {
                cardClicked = false
                log("${cur.lib.name}：登入頁沒有開啟，重點一次")
            }
            if (root != null && screenNow == Screen.MY && !cardClicked) {
                // 新增後回到「我的」：找該館卡片。已登入 → 跳過；未登入 → 點卡片上的「登入」
                if (Screens.hasLoggedInCard(root, cur.lib.name)) {
                    mark(cur, LibStatus.SKIPPED, "")
                    index++
                    return nextStep()
                }
                val btn = Screens.cardLoginButton(root, cur.lib.name)
                val navTop = Find.visibleById(root, "boxTabContainer", scr)?.bounds?.top ?: scr.bottom
                // 被畫面邊緣切掉一半的按鈕高度會變小 → 要夠高、又沒被底欄蓋住才點
                val tappable = btn != null && btn.isVisible(scr) &&
                    btn.bounds.height >= CARD_BTN_DP * driver.density && btn.bounds.bottom <= navTop
                // 清單還在移動時照舊座標點會點到隔壁館的「登出」→ 位置連續兩次相同才點
                val still = btn != null && btn.bounds == lastBtn
                lastBtn = btn?.bounds
                if (tappable && !still) {
                    // 等下一次讀取確認位置沒變
                } else if (tappable) {
                    lastBtn = null
                    click(btn!!, root)
                    cardClicked = true; clicks++; clickedAt = clock.now()
                    log("${cur.lib.name}：點卡片上的「登入」")
                } else if (swipes < MAX_SWIPES) {
                    // 卡片在節點樹裡就往它的方向捲；不在就先往下。捲不動（到底／到頂）→ 換方向
                    val pos = cardPositions(root)
                    if (pos == lastPos) down = !down
                    else if (btn != null) down = btn.bounds.centerY > scr.centerY
                    lastPos = pos
                    scroll(down, short = btn != null)
                    swipes++
                    end += 1_500
                }
            }
            val title = if (root != null && screenNow == Screen.LOGIN) Screens.loginTitle(root, scr) else null
            if (title != null && !LibName.same(title, cur.lib.name)) {
                // 前一館留下（或太慢才開）的登入頁：關掉重來，絕不填
                log("畫面上是「$title」的登入頁，不是「${cur.lib.name}」，先關掉")
                if (!closeLogin(root!!)) throw Stop("關不掉「$title」的登入頁", root)
                cardClicked = false; lastShape = null
            } else if (root != null && screenNow == Screen.LOGIN && title != null) {
                val form = Screens.inspectLogin(root, driver.screen, driver.density)
                if (form.shape == lastShape) {          // 連續兩次形狀相同 → 表單已穩定
                    if (dumpedFor != cur.lib.name) {
                        dumpedFor = cur.lib.name
                        listener.onDump(cur.lib.name, redactor.shapeDump(root, driver.screen))
                    }
                    if (probeOnly) return leaveLoginForProbe(root, form)
                    if (!form.ok) throw Pause("登入頁需人工處理：" + form.blockers.joinToString("；") +
                        "。請自行完成這館登入（或關閉登入頁），回到「我的」頁後按「繼續」", root, manual = true)
                    if (reviewLoginForm && reviewedFor != cur.lib.name) {
                        reviewedFor = cur.lib.name
                        throw Pause("試跑：已停在「${cur.lib.name}」登入頁，節點形狀 dump 已存。" +
                            "確認欄位無誤後按「繼續」才會填帳密並送出一次", root, manual = false,
                            resumeTo = BatchState.FILL_CREDENTIALS)
                    }
                    return BatchState.FILL_CREDENTIALS
                }
                lastShape = form.shape
            } else lastShape = null
            if (clock.now() >= end) throw Pause((if (cardClicked) "點了卡片「登入」後沒有出現可辨識的登入頁。"
                else "在「我的」頁找不到「${cur.lib.name}」卡片的登入按鈕。") +
                "請人工確認這館狀態，回到「我的」頁後按「繼續」", lastRoot, manual = true)
            clock.sleep(timing.pollMs)
        }
    }

    private fun leaveLoginForProbe(root: UiNode, form: Screens.LoginForm): BatchState {
        val cur = current!!
        if (!closeLogin(root)) throw Stop("探測：關不掉「${cur.lib.name}」登入頁", driver.snapshot())
        val shape = if (form.ok) "表單形狀合格" else "需人工：" + form.blockers.joinToString("；")
        mark(cur, LibStatus.PROBED, shape)
        index++
        return BatchState.OPEN_MY
    }

    /** FILL_CREDENTIALS → SUBMIT_LOGIN 一氣呵成（中間不檢查暫停）。 */
    private fun fillAndSubmit(): BatchState {
        val cur = current ?: return BatchState.VERIFY_TOTAL
        val name = cur.lib.name
        if (name in attempted) throw Stop("安全規則：「$name」本輪已嘗試過登入，禁止重試", null)
        // 從助手畫面按「繼續」時 HyRead 要一點時間才回到前景 → 等登入頁出現
        val root = try {
            waitFor("登入頁", timeout = 12_000) { r -> r.takeIf { Screens.classify(it, driver.screen) == Screen.LOGIN } }
        } catch (s: Stop) {
            checkStop()
            throw Pause("登入頁消失了，請回到「我的」頁按「繼續」", s.root, manual = false)
        }
        fun rightLibrary(r: UiNode) = Screens.loginTitle(r, driver.screen)?.let { LibName.same(it, name) } == true
        if (!rightLibrary(root)) throw Pause("畫面上的登入頁不是「$name」，沒有填帳密。按「繼續」會關掉它重來", root, manual = false)
        val form = Screens.inspectLogin(root, driver.screen, driver.density)
        if (!form.ok) throw Pause("登入頁需人工處理：" + form.blockers.joinToString("；"), root, manual = true)

        val acct = creds.account()
        val pw = creds.password()
        if (acct.isNullOrEmpty() || pw.isNullOrEmpty()) throw Stop("帳密已清除，請重新輸入後再開始", null)
        checkStop()
        credsOnScreen = true
        if (!driver.setText(form.account!!, acct)) throw Stop("帳號欄 ACTION_SET_TEXT 失敗（未送出登入）", root)
        if (!driver.setText(form.password!!, pw)) throw Stop("密碼欄 ACTION_SET_TEXT 失敗（未送出登入）", root)

        setState(BatchState.SUBMIT_LOGIN, "送出登入：$name")
        // 實機：WebView 填字後約 0.3 秒才反映到節點，輪詢最多 3 秒確認兩欄都有內容
        var after: UiNode? = null
        var form2: Screens.LoginForm? = null
        val fillEnd = clock.now() + 3_000
        while (true) {
            checkStop()
            after = driver.snapshot()
            form2 = after?.let { Screens.inspectLogin(it, driver.screen, driver.density) }
            if (form2 != null && form2.ok && form2.account!!.text.isNotEmpty() && form2.password!!.text.isNotEmpty()) break
            if (clock.now() >= fillEnd) break
            clock.sleep(300)
        }
        if (after == null || form2 == null) throw Stop("填完帳密後讀不到畫面（未送出登入）", null)
        if (!form2.ok) throw Pause("填寫後登入頁改變：" + form2.blockers.joinToString("；"), after, manual = true)
        if (form2.account!!.text.isEmpty()) throw Stop("帳號欄填寫後仍是空的，WebView 可能不接受 ACTION_SET_TEXT（未送出登入）", after)
        if (form2.password!!.text.isEmpty()) throw Stop("密碼欄填寫後仍是空的（未送出登入）", after)
        preSubmitLabels = Find.visibleLabels(after, driver.screen).toSet()
        driver.drainToasts()                     // 丟掉送出前的舊 Toast
        sawLoginSuccess = false
        // HyRead 登入框：新開的框預設未勾「同意隱私權政策」，不勾按登入沒反應 → 送出前點一次
        form2!!.consent?.let {
            click(it, after)
            log("已勾選「同意 HyRead 電子書隱私權政策」")
            clock.sleep(500)
            // 勾選後版面可能移動、也可能這時才載入驗證碼 → 用最新畫面全部重查一次
            after = driver.snapshot() ?: throw Stop("勾選同意後讀不到畫面（未送出登入）", null)
            form2 = Screens.inspectLogin(after!!, driver.screen, driver.density)
            if (!form2!!.ok) throw Pause("勾選同意後登入頁改變：" + form2!!.blockers.joinToString("；"), after, manual = true)
            if (form2!!.account!!.text.isEmpty() || form2!!.password!!.text.isEmpty()) throw Stop("勾選同意後欄位變空（未送出登入）", after)
        }
        if (!rightLibrary(after!!)) throw Stop("登入頁換成別館，為安全停止（未送出登入）", after)
        checkStop()                              // 送出前最後一次看有沒有按「停止」
        attempted += name                        // 先記錄再點：就算點擊結果不明也絕不重試
        if (!click(form2!!.submit!!, after, failHard = false))
            throw Stop("登入鈕點擊失敗（不確定是否已送出，不會重試）", after)
        mark(cur, LibStatus.RUNNING, "已送出登入，等待結果")
        return BatchState.VERIFY_RESULT
    }

    private fun verifyResult(): BatchState {
        val cur = current ?: return BatchState.VERIFY_TOTAL
        val end = clock.now() + timing.loginTimeoutMs
        var navigated = false
        var alertSeen = false
        var lastRoot: UiNode? = null
        while (true) {
            checkStop()
            for (t in driver.drainToasts()) {
                log("HyRead 提示：" + safe(t))
                if (Texts.ERROR.any { t.lowercase().contains(it.lowercase()) }) {
                    mark(cur, LibStatus.FAILED, "登入失敗：" + safe(t))
                    throw Stop("「${cur.lib.name}」登入失敗，整批停止（不會重試）：" + safe(t), driver.snapshot())
                }
            }
            val scr = driver.screen
            val root = driver.snapshot()
            if (root != null) {
                lastRoot = root
                if (clock.now() < end && dismissKnownDialog(root)) { clock.sleep(timing.pollMs); continue }
                val vis = Find.visible(root, scr).toList()
                val alertBtn = vis.firstOrNull { (it.isButton || it.clickable) && (it.label == "確定" || it.label == "確認") }
                // 沒見過的提示框：連續兩次都在，就把新出現的文字當成失敗原因，不必等到逾時
                val unknownAlert = if (alertBtn != null && alertSeen)
                    vis.map { it.text }.firstOrNull { it.length >= 4 && it !in preSubmitLabels } else null
                alertSeen = alertBtn != null
                (Screens.newErrorLabel(root, scr, preSubmitLabels) ?: unknownAlert)?.let {
                    val temporary = Texts.TEMPORARY.any { k -> it.contains(k) }
                    val why = (if (temporary) "館方系統暫時無法登入：" else "登入失敗：") + safe(it)
                    mark(cur, LibStatus.FAILED, why)
                    throw Stop("「${cur.lib.name}」$why。整批停止，不會重試" +
                        if (temporary) "；這不是帳密錯誤，請過一陣子再試這館" else "", root)
                }
                when (Screens.classify(root, scr)) {
                    Screen.MY -> if (Screens.hasLoggedInCard(root, cur.lib.name)) {
                        credsOnScreen = false
                        mark(cur, LibStatus.SUCCESS, "登入成功")
                        index++
                        return nextStep()
                    }
                    Screen.LOGIN -> {
                        val f = Screens.inspectLogin(root, scr, driver.density)
                        if (f.blockers.any { it.startsWith("偵測到") })
                            throw Pause("送出後出現需人工處理的畫面：" + f.blockers.joinToString("；"), root, manual = true)
                    }
                    Screen.BOOKSHELF, Screen.LIBRARY_HOME, Screen.LIBRARY_LIST -> if (!navigated) {
                        Find.visibleById(root, Ids.TAB_PERSONAL, scr)?.let { navigated = true; click(it, root) }
                    }
                    else -> {}
                }
            }
            if (clock.now() >= end && sawLoginSuccess) {
                mark(cur, LibStatus.SUCCESS, "看到「登入成功」提示（卡片狀態未確認）")
                index++
                return BatchState.OPEN_MY        // 登入框可能還留著 → openMy 會先關掉
            }
            if (clock.now() >= end) {
                mark(cur, LibStatus.FAILED, "無法確認登入結果")
                throw Stop("「${cur.lib.name}」送出登入後無法確認結果，整批停止（不會重試）", lastRoot)
            }
            clock.sleep(timing.pollMs)
        }
    }

    private fun verifyTotal(): BatchState {
        val scr = driver.screen
        var root = driver.snapshot()
        if (root != null && Screens.classify(root, scr) == Screen.ADD_DIALOG) {
            closeDialog(root)
            root = pollUntil { r -> r.takeIf { Screens.classify(it, scr) == Screen.MY } }
        } else if (root != null && Screens.classify(root, scr) != Screen.MY) {
            Find.visibleById(root, Ids.TAB_PERSONAL, scr)?.let { click(it, root) }
            root = pollUntil { r -> r.takeIf { Screens.classify(it, scr) == Screen.MY } }
        }
        // 人工處理的館（例：驗證碼）若已由使用者登入好，結果改成成功
        val manual = progress.filter { it.status == LibStatus.MANUAL }
        if (manual.isNotEmpty() && root != null && Screens.classify(root, scr) == Screen.MY) {
            Screens.myCount(root)?.let { scanCards(it) }
            manual.filter { cards[LibName.norm(it.lib.name)] == true }.forEach { mark(it, LibStatus.SUCCESS, "人工登入完成") }
            root = driver.snapshot() ?: root
        }
        val count = root?.takeIf { Screens.classify(it, scr) == Screen.MY }?.let { Screens.myCount(it) }
        finalCount = count
        // 每按一次新增確認就多一張卡片（不論之後登入成功與否），所以預期增加數＝新增確認次數
        val base = baseline
        message = when {
            count == null || base == null -> "無法回到「我的」頁讀取總數，請人工核對（預期增加 $confirmedAdds）"
            count - base == confirmedAdds -> "總數核對一致：$base → $count（新增 $confirmedAdds 間）"
            else -> "總數與預期不符：$base → $count，預期增加 $confirmedAdds，請人工確認（不自動修正）"
        }
        log(message)
        return BatchState.DONE
    }

    // ── 工具 ──────────────────────────────────────────

    /**
     * 只負責「打開畫面」的點擊（重點無副作用）：點了沒反應就重找按鈕再點，最多 3 次。
     * 實機：點擊瞬間「無法播放這部影片」提示跳出會吃掉點擊。
     */
    private fun navClick(what: String, expect: Screen, find: (UiNode) -> UiNode?) {
        val scr = driver.screen
        repeat(3) { attempt ->
            val root = waitFor("可點的按鈕（$what）") { r -> r.takeIf { find(it) != null || Screens.classify(it, scr) == expect } }
            if (Screens.classify(root, scr) == expect) return
            click(find(root)!!, root)
            val ok = try {
                waitFor(what, timeout = 7_000) { r -> r.takeIf { Screens.classify(it, scr) == expect } }; true
            } catch (s: Stop) { if (s.reason == "使用者停止") throw s; false }
            if (ok) return
            if (attempt < 2) log("「$what」沒有出現，重點一次")
        }
        throw Stop("等待逾時：$what（已點 3 次）", driver.snapshot())
    }

    /**
     * 已知無害的系統提示，直接按「確定」：
     * - 「無法播放這部影片。」（2026-12-25 平板：HyRead 卡片動畫影片播不了，會連跳數次）
     * - 「登入成功」（登入後 HyRead 網頁內提示框，不關會擋住「我的」頁）
     */
    private fun dismissKnownDialog(root: UiNode): Boolean {
        val scr = driver.screen
        val vis = Find.visible(root, scr).toList()
        val known = KNOWN_NOTICES.firstOrNull { k -> vis.any { it.label == k || it.text.contains(k) && k.length > 6 } }
            ?: return false
        val ok = vis.firstOrNull { (it.isButton || it.clickable) && (it.label == "確定" || it.label == "確認") } ?: return false
        if (hasCancel(vis)) return false          // 有「取消」的是詢問，不是單純提示，不替使用者決定
        if (known == "登入成功") sawLoginSuccess = true
        driver.click(ok)
        log("已關閉「$known」提示")
        return true
    }

    /** 畫面上有「取消」鈕（登入頁右上角的關閉鈕不算）。 */
    private fun hasCancel(vis: List<UiNode>) =
        vis.any { (it.isButton || it.clickable) && it.label == "取消" && !it.resId.endsWith("storeSSOLoginCloseBtn") }

    /** 關閉新增圖書館對話框（右上「關閉」鈕；沒有才用返回鍵），並等回到「我的」。 */
    private fun closeDialog(root: UiNode) {
        val scr = driver.screen
        val close = Find.visibleByDesc(root, "關閉", scr).firstOrNull()
        if (close != null) click(close, root, failHard = false) else driver.back()
        pollUntil { r -> r.takeIf { Screens.classify(it, scr) != Screen.ADD_DIALOG } }
    }

    /** 離開登入頁（不送出）；先按關閉鈕，沒有或沒反應才用返回鍵。回傳是否已離開。 */
    private fun closeLogin(root: UiNode): Boolean {
        val scr = driver.screen
        repeat(2) { attempt ->
            val now = if (attempt == 0) root else driver.snapshot() ?: return true
            if (Screens.classify(now, scr) != Screen.LOGIN) { credsOnScreen = false; return true }
            val btn = Screens.loginCloseButton(now, scr)
            if (attempt == 0 && btn != null) driver.click(btn) else driver.back()
            val end = clock.now() + 5_000
            while (clock.now() < end) {
                clock.sleep(timing.pollMs)
                if (driver.snapshot()?.let { Screens.classify(it, scr) != Screen.LOGIN } == true) { credsOnScreen = false; return true }
            }
        }
        return false
    }

    /**
     * 批次停止後收拾畫面：關掉錯誤提示、登入頁（裡面還留著填好的帳密）與新增對話框，回到「我的」。
     * 只按關閉類按鈕，不送出任何東西；失敗也不影響停止。
     */
    fun leaveFormsIfFilled() { if (credsOnScreen) try { leaveForms() } catch (e: RuntimeException) {} }

    private fun leaveForms() {
        val scr = driver.screen
        repeat(5) {
            val root = driver.snapshot() ?: return
            val vis = Find.visible(root, scr).toList()
            val alert = vis.firstOrNull { (it.isButton || it.clickable) && (it.label == "確定" || it.label == "確認") }
                ?.takeIf {
                    // 只關登入頁上的單鈕提示；有「取消」或提到登出／移除的是詢問，留給使用者自己決定
                    val fresh = vis.flatMap { n -> listOf(n.text, n.desc) }.filter { l -> l.isNotEmpty() && l !in preSubmitLabels }
                    !hasCancel(vis) && (vis.any { n -> KNOWN_NOTICES.any { k -> n.text.contains(k) } } ||
                        credsOnScreen && Screens.classify(root, scr) == Screen.LOGIN &&
                        fresh.none { l -> Texts.FORBIDDEN_CLICK.any { l.contains(it) } })
                }
            when {
                alert != null -> driver.click(alert)
                Screens.classify(root, scr) == Screen.LOGIN -> closeLogin(root)
                Screens.classify(root, scr) == Screen.ADD_DIALOG ->
                    Find.visibleByDesc(root, "關閉", scr).firstOrNull()?.let { driver.click(it) } ?: driver.back()
                else -> return
            }
            clock.sleep(timing.pollMs * 2)
        }
    }

    /** 對話框中目前被選取的館名（依「取消選擇加入 館名」標籤）。 */
    private fun selectedNames(root: UiNode): List<String> =
        Find.visible(root, driver.screen).mapNotNull { n ->
            n.desc.takeIf { it.startsWith(SELECTED_PREFIX) }?.removePrefix(SELECTED_PREFIX)?.trim()
        }.distinct().toList()

    private fun requireScreen(expect: Screen, what: String): UiNode =
        waitFor(what) { r -> r.takeIf { Screens.classify(it, driver.screen) == expect } }

    private fun checkStop() { if (stopRequested) throw Stop("使用者停止", null) }

    /** 輪詢直到 probe 回非 null；逾時 → Stop（附最後畫面）。禁止固定 sleep 猜畫面。 */
    private fun <T : Any> waitFor(what: String, timeout: Long = timing.stepTimeoutMs, probe: (UiNode) -> T?): T {
        val end = clock.now() + timeout
        var last: UiNode? = null
        while (true) {
            checkStop()
            val root = driver.snapshot()
            if (root != null) {
                last = root
                if (clock.now() < end && dismissKnownDialog(root)) { clock.sleep(timing.pollMs); continue }
                probe(root)?.let { return it }
            }
            if (clock.now() >= end) throw Stop(
                if (last == null) BLOCKED
                else "等待逾時：$what", last)
            clock.sleep(timing.pollMs)
        }
    }

    private fun <T : Any> pollUntil(probe: (UiNode) -> T?): T? = try { waitFor("", probe = probe) } catch (s: Stop) { null }

    /** 所有點擊都經過這裡：黑名單、可見性檢查（紅線 5、8）。 */
    private fun click(node: UiNode, root: UiNode?, failHard: Boolean = true): Boolean {
        val l = node.text + " " + node.desc
        Texts.FORBIDDEN_CLICK.firstOrNull { l.contains(it) }?.let {
            throw Stop("安全規則：拒絕點擊含「$it」的節點", root)
        }
        if (!node.isVisible(driver.screen)) throw Stop("目標不在可視範圍：${redactor.scrub(node.label)}", root)
        val ok = driver.click(node)
        if (!ok && failHard) throw Stop("點擊失敗：${redactor.scrub(node.label)}", root)
        return ok
    }

    private fun mark(p: LibProgress, s: LibStatus, note: String) {
        p.status = s; p.note = note
        listener.onLibrary(p)
        if (s != LibStatus.RUNNING) log("${p.lib.name}：${s.zh}${if (note.isNotEmpty()) "（$note）" else ""}")
    }

    /** 館方訊息進紀錄前遮蔽；帳密已清除時無從比對，就不記原文。 */
    private fun safe(t: String) = if (creds.account().isNullOrEmpty()) "（帳密已清除，不顯示館方訊息原文）" else redactor.scrub(t)

    private fun log(m: String) = listener.onLog(m)

    private fun setState(s: BatchState, msg: String) {
        state = s; message = msg
        if (s == BatchState.DONE) creds.clear()   // 紅線 2：結束即清憑證
        listener.onState(s, msg)
    }

    private fun describe(s: BatchState) = when (s) {
        BatchState.SELECT_LIBRARY, BatchState.CONFIRM_ADD, BatchState.WAIT_LOGIN_FORM,
        BatchState.FILL_CREDENTIALS, BatchState.VERIFY_RESULT -> current?.lib?.name ?: ""
        BatchState.DONE -> message   // 保留 verifyTotal 寫的總數核對結果
        else -> ""
    }

    @Synchronized private fun enterPause(reason: String, root: UiNode?, resumeTarget: BatchState) {
        resumeTo = resumeTarget
        pausedAt = clock.now()
        lastSummary = redactor.summary(root, driver.screen)
        setState(BatchState.PAUSED_HUMAN, reason)
        if (stopRequested) finishStopped("使用者停止", null)   // 剛好在暫停的瞬間按了停止
    }

    private fun finishStopped(reason: String, root: UiNode?, leave: Boolean = false) {
        if (state.terminal) return
        lastSummary = if (root != null) redactor.summary(root, driver.screen) else emptyList()
        // 只讀：若停在「我的」頁就順便記下總數，不做任何點擊
        if (root != null && Screens.classify(root, driver.screen) == Screen.MY) finalCount = Screens.myCount(root)
        creds.clear()
        if (leave) try { leaveForms() } catch (e: RuntimeException) {}
        setState(BatchState.STOPPED, reason)
    }

    companion object {
        private const val BLOCKED = "看不到 HyRead 畫面，可能有系統視窗擋住（例如「要允許 HyRead 傳送通知嗎」）"
        private const val MAX_SWIPES = 24
        private const val CARD_BTN_DP = 30f
        private const val SELECTED_PREFIX = "取消選擇加入"
        private val KNOWN_NOTICES = listOf("無法播放這部影片", "登入成功")
        private val SAFE_PAUSE = setOf(BatchState.OPEN_MY, BatchState.OPEN_ADD_DIALOG, BatchState.SELECT_LIBRARY, BatchState.VERIFY_TOTAL)
    }
}
