package io.github.ilshang2.hyreadbatch.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToInt

/** Redactor.shapeDump 格式 → UiNode（依縮排深度掛父子；factor 為等比縮放倍率）。 */
object ShapeDump {
    private class Row(val depth: Int, val cols: List<String>) { val kids = ArrayList<Row>() }

    fun parse(text: String, factor: Float = 1f): UiNode {
        val top = ArrayList<Row>()
        val stack = ArrayList<Row>()
        for (line in text.lines()) {
            if (line.isBlank() || line.startsWith("#")) continue
            val c = line.trimStart().split(" | ")
            require(c.size == 10) { "欄數 ${c.size}：$line" }
            val r = Row(c[0].toInt(), c)
            while (stack.isNotEmpty() && stack.last().depth >= r.depth) stack.removeAt(stack.lastIndex)
            if (stack.isEmpty()) top += r else stack.last().kids += r
            stack += r
        }
        return UiNode(className = "hierarchy", children = top.map { build(it, factor) })
    }

    fun scale(b: Bounds, f: Float) = Bounds(
        (b.left * f).roundToInt(), (b.top * f).roundToInt(), (b.right * f).roundToInt(), (b.bottom * f).roundToInt())

    private fun build(r: Row, f: Float): UiNode = UiNode(
        className = r.cols[1], text = r.cols[2], desc = r.cols[3], resId = r.cols[4],
        bounds = scale(Bounds.parse(r.cols[9]), f),
        password = r.cols[5] == "true", clickable = r.cols[6] == "true", enabled = r.cols[7] == "true",
        editable = r.cols[1].endsWith("EditText"),
        children = r.kids.map { build(it, f) },
    )
}

/**
 * 2026-12-26 平板實機（1200×1920、240dpi）20 館登入頁的回歸測試。
 * fixtures/login_real 是去識別化的節點形狀，只有版面與館方公開說明。
 */
class RealLoginPagesTest {
    private val screen = Bounds(0, 0, 1200, 1920)
    private val baseDensity = 1.5f

    private class Expect(val account: Bounds, val password: Bounds, val submit: Bounds, val consent: Bounds?)

    /** HyRead 原生登入框：版面相同，只因說明文字行數不同而整段上下移；top＝帳號欄上緣。 */
    private fun native(top: Int) = Expect(
        Bounds(275, top, 926, top + 54), Bounds(275, top + 120, 926, top + 171),
        Bounds(501, top + 399, 698, top + 459), Bounds(275, top + 324, 311, top + 360))

    private val expected = mapOf(
        "nantou" to native(623), "lienchiang" to native(623), "yunlin" to native(623),
        "yilan" to native(677), "hsinchu_county" to native(677), "taitung" to native(677), "kaohsiung" to native(677),
        "chiayi_city" to native(707), "hsinchu_city" to native(707), "taoyuan" to native(707),
        "hualien" to native(707), "miaoli" to native(707),
        "changhua" to native(737), "newtaipei" to native(767), "ntl" to native(797),
        "keelung" to native(827), "taipei" to native(827),
        "taichung" to Expect(Bounds(307, 842, 892, 947), Bounds(307, 945, 892, 1049), Bounds(306, 1113, 894, 1205), null),
        "nlpi" to Expect(Bounds(408, 416, 951, 471), Bounds(408, 485, 951, 539), Bounds(399, 567, 801, 623), null),
    )

    private fun load(id: String) =
        javaClass.getResource("/fixtures/login_real/$id.txt")!!.readText(Charsets.UTF_8)

    private fun check(id: String, density: Float) {
        val f = density / baseDensity
        val root = ShapeDump.parse(load(id), f)
        val scr = ShapeDump.scale(screen, f)
        val tag = "$id@$density"
        assertEquals(tag, Screen.LOGIN, Screens.classify(root, scr))
        val form = Screens.inspectLogin(root, scr, density)
        val e = expected.getValue(id)
        assertTrue("$tag ${form.blockers}", form.ok)
        assertEquals("$tag 帳號", ShapeDump.scale(e.account, f), form.account!!.bounds)
        assertEquals("$tag 密碼", ShapeDump.scale(e.password, f), form.password!!.bounds)
        assertTrue("$tag 密碼欄屬性", form.password!!.password && !form.account!!.password)
        assertEquals("$tag 送出", ShapeDump.scale(e.submit, f), form.submit!!.bounds)
        if (e.consent == null) assertNull("$tag 不該有同意勾選", form.consent)
        else assertEquals("$tag 同意勾選", ShapeDump.scale(e.consent, f), form.consent?.bounds)
    }

    @Test fun dumpParserKeepsHierarchy() {
        val pw = ShapeDump.parse(load("changhua")).walk().first { it.password }
        assertEquals("View", pw.parent!!.className)
        assertNotNull(generateSequence(pw) { it.parent }.firstOrNull { it.resId == "hyread-login-root" })
        assertNull(generateSequence(pw) { it.parent }.firstOrNull { it.resId.contains("loading") })
    }

    /** 填帳密前核對用的館名：每份實機登入頁都要剛好對到一間、而且各不相同。 */
    @Test fun everyRealLoginPageShowsItsOwnLibraryName() {
        val names = (expected.keys + "ncl").map { id ->
            val t = Screens.loginTitle(ShapeDump.parse(load(id)), screen)
            val m = Libraries.ALL.filter { LibName.same(it.name, t ?: "") }
            assertEquals("$id 讀到「$t」", 1, m.size)
            m[0].name
        }
        assertEquals(names.size, names.toSet().size)
    }

    @Test fun everyRealLoginPageIsRecognized() = expected.keys.forEach { check(it, baseDensity) }

    @Test fun recognitionIsIndependentOfScreenDensity() =
        expected.keys.forEach { id -> listOf(1f, 1.5f, 2f, 3f).forEach { check(id, it) } }

    @Test fun nationalCentralLibraryCaptchaAlwaysBlocks() = listOf(1f, 1.5f, 2f, 3f).forEach { d ->
        val f = d / baseDensity
        val root = ShapeDump.parse(load("ncl"), f)
        val scr = ShapeDump.scale(screen, f)
        assertEquals(Screen.LOGIN, Screens.classify(root, scr))
        val form = Screens.inspectLogin(root, scr, d)
        assertFalse(form.ok)
        assertTrue(form.blockers.toString(), form.blockers.any { it.contains("驗證碼") })
    }
}
