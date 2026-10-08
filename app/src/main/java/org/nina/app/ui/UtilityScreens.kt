package org.nina.app.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.time.*
import kotlinx.coroutines.launch
import org.nina.app.MainActivity
import org.nina.app.fonts.FontCatalog
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.sp
import kotlinx.serialization.json.Json
import kotlinx.serialization.decodeFromString
import org.nina.app.backup.BackupOptions
import org.nina.core.*

@Composable fun StatisticsScreen(snapshot: Snapshot, onExport: () -> Unit) {
    var period by remember { mutableStateOf("שבוע") }; var group by remember { mutableStateOf("ספר") }
    val now = LocalDate.now(); val zone = ZoneId.systemDefault()
    val from = when (period) { "יום" -> now; "שבוע" -> now.minusDays(6); "חודש" -> now.withDayOfMonth(1); "שנה" -> now.withDayOfYear(1); else -> LocalDate.of(1970, 1, 1) }.atStartOfDay(zone).toInstant().toEpochMilli()
    val sessions = snapshot.sessions.filter { it.activeMillis > 0 && it.startedAt >= from }
    val activeDays = sessions.map { Instant.ofEpochMilli(it.startedAt).atZone(zone).toLocalDate() }.distinct().size
    val groups = linkedMapOf<String, Long>()
    sessions.forEach { session -> val book = snapshot.books.find { it.id == session.bookId }
        val names = when (group) { "מחבר" -> listOf(book?.author?.ifBlank { "מחבר לא ידוע" } ?: "ספר לא זמין"); "פורמט" -> listOf(book?.format?.name ?: "לא ידוע"); "תגית" -> book?.tags?.ifEmpty { listOf("ללא תגית") } ?: listOf("ללא תגית"); "מדף" -> book?.shelves?.ifEmpty { listOf("ללא מדף") } ?: listOf("ללא מדף"); else -> listOf(book?.title ?: "ספר לא זמין") }
        names.forEach { name -> groups[name] = (groups[name] ?: 0) + session.activeMillis }
    }
    PageHeading("זמן לקריאה", "הרגלים שנבנים, עמוד אחרי עמוד") { IconButton(onClick = onExport) { Icon(Icons.Outlined.FileDownload, "ייצוא דוח למחשב") } }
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
            if (groups.isEmpty()) Text("אחרי מפגש הקריאה הראשון, כאן תופיע התמונה שלכם", style = MaterialTheme.typography.bodyLarge, color = Quiet, modifier = Modifier.padding(vertical = 20.dp))
        }
        items(groups.entries.sortedByDescending { it.value }) { entry ->
            KeyValue(entry.key, duration(entry.value))
            LinearProgressIndicator(progress = { (entry.value.toDouble() / (groups.values.maxOrNull() ?: 1L)).toFloat() }, Modifier.fillMaxWidth().height(3.dp), color = Ink, trackColor = MaterialTheme.colorScheme.surfaceVariant)
            Spacer(Modifier.height(12.dp))
        }
        item { OutlinedButton(onClick = onExport, Modifier.fillMaxWidth().padding(top = 20.dp)) { Text("שמירת דוח HTML למחשב") }; Text("הדוח פועל גם ללא אינטרנט ומציג את מועד הפקתו. הוא אינו כולל תוכן הערות", style = MaterialTheme.typography.bodySmall, color = Quiet, modifier = Modifier.padding(top = 8.dp)) }
    }
}

