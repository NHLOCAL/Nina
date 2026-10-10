package org.nina.app.ui

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.automirrored.outlined.FormatAlignRight
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.time.*
import kotlinx.coroutines.launch
import org.nina.app.MainActivity
import org.nina.app.reader.EinkController
import org.nina.app.fonts.FontCatalog
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.sp
import kotlinx.serialization.json.Json
import kotlinx.serialization.decodeFromString
import org.nina.app.backup.BackupOptions
import org.nina.core.*

@Composable fun StatisticsScreen(snapshot: Snapshot, onExport: () -> Unit) {
    var period by rememberSaveable { mutableStateOf("שבוע") }; var group by rememberSaveable { mutableStateOf("ספר") }
    val now = LocalDate.now(); val zone = ZoneId.systemDefault()
    val from = when (period) { "יום" -> now; "שבוע" -> now.minusDays(6); "חודש" -> now.withDayOfMonth(1); "שנה" -> now.withDayOfYear(1); else -> LocalDate.of(1970, 1, 1) }.atStartOfDay(zone).toInstant().toEpochMilli()
    val sessions = snapshot.sessions.filter { it.activeMillis > 0 && it.startedAt >= from }
    val activeDays = sessions.map { Instant.ofEpochMilli(it.startedAt).atZone(zone).toLocalDate() }.distinct().size
    val groups = linkedMapOf<String, Long>()
    sessions.forEach { session -> val book = snapshot.books.find { it.id == session.bookId }
        val names = when (group) { "מחבר" -> listOf(book?.author?.ifBlank { "מחבר לא ידוע" } ?: "ספר לא זמין"); "פורמט" -> listOf(book?.format?.name ?: "לא ידוע"); "תגית" -> book?.tags?.ifEmpty { listOf("ללא תגית") } ?: listOf("ללא תגית"); "מדף" -> book?.shelves?.ifEmpty { listOf("ללא מדף") } ?: listOf("ללא מדף"); else -> listOf(book?.title ?: "ספר לא זמין") }
        names.forEach { name -> groups[name] = (groups[name] ?: 0) + session.activeMillis }
    }
    PageHeading("סטטיסטיקות", "") { TextButton(onClick = onExport, modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "ייצוא דוח למחשב" }) { Icon(Icons.Outlined.FileDownload, null); Spacer(Modifier.width(6.dp)); Text("ייצוא") } }
    LazyColumn(contentPadding = PaddingValues(start = 24.dp, end = 24.dp, bottom = 24.dp)) {
        item {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) { listOf("יום", "שבוע", "חודש", "שנה", "הכול").forEach { name -> FilterChip(period == name, { period = name }, label = { Text(name) }) } }
            Text(duration(sessions.sumOf { it.activeMillis }), style = MaterialTheme.typography.headlineLarge, modifier = Modifier.padding(top = 20.dp, bottom = 8.dp))
            Text("זמן קריאה פעיל · $period", style = MaterialTheme.typography.bodyMedium, color = Quiet)
            HorizontalDivider(Modifier.padding(vertical = 20.dp), color = Ink)
            KeyValue("מפגשי קריאה", sessions.size.toString()); KeyValue("ימים פעילים", activeDays.toString())
            KeyValue("ספרים שהתחילו", snapshot.books.count { it.status != ReadingStatus.NOT_STARTED }.toString()); KeyValue("ספרים שהושלמו", snapshot.books.count { it.status == ReadingStatus.FINISHED }.toString())
            HorizontalDivider(Modifier.padding(vertical = 20.dp))
            Text("השבוע האחרון", style = MaterialTheme.typography.headlineSmall)
            val days = (6 downTo 0).map { now.minusDays(it.toLong()) }
            val totals = days.map { day -> snapshot.sessions.filter { Instant.ofEpochMilli(it.startedAt).atZone(zone).toLocalDate() == day }.sumOf { it.activeMillis } }
            val peak = totals.maxOrNull()?.coerceAtLeast(1L) ?: 1L
            Row(Modifier.fillMaxWidth().height(160.dp).padding(top = 16.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                days.forEachIndexed { i, day -> Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Bottom) {
                    Text("${totals[i] / 60000}", style = MaterialTheme.typography.labelSmall)
                    Box(Modifier.fillMaxWidth(.65f).height((100f * totals[i] / peak).coerceAtLeast(2f).dp).background(if (day == now) Ink else Quiet))
                    Text("${day.dayOfMonth}.${day.monthValue}", style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(top = 8.dp))
                } }
            }
            Text("דקות פעילות בכל יום", style = MaterialTheme.typography.bodySmall, color = Quiet, modifier = Modifier.padding(top = 8.dp))
            HorizontalDivider(Modifier.padding(vertical = 24.dp))
            Text("חלוקה לפי $group", style = MaterialTheme.typography.headlineSmall)
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) { listOf("ספר", "מחבר", "מדף", "תגית", "פורמט").forEach { label -> FilterChip(group == label, { group = label }, label = { Text(label) }) } }
            if (group == "מדף" || group == "תגית") Text("ספר המשויך למספר קבוצות נכלל בכל אחת מהן", style = MaterialTheme.typography.bodySmall, color = Quiet)
            if (groups.isEmpty()) Text("אין נתוני קריאה בתקופה שנבחרה", style = MaterialTheme.typography.bodyLarge, color = Quiet, modifier = Modifier.padding(vertical = 20.dp))
        }
        items(groups.entries.sortedByDescending { it.value }) { entry ->
            KeyValue(entry.key, duration(entry.value))
            LinearProgressIndicator(progress = { (entry.value.toDouble() / (groups.values.maxOrNull() ?: 1L)).toFloat() }, Modifier.fillMaxWidth().height(3.dp), color = Ink, trackColor = MaterialTheme.colorScheme.surfaceVariant)
            Spacer(Modifier.height(12.dp))
        }
        item { OutlinedButton(onClick = onExport, Modifier.fillMaxWidth().padding(top = 20.dp)) { Text("שמירת דוח HTML למחשב") }; Text("הדוח אינו כולל הערות או הדגשות", style = MaterialTheme.typography.bodySmall, color = Quiet, modifier = Modifier.padding(top = 8.dp)) }
    }
}

