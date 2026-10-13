package org.nina.app.reader

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material.icons.outlined.TextDecrease
import androidx.compose.material.icons.outlined.TextIncrease
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.nina.app.ui.NinaSlider
import kotlin.math.roundToInt

/** The visual controls stay quiet while the complete row remains a 48 dp touch target. */
@Composable
fun ReaderAction(label: String, icon: ImageVector, onClick: () -> Unit, subtitle: String? = null,
    enabled: Boolean = true, modifier: Modifier = Modifier, active: Boolean = false) {
    val foreground = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else .38f)
    Row(modifier.fillMaxWidth()
        .background(if (active) MaterialTheme.colorScheme.surfaceContainerLow else Color.Transparent)
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        .then(if (active) Modifier.semantics { selected = true } else Modifier)
        .heightIn(min = if (subtitle.isNullOrBlank()) 48.dp else 64.dp).padding(horizontal = 20.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(icon, null, Modifier.size(20.dp), tint = foreground)
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyMedium, color = foreground,
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium)
            subtitle?.takeIf { it.isNotBlank() }?.let {
                Text(it, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (enabled) 1f else .38f))
            }
        }
        if (active) Icon(Icons.Outlined.Check, null, Modifier.size(16.dp), tint = foreground)
    }
}

@Composable
fun ReaderQuickAction(label: String, icon: ImageVector, onClick: () -> Unit, modifier: Modifier = Modifier) {
    TextButton(onClick = onClick, modifier = modifier.heightIn(min = 48.dp),
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
        Icon(icon, null, Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}

data class ReaderTool(val label: String, val icon: ImageVector, val onClick: () -> Unit,
    val description: String = label, val enabled: Boolean = true, val active: Boolean = false)

/** One quiet frame groups related actions; separators replace competing button boxes. */
@Composable
fun ReaderToolRows(tools: List<ReaderTool>) {
    if (tools.isEmpty()) return
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        val columns = when {
            LocalConfiguration.current.fontScale >= 1.5f || maxWidth < 420.dp -> 1
            tools.size == 3 && maxWidth >= 560.dp -> 3
            else -> minOf(2, tools.size)
        }
        Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)) {
            Column {
                tools.chunked(columns).forEachIndexed { rowIndex, row ->
                    if (rowIndex > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                        row.forEachIndexed { index, tool ->
                            if (index > 0) VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            val foreground = MaterialTheme.colorScheme.onSurface.copy(alpha = if (tool.enabled) 1f else .38f)
                            Row(Modifier.weight(1f).fillMaxHeight()
                                .background(if (tool.active) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                                .clickable(enabled = tool.enabled, role = Role.Button, onClick = tool.onClick)
                                .semantics { contentDescription = tool.description; selected = tool.active }
                                .heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(tool.icon, null, Modifier.size(22.dp), tint = foreground)
                                Text(tool.label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (tool.active) FontWeight.SemiBold else FontWeight.Medium, color = foreground)
                                if (tool.active) Icon(Icons.Outlined.Check, null, Modifier.size(18.dp), tint = foreground)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** A thin position rail is always visible; exact entry is an explicit, staged action. */
@Composable
fun ReaderJumpControl(current: Int, total: Int, label: String, onPreviewJump: (Int) -> Unit,
    onConfirmedJump: (Int) -> Unit, enabled: Boolean = true, min: Int = 1) {
    val upper = total.coerceAtLeast(min)
    var position by remember(current, upper) { mutableIntStateOf(current.coerceIn(min, upper)) }
    var editing by remember { mutableStateOf(false) }
    var target by remember { mutableStateOf(TextFieldValue()) }
    val number = target.text.toIntOrNull()
    val valid = enabled && number != null && number in min..upper
    val focusRequester = remember { FocusRequester() }
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val location = if (label == "אחוז") "$position%" else "$label $position מתוך $upper"
    val leaveEditor = { editing = false; focus.clearFocus(); keyboard?.hide(); Unit }
    val confirm = { if (valid) { leaveEditor(); onConfirmedJump(number!!) }; Unit }
    LaunchedEffect(editing) { if (editing) focusRequester.requestFocus() }

    BoxWithConstraints(Modifier.fillMaxWidth().testTag("reader-location-control").padding(horizontal = 16.dp, vertical = 4.dp)) {
        if (editing) {
            val entry: @Composable RowScope.() -> Unit = {
                Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    BasicTextField(target, { target = it }, singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface, textAlign = TextAlign.Center),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.onSurface),
                        modifier = Modifier.weight(1f).focusRequester(focusRequester).semantics {
                            contentDescription = "מעבר ל$label"
                            if (!valid) stateDescription = "יש להזין מספר בין $min ל$upper"
                        },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Go),
                        keyboardActions = KeyboardActions(onGo = { confirm() }),
                        decorationBox = { input ->
                            Column {
                                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Box(Modifier.weight(1f).testTag("reader-location-number"), contentAlignment = Alignment.Center) { input() }
                                    Text(if (label == "אחוז") "%" else "/ $upper", style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                HorizontalDivider(color = if (valid) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurface,
                                    thickness = if (valid) 1.dp else 2.dp)
                            }
                        })
                }
            }
            val actions: @Composable RowScope.() -> Unit = {
                IconButton(onClick = confirm, enabled = valid, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Outlined.Check, "מעבר למיקום שנבחר", Modifier.size(20.dp))
                }
                IconButton(onClick = leaveEditor, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Outlined.Close, "ביטול המעבר", Modifier.size(20.dp))
                }
            }
            if ((LocalConfiguration.current.fontScale >= 1.5f && maxWidth < 480.dp) || maxWidth < 280.dp) Column {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp), content = entry)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, content = actions)
            } else Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                entry()
                actions()
            }
        } else {
            val openEditor = {
                val text = position.toString()
                target = TextFieldValue(text, selection = TextRange(0, text.length))
                editing = true
            }
            val positionLabel: @Composable () -> Unit = {
                Row(Modifier.heightIn(min = 48.dp).clickable(enabled = enabled, role = Role.Button, onClick = openEditor)
                    .semantics { contentDescription = "בחירת מיקום מדויק"; stateDescription = location }
                    .padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(location, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
                    Icon(Icons.Outlined.Edit, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            val rail: @Composable (Modifier) -> Unit = { modifier ->
                NinaSlider(value = position.toFloat(), onValueChange = { position = it.roundToInt() },
                    onValueChangeFinished = { if (enabled) onPreviewJump(position) }, enabled = enabled && upper > min,
                    valueRange = min.toFloat()..upper.coerceAtLeast(min + 1).toFloat(),
                    modifier = modifier.heightIn(min = 48.dp).semantics { contentDescription = "מיקום בספר"; stateDescription = location })
            }
            if (LocalConfiguration.current.fontScale >= 1.5f && maxWidth < 480.dp) Column {
                positionLabel()
                rail(Modifier.fillMaxWidth())
            } else Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                positionLabel()
                rail(Modifier.weight(1f))
            }
        }
    }
}

@Composable
fun ReaderTextAppearance(font: String, size: Int, chooseFont: () -> Unit, decrease: () -> Unit, increase: () -> Unit,
    enabled: Boolean = true) {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        val stacked = LocalConfiguration.current.fontScale >= 1.5f || maxWidth < 280.dp
        val fontButton: @Composable (Modifier) -> Unit = { modifier ->
            Row(modifier.heightIn(min = 48.dp).clickable(enabled = enabled, role = Role.Button, onClick = chooseFont)
                .semantics { contentDescription = "גופן" }.padding(end = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(font, style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else .38f))
                Icon(Icons.Outlined.ExpandMore, null, Modifier.size(16.dp))
            }
        }
        val sizeControls: @Composable () -> Unit = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = decrease, enabled = enabled && size > 12, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Outlined.TextDecrease, "הקטנת הטקסט", Modifier.size(20.dp))
                }
                Text(size.toString(), modifier = Modifier.widthIn(min = 24.dp).semantics {
                    contentDescription = "גודל הטקסט"; stateDescription = size.toString()
                }, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
                IconButton(onClick = increase, enabled = enabled && size < 60, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Outlined.TextIncrease, "הגדלת הטקסט", Modifier.size(20.dp))
                }
            }
        }
        if (stacked) Column {
            fontButton(Modifier.fillMaxWidth())
            sizeControls()
        } else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            fontButton(Modifier.weight(1f))
            sizeControls()
        }
    }
}

