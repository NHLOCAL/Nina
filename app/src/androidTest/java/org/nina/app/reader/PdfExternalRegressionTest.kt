package org.nina.app.reader

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeNotNull
import org.junit.Test
import org.junit.runner.RunWith

/** Supply -e pdfPath <app-readable PDF path> and optionally -e textPageIndex <zero-based page>. */
@RunWith(AndroidJUnit4::class)
class PdfExternalRegressionTest {
    @Test fun suppliedPdfExposesSearchableHebrewAndSelectionBoxes() = runBlocking {
        val arguments = InstrumentationRegistry.getArguments()
        val path = arguments.getString("pdfPath")
        assumeNotNull("Supply a local PDF through the pdfPath instrumentation argument", path)
        val file = File(path!!)
        assertTrue("The supplied PDF must be readable by the app", file.isFile && file.canRead())
        val pageIndex = arguments.getString("textPageIndex")?.toInt() ?: 2
        assertTrue("Text page index must be nonnegative", pageIndex >= 0)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val engine = PdfiumEngine(context)
        try {
            engine.open(Uri.fromFile(file).toString())
            assertTrue("The supplied PDF must contain the requested page", engine.pageCount > pageIndex)
            val page = engine.render(pageIndex, 800, 1f)
            try {
                val hebrew = page.text.count { it in '\u0590'..'\u05ff' }
                println("External PDF: pages=${engine.pageCount}, pageIndex=$pageIndex, chars=${page.text.length}, Hebrew=$hebrew, glyphs=${page.glyphs.size}")
                assertTrue("Native text must contain Hebrew characters", hebrew > 0)
                assertTrue("Native selection boxes must be available", page.glyphs.isNotEmpty())
                val word = Regex("[א-ת]+").find(page.text)?.value
                assertNotNull("Native text must contain a Hebrew word", word)
                assertTrue("Native search must find extracted Hebrew on the requested page",
                    engine.search(word!!, true).any { it.page == pageIndex })
            } finally { page.bitmap.recycle() }
        } finally { engine.close() }
    }
}
