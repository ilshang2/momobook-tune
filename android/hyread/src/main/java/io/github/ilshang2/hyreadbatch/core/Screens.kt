package io.github.ilshang2.hyreadbatch.core

/** HyRead 畫面分類（與 Python 原型 screens.py 的六種＋未知對應）。 */
/** MY_OTHER_TAB：在「我的」但停在裝置管理／選單設定／內容管理分頁。 */
enum class Screen { BOOKSHELF, LIBRARY_HOME, LIBRARY_LIST, MY, MY_OTHER_TAB, ADD_DIALOG, LOGIN, UNKNOWN }

object Ids {
    const val HYREAD_PACKAGE = "com.hyread.reader.v3"
    const val TAB_SHOP = "boxTabShopBtn"          // 底欄「圖書館」
    const val TAB_PERSONAL = "boxTabPersonalBtn"  // 底欄「我的」
    const val TYPE_BTN_PREFIX = "boxTypeBtn"      // 書櫃分類 Recent/Buy/Avail/...
}

object Texts {
    const val ADD_LIBRARY = "新增圖書館"            // 「我的」頁按鈕 desc；也是對話框確認鈕預設文案
    const val ADD_DIALOG_TITLE = "新增HyRead圖書館"
    const val CLEAR_ALL = "全部清除"
    const val TYPE_DEFAULT = "所有類型"
    const val TYPE_PUBLIC = "公共圖書館"
    const val REGION_DEFAULT = "所有地區"
    const val REGION_TAIWAN = "台灣"
    const val LOGOUT_SUFFIX = "_登出"

    val MY_COUNT = Regex("""圖書館\s*[(（]\s*(\d+)\s*[)）]""")
    val CONFIRM_N = Regex("""^新增\s*\d+\s*間圖書館$""")

    /** 點擊黑名單：任何 label 含這些字的節點，Driver 層一律拒絕點擊（紅線 5）。 */
    val FORBIDDEN_CLICK = listOf("登出", "移除", "刪除", "解除綁定", "清除資料", "全部清除", "更多")

    val CAPTCHA = listOf("驗證碼", "認證碼", "圖形碼", "captcha", "驗證圖", "我不是機器人")
    val SSO = listOf("單一簽入", "單一登入", "SSO", "統一認證", "OAuth", "第三方登入", "Google 登入", "以 Google")
    val IDENTITY = listOf("身分別", "身份別", "讀者類別", "身分類別", "身份類別")
    val SUBMIT = listOf("登入", "登 入", "登錄", "Login", "LOGIN", "Sign in", "確認登入", "登入圖書館")
    /** 實機（臺中 OpenAthens）：「登入 SIGN IN」。以登入字樣開頭的短按鈕都算，排除忘記密碼／註冊。 */
    val SUBMIT_PREFIX = Regex("""^(登\s*入|登錄|log\s*in|sign\s*in)(\s|$|[／/|｜(（])""", RegexOption.IGNORE_CASE)
    val NOT_SUBMIT = listOf("忘記", "註冊", "申請", "說明", "_登入")
    const val LOGIN_SUFFIX = "_登入"
    /** 帳號欄的標籤（實機：臺北、彰化 HyRead 登入框是「帳號」）。 */
    val ACCOUNT_LABELS = listOf("帳號", "借閱證號", "證號", "讀者證號", "身分證", "使用者名稱", "username", "user id", "帳號/借閱證")
    /** 可留空的選填欄位標籤（實機：「預約通知」填 Email）。 */
    val OPTIONAL_LABELS = listOf("預約通知", "email", "e-mail", "電子郵件", "信箱")
    val NOT_ACCOUNT = listOf("姓名", "電話", "手機", "生日")
    val ERROR = listOf("錯誤", "失敗", "不正確", "有誤", "鎖定", "無效", "不符", "停權", "incorrect", "failed", "invalid", "error")
    /** 只在登入頁／未知畫面才算錯誤（書櫃、「我的」頁平常就可能出現這些字）。 */
    val ERROR_ON_LOGIN = listOf("不存在", "上限", "超過", "已滿", "停用", "過期", "查無")
    /** 館方系統暫時故障（實機）：不是帳密被拒，但仍照紅線停下、不重試。 */
    val TEMPORARY = listOf("無法認證", "稍後再試", "系統忙碌", "維護")
}

