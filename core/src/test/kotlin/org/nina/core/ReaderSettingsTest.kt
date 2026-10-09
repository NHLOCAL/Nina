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
}
