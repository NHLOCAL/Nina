package org.nina.core

import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class ReaderSettingsTest {
    @Test fun `new and missing preferences default to Hebrew page progression`() {
        assertFalse("The right edge returns to the previous page", ReaderSettings().turnRightAdvances)
        assertFalse(Json.decodeFromString<ReaderSettings>("{}").turnRightAdvances)
    }

    @Test fun `explicit page direction remains available and survives restore`() {
        for (rightAdvances in listOf(true, false)) {
            val settings = ReaderSettings(turnRightAdvances = rightAdvances)
            assertEquals(rightAdvances, Json.decodeFromString<ReaderSettings>(Json.encodeToString(settings)).turnRightAdvances)
        }
    }

    @Test fun `new and older settings keep regular text independent of PDF contrast`() {
        assertEquals(400, ReaderSettings(contrast = 2f).fontWeight)
        val older = Json.decodeFromString<ReaderSettings>("""{"contrast":2.0,"fontFamily":"heebo"}""")
        assertEquals(400, older.fontWeight)
        assertEquals(2f, older.contrast, 0f)
    }

    @Test fun `selected text weight survives font changes and restore without changing PDF contrast`() {
        val changed = ReaderSettings(fontFamily = "heebo", fontWeight = 700, contrast = 2f)
            .copy(fontFamily = "frank-ruhl-libre")
        val restored = Json.decodeFromString<ReaderSettings>(Json.encodeToString(changed))
        assertEquals("frank-ruhl-libre", restored.fontFamily)
        assertEquals(700, restored.fontWeight)
        assertEquals(2f, restored.contrast, 0f)
        assertEquals(700, restored.copy(contrast = 1.5f).fontWeight)
    }
}