@Composable fun SettingsScreen(snapshot: Snapshot, activity: MainActivity) {
    val scope = rememberCoroutineScope()
    var reader by remember { mutableStateOf(false) }; var backup by remember { mutableStateOf(false) }; var privacy by remember { mutableStateOf(false) }; var sync by remember { mutableStateOf(false) }
    PageHeading("בדרך שלכם", "התאמות, קבצים ושמירה בטוחה")
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp)) {
        SettingsSection("קריאה ותצוגה")
        SettingsAction(Icons.Outlined.TextFields, "טיפוגרפיה ועימוד", "גופן, גודל, ריווח שורות ושוליים") { reader = true }
        SettingsAction(Icons.Outlined.TouchApp, "כפתורי דפדוף ו-E Ink", "הגדרות כפתורים ורענון בתפריט הספר הפתוח") { activity.message.value = "פתחו ספר, הקישו במרכז העמוד ובחרו כפתורים ואזורי הקשה" }
        SettingsSection("הספרים שלכם")
        SettingsAction(Icons.Outlined.FolderOpen, "הוספת תיקייה", "זיכרון פנימי או כרטיס microSD") { activity.chooseFolder() }
        SettingsAction(Icons.Outlined.Refresh, "סריקה חוזרת", "איתור ספרים חדשים ושיוך קבצים זמינים") { activity.rescan() }
        SettingsSection("גיבוי וייצוא")
        SettingsAction(Icons.Outlined.SaveAlt, "גיבוי מקומי", "ספרייה, היסטוריה, מיקומים והערות בקובץ ZIP") { backup = true }
        SettingsAction(Icons.Outlined.SettingsBackupRestore, "שחזור מגיבוי", "בדיקת תקינות לפני מיזוג או שחזור מלא") { activity.chooseBackup() }
        SettingsAction(Icons.Outlined.Description, "דוח קריאה למחשב", "קובץ HTML עצמאי ללא תוכן הערות") { activity.includeAnnotations = false; activity.export("report") }
        SettingsSection("סנכרון ופרטיות")
        SettingsAction(Icons.Outlined.CloudQueue, "Google Drive", "אופציונלי. כל הפעולות המקומיות זמינות בלי חשבון") { sync = true }
        Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text("סנכרון הערות והדגשות", style = MaterialTheme.typography.titleMedium); Text("כבוי כברירת מחדל. כיבוי אינו מוחק עותקים קיימים", style = MaterialTheme.typography.bodySmall, color = Quiet) }
            Switch(snapshot.settings.syncAnnotations, { enabled -> scope.launch { activity.repository.updateSettings(snapshot.settings.copy(syncAnnotations = enabled)) } })
        }
        if (snapshot.conflicts.isNotEmpty()) {
            Text("${snapshot.conflicts.size} התנגשויות דורשות בחירה", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(vertical = 12.dp))
            snapshot.conflicts.forEach { conflict ->
                val label = when (conflict.entity) { SyncEntity.ANNOTATION -> "הערה"; SyncEntity.BOOK -> "פרטי ספר"; SyncEntity.POSITION -> "מיקום קריאה"; SyncEntity.SESSION -> "מפגש קריאה" }
                Text("גרסאות שונות של $label", style = MaterialTheme.typography.labelLarge)
                conflict.versions.forEach { version ->
                    Text(conflictPreview(version), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 12.dp))
                    OutlinedButton(onClick = { scope.launch { activity.repository.resolveConflict(conflict, version) } }, Modifier.fillMaxWidth()) { Text("בחירת הגרסה מתאריך ${date(version.timestamp)}") }
                }
            }
        }
        SettingsAction(Icons.Outlined.PrivacyTip, "פרטיות ונתונים", "מה נשמר, ומה מועבר מחוץ למכשיר") { privacy = true }
        Text("נינה · גרסת פיתוח 1.0\nתאימות BOOX ושער PDF עדיין דורשים אימות במכשיר", style = MaterialTheme.typography.bodySmall, color = Quiet, modifier = Modifier.padding(top = 24.dp, bottom = 32.dp))
    }
    if (reader) ReaderPreferences(snapshot.settings, onDismiss = { reader = false }, onSave = { scope.launch { activity.repository.updateSettings(it); reader = false } })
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
    if (privacy) AlertDialog(onDismissRequest = { privacy = false }, title = { Text("הקריאה שלכם נשארת שלכם") }, text = { Text("נינה שומרת את המידע במכשיר, ללא שרת מפתח וללא מדדי שימוש. הגישה מוגבלת לקבצים שבחרתם.\n\nחיבור ל-Drive הוא בחירה שלכם. הערות מסונכרנות רק כשההגדרה פעילה; קובצי ספרים אינם מועלים. Drive אינו מספק הצפנה מקצה לקצה.\n\nחיפוש חיצוני, תרגום ושיתוף מעבירים טקסט רק בעקבות פעולה מפורשת. גיבויים ודוחות עשויים לכלול מידע אישי") }, confirmButton = { TextButton(onClick = { privacy = false }) { Text("סגירה") } })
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

@Composable private fun SettingsSection(title: String) { Text(title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(top = 22.dp, bottom = 12.dp)); HorizontalDivider(color = Ink) }
@Composable private fun SettingsAction(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, subtitle: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 18.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(24.dp)); Spacer(Modifier.width(16.dp)); Column(Modifier.weight(1f)) { Text(title, style = MaterialTheme.typography.titleMedium); Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Quiet, modifier = Modifier.padding(top = 4.dp)) }; Icon(Icons.Outlined.ChevronLeft, null)
    }; HorizontalDivider()
}