@Composable fun SettingsScreen(snapshot: Snapshot, activity: MainActivity) {
    val scope = rememberCoroutineScope()
    var page by rememberSaveable { mutableStateOf("main") }
    var reader by remember { mutableStateOf(false) }
    var measurement by remember { mutableStateOf(false) }
    var backup by remember { mutableStateOf(false) }
    var privacy by remember { mutableStateOf(false) }
    var sync by remember { mutableStateOf(false) }
    val preferences = remember(activity) { activity.getSharedPreferences("reader_inputs", Context.MODE_PRIVATE) }
    val eink = remember(activity) { EinkController(activity.window.decorView) }
    BackHandler(page != "main") { page = "main" }
    val title = when (page) {
        "input" -> "כפתורי דפדוף ו-E Ink"
        "sources" -> "מקורות הספרייה"
        "data" -> "גיבוי, שחזור וייצוא"
        "sync" -> "סנכרון ופרטיות"
        else -> "הגדרות"
    }
    AppToolbar(title, navigation = if (page == "main") null else {
        { IconButton(onClick = { page = "main" }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "חזרה להגדרות") } }
    })
    key(page) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp)) {
            when (page) {
                "main" -> {
                    SettingsSection("קריאה")
                    SettingsAction(Icons.Outlined.TextFields, "מראה הקריאה", "גופן, גודל ועימוד משותפים לספרי טקסט") { reader = true }
                    SettingsAction(Icons.Outlined.TouchApp, "כפתורי דפדוף ו-E Ink", "אזורי הקשה, מיפוי מקשים ורענון") { page = "input" }
                    SettingsAction(Icons.Outlined.Timer, "מדידת קריאה", "עצירת מדידה אחרי ${snapshot.settings.inactivityTimeoutMillis / 60000} דקות ללא פעילות") { measurement = true }
                    SettingsSection("ספרייה ונתונים")
                    SettingsAction(Icons.Outlined.FolderOpen, "מקורות הספרייה", "הוספת תיקיות וסריקה חוזרת") { page = "sources" }
                    SettingsAction(Icons.Outlined.SaveAlt, "גיבוי, שחזור וייצוא", "גיבוי מקומי ודוח קריאה למחשב") { page = "data" }
                    SettingsAction(Icons.Outlined.CloudQueue, "סנכרון ופרטיות",
                        if (snapshot.conflicts.isEmpty()) "Google Drive, הערות והמידע שנשמר" else "${snapshot.conflicts.size} התנגשויות דורשות בחירה") { page = "sync" }
                    Text("גרסת פיתוח 1.0", style = MaterialTheme.typography.bodySmall, color = Quiet, modifier = Modifier.padding(top = 16.dp, bottom = 24.dp))
                }
                "input" -> ReaderInputSettingsContent(preferences, snapshot.settings, eink.supportedModes,
                    onSettingsChange = { scope.launch { activity.repository.updateSettings(it) } }, onEinkMode = eink::setMode)
                "sources" -> {
                    SettingsAction(Icons.Outlined.FolderOpen, "הוספת תיקייה", "זיכרון פנימי או כרטיס microSD", navigation = false) { activity.chooseFolder() }
                    SettingsAction(Icons.Outlined.Refresh, "סריקה חוזרת", "איתור ספרים חדשים ושיוך קבצים זמינים", navigation = false) { activity.rescan() }
                }
                "data" -> {
                    SettingsAction(Icons.Outlined.SaveAlt, "גיבוי מקומי", "ספרייה, היסטוריה, מיקומים והערות בקובץ ZIP") { backup = true }
                    SettingsAction(Icons.Outlined.SettingsBackupRestore, "שחזור מגיבוי", "בדיקת תקינות לפני מיזוג או שחזור מלא", navigation = false) { activity.chooseBackup() }
                    SettingsAction(Icons.Outlined.Description, "דוח קריאה למחשב", "קובץ HTML עצמאי ללא תוכן הערות", navigation = false) { activity.includeAnnotations = false; activity.export("report") }
                }
                "sync" -> {
                    SettingsAction(Icons.Outlined.CloudQueue, "Google Drive", "חיבור, מצב סנכרון וניתוק") { sync = true }
                    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) { Text("סנכרון הערות והדגשות", style = MaterialTheme.typography.titleMedium); Text("כבוי כברירת מחדל. כיבוי אינו מוחק עותקים קיימים", style = MaterialTheme.typography.bodySmall, color = Quiet) }
                        Switch(snapshot.settings.syncAnnotations, { enabled -> scope.launch { activity.repository.updateSettings(snapshot.settings.copy(syncAnnotations = enabled)) } },
                            modifier = Modifier.semantics { contentDescription = "סנכרון הערות והדגשות" })
                    }
                    if (snapshot.conflicts.isNotEmpty()) {
                        SettingsSection("${snapshot.conflicts.size} התנגשויות דורשות בחירה")
                        snapshot.conflicts.forEach { conflict ->
                            val label = when (conflict.entity) { SyncEntity.ANNOTATION -> "הערה"; SyncEntity.BOOK -> "פרטי ספר"; SyncEntity.POSITION -> "מיקום קריאה"; SyncEntity.SESSION -> "מפגש קריאה" }
                            Text("גרסאות שונות של $label", style = MaterialTheme.typography.labelLarge)
                            conflict.versions.forEach { version ->
                                Text(conflictPreview(version), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 12.dp))
                                OutlinedButton(onClick = { scope.launch { activity.repository.resolveConflict(conflict, version) } }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("בחירת הגרסה מתאריך ${date(version.timestamp)}") }
                            }
                        }
                    }
                    SettingsAction(Icons.Outlined.PrivacyTip, "פרטיות ונתונים", "מה נשמר, ומה מועבר מחוץ למכשיר") { privacy = true }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
    if (reader) ReaderPreferences(snapshot.settings, onDismiss = { reader = false }, onSave = { scope.launch { activity.repository.updateSettings(it); reader = false } })
    if (measurement) ReadingMeasurementPreferences(snapshot.settings, onDismiss = { measurement = false },
        onSave = { scope.launch { activity.repository.updateSettings(it); measurement = false } })
    if (backup) { var notes by remember { mutableStateOf(true) }; var settings by remember { mutableStateOf(true) }; var covers by remember { mutableStateOf(true) }; var books by remember { mutableStateOf(false) }
        AlertDialog(onDismissRequest = { backup = false }, title = { Text("גיבוי מקומי") }, text = { Column(Modifier.verticalScroll(rememberScrollState())) {
            Text("הגיבוי כולל ספרייה, מטא-דאטה, היסטוריה ומיקומים. בחרו מה להוסיף לקובץ")
            Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(notes, { notes = it }); Text("הכללת הערות והדגשות") }
            Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(settings, { settings = it }); Text("הכללת הגדרות") }
            Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(covers, { covers = it }); Text("הכללת כריכות") }
            Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(books, { books = it }); Text("הכללת קובצי ספרים זמינים") }
            Text("קובצי מקור אינם מועתקים כברירת מחדל. הגיבוי מוגבל ל-512 MB של קבצים", style = MaterialTheme.typography.bodySmall)
            Text("שמרו את הקובץ במקום פרטי. הוא עשוי לכלול מידע אישי", style = MaterialTheme.typography.bodySmall)
        } }, confirmButton = { Button(onClick = { activity.includeAnnotations = notes; activity.backupOptions = BackupOptions(notes, settings, covers, books); activity.export("backup"); backup = false }) { Text("בחירת מקום ושמירה") } }, dismissButton = { TextButton(onClick = { backup = false }) { Text("ביטול") } })
    }
    if (privacy) AlertDialog(onDismissRequest = { privacy = false }, title = { Text("פרטיות") }, text = { Text("מידע הקריאה נשמר במכשיר. הגישה מוגבלת לקבצים שבחרתם.\n\nבחיבור ל-Drive מסונכרנים סוגי הנתונים המופעלים בהגדרות. קובצי ספרים אינם מועלים. Drive אינו מספק הצפנה מקצה לקצה.\n\nחיפוש חיצוני, תרגום ושיתוף מעבירים את הטקסט שנבחר לשירות חיצוני. גיבויים ודוחות עשויים לכלול מידע אישי") }, confirmButton = { TextButton(onClick = { privacy = false }) { Text("סגירה") } })
    if (sync) DriveDialog(activity) { sync = false }
}