object Screens {
    fun myCount(root: UiNode): Int? =
        root.walk().flatMap { sequenceOf(it.text, it.desc) }
            .firstNotNullOfOrNull { Texts.MY_COUNT.find(it)?.groupValues?.get(1)?.toIntOrNull() }

    /** 判斷順序：登入頁 > 新增對話框 > 我的 > 館別清單 > 書櫃 > 圖書館首頁 > 未知。 */
    fun classify(root: UiNode?, screen: Bounds?): Screen {
        if (root == null) return Screen.UNKNOWN
        val vis = Find.visible(root, screen).toList()
        if (vis.any { it.isEditText && it.password }) return Screen.LOGIN
        if (vis.any { it.text == Texts.ADD_DIALOG_TITLE || it.desc == Texts.ADD_DIALOG_TITLE }) return Screen.ADD_DIALOG
        if (myCount(root) != null && vis.any { it.desc == Texts.ADD_LIBRARY }) return Screen.MY
        if (vis.any { val l = it.text + it.desc; l.contains("前往") && l.contains("我的") && l.contains("新增圖書館") })
            return Screen.LIBRARY_LIST
        if (myTab(root, screen) != null) return Screen.MY_OTHER_TAB
        val ids = vis.map { it.resId.substringAfter(":id/") }
        if (ids.any { it.startsWith(Ids.TYPE_BTN_PREFIX) }) return Screen.BOOKSHELF
        if (ids.contains(Ids.TAB_SHOP) && ids.contains(Ids.TAB_PERSONAL)) return Screen.LIBRARY_HOME
        return Screen.UNKNOWN
    }

    /** 「我的」頁上方的「HyRead 書店/圖書館(n)」分頁標籤。 */
    fun myTab(root: UiNode, screen: Bounds?): UiNode? =
        Find.visible(root, screen).firstOrNull { Texts.MY_COUNT.containsMatchIn(it.text) || Texts.MY_COUNT.containsMatchIn(it.desc) }

    /** 目前節點樹裡讀得到的館別卡片：館名 → 是否已登入。畫面外的卡片高度為 0，但仍讀得到。 */
    fun cards(root: UiNode): Map<String, Boolean> {
        val out = LinkedHashMap<String, Boolean>()
        for (n in root.walk()) for (l in listOf(n.desc, n.text)) when {
            l.endsWith(Texts.LOGOUT_SUFFIX) -> out[LibName.norm(l.removeSuffix(Texts.LOGOUT_SUFFIX))] = true
            l.endsWith(Texts.LOGIN_SUFFIX) -> out.putIfAbsent(LibName.norm(l.removeSuffix(Texts.LOGIN_SUFFIX)), false)
        }
        return out
    }

    /**
     * 離開登入頁的按鈕：館方網頁是「取消」（storeSSOLoginCloseBtn）；
     * HyRead 登入框是 hyread-login-root 內右上角一顆沒有名稱的按鈕。找不到回 null。
     */
    fun loginCloseButton(root: UiNode, screen: Bounds?): UiNode? {
        val vis = Find.visible(root, screen).filter { !inSkeleton(it) && (it.isButton || it.clickable) }.toList()
        vis.firstOrNull { it.resId.endsWith("storeSSOLoginCloseBtn") }?.let { return it }
        vis.firstOrNull { it.desc == "取消" || it.desc == "關閉" }?.let { return it }
        val box = root.walk().firstOrNull { it.resId.endsWith("hyread-login-root") }?.bounds ?: return null
        return vis.firstOrNull { n ->
            n.isButton && n.label.isEmpty() &&
                generateSequence(n) { it.parent }.any { it.resId.endsWith("hyread-login-root") } &&
                n.bounds.centerX > box.right - box.width * 15 / 100 && n.bounds.centerY < box.top + box.height * 12 / 100
        }
    }

