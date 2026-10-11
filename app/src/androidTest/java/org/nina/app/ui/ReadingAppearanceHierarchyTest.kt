package org.nina.app.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.nina.core.ReaderSettings

@RunWith(AndroidJUnit4::class)
class ReadingAppearanceHierarchyTest {
    @get:Rule val compose = createComposeRule()

    @Test fun appearanceSeparatesMeasurementAndPreservesExtendedReaderValues() {
        val original = ReaderSettings(fontSizeSp = 72f, lineHeight = 3.4f, marginsDp = 74, alignment = "center", inactivityTimeoutMillis = 900_000, turnRightAdvances = true, contrast = 1.7f)
        var saved: ReaderSettings? = null
        compose.setContent { NinaTheme { ReaderPreferences(original, onDismiss = {}, onSave = { saved = it }) } }
        compose.onNodeWithText("מראה משותף לספרי EPUB, TXT ו-DOCX").assertIsDisplayed()
        compose.onNodeWithText("עצירת מדידה ללא פעילות", substring = true).assertDoesNotExist()
        compose.onNodeWithText("הקשה ימינה מקדמת עמוד").assertDoesNotExist()
        compose.onNodeWithText("שמירה").performClick()
        compose.runOnIdle { assertEquals(original, saved) }
    }

    @Test fun inlineControlsKeepChangesInOnePlaceAndSaveOnlyWhenConfirmed() {
        val original = ReaderSettings()
        var saved: ReaderSettings? = null
        compose.setContent { NinaTheme { ReaderPreferences(original, onDismiss = {}, onSave = { saved = it }) } }
        compose.onNodeWithContentDescription("הגדלת הטקסט").performScrollTo().performClick()
        compose.onNodeWithContentDescription("הגדלת הטקסט").performClick()
        compose.onNodeWithText("עימוד ומרווחים").performScrollTo().performClick()
        compose.onNodeWithContentDescription("הקטנת שוליים").performScrollTo().performClick()
        compose.onNodeWithText("מראה הקריאה").assertIsDisplayed()
        compose.onNodeWithText("החלה").assertDoesNotExist()
        compose.runOnIdle { assertNull(saved) }
        compose.onNodeWithText("שמירה").performClick()
        compose.runOnIdle { assertEquals(original.copy(fontSizeSp = 26f, marginsDp = 18), saved) }
    }

    @Test fun cancelDiscardsInlineChangesWhenAppearanceIsOpenedAgain() {
        val original = ReaderSettings()
        var visible by mutableStateOf(true)
        var saved: ReaderSettings? = null
        compose.setContent { NinaTheme {
            if (visible) ReaderPreferences(original, onDismiss = { visible = false }, onSave = { saved = it })
        } }
        compose.onNodeWithContentDescription("הגדלת הטקסט").performScrollTo().performClick()
        compose.onNodeWithText("ביטול").performClick()
        compose.runOnIdle { assertNull(saved); visible = true }
        compose.onNodeWithText(original.fontSizeSp.toInt().toString()).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("שמירה").performClick()
        compose.runOnIdle { assertEquals(original, saved) }
    }
}
