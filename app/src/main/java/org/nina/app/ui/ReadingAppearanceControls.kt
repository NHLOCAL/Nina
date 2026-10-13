package org.nina.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.nina.app.fonts.FontCatalog
import org.nina.core.ReaderSettings
import java.util.Locale
import kotlin.math.roundToInt

/** The same typography workbench appears in Settings and both reflowable readers. */
@Composable
fun ReadingAppearanceControls(settings: ReaderSettings, onChange: (ReaderSettings) -> Unit,
    modifier: Modifier = Modifier, showReadingMode: Boolean = true) {
    var fontsExpanded by rememberSaveable { mutableStateOf(false) }
    var layoutExpanded by rememberSaveable { mutableStateOf(false) }
    val font = FontCatalog.resolve(settings.fontFamily)
    val largeType = LocalDensity.current.fontScale >= 1.5f || settings.fontSizeSp > 32f
    val previewTextHeight = if (largeType) 108.dp else 72.dp
    Column(modifier.fillMaxWidth()) {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLowest, shape = MaterialTheme.shapes.small, border = BorderStroke(1.dp, Rule),
            modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(vertical = 12.dp, horizontal = 12.dp)) {
                Text("תצוגה מקדימה", style = MaterialTheme.typography.labelSmall, color = Quiet)
                Text("לכל ספר יש קצב משלו. עוד שורה, עוד מחשבה, ורגע של שקט בין העמודים.",
                    fontFamily = FontCatalog.composeFamily(font.id), fontSize = settings.fontSizeSp.sp,
                    lineHeight = (settings.fontSizeSp * settings.lineHeight).sp, fontWeight = FontWeight(settings.fontWeight.coerceIn(100, 900)),
                    textAlign = when (settings.alignment) { "center" -> TextAlign.Center; "justify" -> TextAlign.Justify; else -> TextAlign.Start },
                    maxLines = if (largeType) 1 else 2, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth().heightIn(max = previewTextHeight).clipToBounds().padding(top = 2.dp)
                        .padding(horizontal = settings.marginsDp.coerceIn(0, 60).dp))
            }
        }
        Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { fontsExpanded = !fontsExpanded }
            .heightIn(min = 48.dp).padding(vertical = 4.dp)
            .semantics { contentDescription = "גופן"; stateDescription = if (fontsExpanded) "בחירת גופן פתוחה" else font.label },
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Outlined.TextFields, null, Modifier.size(18.dp))
            Text("גופן קריאה", style = MaterialTheme.typography.bodyMedium)
            Text(font.label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
                color = Quiet, textAlign = TextAlign.End)
            Icon(if (fontsExpanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null, Modifier.size(18.dp))
        }
        if (fontsExpanded) Column(Modifier.fillMaxWidth().selectableGroup()) {
            FontCatalog.choices.forEach { choice ->
                val selected = choice.id == font.id
                Row(Modifier.fillMaxWidth().background(
                    if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent, MaterialTheme.shapes.small)
                    .selectable(selected, role = Role.RadioButton, onClick = {
                        onChange(settings.copy(fontFamily = choice.id)); fontsExpanded = false
                    }).heightIn(min = 48.dp).padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RadioButton(selected, onClick = null, modifier = Modifier.size(20.dp))
                    Text(choice.label, fontFamily = FontCatalog.composeFamily(choice.id), fontSize = 18.sp, lineHeight = 24.sp,
                        modifier = Modifier.weight(1f))
                }
            }
        }
        HorizontalDivider()
        NinaStepper("גודל גופן", settings.fontSizeSp.toInt().toString(),
            onDecrease = { onChange(settings.copy(fontSizeSp = (settings.fontSizeSp - 2).coerceAtLeast(12f))) },
            onIncrease = { onChange(settings.copy(fontSizeSp = (settings.fontSizeSp + 2).coerceAtMost(60f))) },
            canDecrease = settings.fontSizeSp > 12, canIncrease = settings.fontSizeSp < 60,
            decreaseDescription = "הקטנת הטקסט", increaseDescription = "הגדלת הטקסט")
        HorizontalDivider()
        Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { layoutExpanded = !layoutExpanded }
            .heightIn(min = 48.dp).padding(vertical = 4.dp).semantics { stateDescription = if (layoutExpanded) "מורחב" else "מכווץ" },
            verticalAlignment = Alignment.CenterVertically) {
            Text("עימוד ומרווחים", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Icon(if (layoutExpanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null, Modifier.size(18.dp))
        }
        if (layoutExpanded) {
            NinaStepper("משקל הטקסט", "${settings.fontWeight}",
                { onChange(settings.copy(fontWeight = (settings.fontWeight - 100).coerceAtLeast(100))) },
                { onChange(settings.copy(fontWeight = (settings.fontWeight + 100).coerceAtMost(900))) },
                canDecrease = settings.fontWeight > 100, canIncrease = settings.fontWeight < 900)
            NinaStepper("ריווח שורות", String.format(Locale.ROOT, "%.1f", settings.lineHeight),
                { onChange(settings.copy(lineHeight = (((settings.lineHeight * 10).roundToInt() - 1) / 10f).coerceAtLeast(1f))) },
                { onChange(settings.copy(lineHeight = (((settings.lineHeight * 10).roundToInt() + 1) / 10f).coerceAtMost(3f))) },
                canDecrease = settings.lineHeight > 1f, canIncrease = settings.lineHeight < 3f)
            NinaStepper("שוליים", settings.marginsDp.toString(),
                { onChange(settings.copy(marginsDp = (settings.marginsDp - 2).coerceAtLeast(0))) },
                { onChange(settings.copy(marginsDp = (settings.marginsDp + 2).coerceAtMost(60))) },
                canDecrease = settings.marginsDp > 0, canIncrease = settings.marginsDp < 60)
            Text("יישור הטקסט", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp))
            AppearanceOptions(listOf("לפי הכיוון", "מרכז", "יישור מלא"), listOf("start", "center", "justify").indexOf(settings.alignment)) {
                onChange(settings.copy(alignment = listOf("start", "center", "justify")[it]))
            }
            Spacer(Modifier.height(4.dp))
        }
        if (showReadingMode) {
            HorizontalDivider()
            Text("מצב הקריאה ב-EPUB", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp))
            AppearanceOptions(listOf("דפדוף", "גלילה רציפה"), if (settings.continuousScroll) 1 else 0) {
                onChange(settings.copy(continuousScroll = it == 1))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AppearanceOptions(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    FlowRow(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        options.forEachIndexed { index, label ->
            val active = selected == index
            Box(Modifier.heightIn(min = 48.dp).selectable(active, role = Role.RadioButton, onClick = { onSelect(index) }),
                contentAlignment = Alignment.Center) {
                Surface(color = if (active) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                    shape = MaterialTheme.shapes.small) {
                    Text(label, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (active) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

/** Numeric controls send relative steps, so queued taps accumulate against the latest settings. */
internal fun ReaderSettings.mergeReadingAppearanceChange(previous: ReaderSettings, next: ReaderSettings): ReaderSettings = copy(
    fontFamily = if (previous.fontFamily != next.fontFamily) next.fontFamily else fontFamily,
    fontSizeSp = appearanceStep(fontSizeSp, previous.fontSizeSp, next.fontSizeSp, 12f, 60f),
    fontWeight = appearanceStep(fontWeight.toFloat(), previous.fontWeight.toFloat(), next.fontWeight.toFloat(), 100f, 900f).roundToInt(),
    lineHeight = appearanceStep(lineHeight, previous.lineHeight, next.lineHeight, 1f, 3f),
    marginsDp = appearanceStep(marginsDp.toFloat(), previous.marginsDp.toFloat(), next.marginsDp.toFloat(), 0f, 60f).roundToInt(),
    alignment = if (previous.alignment != next.alignment) next.alignment else alignment,
    continuousScroll = if (previous.continuousScroll != next.continuousScroll) next.continuousScroll else continuousScroll,
)

private fun appearanceStep(current: Float, previous: Float, next: Float, minimum: Float, maximum: Float): Float =
    if (previous == next) current else (current + next - previous).coerceIn(
        minOf(minimum, previous, current), maxOf(maximum, previous, current))
