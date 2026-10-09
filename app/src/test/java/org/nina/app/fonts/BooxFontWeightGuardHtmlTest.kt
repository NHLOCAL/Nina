package org.nina.app.fonts

import org.junit.Assert.*
import org.junit.Test

class BooxFontWeightGuardHtmlTest {
    @Test fun guardPrecedesPublisherStylesAndPreservesEncodedPublicationBytes() {
        for (charset in listOf(Charsets.UTF_8, Charsets.UTF_16LE, Charsets.UTF_16BE, Charsets.ISO_8859_1)) {
            val html = "<html><HEAD lang=\"he\"><style>strong{font-weight:700}</style></HEAD><body>שלום Nina 123</body></html>"
            val bytes = html.toByteArray(charset)
            val modified = BooxFontWeightGuard.injectIntoHead(bytes).toString(charset)
            val start = modified.indexOf("<script type=\"text/javascript\">")
            val end = modified.indexOf("</script>", start) + "</script>".length
            assertTrue("Guard must run before publisher styles and body", start in 0 until modified.indexOf("<style>"))
            assertArrayEquals(bytes, modified.removeRange(start, end).toByteArray(charset))
            assertFalse("Normal reads must not run the instrumentation frame audit", modified.contains("ninaBooxFrameAudit"))
        }
    }

    @Test fun documentWithoutAHeadRemainsUntouched() {
        val bytes = "<p>שלום</p>".toByteArray()
        assertArrayEquals(bytes, BooxFontWeightGuard.injectIntoHead(bytes))
    }
}