private fun conflictPreview(operation: SyncOperation): String {
    if (operation.deleted) return "גרסה שמסומנת כמחוקה"
    return runCatching { when (operation.entity) {
        SyncEntity.ANNOTATION -> Json.decodeFromString<org.nina.core.Annotation>(operation.value).let { listOf(it.quote, it.note).filter { text -> text.isNotBlank() }.joinToString("\n") }
        SyncEntity.BOOK -> Json.decodeFromString<Book>(operation.value).let { "${it.title}\n${it.author}\n${it.tags.joinToString(", ")}\n${it.description}" }
        SyncEntity.POSITION -> Json.decodeFromString<ReadingPosition>(operation.value).let { "מיקום קריאה · ${(it.progression * 100).toInt()}%" }
        SyncEntity.SESSION -> Json.decodeFromString<ReadingSession>(operation.value).let { "מפגש קריאה · ${duration(it.activeMillis)}" }
    } }.getOrDefault(operation.value).take(600)
}

@Composable private fun SettingsSection(title: String) {
    Text(title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = Quiet,
        modifier = Modifier.padding(top = 16.dp, bottom = 4.dp).semantics { heading() })
}

@Composable private fun SettingsAction(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, subtitle: String,
    navigation: Boolean = true, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 64.dp).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(24.dp)); Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Quiet, modifier = Modifier.padding(top = 2.dp))
        }
        if (navigation) Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = Quiet)
    }
    HorizontalDivider(color = Rule)
}

