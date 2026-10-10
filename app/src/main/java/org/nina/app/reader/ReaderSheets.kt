package org.nina.app.reader

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.TextDecrease
import androidx.compose.material.icons.outlined.TextIncrease
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import kotlin.math.roundToInt

/** A compact action row whose full area remains a 48 dp touch target. */
@Composable
fun ReaderAction(label: String, icon: ImageVector, onClick: () -> Unit, subtitle: String? = null, enabled: Boolean = true, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().clickable(enabled = enabled, role = Role.Button, onClick = onClick).heightIn(min = 52.dp).padding(horizontal = 24.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        val alpha = if (enabled) 1f else .38f
        Icon(icon, null, Modifier.size(24.dp), tint = MaterialTheme.colorScheme.onSurface.copy(alpha = alpha))
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface.copy(alpha = alpha))
            subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alpha)) }
        }
    }
}

@Composable
fun ReaderQuickAction(label: String, icon: ImageVector, onClick: () -> Unit, modifier: Modifier = Modifier) {
    OutlinedButton(onClick = onClick, modifier = modifier.heightIn(min = 48.dp), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)) {
        Icon(icon, null, Modifier.size(22.dp))
        Spacer(Modifier.width(8.dp))
        Text(label)
    }
}

data class ReaderTool(val label: String, val icon: ImageVector, val onClick: () -> Unit,
    val description: String = label, val enabled: Boolean = true, val active: Boolean = false)

/** Reflow labels instead of hiding them when the user asks for larger text. */
@Composable
fun ReaderToolRows(tools: List<ReaderTool>) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = if (LocalConfiguration.current.fontScale >= 1.5f || maxWidth < 360.dp) 1 else 2
        Column {
            tools.chunked(columns).forEach { row ->
                Row(Modifier.fillMaxWidth()) {
                    row.forEach { tool ->
                        Box(Modifier.weight(1f)) {
                            ReaderAction(tool.label, tool.icon, tool.onClick, enabled = tool.enabled,
                                modifier = Modifier.semantics { contentDescription = tool.description })
                        }
                    }
                    if (row.size < columns) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

/** Every format exposes its stable location directly. Drag to preview; enter a number to jump and resume reading. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderJumpControl(current: Int, total: Int, label: String, onPreviewJump: (Int) -> Unit,
    onConfirmedJump: (Int) -> Unit, enabled: Boolean = true, min: Int = 1) {
    val largeText = LocalConfiguration.current.fontScale >= 1.5f
    val compact = LocalConfiguration.current.screenHeightDp < 500
    val upper = total.coerceAtLeast(min)
    var target by remember(current, upper) { mutableStateOf(current.coerceIn(min, upper).toString()) }
    val number = target.toIntOrNull()
    val valid = enabled && number != null && number in min..upper
    Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = if (compact) 0.dp else 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Slider(value = (number ?: current).coerceIn(min, upper).toFloat(), onValueChange = { target = it.roundToInt().toString() },
            onValueChangeFinished = { target.toIntOrNull()?.takeIf { enabled && it in min..upper }?.let(onPreviewJump) }, enabled = enabled && upper > min,
            valueRange = min.toFloat()..upper.coerceAtLeast(min + 1).toFloat(),
            thumb = { Box(Modifier.size(24.dp).background(MaterialTheme.colorScheme.primary, CircleShape)) },
            track = { SliderDefaults.Track(it, modifier = Modifier.height(6.dp)) },
            modifier = Modifier.weight(1f).semantics { contentDescription = "מיקום בספר"; stateDescription = "$label ${number ?: current} מתוך $upper" })
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            OutlinedTextField(target, { target = it }, Modifier.width(if (largeText) 88.dp else 104.dp).semantics { contentDescription = "מעבר ל$label" },
            enabled = enabled, textStyle = MaterialTheme.typography.bodyMedium, singleLine = true, isError = enabled && !valid,
            label = { Text(label, style = MaterialTheme.typography.labelSmall) },
            suffix = if (largeText) null else { { Text("/ $upper", style = MaterialTheme.typography.labelSmall) } },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { if (valid) onConfirmedJump(number!!) }))
        }
        FilledTonalIconButton(enabled = valid, onClick = { onConfirmedJump(number!!) }) {
            Icon(Icons.AutoMirrored.Outlined.ArrowForward, "מעבר למיקום שנבחר")
        }
    }
}

@Composable
fun ReaderTextAppearance(font: String, size: Int, chooseFont: () -> Unit, decrease: () -> Unit, increase: () -> Unit,
    enabled: Boolean = true) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        OutlinedButton(onClick = chooseFont, enabled = enabled, modifier = Modifier.weight(1f).heightIn(min = 48.dp)
            .semantics { contentDescription = "גופן" }, contentPadding = PaddingValues(horizontal = 10.dp)) {
            Text(font, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
        }
        IconButton(onClick = decrease, enabled = enabled && size > 12) { Icon(Icons.Outlined.TextDecrease, "הקטנת הטקסט") }
        Text(size.toString(), style = MaterialTheme.typography.bodyMedium)
        IconButton(onClick = increase, enabled = enabled && size < 60) { Icon(Icons.Outlined.TextIncrease, "הגדלת הטקסט") }
    }
}

@Composable
internal fun ReaderSheetContent(title: String, subtitle: String, dismiss: () -> Unit,
    footer: (@Composable (() -> Unit) -> Unit)?,
    navigation: (@Composable (() -> Unit) -> Unit)?,
    onBack: (() -> Unit)? = null,
    backDescription: String = "חזרה בתפריט",
    scrollState: ScrollState = rememberScrollState(),
    content: @Composable ColumnScope.(() -> Unit) -> Unit) {
    val shortLandscape = LocalConfiguration.current.screenHeightDp < 500
    Surface {
        Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                if (onBack != null) TextButton(onClick = onBack, modifier = Modifier.heightIn(min = 48.dp)
                    .semantics { contentDescription = backDescription }, contentPadding = PaddingValues(horizontal = 8.dp)) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, null, Modifier.size(20.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("חזרה")
                }
                Text(title, style = MaterialTheme.typography.titleMedium, maxLines = if (shortLandscape) 1 else 2, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(horizontal = 8.dp).semantics { heading() })
                IconButton(onClick = dismiss, modifier = Modifier.size(48.dp)) { Icon(Icons.Outlined.Close, "סגירה וחזרה לקריאה") }
            }
            HorizontalDivider()
            // Only the contextual header is fixed: even navigation can scroll in landscape or at 200% text.
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(scrollState).padding(bottom = 4.dp)) {
                if (subtitle.isNotBlank()) Text(subtitle, Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                navigation?.invoke(dismiss)
                content(dismiss)
            }
            footer?.let { HorizontalDivider(); it(dismiss) }
        }
    }
}