    /**
     * 登入頁上寫的館名：館方網頁在 storeSSOLoginTitle；HyRead 登入框是 hyread-login-root 內最上面那行字。
     * 讀不到（還在載入）回 null。填帳密前一定要核對，免得把帳密送到別館、或同一館送兩次。
     */
    fun loginTitle(root: UiNode, screen: Bounds?): String? {
        val vis = Find.visible(root, screen).filter { !inSkeleton(it) && it.text.isNotEmpty() }.toList()
        vis.firstOrNull { it.resId.endsWith("storeSSOLoginTitle") }?.let { return it.text }
        return vis.filter { n -> generateSequence(n) { it.parent }.any { it.resId.endsWith("hyread-login-root") } }
            .minByOrNull { it.bounds.top }?.text
    }

    /** 登入表單檢查結果；blockers 非空 → 一律暫停等人工（紅線 4）。 */
    data class LoginForm(
        val account: UiNode?,
        val password: UiNode?,
        val submit: UiNode?,
        val blockers: List<String>,
        /** HyRead 登入框的「登入勾選」（同意 HyRead 電子書隱私權政策）；不勾按登入沒反應。 */
        val consent: UiNode? = null,
    ) {
        val ok get() = account != null && password != null && submit != null && blockers.isEmpty()
        /** 形狀簽章：用來確認表單已穩定（連續兩次相同才動作）。 */
        val shape get() = listOf(account?.bounds, password?.bounds, submit?.bounds, blockers).toString()
    }

    const val CONSENT = "登入勾選"
    /** 以下門檻都是 dp，乘上螢幕密度才是像素。 */
    private const val MIN_FIELD_DP = 16f
    private const val LABEL_GAP_DP = 60f
    private const val SLACK_DP = 5f

    /** 載入骨架（實機 HyRead 登入框的 hyread-login-loading 子樹）：回報為可見但不是真欄位。 */
    private fun inSkeleton(n: UiNode): Boolean =
        generateSequence(n) { it.parent }.any { it.resId.contains("loading", ignoreCase = true) }

    /** 欄位上方最近的標籤文字（同一欄寬、上方 60dp 內）。 */
    private fun labelAbove(field: UiNode, vis: List<UiNode>, density: Float): String? =
        vis.filter { !it.isEditText && it.text.isNotEmpty() && it.text.length <= 12 &&
            it.bounds.bottom <= field.bounds.top + SLACK_DP * density && field.bounds.top - it.bounds.bottom <= LABEL_GAP_DP * density &&
            it.bounds.left < field.bounds.right && it.bounds.right > field.bounds.left }
            .maxByOrNull { it.bounds.bottom }?.text

