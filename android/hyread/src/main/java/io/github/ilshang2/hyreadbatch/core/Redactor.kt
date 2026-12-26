package io.github.ilshang2.hyreadbatch.core

/**
 * 去識別化（紅線 2、8）：報告、畫面摘要、dump 一律經過這裡。
 * - 輸入欄（EditText）的內容一律遮蔽
 * - 憑證字串（記憶體中的帳號、密碼）出現在任何文字中都遮蔽
 * - 遮罩帳號樣式（例：A12****789、a1***）也遮蔽
 */
class Redactor(private val secrets: () -> List<String> = { emptyList() }) {
    /** 16 碼以上、同時含字母與數字的識別碼（例：HyRead 使用者 ID）。 */
    private val longId = Regex("""\b(?=[A-Za-z0-9]*\d)(?=[A-Za-z0-9]*[A-Za-z])[A-Za-z0-9]{16,}\b""")
    private val maskedLike = Regex("""[A-Za-z0-9]{0,6}[*＊●•]{2,}[A-Za-z0-9]{0,6}""")

    fun scrub(s: String): String {
        if (s.isEmpty()) return s
        var out = s
        for (sec in secrets().sortedByDescending { it.length }) if (sec.length >= 2) out = out.replace(sec, MASK, ignoreCase = true)
        out = maskedLike.replace(out, MASK)
        out = longId.replace(out, MASK)
        return out
    }

    fun nodeText(n: UiNode): String = if (n.isEditText && n.text.isNotEmpty()) INPUT_MASK else scrub(n.text)

    /** 畫面摘要：可見節點的 text／desc 列表（不含輸入內容），最多 max 筆。 */
    fun summary(root: UiNode?, screen: Bounds?, max: Int = 60): List<String> {
        if (root == null) return listOf("（讀不到 HyRead 視窗）")
        return Find.visible(root, screen)
            .flatMap { n -> sequenceOf(nodeText(n), scrub(n.desc)) }
            .map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(max).toList()
    }

    /** 節點形狀 dump（給使用者核對登入頁欄位用），去識別化。 */
    fun shapeDump(root: UiNode, screen: Bounds?): String = buildString {
        appendLine("# HyRead 節點形狀 dump（去識別化：輸入內容與帳號樣式已遮蔽）")
        appendLine("# 欄位：depth | class | text | desc | resource-id | password | clickable | enabled | visible | bounds")
        fun rec(n: UiNode, d: Int) {
            append("  ".repeat(d)).append(d).append(" | ")
            append(n.className.substringAfterLast('.')).append(" | ")
            append(nodeText(n)).append(" | ").append(scrub(n.desc)).append(" | ")
            append(n.resId.substringAfter(":id/")).append(" | ")
            append(n.password).append(" | ").append(n.clickable).append(" | ").append(n.enabled).append(" | ")
            append(n.isVisible(screen)).append(" | ")
            with(n.bounds) { append("[$left,$top][$right,$bottom]") }
            appendLine()
            n.children.forEach { rec(it, d + 1) }
        }
        rec(root, 0)
    }

    companion object {
        const val MASK = "«遮蔽»"
        const val INPUT_MASK = "«輸入內容已遮蔽»"
    }
}
