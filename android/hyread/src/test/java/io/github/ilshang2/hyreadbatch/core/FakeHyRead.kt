package io.github.ilshang2.hyreadbatch.core

/** 測試用時鐘：sleep 只推進時間。 */
class FakeClock(var t: Long = 1_000_000L) : Clock {
    var onSleep: (() -> Unit)? = null
    override fun now() = t
    override fun sleep(ms: Long) { t += ms; onSleep?.invoke() }
}

class FakeCreds(var acct: String? = "reader01", var pw: String? = "s3cret-pw") : CredentialProvider {
    var cleared = false
    override fun account() = acct
    override fun password() = pw
    override fun clear() { acct = null; pw = null; cleared = true }
}

class RecordingListener : BatchListener {
    val states = ArrayList<Pair<BatchState, String>>()
    val logs = ArrayList<String>()
    val dumps = ArrayList<Pair<String, String>>()
    override fun onState(state: BatchState, message: String) { states += state to message }
    override fun onLog(message: String) { logs += message }
    override fun onDump(libName: String, content: String) { dumps += libName to content }
}

/**
 * 假 HyRead：持有畫面狀態、篩選值、搜尋字、已綁定館、各館登入結果，
 * 依 click／setText 轉移，並以程式產生 UiNode 樹（ref = 動作代號字串）。
 * 合成資料，不含任何真實帳號。
 */
