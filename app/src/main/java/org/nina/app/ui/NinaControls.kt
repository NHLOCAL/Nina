package org.nina.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import org.nina.core.HebrewNormalizer

/** A single visible selection, usable by touch, keyboard and accessibility services. */
@Composable
fun NinaChoiceDialog(title: String, options: List<String>, selectedIndex: Int,
    onSelect: (Int) -> Unit, onDismiss: () -> Unit, optionDescriptions: List<String> = options) {
    var query by remember(title) { mutableStateOf("") }
    val matches = options.withIndex().filter { HebrewNormalizer.normalize(it.value).contains(HebrewNormalizer.normalize(query)) }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.padding(16.dp).widthIn(max = 480.dp).fillMaxWidth()
            .heightIn(max = (LocalConfiguration.current.screenHeightDp * .85f).dp),
            shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)) {
            Column {
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(title, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleMedium)
                    IconButton(onClick = onDismiss) { Icon(Icons.Outlined.Close, "סגירת $title", Modifier.size(20.dp)) }
                }
                if (options.size > 8) OutlinedTextField(query, { query = it }, singleLine = true,
                    leadingIcon = { Icon(Icons.Outlined.Search, null) }, placeholder = { Text("חיפוש ברשימה") },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 12.dp)
                        .semantics { contentDescription = "חיפוש ברשימה" })
                HorizontalDivider()
                LazyColumn(Modifier.weight(1f, fill = false).selectableGroup(), contentPadding = PaddingValues(8.dp)) {
                    itemsIndexed(matches, key = { _, item -> item.index }) { _, item ->
                        val chosen = item.index == selectedIndex
                        Surface(color = if (chosen) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                            shape = MaterialTheme.shapes.small, modifier = Modifier.fillMaxWidth()) {
                            Row(Modifier.fillMaxWidth().selectable(chosen, role = Role.RadioButton, onClick = { onSelect(item.index) })
                                .heightIn(min = 48.dp).padding(horizontal = 8.dp, vertical = 4.dp)
                                .semantics { contentDescription = optionDescriptions.getOrElse(item.index) { item.value } },
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                RadioButton(chosen, onClick = null)
                                Text(item.value, style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Normal, modifier = Modifier.weight(1f))
                            }
                        }
                    }
                    if (matches.isEmpty()) item { Text("לא נמצאו אפשרויות", Modifier.padding(24.dp), style = MaterialTheme.typography.bodyLarge) }
                }
            }
        }
    }
}

/** Discrete adjustments are easier to repeat accurately on E Ink than dragging a slider. */
@Composable
fun NinaStepper(title: String, value: String, onDecrease: () -> Unit, onIncrease: () -> Unit,
    canDecrease: Boolean = true, canIncrease: Boolean = true,
    decreaseDescription: String = "הקטנת $title", increaseDescription: String = "הגדלת $title") {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        val stacked = maxWidth < 300.dp || LocalDensity.current.fontScale >= 1.5f
        val controls: @Composable () -> Unit = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                IconButton(onClick = onDecrease, enabled = canDecrease, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Outlined.Remove, decreaseDescription, Modifier.size(20.dp))
                }
                Text(value, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.widthIn(min = 32.dp).semantics { stateDescription = "$title: $value" },
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                IconButton(onClick = onIncrease, enabled = canIncrease, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Outlined.Add, increaseDescription, Modifier.size(20.dp))
                }
            }
        }
        if (stacked) Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            controls()
        } else Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            controls()
        }
    }
}

/** A flat rail and rectangular handle with native drag, keyboard and accessibility behavior. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NinaSlider(value: Float, onValueChange: (Float) -> Unit, modifier: Modifier = Modifier,
    enabled: Boolean = true, valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0, onValueChangeFinished: (() -> Unit)? = null, marker: Float? = null) {
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val ink = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
    val rule = MaterialTheme.colorScheme.outline
    val markerInk = MaterialTheme.colorScheme.onSurfaceVariant
    val paper = MaterialTheme.colorScheme.surface
    Slider(value = value, onValueChange = onValueChange, modifier = modifier.heightIn(min = 48.dp),
        enabled = enabled, valueRange = valueRange, steps = steps, onValueChangeFinished = onValueChangeFinished,
        thumb = {
            Box(Modifier.width(14.dp).height(22.dp).background(ink, RoundedCornerShape(2.dp)),
                contentAlignment = Alignment.Center) {
                Box(Modifier.width(1.dp).height(10.dp).background(MaterialTheme.colorScheme.surface))
            }
        },
        track = { state ->
            Canvas(Modifier.fillMaxWidth().height(4.dp)) {
                val fraction = if (state.valueRange.endInclusive > state.valueRange.start)
                    ((state.value - state.valueRange.start) / (state.valueRange.endInclusive - state.valueRange.start)).coerceIn(0f, 1f) else 0f
                val start = Offset(if (rtl) size.width else 0f, center.y)
                val end = Offset(if (rtl) 0f else size.width, center.y)
                val selected = Offset(size.width * if (rtl) 1f - fraction else fraction, center.y)
                drawLine(rule, start, end, 4.dp.toPx(), StrokeCap.Butt)
                drawLine(ink, start, selected, 4.dp.toPx(), StrokeCap.Butt)
                // A gray tick with a paper edge stays legible on both the filled and empty rail.
                marker?.takeIf { state.valueRange.endInclusive > state.valueRange.start }?.let { point ->
                    val at = ((point - state.valueRange.start) / (state.valueRange.endInclusive - state.valueRange.start)).coerceIn(0f, 1f)
                    val x = size.width * if (rtl) 1f - at else at
                    val reach = 9.dp.toPx()
                    drawLine(paper, Offset(x, center.y - reach), Offset(x, center.y + reach), 4.dp.toPx(), StrokeCap.Butt)
                    drawLine(markerInk, Offset(x, center.y - reach), Offset(x, center.y + reach), 2.dp.toPx(), StrokeCap.Butt)
                }
            }
        })
}
