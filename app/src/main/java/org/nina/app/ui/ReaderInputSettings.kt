package org.nina.app.ui

import android.content.SharedPreferences
import android.view.KeyEvent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.unit.dp
import org.nina.core.ReaderSettings

/** Shared device controls. The caller owns the settings snapshot and surrounding navigation. */
@Composable fun ReaderInputSettingsContent(
    preferences: SharedPreferences,
    settings: ReaderSettings,
    supportedModes: List<String>,
    onSettingsChange: (ReaderSettings) -> Unit,
    onEinkMode: (String) -> Boolean,
) {
    var preferenceRevision by remember(preferences) { mutableIntStateOf(0) }
    DisposableEffect(preferences) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> preferenceRevision++ }
        preferences.registerOnSharedPreferenceChangeListener(listener)
        onDispose { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    val edge = remember(preferences, preferenceRevision) { preferences.getInt("edge_percent", 25) }
    val mode = remember(preferences, preferenceRevision) { preferences.getString("eink_mode", null) }
    var editor by remember { mutableStateOf<String?>(null) }
    var keyMenu by remember { mutableStateOf<Int?>(null) }
    var modeMenu by remember { mutableStateOf(false) }
    var modeFailed by remember { mutableStateOf(false) }
    val keys = listOf("Page Down" to KeyEvent.KEYCODE_PAGE_DOWN, "Page Up" to KeyEvent.KEYCODE_PAGE_UP,
        "Volume Down" to KeyEvent.KEYCODE_VOLUME_DOWN, "Volume Up" to KeyEvent.KEYCODE_VOLUME_UP,
        "חץ ימינה" to KeyEvent.KEYCODE_DPAD_RIGHT, "חץ שמאלה" to KeyEvent.KEYCODE_DPAD_LEFT)
    val actions = listOf(null to "ברירת מחדל", "forward" to "קדימה", "backward" to "אחורה", "menu" to "תפריט", "none" to "ללא פעולה")

    Column(Modifier.fillMaxWidth()) {
        Text("הגדרות משותפות לקריאה במכשיר. כיוון של ספר מסוים ניתן לשנות בתפריט הספר.",
            style = MaterialTheme.typography.bodySmall, color = Quiet, modifier = Modifier.padding(bottom = 12.dp))
        InputSettingRow(Icons.Outlined.TouchApp, "רוחב אזורי ההקשה", "$edge% בכל צד · המרכז פותח את התפריט") {
            editor = if (editor == "edge") null else "edge"
        }
        if (editor == "edge") InputValueEditor("רוחב אזור בכל צד", edge.toFloat(), 10f..40f, 29,
            format = { "${it.toInt()}% בכל צד" }, onCancel = { editor = null }, onApply = {
                preferences.edit().putInt("edge_percent", it.toInt()).apply(); editor = null
            })
        InputSettingRow(Icons.Outlined.Keyboard, "מיפוי כפתורים", "מקשי דפדוף, עוצמת קול וחצים") {
            editor = if (editor == "keys") null else "keys"
        }
        if (editor == "keys") Column(Modifier.padding(start = 16.dp)) {
            Text("ברירת מחדל שומרת על המיפוי הקיים; החצים פועלים לפי כיוון הדפדוף בספר.", style = MaterialTheme.typography.bodySmall, color = Quiet)
            keys.forEach { (name, code) ->
                val action = remember(preferences, preferenceRevision, code) { preferences.getString("key_$code", null) }
                Box {
                    InputSettingRow(Icons.Outlined.KeyboardArrowDown, name, actions.firstOrNull { it.first == action }?.second ?: "ברירת מחדל") { keyMenu = code }
                    if (keyMenu == code) NinaChoiceDialog("פעולה בלחיצה על $name", actions.map { it.second },
                        actions.indexOfFirst { it.first == action }, onSelect = { index ->
                            val value = actions[index].first
                            preferences.edit().apply { if (value == null) remove("key_$code") else putString("key_$code", value) }.apply()
                            keyMenu = null
                        }, onDismiss = { keyMenu = null })
                }
            }
        }
        Box {
            InputSettingRow(Icons.Outlined.Contrast, "מצב רענון E Ink",
                if (supportedModes.isEmpty()) "רענון חומרה אינו זמין במכשיר זה; תצוגת Android תקנית פעילה" else mode ?: "ברירת המחדל של המכשיר",
                enabled = supportedModes.isNotEmpty()) { modeMenu = true }
            if (modeMenu && supportedModes.isNotEmpty()) NinaChoiceDialog("מצב רענון E Ink", supportedModes,
                supportedModes.indexOf(mode), onSelect = { index ->
                    val name = supportedModes[index]
                    val applied = onEinkMode(name)
                    if (applied) preferences.edit().putString("eink_mode", name).apply()
                    modeFailed = !applied
                    modeMenu = false
                }, onDismiss = { modeMenu = false })
        }
        if (modeFailed) Text("המכשיר לא אישר שינוי מצב רענון", style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(vertical = 8.dp))
        InputSettingRow(Icons.Outlined.Refresh, "רענון מלא אוטומטי",
            if (settings.refreshEveryPages == 0) "כבוי" else "כל ${settings.refreshEveryPages} עמודים") {
            editor = if (editor == "refresh") null else "refresh"
        }
        if (editor == "refresh") InputValueEditor("רענון מלא אוטומטי", settings.refreshEveryPages.toFloat(), 0f..100f, 99,
            format = { if (it.toInt() == 0) "כבוי" else "כל ${it.toInt()} עמודים" }, onCancel = { editor = null }, onApply = {
                onSettingsChange(settings.copy(refreshEveryPages = it.toInt())); editor = null
            })
        if (supportedModes.isEmpty()) Text("מרווח הרענון נשמר גם לשימוש בחומרת E Ink תומכת. במכשיר זה מתבצע עדכון Android רגיל.",
            style = MaterialTheme.typography.bodySmall, color = Quiet, modifier = Modifier.padding(vertical = 8.dp))
        Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("כיוון דפדוף כברירת מחדל", style = MaterialTheme.typography.titleMedium)
                Text("הקשה ימינה מקדמת עמוד; ניתן לשנות לכל ספר בנפרד", style = MaterialTheme.typography.bodySmall, color = Quiet)
            }
            Switch(settings.turnRightAdvances, { onSettingsChange(settings.copy(turnRightAdvances = it)) },
                modifier = Modifier.semantics { contentDescription = "הקשה ימינה מקדמת עמוד כברירת מחדל" })
        }
    }
}