/** Font names themselves are the samples; selection uses a clear radio, not a large tile. */
@Composable
internal fun ReaderChoiceList(choices: List<String>, selected: Int, onChoice: (Int) -> Unit,
    fontFamily: ((Int) -> FontFamily)? = null) {
    Column(Modifier.fillMaxWidth().selectableGroup().padding(horizontal = 8.dp)) {
        choices.forEachIndexed { index, label ->
            val active = index == selected
            Row(Modifier.fillMaxWidth().selectable(selected = active, role = Role.RadioButton, onClick = { onChoice(index) })
                .heightIn(min = 48.dp).padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                RadioButton(selected = active, onClick = null, modifier = Modifier.size(20.dp))
                Text(label, modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurface,
                    fontFamily = fontFamily?.invoke(index), fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
                    style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

/** Exact increments and a fine rail share a compact editor without large button outlines. */
@Composable
internal fun ReaderValueControl(title: String, value: Float, range: ClosedFloatingPointRange<Float>, steps: Int,
    format: (Float) -> String, onValueChange: (Float) -> Unit) {
    val increment = if (steps > 0) (range.endInclusive - range.start) / (steps + 1) else (range.endInclusive - range.start) / 20f
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            IconButton(onClick = { onValueChange((value - increment).coerceAtLeast(range.start)) },
                enabled = value > range.start, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Outlined.Remove, "הקטנת $title", Modifier.size(20.dp))
            }
            Text(format(value), modifier = Modifier.weight(1f), textAlign = TextAlign.Center, style = MaterialTheme.typography.titleMedium)
            IconButton(onClick = { onValueChange((value + increment).coerceAtMost(range.endInclusive)) },
                enabled = value < range.endInclusive, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Outlined.Add, "הגדלת $title", Modifier.size(20.dp))
            }
        }
        NinaSlider(value = value, onValueChange = onValueChange, valueRange = range, steps = steps,
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = title; stateDescription = format(value) })
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(format(range.start), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(format(range.endInclusive), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
internal fun ReaderSheetContent(title: String, subtitle: String, dismiss: () -> Unit,
    footer: (@Composable (() -> Unit) -> Unit)?,
    navigation: (@Composable (() -> Unit) -> Unit)?,
    onBack: (() -> Unit)? = null,
    backDescription: String = "חזרה בתפריט",
    scrollState: ScrollState = rememberScrollState(),
    maxHeight: Dp = Dp.Infinity,
    content: @Composable ColumnScope.(() -> Unit) -> Unit) {
    val shortLandscape = LocalConfiguration.current.screenHeightDp < 500
    Surface(shape = RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp)) {
        Column(Modifier.fillMaxWidth().heightIn(max = maxHeight).navigationBarsPadding().imePadding()) {
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                if (onBack != null) {
                    if (backDescription == "חזרה למסך הקודם") TextButton(onClick = onBack,
                        modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = backDescription },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, null, Modifier.size(20.dp))
                        Spacer(Modifier.width(6.dp)); Text("ספרייה", style = MaterialTheme.typography.labelLarge)
                    } else IconButton(onClick = onBack, modifier = Modifier.size(48.dp)
                        .semantics { contentDescription = backDescription }) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, null, Modifier.size(20.dp))
                    }
                }
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                    maxLines = if (shortLandscape) 1 else 2, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(horizontal = 4.dp).semantics { heading() })
                TextButton(onClick = dismiss, modifier = Modifier.heightIn(min = 48.dp)
                    .semantics { contentDescription = "סגירה וחזרה לקריאה" }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
                    Text("לקריאה", style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.width(4.dp))
                    Icon(Icons.Outlined.Close, null, Modifier.size(18.dp))
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Column(Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(scrollState).padding(bottom = 4.dp)) {
                if (navigation == null && subtitle.isNotBlank()) Text(subtitle, Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                navigation?.invoke(dismiss)
                content(dismiss)
            }
            footer?.let { HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant); it(dismiss) }
        }
    }
}