@Composable fun ReaderPreferences(settings: ReaderSettings, onDismiss: () -> Unit, onSave: (ReaderSettings) -> Unit) {
    var value by remember { mutableStateOf(settings) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("טיפוגרפיה ועימוד") }, text = { Column(Modifier.verticalScroll(rememberScrollState())) {
        Text("גודל גופן · ${value.fontSizeSp.toInt()}"); Slider(value.fontSizeSp, { value = value.copy(fontSizeSp = it) }, valueRange = 16f..40f, steps = 11)
        Text("ריווח שורות · ${"%.1f".format(value.lineHeight)}"); Slider(value.lineHeight, { value = value.copy(lineHeight = it) }, valueRange = 1.2f..2.4f, steps = 11)
        Text("שוליים · ${value.marginsDp} dp"); Slider(value.marginsDp.toFloat(), { value = value.copy(marginsDp = it.toInt()) }, valueRange = 8f..48f, steps = 9)
        Text("גופן קריאה", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 12.dp))
        Text("משפיע על EPUB, TXT ו-DOCX. ב-PDF נשמר גופן המקור", style = MaterialTheme.typography.bodySmall, color = Quiet)
        FontCatalog.choices.groupBy { it.category }.forEach { (category, fonts) ->
            Text(if (category == "serif") "סריף" else "סאנס סריף", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 16.dp))
            fonts.forEach { font ->
                val selected = FontCatalog.resolve(value.fontFamily).id == font.id
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).selectable(selected = selected, role = Role.RadioButton, onClick = { value = value.copy(fontFamily = font.id) }), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = selected, onClick = null)
                    Text(font.label, fontFamily = FontCatalog.composeFamily(font.id), fontSize = 20.sp, modifier = Modifier.weight(1f))
                }
            }
        }
        Text("שָׁלוֹם, נינה. עברית לצד Nina 2026", fontFamily = FontCatalog.composeFamily(value.fontFamily), fontSize = value.fontSizeSp.sp,
            lineHeight = (value.fontSizeSp * value.lineHeight).sp, modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).padding(16.dp))
        Row { FilterChip(value.alignment == "start", { value = value.copy(alignment = "start") }, label = { Text("לפי הכיוון") }); Spacer(Modifier.width(8.dp)); FilterChip(value.alignment == "justify", { value = value.copy(alignment = "justify") }, label = { Text("יישור מלא") }) }
        Row(verticalAlignment = Alignment.CenterVertically) { Switch(value.continuousScroll, { value = value.copy(continuousScroll = it) }); Spacer(Modifier.width(8.dp)); Text("גלילה רציפה") }
        Row(verticalAlignment = Alignment.CenterVertically) { Switch(value.turnRightAdvances, { value = value.copy(turnRightAdvances = it) }); Spacer(Modifier.width(8.dp)); Text("הקשה ימינה מקדמת עמוד") }
        Text("עצירת מדידה ללא פעילות · ${value.inactivityTimeoutMillis / 60000} דקות")
        Slider((value.inactivityTimeoutMillis / 60000).toFloat(), { value = value.copy(inactivityTimeoutMillis = it.toLong() * 60000) }, valueRange = 5f..30f, steps = 24)
    } }, confirmButton = { Button(onClick = { onSave(value) }) { Text("שמירה") } }, dismissButton = { TextButton(onClick = onDismiss) { Text("ביטול") } })
}

@Composable private fun DriveDialog(activity: MainActivity, onDismiss: () -> Unit) {
    val state by activity.drive.state.collectAsState()
    AlertDialog(onDismissRequest = onDismiss, title = { Text("סנכרון Google Drive") }, text = { Column(Modifier.verticalScroll(rememberScrollState())) {
        Text(if (state.connected) "החשבון מחובר" else "הקריאה זמינה גם ללא חשבון Google", style = MaterialTheme.typography.titleMedium)
        Text("מסונכרנים: פרטי ספרים, מיקומים והיסטוריית קריאה. הערות והדגשות לפי ההגדרה שלכם. קובצי ספרים אינם מועלים", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 12.dp))
        KeyValue("פעולות ממתינות", state.pending.toString()); KeyValue("ניסיון אחרון", date(state.lastAttempt ?: 0)); KeyValue("הצלחה אחרונה", date(state.lastSuccess ?: 0))
        state.error?.let { Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 12.dp)) }
        if (state.working) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Ink)
        Text("נדרשים Google Play Services ופרויקט OAuth מוגדר להפצה. הסנכרון אינו הצפנה מקצה לקצה", style = MaterialTheme.typography.bodySmall, color = Quiet, modifier = Modifier.padding(top = 12.dp))
    } }, confirmButton = { Button(enabled = !state.working, onClick = { if (state.connected) activity.drive.sync() else activity.drive.connect() }) { Text(if (state.connected) "סנכרון עכשיו" else "חיבור לחשבון Google") } }, dismissButton = { Row { if (state.connected) TextButton(onClick = { activity.drive.disconnect() }) { Text("ניתוק") }; TextButton(onClick = onDismiss) { Text("סגירה") } } })
}