@Composable fun ReaderPreferences(settings: ReaderSettings, onDismiss: () -> Unit, onSave: (ReaderSettings) -> Unit) {
    var value by remember { mutableStateOf(settings) }
    var beforeProperty by remember { mutableStateOf(settings) }
    var page by remember { mutableStateOf("מראה הקריאה") }
    val main = page == "מראה הקריאה"
    fun openProperty(title: String) { beforeProperty = value; page = title }
    fun cancelProperty() { value = beforeProperty; page = "מראה הקריאה" }
    AlertDialog(onDismissRequest = { if (main) onDismiss() else cancelProperty() }, title = { Text(page) }, text = {
        key(page) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (main) {
                    Text("מראה משותף לספרי EPUB, TXT ו-DOCX", style = MaterialTheme.typography.bodySmall, color = Quiet)
                    Text("ב-PDF נשמר גופן המקור", style = MaterialTheme.typography.bodySmall, color = Quiet, modifier = Modifier.padding(bottom = 8.dp))
                    SettingsAction(Icons.Outlined.FontDownload, "גופן קריאה", FontCatalog.resolve(value.fontFamily).label) { openProperty("גופן קריאה") }
                    SettingsAction(Icons.Outlined.FormatSize, "גודל גופן", "${value.fontSizeSp.toInt()} sp") { openProperty("גודל גופן") }
                    SettingsAction(Icons.Outlined.FormatBold, "משקל הטקסט", FontCatalog.weightLabel(value.fontWeight)) { openProperty("משקל הטקסט") }
                    SettingsAction(Icons.Outlined.FormatLineSpacing, "ריווח שורות", "%.1f".format(value.lineHeight)) { openProperty("ריווח שורות") }
                    SettingsAction(Icons.Outlined.SpaceBar, "שוליים", "${value.marginsDp} dp") { openProperty("שוליים") }
                    SettingsAction(Icons.AutoMirrored.Outlined.FormatAlignRight, "יישור הטקסט", when (value.alignment) { "center" -> "מרכז"; "justify" -> "יישור מלא"; else -> "לפי הכיוון" }) { openProperty("יישור הטקסט") }
                    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("גלילה רציפה", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        Switch(value.continuousScroll, { value = value.copy(continuousScroll = it) }, modifier = Modifier.semantics { contentDescription = "גלילה רציפה" })
                    }
                } else when (page) {
                    "גופן קריאה" -> FontCatalog.choices.groupBy { it.category }.forEach { (category, fonts) ->
                        Text(if (category == "serif") "סריף" else "סאנס סריף", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 12.dp))
                        fonts.forEach { font ->
                            val selected = FontCatalog.resolve(value.fontFamily).id == font.id
                            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).selectable(selected = selected, role = Role.RadioButton, onClick = { value = value.copy(fontFamily = font.id) }), verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(selected = selected, onClick = null)
                                Text(font.label, fontFamily = FontCatalog.composeFamily(font.id), fontSize = 20.sp, modifier = Modifier.weight(1f))
                            }
                        }
                    }
                    "גודל גופן" -> AppearanceSlider(page, value.fontSizeSp, 12f..60f, 23, { "${it.toInt()} sp" }) { value = value.copy(fontSizeSp = it) }
                    "משקל הטקסט" -> AppearanceSlider(page, value.fontWeight.toFloat(), 100f..900f, 15, { FontCatalog.weightLabel(it.toInt()) }) { value = value.copy(fontWeight = it.toInt()) }
                    "ריווח שורות" -> AppearanceSlider(page, value.lineHeight, 1f..3f, 19, { "%.1f".format(it) }) { value = value.copy(lineHeight = it) }
                    "שוליים" -> AppearanceSlider(page, value.marginsDp.toFloat(), 0f..60f, 29, { "${it.toInt()} dp" }) { value = value.copy(marginsDp = it.toInt()) }
                    "יישור הטקסט" -> listOf("start" to "לפי הכיוון", "center" to "מרכז", "justify" to "יישור מלא").forEach { (alignment, label) ->
                        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(value.alignment == alignment, role = Role.RadioButton, onClick = { value = value.copy(alignment = alignment) }), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(value.alignment == alignment, onClick = null); Text(label, Modifier.weight(1f))
                        }
                    }
                }
                if (!main) Text("שָׁלוֹם, נינה. עברית לצד Nina 2026", fontFamily = FontCatalog.composeFamily(value.fontFamily), fontSize = value.fontSizeSp.sp,
                    fontWeight = FontWeight(value.fontWeight.coerceIn(100, 900)), lineHeight = (value.fontSizeSp * value.lineHeight).sp,
                    modifier = Modifier.fillMaxWidth().padding(top = 16.dp).background(MaterialTheme.colorScheme.surfaceVariant).padding(16.dp))
            }
        }
    }, confirmButton = { Button(onClick = { if (main) onSave(value) else page = "מראה הקריאה" }, modifier = Modifier.heightIn(min = 48.dp)) { Text(if (main) "שמירה" else "החלה") } },
        dismissButton = { TextButton(onClick = { if (main) onDismiss() else cancelProperty() }, modifier = Modifier.heightIn(min = 48.dp)) { Text(if (main) "ביטול" else "ביטול וחזרה") } })
}

