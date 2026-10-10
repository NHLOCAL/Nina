package org.nina.app.ui

import android.content.Context
import android.view.KeyEvent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.nina.core.ReaderSettings

@RunWith(AndroidJUnit4::class)
class ReaderInputSettingsContentTest {
    @get:Rule val compose = createComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val preferences get() = context.getSharedPreferences("nina-input-hierarchy-test", Context.MODE_PRIVATE)

    @Before fun prepare() { preferences.edit().clear().commit() }
    @After fun cleanUp() { context.deleteSharedPreferences("nina-input-hierarchy-test") }

    private fun content(modes: List<String> = emptyList(), onSettings: (ReaderSettings) -> Unit = {}, onEinkMode: (String) -> Boolean = { false }) {
        compose.setContent {
            NinaTheme {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    ReaderInputSettingsContent(preferences, ReaderSettings(), modes, onSettingsChange = onSettings, onEinkMode = onEinkMode)
                }
            }
        }
    }

    @Test fun widthChangesRequireApplyAndCancelPreservesInheritedDefault() {
        content()
        compose.onNodeWithText("רוחב אזורי ההקשה").performClick()
        compose.onNodeWithContentDescription("רוחב אזור בכל צד").performSemanticsAction(SemanticsActions.SetProgress) { it(35f) }
        compose.onNodeWithText("ביטול השינוי").performClick()
        compose.runOnIdle { assertFalse(preferences.contains("edge_percent")) }
        compose.onNodeWithText("רוחב אזורי ההקשה").performClick()
        compose.onNodeWithContentDescription("רוחב אזור בכל צד").performSemanticsAction(SemanticsActions.SetProgress) { it(30f) }
        compose.onNodeWithText("החלה").performClick()
        compose.runOnIdle { assertEquals(30, preferences.getInt("edge_percent", 25)) }
    }

    @Test fun unsupportedHardwareModesAreDisabledAndDoNotWritePreferences() {
        var hardwareCalls = 0
        content { hardwareCalls++; true }
        compose.onNodeWithText("מצב רענון E Ink").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText("רענון חומרה אינו זמין במכשיר זה; תצוגת Android תקנית פעילה").assertExists()
        compose.runOnIdle {
            assertEquals(0, hardwareCalls)
            assertFalse(preferences.contains("eink_mode"))
        }
    }

    @Test fun failedHardwareModeDoesNotPersistTheRequestedMode() {
        var hardwareCalls = 0
        content(modes = listOf("GU"), onEinkMode = { hardwareCalls++; false })
        compose.onNodeWithText("מצב רענון E Ink").performScrollTo().performClick()
        compose.onNodeWithText("GU").performClick()
        compose.onNodeWithText("המכשיר לא אישר שינוי מצב רענון").assertExists()
        compose.runOnIdle {
            assertEquals(1, hardwareCalls)
            assertFalse(preferences.contains("eink_mode"))
        }
    }

    @Test fun keyMappingCanReturnToInheritedDefaultWithoutChangingOtherKeys() {
        val down = "key_${KeyEvent.KEYCODE_PAGE_DOWN}"
        val up = "key_${KeyEvent.KEYCODE_PAGE_UP}"
        preferences.edit().putString(down, "menu").putString(up, "backward").commit()
        content()
        compose.onNodeWithText("מיפוי כפתורים").performClick()
        compose.onNodeWithText("Page Down").performScrollTo().performClick()
        compose.onNode(hasText("ברירת מחדל") and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected)).performClick()
        compose.runOnIdle {
            assertFalse(preferences.contains(down))
            assertEquals("backward", preferences.getString(up, null))
        }
    }

    @Test fun refreshCancelDoesNotSaveAndApplyChangesOnlyRefreshInterval() {
        var saved: ReaderSettings? = null
        content(onSettings = { saved = it })
        compose.onNodeWithText("רענון מלא אוטומטי").performScrollTo().performClick()
        compose.onNodeWithContentDescription("רענון מלא אוטומטי").performSemanticsAction(SemanticsActions.SetProgress) { it(12f) }
        compose.onNodeWithText("ביטול השינוי").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(null, saved) }
        compose.onNodeWithText("רענון מלא אוטומטי").performScrollTo().performClick()
        compose.onNodeWithContentDescription("רענון מלא אוטומטי").performSemanticsAction(SemanticsActions.SetProgress) { it(12f) }
        compose.onNodeWithText("החלה").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(ReaderSettings(refreshEveryPages = 12), saved) }
    }
}
