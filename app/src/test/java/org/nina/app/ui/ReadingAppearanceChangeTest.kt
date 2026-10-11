package org.nina.app.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import org.nina.core.ReaderSettings

class ReadingAppearanceChangeTest {
    @Test fun queuedTapsOnTheSameControlAccumulateAgainstTheLatestValue() {
        val displayed = ReaderSettings(fontSizeSp = 22f)
        val requested = displayed.copy(fontSizeSp = 24f)
        val afterFirst = displayed.mergeReadingAppearanceChange(displayed, requested)
        val afterSecond = afterFirst.mergeReadingAppearanceChange(displayed, requested)
        assertEquals(26f, afterSecond.fontSizeSp, .001f)
    }

    @Test fun queuedTapsStopAtTheBoundaryAndExtendedValuesCanBeReducedGradually() {
        val displayed = ReaderSettings(fontSizeSp = 58f)
        val requested = displayed.copy(fontSizeSp = 60f)
        val afterFirst = displayed.mergeReadingAppearanceChange(displayed, requested)
        assertEquals(60f, afterFirst.mergeReadingAppearanceChange(displayed, requested).fontSizeSp, .001f)
        val restored = ReaderSettings(fontSizeSp = 72f)
        assertEquals(70f, restored.mergeReadingAppearanceChange(restored, restored.copy(fontSizeSp = 70f)).fontSizeSp, .001f)
    }

    @Test fun changingAppearancePreservesSettingsUpdatedAfterThePanelWasDrawn() {
        val displayed = ReaderSettings()
        val current = displayed.copy(inactivityTimeoutMillis = 900_000, refreshEveryPages = 8,
            turnRightAdvances = true, syncAnnotations = true, contrast = 1.7f)

        val merged = current.mergeReadingAppearanceChange(displayed, displayed.copy(fontSizeSp = 26f))

        assertEquals(current.copy(fontSizeSp = 26f), merged)
    }

    @Test fun twoDifferentControlsKeepBothChangesFromTheSameDisplayedSettings() {
        val displayed = ReaderSettings(fontSizeSp = 54f, lineHeight = 2.8f, marginsDp = 2)
        val afterSize = displayed.mergeReadingAppearanceChange(displayed, displayed.copy(fontSizeSp = 56f))

        val afterMargins = afterSize.mergeReadingAppearanceChange(displayed, displayed.copy(marginsDp = 4))

        assertEquals(displayed.copy(fontSizeSp = 56f, marginsDp = 4), afterMargins)
    }

    @Test fun noChangePreservesExtendedValuesAndMoreRecentAppearanceEdits() {
        val displayed = ReaderSettings()
        val current = displayed.copy(fontSizeSp = 72f, lineHeight = 3.4f, marginsDp = 74,
            fontFamily = "heebo", fontWeight = 700, alignment = "center", continuousScroll = true)

        assertEquals(current, current.mergeReadingAppearanceChange(displayed, displayed))
    }
}