@Composable private fun InputSettingRow(icon: ImageVector, title: String, subtitle: String, enabled: Boolean = true, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        .heightIn(min = 56.dp).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(20.dp), tint = if (enabled) Ink else Quiet)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Quiet)
        }
        if (enabled) Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = Quiet)
    }
    HorizontalDivider(color = Rule)
}

@Composable private fun InputValueEditor(title: String, initial: Float, range: ClosedFloatingPointRange<Float>, steps: Int,
    format: (Float) -> String, onCancel: () -> Unit, onApply: (Float) -> Unit) {
    var value by remember(title) { mutableFloatStateOf(initial) }
    Surface(Modifier.fillMaxWidth().padding(vertical = 4.dp), shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), color = MaterialTheme.colorScheme.surfaceContainerLow) {
      Column(Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
        NinaStepper("ערך", value.toInt().toString(),
            onDecrease = { value = (value - 1).coerceAtLeast(range.start) },
            onIncrease = { value = (value + 1).coerceAtMost(range.endInclusive) },
            canDecrease = value > range.start, canIncrease = value < range.endInclusive,
            decreaseDescription = "הקטנת $title", increaseDescription = "הגדלת $title")
        Text(format(value), style = MaterialTheme.typography.bodyMedium)
        NinaSlider(value, { value = it }, valueRange = range, steps = steps, modifier = Modifier.semantics { contentDescription = title })
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = onCancel, modifier = Modifier.heightIn(min = 48.dp)) { Text("ביטול השינוי") }
            TextButton(onClick = { onApply(value) }, modifier = Modifier.heightIn(min = 48.dp)) { Text("החלה") }
        }
      }
    }
}
