package io.github.ilshang2.hyreadbatch.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RedactorTest {
    private val screen = Bounds(0, 0, 1264, 1680)
    private val r = Redactor { listOf("reader01", "s3cret-pw") }

    @Test fun scrubsCredentials() {
        val s = r.scrub("帳號 reader01 密碼 s3cret-pw")
        assertFalse(s.contains("reader01")); assertFalse(s.contains("s3cret-pw"))
        assertTrue(s.contains(Redactor.MASK))
    }

    @Test fun scrubsMaskedAccountPattern() {
        assertEquals("讀者 ${Redactor.MASK} 您好", r.scrub("讀者 A12****789 您好"))
        assertEquals(Redactor.MASK, r.scrub("ab●●●●"))
    }

    @Test fun leavesNormalTextAlone() = assertEquals("臺中市立圖書館", r.scrub("臺中市立圖書館"))

    @Test fun editTextContentIsMasked() {
        val n = UiNode(className = "android.widget.EditText", text = "whatever", bounds = Bounds(0, 0, 10, 10))
        assertEquals(Redactor.INPUT_MASK, r.nodeText(n))
        assertEquals("", r.nodeText(UiNode(className = "android.widget.EditText")))
    }

    @Test fun summaryAndDumpContainNoSecrets() {
        val root = UiNode(children = listOf(
            UiNode(className = "android.widget.TextView", text = "已登入：reader01", bounds = Bounds(0, 0, 500, 50)),
            UiNode(className = "android.widget.EditText", text = "reader01", bounds = Bounds(0, 60, 500, 110)),
            UiNode(className = "android.widget.TextView", desc = "B9***21", bounds = Bounds(0, 120, 500, 170)),
        ))
        val all = r.summary(root, screen).joinToString("\n") + r.shapeDump(root, screen)
        assertFalse(all.contains("reader01"))
        assertFalse(all.contains("B9***21"))
        assertTrue(all.contains(Redactor.INPUT_MASK))
    }

    @Test fun summaryOfNullRoot() = assertEquals(1, r.summary(null, screen).size)

    @Test fun masksLongHexUserId() {
        val out = Redactor().scrub("0123456789abcdef0123")
        assertEquals(Redactor.MASK, out)
        assertEquals("HyRead 書店/圖書館(9)", Redactor().scrub("HyRead 書店/圖書館(9)"))
    }
}
