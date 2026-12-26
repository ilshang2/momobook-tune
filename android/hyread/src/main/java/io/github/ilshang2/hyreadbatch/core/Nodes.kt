package io.github.ilshang2.hyreadbatch.core

import org.w3c.dom.Element
import java.io.InputStream
import javax.xml.parsers.DocumentBuilderFactory

/** 螢幕座標矩形，對應 uiautomator 的 bounds="[l,t][r,b]"。 */
data class Bounds(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width get() = right - left
    val height get() = bottom - top
    val centerX get() = (left + right) / 2
    val centerY get() = (top + bottom) / 2

    /** 可見：寬高 > 0，且（給了螢幕範圍時）中心點落在螢幕內。WebView 離屏列高度為 0。 */
    fun isVisibleOn(screen: Bounds?): Boolean {
        if (width <= 0 || height <= 0) return false
        if (screen == null) return true
        return centerX in screen.left until screen.right && centerY in screen.top until screen.bottom
    }

    companion object {
        val EMPTY = Bounds(0, 0, 0, 0)
        private val RE = Regex("""\[(-?\d+),(-?\d+)]\[(-?\d+),(-?\d+)]""")
        fun parse(s: String?): Bounds {
            val m = s?.let { RE.find(it) } ?: return EMPTY
            val (l, t, r, b) = m.destructured
            return Bounds(l.toInt(), t.toInt(), r.toInt(), b.toInt())
        }
    }
}

/**
 * 節點樹快照。Android 端由 AccessibilityNodeInfo 轉來（ref 指向原節點，用來執行動作），
 * 測試端由 uiautomator XML 解析而來（ref = null）。
 */
class UiNode(
    val className: String = "",
    text: String = "",
    desc: String = "",
    val resId: String = "",
    val bounds: Bounds = Bounds.EMPTY,
    val clickable: Boolean = false,
    val enabled: Boolean = true,
    val password: Boolean = false,
    val editable: Boolean = false,
    val children: List<UiNode> = emptyList(),
    val ref: Any? = null,
) {
    val text: String = text.trim()
    val desc: String = desc.trim()

    var parent: UiNode? = null
        private set

    init {
        children.forEach { it.parent = this }
    }

    val isEditText get() = editable || className.endsWith("EditText")
    val isButton get() = className.endsWith("Button")

    /** text 與 desc 擇一（desc 優先，WebView 常把文字放在 content-desc）。 */
    val label get() = desc.ifEmpty { text }

    fun walk(): Sequence<UiNode> = sequence {
        yield(this@UiNode)
        for (c in children) yieldAll(c.walk())
    }

    fun isVisible(screen: Bounds?) = bounds.isVisibleOn(screen)

    override fun toString() = "UiNode($className text='$text' desc='$desc' id='$resId' $bounds)"
}

/** uiautomator dump XML → UiNode。用於單元測試 fixture 與離線分析。 */
object UiXml {
    fun parse(input: InputStream): UiNode {
        val f = DocumentBuilderFactory.newInstance()
        f.isNamespaceAware = false
        runCatching { f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
        val doc = f.newDocumentBuilder().parse(input)
        val top = doc.documentElement
        val kids = childElements(top).filter { it.tagName == "node" }.map { toNode(it) }
        // <hierarchy> 本身當作虛擬根
        return UiNode(className = "hierarchy", children = kids)
    }

    fun parse(xml: String): UiNode = parse(xml.byteInputStream(Charsets.UTF_8))

    private fun childElements(e: Element): List<Element> {
        val out = ArrayList<Element>()
        val nl = e.childNodes
        for (i in 0 until nl.length) (nl.item(i) as? Element)?.let { out += it }
        return out
    }

    private fun toNode(e: Element): UiNode {
        fun a(n: String) = e.getAttribute(n) ?: ""
        val kids = childElements(e).filter { it.tagName == "node" }.map { toNode(it) }
        val cls = a("class")
        return UiNode(
            className = cls,
            text = a("text"),
            desc = a("content-desc"),
            resId = a("resource-id"),
            bounds = Bounds.parse(a("bounds")),
            clickable = a("clickable") == "true",
            enabled = a("enabled") != "false",
            password = a("password") == "true",
            editable = cls.endsWith("EditText"),
            children = kids,
        )
    }
}

/** 定位工具：resource-id 優先，其次 text／content-desc；一律可過濾可見節點。 */
object Find {
    fun byId(root: UiNode, id: String): List<UiNode> =
        root.walk().filter { it.resId == id || it.resId.endsWith(":id/$id") }.toList()

    fun visibleById(root: UiNode, id: String, screen: Bounds?) =
        byId(root, id).firstOrNull { it.isVisible(screen) }

    fun visible(root: UiNode, screen: Bounds?): Sequence<UiNode> =
        root.walk().filter { it.isVisible(screen) }

    fun visibleByDesc(root: UiNode, desc: String, screen: Bounds?) =
        visible(root, screen).filter { it.desc == desc }.toList()

    fun visibleByText(root: UiNode, text: String, screen: Bounds?) =
        visible(root, screen).filter { it.text == text }.toList()

    fun visibleByLabel(root: UiNode, label: String, screen: Bounds?) =
        visible(root, screen).filter { it.text == label || it.desc == label }.toList()

    fun visibleLabels(root: UiNode, screen: Bounds?): List<String> =
        visible(root, screen).flatMap { sequenceOf(it.text, it.desc) }
            .map { it.trim() }.filter { it.isNotEmpty() }.distinct().toList()

    fun visibleEditTexts(root: UiNode, screen: Bounds?) =
        visible(root, screen).filter { it.isEditText }.toList()
}

/** 館名比對：先完全一致；不一致時只容許「台／臺」互換（整串仍須一致）。 */
object LibName {
    fun norm(s: String) = s.trim().replace('台', '臺')
    fun same(a: String, b: String) = a == b || norm(a) == norm(b)

    private val ADDED_SUFFIX = Regex("""\s*已加入$""")

    data class Row(val node: UiNode, val alreadyAdded: Boolean)

    /**
     * 新增圖書館對話框中的館別列：content-desc = 館名，或「館名 已加入」。
     * 只回傳可見列（WebView 虛擬清單的離屏列高度為 0，要排除）。
     */
    fun findRow(root: UiNode, name: String, screen: Bounds?): Row? {
        val rows = Find.visible(root, screen).filter { it.desc.isNotEmpty() }
        for (n in rows) {
            val d = n.desc.trim()
            if (ADDED_SUFFIX.containsMatchIn(d)) {
                if (same(d.replace(ADDED_SUFFIX, ""), name)) return Row(n, true)
            } else if (same(d, name)) return Row(n, false)
        }
        return null
    }

    /** 同名但不可見（離屏）的列：用來在錯誤報告中說明「有找到但不在可視範圍」。 */
    fun hasOffscreenRow(root: UiNode, name: String, screen: Bounds?): Boolean =
        root.walk().any { !it.isVisible(screen) && same(it.desc.replace(ADDED_SUFFIX, ""), name) }
}
