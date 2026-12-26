package io.github.ilshang2.hyreadbatch.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreensTest {
    private val screen = Bounds(0, 0, 1264, 1680)

    private fun fixture(name: String): UiNode =
        javaClass.getResourceAsStream("/fixtures/$name.xml")!!.use { UiXml.parse(it) }

    // ── 六種畫面＋未知 ──
    @Test fun classifiesBookshelf() = assertEquals(Screen.BOOKSHELF, Screens.classify(fixture("bookshelf"), screen))
    @Test fun classifiesLibraryHome() = assertEquals(Screen.LIBRARY_HOME, Screens.classify(fixture("library_home"), screen))
    @Test fun classifiesLibraryList() = assertEquals(Screen.LIBRARY_LIST, Screens.classify(fixture("library_list"), screen))
    @Test fun classifiesMy() = assertEquals(Screen.MY, Screens.classify(fixture("my"), screen))
    @Test fun classifiesAddDialogOverMy() = assertEquals(Screen.ADD_DIALOG, Screens.classify(fixture("add_dialog"), screen))
    @Test fun classifiesLogin() = assertEquals(Screen.LOGIN, Screens.classify(fixture("login"), screen))
    @Test fun classifiesCaptchaLoginAsLogin() = assertEquals(Screen.LOGIN, Screens.classify(fixture("login_captcha"), screen))
    @Test fun classifiesUnknown() = assertEquals(Screen.UNKNOWN, Screens.classify(fixture("unknown"), screen))
    @Test fun nullRootIsUnknown() = assertEquals(Screen.UNKNOWN, Screens.classify(null, screen))

    @Test fun bounds() {
        val b = Bounds.parse("[1038,214][1235,270]")
        assertEquals(Bounds(1038, 214, 1235, 270), b)
        assertEquals(1136, b.centerX); assertEquals(242, b.centerY)
        assertFalse(Bounds.parse("[120,0][1144,0]").isVisibleOn(screen))
        assertFalse(Bounds(10, 2000, 100, 2100).isVisibleOn(screen))
        assertEquals(Bounds.EMPTY, Bounds.parse("garbage"))
    }

    @Test fun readsMyCount() {
        assertEquals(9, Screens.myCount(fixture("my")))
        assertEquals(9, Screens.myCount(fixture("add_dialog")))
        assertNull(Screens.myCount(fixture("bookshelf")))
        assertEquals(7, Screens.myCount(UiNode(text = "HyRead 書店/圖書館（7）")))
    }

    @Test fun findsIdsBySuffix() {
        val root = fixture("bookshelf")
        assertNotNull(Find.visibleById(root, Ids.TAB_PERSONAL, screen))
        assertNull(Find.visibleById(root, "nope", screen))
    }

    // ── 館別列與「已加入」 ──
    @Test fun findsRowAndAlreadyAdded() {
        val root = fixture("add_dialog")
        val r = LibName.findRow(root, "臺中市立圖書館", screen)!!
        assertFalse(r.alreadyAdded)
        val added = LibName.findRow(root, "屏東縣公共圖書館", screen)!!
        assertTrue(added.alreadyAdded)
        // 台／臺互通
        assertNotNull(LibName.findRow(root, "台中市立圖書館", screen))
        // 部分名稱不算
        assertNull(LibName.findRow(root, "臺中市", screen))
    }

    @Test fun offscreenRowIsNotFound() {
        val root = fixture("add_dialog")
        assertNull(LibName.findRow(root, "彰化縣公共圖書館", screen))
        assertTrue(LibName.hasOffscreenRow(root, "彰化縣公共圖書館", screen))
        assertFalse(LibName.hasOffscreenRow(root, "臺中市立圖書館", screen))
    }

    @Test fun dialogHasSingleVisibleEditText() =
        assertEquals(1, Find.visibleEditTexts(fixture("add_dialog"), screen).size)

    // ── 登入表單 ──
    @Test fun inspectsGenericLoginForm() {
        val f = Screens.inspectLogin(fixture("login"), screen)
        assertTrue(f.blockers.toString(), f.ok)
        assertFalse(f.account!!.password)
        assertTrue(f.password!!.password)
        assertEquals("登入", f.submit!!.text)
    }

    @Test fun captchaFormIsBlocked() {
        val f = Screens.inspectLogin(fixture("login_captcha"), screen)
        assertFalse(f.ok)
        assertTrue(f.blockers.any { it.contains("驗證碼") })
    }

    @Test fun ssoAndIdentityAreBlocked() {
        val base = fixture("login")
        fun withExtra(text: String) = UiNode(className = "hierarchy", children = listOf(base,
            UiNode(className = "android.widget.TextView", text = text, bounds = Bounds(100, 1100, 900, 1150))))
        assertTrue(Screens.inspectLogin(withExtra("使用單一簽入登入"), screen).blockers.any { it.contains("單一簽入") })
        assertTrue(Screens.inspectLogin(withExtra("請選擇身分別"), screen).blockers.any { it.contains("身分別") })
    }

    @Test fun missingSubmitIsBlocked() {
        val root = UiNode(children = listOf(
            UiNode(className = "android.widget.EditText", bounds = Bounds(0, 100, 500, 160)),
            UiNode(className = "android.widget.EditText", password = true, bounds = Bounds(0, 200, 500, 260)),
        ))
        val f = Screens.inspectLogin(root, screen)
        assertFalse(f.ok)
        assertTrue(f.blockers.contains("找不到登入按鈕"))
    }

    @Test fun newErrorIgnoresPreexistingHelpText() {
        val root = fixture("login")
        val before = Find.visibleLabels(root, screen).toSet()
        assertNull(Screens.newErrorLabel(root, screen, before))   // 「密碼錯誤 5 次將鎖定」原本就在
        val withErr = UiNode(children = listOf(root,
            UiNode(className = "android.widget.TextView", text = "帳號或密碼錯誤", bounds = Bounds(100, 1100, 900, 1150))))
        assertEquals("帳號或密碼錯誤", Screens.newErrorLabel(withErr, screen, before))
    }

    @Test fun loggedInCardEvidence() {
        val root = fixture("my")
        assertTrue(Screens.hasLoggedInCard(root, "屏東縣公共圖書館"))
        assertTrue(Screens.hasLoggedInCard(root, "嘉義縣公共圖書館"))  // 離屏也算（只讀）
        assertFalse(Screens.hasLoggedInCard(root, "臺中市立圖書館"))
    }

    @Test fun catalogNamesAreUnique() {
        val names = Libraries.ALL.map { it.name }
        assertEquals(names.size, names.toSet().size)
        assertEquals(25, names.size)
        assertTrue(Libraries.ALL.all { it.keyword.isNotBlank() })
    }

    @Test fun realTaichungOpenAthensLoginForm() {
        // 2026-12-25 平板實機臺中登入頁形狀（去識別化重建）
        val xml = """<hierarchy rotation="0">
<node class="android.widget.FrameLayout" text="" content-desc="" resource-id="android:id/content" bounds="[0,42][1200,1848]">
<node class="android.widget.TextView" text="臺中市立圖書館" content-desc="" resource-id="com.hyread.reader.v3:id/storeSSOLoginTitle" bounds="[482,42][717,128]"/>
<node class="android.widget.Button" text="X" content-desc="取消" resource-id="com.hyread.reader.v3:id/storeSSOLoginCloseBtn" clickable="true" bounds="[1137,42][1200,125]"/>
<node class="android.webkit.WebView" text="" content-desc="" resource-id="" bounds="[0,128][1200,1848]">
<node class="android.widget.Image" text="" content-desc="臺中市立圖書館" bounds="[342,567][858,668]"/>
<node class="android.widget.Image" text="" content-desc="OpenAthens Login" bounds="[429,674][771,786]"/>
<node class="android.widget.EditText" text="" clickable="true" bounds="[307,842][892,947]"/>
<node class="android.widget.EditText" text="" password="true" clickable="true" bounds="[307,945][892,1049]"/>
<node class="android.widget.Button" text="登入 SIGN IN" clickable="true" bounds="[306,1113][894,1205]"/>
<node class="android.view.View" text="" content-desc="忘記密碼" clickable="true" bounds="[553,1251][645,1286]"/>
</node></node></hierarchy>"""
        val root = UiXml.parse(xml)
        val scr = Bounds(0, 0, 1200, 1920)
        assertEquals(Screen.LOGIN, Screens.classify(root, scr))
        val f = Screens.inspectLogin(root, scr)
        assertTrue(f.blockers.toString(), f.ok)
        assertEquals("登入 SIGN IN", f.submit!!.text)
    }

    @Test fun realHyReadNativeLoginDialogTaipei() {
        // 2026-12-25 平板實機臺北登入框（去識別化重建）：loading 骨架＋帳號／密碼／預約通知＋登入勾選
        val xml = """<hierarchy rotation="0">
<node class="android.widget.RelativeLayout" resource-id="com.hyread.reader.v3:id/login_content_layout" bounds="[240,495][960,1395]">
<node class="android.webkit.WebView" bounds="[245,500][955,1390]">
<node class="android.view.View" resource-id="hyread-login-loading" bounds="[245,500][955,1391]">
<node class="android.widget.EditText" clickable="true" bounds="[275,707][926,761]"/>
<node class="android.view.View" bounds="[275,827][926,878]"><node class="android.widget.EditText" clickable="true" bounds="[275,827][926,878]"/></node>
<node class="android.widget.EditText" clickable="true" bounds="[275,947][926,1001]"/>
</node>
<node class="android.view.View" resource-id="hyread-login-root" bounds="[245,500][955,1391]">
<node class="android.widget.TextView" text="臺北市立圖書館" bounds="[509,519][690,551]"/>
<node class="android.widget.Button" clickable="true" bounds="[881,500][948,566]"/>
<node class="android.widget.TextView" text="請登入臺北市立圖書館借閱證證號與密碼。密碼錯誤請洽館方。" bounds="[275,578][926,758]"/>
<node class="android.widget.TextView" text="帳號" bounds="[275,798][321,825]"/>
<node class="android.widget.EditText" clickable="true" bounds="[275,827][926,881]"/>
<node class="android.widget.TextView" text="密碼" bounds="[275,918][321,945]"/>
<node class="android.view.View" bounds="[275,947][926,998]">
<node class="android.widget.EditText" password="true" clickable="true" bounds="[275,947][926,998]"/>
<node class="android.widget.Button" content-desc="隱藏密碼" clickable="true" bounds="[882,947][920,998]"/>
</node>
<node class="android.widget.TextView" text="預約通知" bounds="[275,1038][366,1065]"/>
<node class="android.widget.EditText" clickable="true" bounds="[275,1067][926,1121]"/>
<node class="android.widget.Button" content-desc="登入勾選" clickable="true" bounds="[275,1151][311,1187]"/>
<node class="android.widget.Button" content-desc="HyRead電子書隱私權政策" clickable="true" bounds="[311,1151][890,1187]"/>
<node class="android.widget.Button" content-desc="登入" clickable="true" bounds="[501,1226][698,1286]"/>
</node></node></node></hierarchy>"""
        val root = UiXml.parse(xml)
        val scr = Bounds(0, 0, 1200, 1920)
        assertEquals(Screen.LOGIN, Screens.classify(root, scr))
        val f = Screens.inspectLogin(root, scr)
        assertTrue(f.blockers.toString(), f.ok)
        assertEquals(Bounds(275, 827, 926, 881), f.account!!.bounds)   // 「帳號」下方那欄，不是預約通知
        assertEquals("登入", f.submit!!.desc)
    }

    @Test fun tinyHoneypotFieldsAreIgnored() {
        // 2026-12-25 平板實機國資圖登入頁（去識別化重建）
        val xml = """<hierarchy rotation="0">
<node class="android.widget.FrameLayout" bounds="[0,42][1200,1848]">
<node class="android.widget.Button" text="X" content-desc="取消" resource-id="com.hyread.reader.v3:id/storeSSOLoginCloseBtn" clickable="true" bounds="[1137,42][1200,125]"/>
<node class="android.webkit.WebView" bounds="[0,128][1200,1848]">
<node class="android.widget.EditText" clickable="true" bounds="[0,128][6,134]"/>
<node class="android.widget.EditText" password="true" clickable="true" bounds="[0,128][6,134]"/>
<node class="android.view.View" text="登入帳號：" bounds="[240,410][399,479]"/>
<node class="android.widget.EditText" clickable="true" bounds="[408,416][951,471]"/>
<node class="android.view.View" text="登入密碼：" bounds="[240,476][399,546]"/>
<node class="android.widget.EditText" password="true" clickable="true" bounds="[408,485][951,539]"/>
<node class="android.widget.Button" text="登入" resource-id="loginBtn" clickable="true" bounds="[399,567][801,623]"/>
<node class="android.widget.TextView" text="其他登入方式" bounds="[81,797][1119,833]"/>
</node></node></hierarchy>"""
        val root = UiXml.parse(xml)
        val f = Screens.inspectLogin(root, Bounds(0, 0, 1200, 1920))
        assertTrue(f.blockers.toString(), f.ok)
        assertEquals(Bounds(408, 416, 951, 471), f.account!!.bounds)
        assertEquals(Bounds(408, 485, 951, 539), f.password!!.bounds)
    }
}