class FakeHyRead(
    initialBound: Collection<String> = (1..21).map { "既有館%02d".format(it) },
    val catalog: List<String> = Libraries.ALL.map { it.name } + listOf("登出測試館"),
) : Driver {
    enum class Page { BOOKSHELF, MY, MY_DEVICES, DIALOG, LOGIN, UNKNOWN }
    enum class Outcome { SUCCESS, FAIL, CAPTCHA_FORM, CAPTCHA_AFTER_SUBMIT, NO_LOGIN_PAGE }

    override val screen = Bounds(0, 0, 1264, 1680)

    var page = Page.BOOKSHELF
    var typeFilter = Texts.TYPE_DEFAULT
    var regionFilter = Texts.REGION_DEFAULT
    var menuOpen: String? = null
    var search = ""
    var selected: String? = null
    val bound = LinkedHashSet(initialBound)
    val addedUnlogged = LinkedHashSet<String>()
    val outcomes = HashMap<String, Outcome>()
    var pendingLogin: String? = null
    var accountField = ""
    var passwordField = ""
    var captcha = false
    var loginError = false
    var acceptSetText = true
    var countBonusOnSuccess = 0
    /** 第一列的 top；調大可模擬目標列被底部按鈕遮住（實機底部按鈕蓋住清單最後幾列）。 */
    var rowStartY = 560
    /** 實機行為（2026-12-25 平板）：新增後回「我的」，要點卡片上的「館名_登入」才出現登入頁。 */
    var loginViaCard = true
    val noLoginButton = HashSet<String>()
    /** 冷啟動：「我的」總數先少算，每讀幾次才補一張；載入中點卡片「登入」沒反應。 */
    var loadingMissing = 0
    private var reads = 0
    var ignoreCardClicks = 0
    var scrollOffset = 0
    var swipeCount = 0
    /** 登入失敗時改用 Toast 顯示（不出現在節點樹）。 */
    var errorAsToast = false
    /** 模擬 HyRead 登入框：有「登入勾選」，沒勾時按登入沒反應。 */
    var requireConsent = false
    /** 前幾次點館別列沒反應（模擬搜尋結果刷新中點空）。 */
    var ignoreRowClicks = 0
    /** 登入成功後在登入框上跳「登入成功 [確認]」，不按確認會擋住畫面（實機）。 */
    var successPopup = false
    var popupOpen = false
    /** 送出後在登入框上跳出這段文字＋「確認」（實機：館方暫時故障）。 */
    var alertAfterSubmit: String? = null
    var alertOpen = false
    /** 登入成功但登入框沒關（實機）：要自己關掉才會回「我的」。 */
    var loginBoxStays = false
    /** 送出後改跳「確定要移除…？」詢問框（含取消）。 */
    var askRemove = false
    var consentChecked = false
    private val toasts = ArrayList<String>()
    /** 「無法播放這部影片。」提示要按幾次才會消失。 */
    var videoDialogs = 0
    override fun drainToasts(): List<String> { val l = toasts.toList(); toasts.clear(); return l }
    private var countBonus = 0
    /** 只有離屏（高度 0）列的館名。 */
    val offscreenOnly = HashSet<String>()

    var expectedAccount = "reader01"
    var expectedPassword = "s3cret-pw"

    val clicks = ArrayList<String>()
    val setTexts = ArrayList<Pair<String, Int>>()   // (欄位代號, 長度)：不記內容
    val submitCount = HashMap<String, Int>()

    val count get() = 1 + bound.size + addedUnlogged.size + countBonus

    // ── Driver ──
    /** 系統視窗（例：通知權限）擋在前面時讀不到 HyRead。 */
    var blocked = false
    override fun snapshot(): UiNode? = if (blocked) null else UiNode(className = "hierarchy", children = listOf(build()))

    override fun click(node: UiNode): Boolean {
        val ref = node.ref as? String ?: return false
        clicks += ref
        when {
            ref == "my_tab" -> page = Page.MY
            ref == "tab_personal" -> if (page != Page.LOGIN) page = Page.MY
            ref == "my_add" -> { page = Page.DIALOG; search = ""; selected = null; menuOpen = null }
            ref == "filter_type" -> menuOpen = "type"
            ref == "filter_region" -> menuOpen = "region"
            ref == "opt_type" -> { typeFilter = Texts.TYPE_PUBLIC; menuOpen = null }
            ref == "opt_region" -> { regionFilter = Texts.REGION_TAIWAN; menuOpen = null }
            ref.startsWith("row:") -> if (ignoreRowClicks > 0) ignoreRowClicks-- else selected = ref.removePrefix("row:")
            ref.startsWith("unselect:") -> selected = null
            ref == "confirm" -> selected?.let { lib ->
                addedUnlogged += lib
                selected = null
                if (outcomes[lib] == Outcome.NO_LOGIN_PAGE) { noLoginButton += lib; page = Page.MY }
                else if (loginViaCard) page = Page.MY
                else openLogin(lib)
            }
            ref.startsWith("login:") -> if (ignoreCardClicks > 0) ignoreCardClicks-- else openLogin(ref.removePrefix("login:"))
            ref == "close" -> if (page == Page.DIALOG) page = Page.MY
            ref == "video_ok" -> videoDialogs--
            ref == "popup_ok" -> popupOpen = false
            ref == "alert_ok" -> alertOpen = false
            ref == "login_close" -> if (page == Page.LOGIN) { page = Page.MY; pendingLogin = null }
            ref == "consent" -> consentChecked = !consentChecked
            ref == "login_submit" -> {
                val lib = pendingLogin!!
                if (requireConsent && !consentChecked) return true   // 沒反應
                submitCount[lib] = (submitCount[lib] ?: 0) + 1
                if (alertAfterSubmit != null) { alertOpen = true; return true }
                val credsOk = accountField == expectedAccount && passwordField == expectedPassword
                when (outcomes[lib] ?: Outcome.SUCCESS) {
                    Outcome.SUCCESS -> if (credsOk) {
                        addedUnlogged -= lib; bound += lib; countBonus += countBonusOnSuccess
                        if (!loginBoxStays) { pendingLogin = null; page = Page.MY }
                        if (successPopup) popupOpen = true
                    } else if (errorAsToast) toasts += "帳號或密碼錯誤" else loginError = true
                    Outcome.CAPTCHA_AFTER_SUBMIT -> captcha = true
                    else -> loginError = true
                }
            }
            else -> {} // clear_all / logout / more：只記錄（測試會檢查從未點過）
        }
        return true
    }

    override fun setText(node: UiNode, text: String): Boolean {
        val ref = node.ref as? String ?: return false
        setTexts += ref to text.length
        if (!acceptSetText) return true      // 模擬 WebView 回 true 但值沒進去
        when (ref) {
            "search" -> search = text
            "acct" -> accountField = text
            "pwd" -> passwordField = text
        }
        return true
    }

    private fun openLogin(lib: String) {
        pendingLogin = lib
        accountField = ""; passwordField = ""; loginError = false; consentChecked = false
        captcha = outcomes[lib] == Outcome.CAPTCHA_FORM
        page = Page.LOGIN
    }

    override fun swipe(x: Int, fromY: Int, toY: Int): Boolean {
        swipeCount++
        val cards = 1 + bound.size + addedUnlogged.size
        scrollOffset = if (fromY > toY) minOf(scrollOffset + 3, maxOf(0, cards - 8)) else maxOf(0, scrollOffset - 3)
        return true
    }

    override fun back(): Boolean {
        clicks += "BACK"
        if (page == Page.DIALOG) page = Page.MY
        return true
    }

    // ── 節點樹 ──
    private fun n(
        cls: String, text: String = "", desc: String = "", id: String = "",
        b: Bounds, ref: String? = null, password: Boolean = false, children: List<UiNode> = emptyList(),
    ) = UiNode(
        className = "android.widget.$cls", text = text, desc = desc,
        resId = if (id.isEmpty()) "" else "com.hyread.reader.v3:id/$id",
        bounds = b, clickable = ref != null, password = password,
        editable = cls == "EditText", children = children, ref = ref,
    )

    private fun tabs() = listOf(
        n("TextView", "圖書館", id = Ids.TAB_SHOP, b = Bounds(482, 1543, 632, 1656), ref = "tab_shop"),
        n("TextView", "我的", id = Ids.TAB_PERSONAL, b = Bounds(782, 1543, 932, 1656), ref = "tab_personal"),
    )

    private fun myNodes(): List<UiNode> {
        val out = ArrayList<UiNode>()
        if (loadingMissing > 0 && ++reads % 6 == 0) loadingMissing--
        out += n("TextView", "HyRead 書店/圖書館(${count - loadingMissing})", b = Bounds(40, 214, 700, 270))
        out += n("Button", desc = Texts.ADD_LIBRARY, b = Bounds(1038, 214, 1235, 270), ref = "my_add")
        val cards = listOf("HyRead 書店") + bound.toList() + addedUnlogged.toList()
        cards.forEachIndexed { i, name ->
            val j = i - scrollOffset
            val y = 300 + j * 130
            // 實機：捲過頭的卡片不在節點樹裡；下方的卡片在、但高度 0 貼在底欄上緣，再更下面也不在
            if (j < 0 || j >= 14) return@forEachIndexed
            val vis = j < 8
            val b1 = if (vis) Bounds(60, y, 900, y + 110) else Bounds(60, 1543, 900, 1543)
            val b2 = if (vis) Bounds(960, y, 1200, y + 110) else Bounds(960, 1543, 1200, 1543)
            out += n("View", desc = "$name 更多", b = b1, ref = "more:$name")
            if (name in bound) out += n("Button", desc = "${name}_登出", b = b2, ref = "logout:$name")
            else if (name in addedUnlogged && name !in noLoginButton)
                out += n("View", desc = "${name}_登入", b = b2, ref = "login:$name")
        }
        return out
    }

    /** 搜全名找不到（模擬 HyRead 搜尋不吃某些全名），只有縣市關鍵字找得到。 */
    var fullNameSearchFails = false
    private fun matches(name: String) =
        search.isNotEmpty() && !(fullNameSearchFails && LibName.same(search, name)) && LibName.norm(name).contains(LibName.norm(search))

    private fun dialogNodes(): List<UiNode> {
        val d = ArrayList<UiNode>()
        d += n("TextView", Texts.ADD_DIALOG_TITLE, b = Bounds(120, 320, 700, 380))
        d += n("Button", desc = "關閉", b = Bounds(1000, 320, 1100, 380), ref = "close")
        d += n("Button", regionFilter, b = Bounds(120, 400, 420, 460), ref = "filter_region")
        d += n("Button", typeFilter, b = Bounds(440, 400, 740, 460), ref = "filter_type")
        if (menuOpen == "type") {
            d += n("Button", desc = "大專院校", b = Bounds(440, 470, 740, 520), ref = "opt_other")
            d += n("Button", desc = Texts.TYPE_PUBLIC, b = Bounds(440, 520, 740, 570), ref = "opt_type")
        }
        if (menuOpen == "region") {
            d += n("Button", desc = "日本", b = Bounds(120, 470, 420, 520), ref = "opt_other")
            d += n("Button", desc = Texts.REGION_TAIWAN, b = Bounds(120, 520, 420, 570), ref = "opt_region")
        }
        d += n("EditText", search, b = Bounds(120, 480, 1144, 540), ref = "search")
        d += n("TextView", Texts.REGION_TAIWAN, b = Bounds(120, 545, 1144, 558))   // 實機的「台灣」分組標題
        var i = 0
        for (name in catalog.filter { matches(it) }) {
            val added = name in bound || name in addedUnlogged
            val desc = if (added) "$name 已加入" else if (name == selected) "選擇加入 $name" else name
            val b = if (name in offscreenOnly || i >= 8) Bounds(120, 0, 1144, 0)
            else Bounds(120, rowStartY + i * 90, 1144, rowStartY + 80 + i * 90).also { i++ }
            d += n("Button", desc = desc, b = b, ref = "row:$name")
        }
        selected?.let { d += n("Button", desc = "取消選擇加入 $it", b = Bounds(357, 1440, 395, 1478), ref = "unselect:$it") }
        d += n("Button", desc = " " + Texts.CLEAR_ALL, b = Bounds(120, 1500, 500, 1560), ref = "clear_all")
        d += n("Button", desc = if (selected != null) "新增 1 間圖書館" else Texts.ADD_LIBRARY,
            b = Bounds(700, 1500, 1144, 1560), ref = "confirm")
        return myNodes() + n("View", b = Bounds(80, 300, 1184, 1600), children = d)
    }

    private fun loginNodes(): List<UiNode> {
        val l = ArrayList<UiNode>()
        l += n("TextView", "$pendingLogin", id = "storeSSOLoginTitle", b = Bounds(120, 320, 1144, 380))
        l += n("Button", "X", desc = "取消", id = "storeSSOLoginCloseBtn", b = Bounds(1137, 42, 1200, 125), ref = "login_close")
        l += n("TextView", "密碼錯誤 5 次將鎖定帳號", b = Bounds(120, 390, 1144, 440))
        l += n("EditText", accountField, b = Bounds(120, 520, 1144, 590), ref = "acct")
        l += n("EditText", "•".repeat(passwordField.length), b = Bounds(120, 670, 1144, 740), ref = "pwd", password = true)
        if (captcha) {
            l += n("TextView", "驗證碼", b = Bounds(120, 760, 400, 810))
            l += n("EditText", b = Bounds(120, 820, 600, 880), ref = "captcha")
        }
        if (alertOpen) {
            l += n("TextView", alertAfterSubmit!!, b = Bounds(300, 700, 964, 840))
            l += n("Button", desc = "確認", b = Bounds(410, 938, 795, 1005), ref = "alert_ok")
            if (askRemove) l += n("Button", desc = "取消", b = Bounds(110, 938, 395, 1005), ref = "alert_cancel")
        }
        if (loginError) l += n("TextView", "帳號或密碼錯誤", b = Bounds(120, 1000, 1144, 1060))
        if (requireConsent) l += n("Button", desc = "登入勾選", b = Bounds(120, 850, 160, 890), ref = "consent")
        l += n("Button", "登入", b = Bounds(400, 900, 864, 980), ref = "login_submit")
        return l
    }

    private fun build(): UiNode {
        val full = Bounds(0, 0, 1264, 1680)
        if (popupOpen) return n("FrameLayout", b = full, children = listOf(
            n("TextView", "登入成功", b = Bounds(404, 863, 795, 918)),
            n("Button", desc = "確認", b = Bounds(410, 938, 795, 1005), ref = "popup_ok")))
        if (videoDialogs > 0) return n("FrameLayout", b = full, children = listOf(
            n("TextView", "無法播放這部影片。", id = "message", b = Bounds(192, 889, 1008, 924)),
            n("Button", "確定", id = "button1", b = Bounds(894, 940, 990, 1021), ref = "video_ok")))
        val kids: List<UiNode> = when (page) {
            Page.BOOKSHELF -> listOf(
                n("Button", "最近閱讀", id = "boxTypeBtnRecent", b = Bounds(0, 120, 210, 200), ref = "type_recent"),
                n("Button", "借閱中", id = "boxTypeBtnAvail", b = Bounds(210, 120, 420, 200), ref = "type_avail"),
            ) + tabs()
            Page.MY -> myNodes() + tabs()
            Page.MY_DEVICES -> listOf(
                n("TextView", "HyRead 書店/圖書館($count)", b = Bounds(40, 214, 700, 270), ref = "my_tab"),
                n("TextView", "移除", b = Bounds(900, 500, 1100, 560), ref = "remove_device"),
            ) + tabs()
            Page.DIALOG -> dialogNodes() + tabs()
            Page.LOGIN -> loginNodes()
            Page.UNKNOWN -> listOf(
                n("TextView", "發現新版本", b = Bounds(200, 700, 1064, 780)),
                n("Button", "稍後", b = Bounds(200, 900, 600, 980), ref = "later"),
            )
        }
        return n("FrameLayout", b = full, children = kids)
    }
}
