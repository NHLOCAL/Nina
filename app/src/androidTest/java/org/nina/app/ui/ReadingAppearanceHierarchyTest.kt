package org.nina.app.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.nina.core.ReaderSettings

@RunWith(AndroidJUnit4::class)
class ReadingAppearanceHierarchyTest {
    @get:Rule val compose = createComposeRule()

    @Test fun appearanceSeparatesMeasurementAndPreservesExtendedReaderValues() {
        val original = ReaderSettings(fontSizeSp = 54f, lineHeight = 2.8f, marginsDp = 2, alignment = "center", inactivityTimeoutMillis = 900_000, turnRightAdvances = true, contrast = 1.7f)
        var saved: ReaderSettings? = null
        compose.setContent { NinaTheme { ReaderPreferences(original, onDismiss = {}, onSave = { saved = it }) } }
        compose.onNodeWithText("מראה משותף לספרי EPUB, TXT ו-DOCX").assertIsDisplayed()
        compose.onNodeWithText("עצירת מדידה ללא פעילות", substring = true).assertDoesNotExist()
        compose.onNodeWithText("הקשה ימינה מקדמת עמוד").assertDoesNotExist()
        compose.onNodeWithText("שמירה").performClick()
        compose.runOnIdle { assertEquals(original, saved) }
    }

    @Test fun propertyCancelAndRepeatedApplyReturnToAppearanceWithoutSavingEarly() {
        val original = ReaderSettings()
        var saved: ReaderSettings? = null
        compose.setContent { NinaTheme { ReaderPreferences(original, onDismiss = {}, onSave = { saved = it }) } }
        compose.onNodeWithText("גודל גופן").performClick()
        compose.onNodeWithContentDescription("גודל גופן").performSemanticsAction(SemanticsActions.SetProgress) { it(32f) }
        compose.onNodeWithText("ביטול וחזרה").performClick()
        compose.onNodeWithText("מראה הקריאה").assertIsDisplayed()
        compose.onNodeWithText("${original.fontSizeSp.toInt()} sp").assertExists()
        compose.onNodeWithText("גודל גופן").performClick()
        compose.onNodeWithContentDescription("גודל גופן").performSemanticsAction(SemanticsActions.SetProgress) { it(32f) }
        compose.onNodeWithText("החלה").performClick()
        compose.runOnIdle { assertEquals(null, saved) }
        compose.onNodeWithText("שוליים").performScrollTo().performClick()
        compose.onNodeWithContentDescription("שוליים").performSemanticsAction(SemanticsActions.SetProgress) { it(10f) }
        compose.onNodeWithText("החלה").performClick()
        compose.onNodeWithText("שמירה").performClick()
        compose.runOnIdle { assertEquals(original.copy(fontSizeSp = 32f, marginsDp = 10), saved) }
    }
}
