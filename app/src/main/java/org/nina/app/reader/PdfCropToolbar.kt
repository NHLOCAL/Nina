package org.nina.app.reader

import android.graphics.RectF
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** One row remains visible; precision adjustments are available only when requested. */
@Composable
internal fun PdfCropToolbar(
    draft: RectF,
    rotation: Int,
    detecting: Boolean,
    onApply: () -> Unit,
    onCancel: () -> Unit,
    onReset: () -> Unit,
    onAuto: () -> Unit,
    onNudge: (PdfCropHandle, Float) -> Unit
) {
    var toolsOpen by remember { mutableStateOf(false) }
    var precision by remember { mutableStateOf(false) }
    var edgesOpen by remember { mutableStateOf(false) }
    var edge by remember { mutableStateOf(PdfCropHandle.LEFT) }
    Surface(color = MaterialTheme.colorScheme.surface) {
        Column {
            HorizontalDivider()
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Box {
                    IconButton(onClick = { toolsOpen = true }, modifier = Modifier.size(48.dp).semantics {
                        if (detecting) stateDescription = "זיהוי שוליים מתבצע"
                    }) { Icon(Icons.Outlined.MoreVert, "כלי חיתוך", Modifier.size(22.dp)) }
                    DropdownMenu(expanded = toolsOpen, onDismissRequest = { toolsOpen = false }) {
                        DropdownMenuItem(text = { Text("חיתוך אוטומטי") }, enabled = !detecting,
                            onClick = { toolsOpen = false; onAuto() })
                        DropdownMenuItem(text = { Text("איפוס") }, onClick = { toolsOpen = false; onReset() })
                        DropdownMenuItem(text = { Text("כוונון מדויק") },
                            onClick = { toolsOpen = false; precision = !precision })
                    }
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onCancel, modifier = Modifier.heightIn(min = 48.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp)) { Text("ביטול", maxLines = 1) }
                TextButton(onClick = onApply, enabled = !detecting, modifier = Modifier.heightIn(min = 48.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp)) {
                    Text("החלת החיתוך", fontWeight = FontWeight.SemiBold, maxLines = 1)
                }
            }
            if (detecting) LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp).semantics {
                contentDescription = "זיהוי שוליים מתבצע"
            })
            if (precision) {
                val visible = when (rotation.mod(360)) {
                    90 -> RectF(1 - draft.bottom, draft.left, 1 - draft.top, draft.right)
                    180 -> RectF(1 - draft.right, 1 - draft.bottom, 1 - draft.left, 1 - draft.top)
                    270 -> RectF(draft.top, 1 - draft.right, draft.bottom, 1 - draft.left)
                    else -> draft
                }
                val margin = when (edge) {
                    PdfCropHandle.LEFT -> visible.left
                    PdfCropHandle.TOP -> visible.top
                    PdfCropHandle.RIGHT -> 1 - visible.right
                    else -> 1 - visible.bottom
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        TextButton(onClick = { edgesOpen = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp)) {
                            Text(edge.label.removePrefix("חיתוך "), Modifier.weight(1f), maxLines = 1)
                            Icon(Icons.Outlined.ExpandMore, "בחירת צד לחיתוך", Modifier.size(18.dp))
                        }
                        DropdownMenu(expanded = edgesOpen, onDismissRequest = { edgesOpen = false }) {
                            listOf(PdfCropHandle.LEFT, PdfCropHandle.TOP, PdfCropHandle.RIGHT, PdfCropHandle.BOTTOM).forEach { candidate ->
                                DropdownMenuItem(text = { Text(candidate.label.removePrefix("חיתוך ")) },
                                    onClick = { edge = candidate; edgesOpen = false })
                            }
                        }
                    }
                    IconButton(onClick = { onNudge(edge, -.01f) }, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.Outlined.Remove, "הפחתת ${edge.label}", Modifier.size(20.dp))
                    }
                    Text("${(margin * 100).roundToInt()}%", style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.widthIn(min = 32.dp).semantics { contentDescription = "${edge.label}: ${(margin * 100).roundToInt()}%" })
                    IconButton(onClick = { onNudge(edge, .01f) }, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.Outlined.Add, "הגדלת ${edge.label}", Modifier.size(20.dp))
                    }
                    IconButton(onClick = { precision = false }, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.Outlined.Close, "סגירת הכוונון המדויק", Modifier.size(18.dp))
                    }
                }
            }
        }
    }
}