@Composable private fun AppearanceSlider(title: String, value: Float, range: ClosedFloatingPointRange<Float>, steps: Int,
    format: (Float) -> String, onChange: (Float) -> Unit) {
    Text(format(value), style = MaterialTheme.typography.titleMedium)
    Slider(value, onChange, valueRange = range, steps = steps, modifier = Modifier.semantics { contentDescription = title })
}

@Composable private fun ReadingMeasurementPreferences(settings: ReaderSettings, onDismiss: () -> Unit, onSave: (ReaderSettings) -> Unit) {
    var timeoutMillis by remember { mutableLongStateOf(settings.inactivityTimeoutMillis) }
    val minutes = timeoutMillis / 60000f
    AlertDialog(onDismissRequest = onDismiss, title = { Text("מדידת קריאה") }, text = {
        Column {
            Text("עצירת מדידה ללא פעילות · ${minutes.toInt()} דקות")
            Text("ההגדרה משותפת לספרים. שינוי יופעל במפגש הקריאה הבא", style = MaterialTheme.typography.bodySmall, color = Quiet, modifier = Modifier.padding(vertical = 8.dp))
            Slider(minutes, { timeoutMillis = it.toLong() * 60000 }, valueRange = 5f..30f, steps = 24,
                modifier = Modifier.semantics { contentDescription = "דקות ללא פעילות" })
        }
    }, confirmButton = { Button(onClick = { onSave(settings.copy(inactivityTimeoutMillis = timeoutMillis)) }, modifier = Modifier.heightIn(min = 48.dp)) { Text("שמירה") } },
        dismissButton = { TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) { Text("ביטול") } })
}

