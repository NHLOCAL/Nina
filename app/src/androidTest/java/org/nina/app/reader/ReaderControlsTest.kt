package org.nina.app.reader

import android.content.res.Configuration
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BookmarkAdd
import androidx.compose.material.icons.outlined.FitScreen
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.WidthFull
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.nina.app.ui.NinaTheme

@RunWith(AndroidJUnit4::class)
class ReaderControlsTest {
    @get:Rule val compose = createComposeRule()

    @Test fun choiceRowsExposeRadioSelectionAndChangeOnlyTheChosenValue() {
        var selected by mutableIntStateOf(1)
        compose.setContent { NinaTheme { ReaderChoiceList(listOf("צר", "רגיל", "רחב"), selected, { selected = it }) } }
        val radio = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)
        compose.onNode(hasText("רגיל") and radio).assertIsSelected().assertHeightIsAtLeast(48.dp)
        compose.onNode(hasText("רחב") and radio).assertIsNotSelected().performClick()
        compose.onNode(hasText("רחב") and radio).assertIsSelected()
        compose.onNode(hasText("רגיל") and radio).assertIsNotSelected()
        compose.runOnIdle { assertEquals(2, selected) }
    }

    @Test fun activePdfToolReportsSelectionAndKeepsItsClickAction() {
        var active by mutableIntStateOf(0)
        compose.setContent { NinaTheme {
            ReaderToolRows(listOf(
                ReaderTool("התאמה לעמוד", Icons.Outlined.FitScreen, { active = 0 }, active = active == 0),
                ReaderTool("התאמה לרוחב", Icons.Outlined.WidthFull, { active = 1 }, active = active == 1),
            ))
        } }
        compose.onNodeWithContentDescription("התאמה לעמוד").assertIsSelected().assertHeightIsAtLeast(48.dp)
        compose.onNodeWithContentDescription("התאמה לרוחב").assertIsNotSelected().performClick()
        compose.onNodeWithContentDescription("התאמה לרוחב").assertIsSelected()
        compose.onNodeWithContentDescription("התאמה לעמוד").assertIsNotSelected()
        compose.runOnIdle { assertEquals(1, active) }
    }

    @Test fun stepperAndSliderShareTheSameBoundedValue() {
        var value by mutableFloatStateOf(12f)
        compose.setContent { NinaTheme {
            ReaderValueControl("גודל", value, 12f..16f, 3, { it.toInt().toString() }) { value = it }
        } }
        compose.onNodeWithContentDescription("הקטנת גודל").assertIsNotEnabled()
        compose.onNodeWithContentDescription("הגדלת גודל").performClick()
        compose.runOnIdle { assertEquals(13f, value, .001f) }
        compose.onNodeWithContentDescription("גודל").performSemanticsAction(SemanticsActions.SetProgress) { it(16f) }
        compose.onNodeWithContentDescription("הגדלת גודל").assertIsNotEnabled()
        compose.onNodeWithContentDescription("הקטנת גודל").performClick()
        compose.runOnIdle { assertEquals(15f, value, .001f) }
    }

    @Test fun previousLocationIsMarkedOnTheRailAndOffersReturn() {
        var returned = 0
        var previewed = -1
        var previous by mutableIntStateOf(3)
        compose.setContent { NinaTheme {
            ReaderJumpControl(current = 9, total = 20, label = "עמוד", onPreviewJump = { previewed = it }, onConfirmedJump = {},
                returnTo = previous, onReturn = { returned++ })
        } }
        val rail = compose.onNodeWithContentDescription("מיקום בספר")
        rail.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "עמוד 9 מתוך 20 · מיקום קודם: 3"))
        val action = rail.fetchSemanticsNode().config[SemanticsActions.CustomActions].single()
        assertEquals("חזרה למיקום הקודם", action.label)
        compose.runOnIdle { action.action() }
        compose.runOnIdle { assertEquals(1, returned) }
        // Releasing the rail on the tick returns exactly; elsewhere it is an ordinary jump.
        rail.performSemanticsAction(SemanticsActions.SetProgress) { it(3f) }
        compose.runOnIdle { assertEquals(2, returned); assertEquals(-1, previewed) }
        rail.performSemanticsAction(SemanticsActions.SetProgress) { it(15f) }
        compose.runOnIdle { assertEquals(2, returned); assertEquals(15, previewed) }
        // No marker when the previous location is the current one.
        compose.runOnIdle { previous = 9 }
        rail.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "עמוד 15 מתוך 20"))
        rail.assert(SemanticsMatcher.keyNotDefined(SemanticsActions.CustomActions))
    }

    @Test fun exactJumpRejectsOutOfRangeInputButAcceptsTheStartOfText() {
        var confirmed = -1
        compose.setContent { NinaTheme {
            ReaderJumpControl(current = 20, total = 100, label = "אחוז", onPreviewJump = {}, onConfirmedJump = { confirmed = it }, min = 0)
        } }
        val height = compose.onNodeWithTag("reader-location-control").fetchSemanticsNode().boundsInRoot.height
        val density = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext.resources.displayMetrics.density
        // A label row above a full-width rail; both keep 48 dp targets.
        assertTrue("The default position strip must remain compact", height <= 112 * density + 1)
        compose.onNodeWithContentDescription("מעבר לאחוז").assertDoesNotExist()
        compose.onNodeWithContentDescription("בחירת מיקום מדויק").performClick()
        compose.onNodeWithContentDescription("מעבר לאחוז").performTextReplacement("101")
        compose.onNodeWithContentDescription("מעבר למיקום שנבחר").assertIsNotEnabled()
        compose.runOnIdle { assertEquals(-1, confirmed) }
        compose.onNodeWithContentDescription("מעבר לאחוז").performTextReplacement("0")
        compose.onNodeWithContentDescription("מעבר למיקום שנבחר").assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(0, confirmed) }
    }

    @Test fun cancellingExactEntryDoesNotPreviewOrCommitTheDraft() {
        var confirmed = -1
        var previewed = -1
        compose.setContent { NinaTheme {
            ReaderJumpControl(current = 20, total = 100, label = "אחוז", onPreviewJump = { previewed = it },
                onConfirmedJump = { confirmed = it }, min = 0)
        } }
        compose.onNodeWithContentDescription("בחירת מיקום מדויק").performClick()
        compose.onNodeWithContentDescription("מעבר לאחוז").performTextReplacement("90")
        compose.runOnIdle { assertEquals(-1, confirmed); assertEquals(-1, previewed) }
        compose.onNodeWithContentDescription("ביטול המעבר").performClick()
        compose.onNodeWithContentDescription("מעבר לאחוז").assertDoesNotExist()
        compose.onNodeWithText("20% מהספר").assertIsDisplayed()
        compose.runOnIdle { assertEquals(-1, confirmed); assertEquals(-1, previewed) }
        compose.onNodeWithContentDescription("בחירת מיקום מדויק").performClick()
        compose.onNodeWithContentDescription("מעבר לאחוז").performTextReplacement("25")
        compose.onNodeWithContentDescription("מעבר לאחוז").performImeAction()
        compose.runOnIdle { assertEquals(25, confirmed); assertEquals(-1, previewed) }
    }

    @Test fun largeTextExactEntryShowsAllDigitsAndKeepsCancelAndImeCommitSeparate() {
        var confirmed = -1
        var previewed = -1
        compose.setContent {
            val configuration = Configuration(LocalConfiguration.current).apply { fontScale = 2f }
            val density = LocalDensity.current
            CompositionLocalProvider(LocalConfiguration provides configuration,
                LocalDensity provides Density(density.density, 2f)) {
                NinaTheme {
                    Column(Modifier.width(320.dp)) {
                        ReaderJumpControl(current = 12345, total = 54321, label = "מיקום",
                            onPreviewJump = { previewed = it }, onConfirmedJump = { confirmed = it })
                    }
                }
            }
        }
        compose.onNodeWithContentDescription("בחירת מיקום מדויק").performClick()
        compose.onNodeWithContentDescription("מעבר למיקום").performTextReplacement("23456")
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithContentDescription("מעבר למיקום").performSemanticsAction(SemanticsActions.GetTextLayoutResult) { action ->
            assertTrue("The numeric input must expose its rendered text layout", action(layouts))
        }
        val numericBounds = compose.onNodeWithTag("reader-location-number", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val layout = layouts.single()
        assertEquals("23456", layout.layoutInput.text.text)
        val digitsWidth = layout.getLineRight(0) - layout.getLineLeft(0)
        assertTrue("All five digits must fit the visible numeric input at 200% text", digitsWidth <= numericBounds.width + 1f)
        compose.onNodeWithText("/ 54321").assertIsDisplayed()
        listOf("מעבר למיקום שנבחר", "ביטול המעבר").forEach { description ->
            compose.onNodeWithContentDescription(description).assertIsDisplayed().assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        }
        compose.runOnIdle { assertEquals(-1, confirmed); assertEquals(-1, previewed) }
        compose.onNodeWithContentDescription("ביטול המעבר").performClick()
        compose.onNodeWithText("מיקום 12345 מתוך 54321").assertIsDisplayed()
        compose.runOnIdle { assertEquals(-1, confirmed); assertEquals(-1, previewed) }
        compose.onNodeWithContentDescription("בחירת מיקום מדויק").performClick()
        compose.onNodeWithContentDescription("מעבר למיקום").performTextReplacement("23456")
        compose.onNodeWithContentDescription("מעבר למיקום").performImeAction()
        compose.onNodeWithContentDescription("מעבר למיקום").assertDoesNotExist()
        compose.runOnIdle { assertEquals(23456, confirmed); assertEquals(-1, previewed) }
    }

    @Test fun largeTextReflowsToolsAndKeepsFontButtonsReachable() {
        compose.setContent {
            val configuration = Configuration(LocalConfiguration.current).apply { fontScale = 2f }
            val density = LocalDensity.current
            CompositionLocalProvider(LocalConfiguration provides configuration,
                LocalDensity provides Density(density.density, 2f)) {
                NinaTheme {
                    Column(Modifier.width(320.dp).verticalScroll(rememberScrollState())) {
                        ReaderActionBar(listOf(
                            ReaderTool("חיפוש", Icons.Outlined.Search, {}),
                            ReaderTool("הוספת סימנייה", Icons.Outlined.BookmarkAdd, {}),
                            ReaderTool("מראה הטקסט", Icons.Outlined.Search, {}),
                            ReaderTool("בקרי הקריאה", Icons.Outlined.Search, {}),
                        ))
                        ReaderTextAppearance("נוטו סריף עברי", 24, {}, {}, {})
                    }
                }
            }
        }
        listOf("חיפוש", "הוספת סימנייה", "מראה הטקסט", "בקרי הקריאה", "גופן", "הקטנת הטקסט", "הגדלת הטקסט").forEach { label ->
            compose.onNodeWithContentDescription(label).performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        }
    }
}