    fun inspectLogin(root: UiNode, screen: Bounds?, density: Float = 1.5f): LoginForm {
        val blockers = ArrayList<String>()
        val vis = Find.visible(root, screen).filter { !inSkeleton(it) }.toList()
        val labels = vis.flatMap { listOf(it.text, it.desc) }.filter { it.isNotBlank() }
        val labelsLower = labels.map { it.lowercase() }
        fun anyLabel(keys: List<String>) = keys.firstOrNull { k -> labelsLower.any { it.contains(k.lowercase()) } }

        // 實機（國資圖）：左上角有 6×6 的隱藏欄位（防機器人陷阱），不算真欄位、絕不填
        val edits = vis.filter { it.isEditText && it.bounds.width >= MIN_FIELD_DP * density && it.bounds.height >= MIN_FIELD_DP * density }
        val pw = edits.filter { it.password }
        // 同一位置的巢狀 EditText（外框＋內框）只算一個；包住密碼欄的外框不算一般欄位
        val others = edits.filter { e -> !e.password &&
            pw.none { p -> e.bounds.top <= p.bounds.top + SLACK_DP * density && e.bounds.bottom >= p.bounds.bottom - SLACK_DP * density } &&
            edits.none { o -> o !== e && !o.password && o.parent === e } }
        if (pw.size != 1) blockers += "密碼欄數量為 ${pw.size}"
        var account: UiNode? = null
        if (others.size == 1) {
            val l = (labelAbove(others[0], vis, density) ?: "").lowercase()
            val wrong = (Texts.OPTIONAL_LABELS + Texts.NOT_ACCOUNT).firstOrNull { l.contains(it) }
            if (wrong != null) blockers += "唯一的輸入欄看起來不是帳號（$l）" else account = others[0]
        }
        else {
            val labeled = others.map { it to (labelAbove(it, vis, density) ?: "").lowercase() }
            val acc = labeled.filter { (_, l) -> Texts.ACCOUNT_LABELS.any { l == it.lowercase() || l.startsWith(it.lowercase()) } }
            val unknown = labeled.filter { (_, l) -> Texts.OPTIONAL_LABELS.none { l.contains(it) } } - acc.toSet()
            when {
                acc.size != 1 -> blockers += "認不出帳號欄（一般輸入欄 ${others.size} 個）"
                unknown.isNotEmpty() -> blockers += "有不認得的額外欄位：" + unknown.joinToString { it.second.ifEmpty { "（無標籤）" } }
                else -> account = acc[0].first
            }
        }
        anyLabel(Texts.CAPTCHA)?.let { blockers += "偵測到驗證碼（$it）" }
        anyLabel(Texts.SSO)?.let { blockers += "偵測到單一簽入／第三方登入（$it）" }
        anyLabel(Texts.IDENTITY)?.let { blockers += "偵測到身分別選擇（$it）" }
        if (vis.any { it.className.endsWith("RadioButton") }) blockers += "偵測到需要選擇的選項（RadioButton）"
        if (vis.any { it.className.endsWith("Spinner") }) blockers += "偵測到下拉選單（Spinner）"

        fun isSubmitLabel(l: String) = l.isNotEmpty() && l.length <= 20 &&
            Texts.NOT_SUBMIT.none { l.contains(it) } &&
            (Texts.SUBMIT.any { it == l } || Texts.SUBMIT_PREFIX.containsMatchIn(l))
        val submits = vis.filter { n ->
            (n.isButton || n.clickable) && !n.isEditText && (isSubmitLabel(n.text) || isSubmitLabel(n.desc))
        }.distinctBy { it.bounds }
        val exact = submits.filter { it.text.trim() == "登入" || it.desc.trim() == "登入" }
        val submit = when {
            exact.size == 1 -> exact[0]
            exact.size > 1 -> { blockers += "有 ${exact.size} 個「登入」按鈕"; null }
            submits.size == 1 -> submits[0]
            submits.size > 1 -> { blockers += "有 ${submits.size} 個可能的登入按鈕"; null }
            else -> { blockers += "找不到登入按鈕"; null }
        }
        val consent = vis.firstOrNull { (it.isButton || it.clickable) && (it.desc == CONSENT || it.text == CONSENT) }
        return LoginForm(account, pw.singleOrNull(), submit, blockers, consent)
    }

    /** 送出後新出現（送出前不存在）且含錯誤關鍵字的文字。登入頁原本的說明文字不算。 */
    fun newErrorLabel(root: UiNode, screen: Bounds?, before: Set<String>): String? {
        val now = classify(root, screen)
        val keys = if (now == Screen.LOGIN || now == Screen.UNKNOWN) Texts.ERROR + Texts.ERROR_ON_LOGIN + Texts.TEMPORARY else Texts.ERROR
        return Find.visibleLabels(root, screen).firstOrNull { l ->
            l !in before && keys.any { l.lowercase().contains(it.lowercase()) }
        }
    }

    /** 「我的」頁該館卡片上的「館名_登入」按鈕（未登入時才有）。不要求可見，呼叫端自行判斷。 */
    fun cardLoginButton(root: UiNode, name: String): UiNode? =
        root.walk().firstOrNull { n ->
            listOf(n.desc, n.text).any { l ->
                l.endsWith(Texts.LOGIN_SUFFIX) && LibName.same(l.removeSuffix(Texts.LOGIN_SUFFIX).trim(), name)
            }
        }

    /** 「我的」頁上該館已登入的證據：存在「<館名>_登出」節點（不要求可見；只讀不點）。 */
    fun hasLoggedInCard(root: UiNode, name: String): Boolean =
        root.walk().any { n ->
            listOf(n.desc, n.text).any { l ->
                l.endsWith(Texts.LOGOUT_SUFFIX) && LibName.same(l.removeSuffix(Texts.LOGOUT_SUFFIX).trim(), name)
            }
        }
}