@Composable private fun DriveDialog(activity: MainActivity, onDismiss: () -> Unit) {
    val state by activity.drive.state.collectAsState()
    AlertDialog(onDismissRequest = onDismiss, title = { Text("סנכרון Google Drive") }, text = { Column(Modifier.verticalScroll(rememberScrollState())) {
        Text(if (state.connected) "החשבון מחובר" else "לא מחובר", style = MaterialTheme.typography.titleMedium)
        Text("מסונכרנים: פרטי ספרים, מיקומים והיסטוריית קריאה. הערות והדגשות לפי ההגדרה שלכם. קובצי ספרים אינם מועלים", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 12.dp))
        KeyValue("פעולות ממתינות", state.pending.toString()); KeyValue("ניסיון אחרון", date(state.lastAttempt ?: 0)); KeyValue("הצלחה אחרונה", date(state.lastSuccess ?: 0))
        state.error?.let { Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 12.dp)) }
        if (state.working) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Ink)
        Text("חיבור ל-Drive דורש שירותי Google פעילים במכשיר. הנתונים בענן אינם מוצפנים מקצה לקצה", style = MaterialTheme.typography.bodySmall, color = Quiet, modifier = Modifier.padding(top = 12.dp))
    } }, confirmButton = { Button(enabled = !state.working, onClick = { if (state.connected) activity.drive.sync() else activity.drive.connect() }) { Text(if (state.connected) "סנכרון עכשיו" else "חיבור לחשבון Google") } }, dismissButton = { Row { if (state.connected) TextButton(onClick = { activity.drive.disconnect() }) { Text("ניתוק") }; TextButton(onClick = onDismiss) { Text("סגירה") } } })
}
