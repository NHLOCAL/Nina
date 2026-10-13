package org.nina.app.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.nina.core.*
import org.nina.core.Annotation
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle

@OptIn(ExperimentalLayoutApi::class)
@Composable fun BookDetails(book: Book, snapshot: Snapshot, onSave: (Book) -> Unit, onOpen: () -> Unit, onRemove: () -> Unit, onLocate: () -> Unit) {
    var editing by remember(book.id) { mutableStateOf(false) }; var removal by remember { mutableStateOf(false) }
    val sessions = snapshot.sessions.filter { it.bookId == book.id }
    val annotations = snapshot.annotations.filter { it.bookId == book.id && !it.deleted }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp)) {
        Row(Modifier.padding(top = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.AutoMirrored.Outlined.MenuBook, null, Modifier.size(40.dp)); Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) { Text(book.title, style = MaterialTheme.typography.headlineMedium, modifier = Modifier.semantics { heading() }); Text(book.author.ifBlank { "מחבר לא ידוע" }, style = MaterialTheme.typography.bodyLarge, color = Quiet) }
        }
        FlowRow(Modifier.padding(vertical = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            BookMetadataLabel(book.format.name); BookMetadataLabel(statusLabel(book.status))
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onOpen, Modifier.heightIn(min = 48.dp), contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp)) {
                Icon(Icons.AutoMirrored.Outlined.MenuBook, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(if (progress(snapshot, book.id) > 0) "המשך קריאה" else "פתיחת הספר", style = MaterialTheme.typography.labelLarge)
            }
            TextButton(onClick = { editing = true }, Modifier.heightIn(min = 48.dp), contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
                Icon(Icons.Outlined.Edit, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("עריכת פרטים, תגיות ומדפים", style = MaterialTheme.typography.labelLarge)
            }
        }
        HorizontalDivider(Modifier.padding(vertical = 24.dp), color = Ink)
        Text("נתוני קריאה", style = MaterialTheme.typography.headlineSmall)
        KeyValue("התקדמות", "${(progress(snapshot, book.id) * 100).toInt()}%")
        KeyValue("זמן פעיל", duration(sessions.sumOf { it.activeMillis }))
        KeyValue("מפגשי קריאה", sessions.size.toString())
        KeyValue("הערות וסימניות", annotations.size.toString())
        val activeMillis = sessions.filter { it.finalized }.sumOf { it.activeMillis }
        val advance = sessions.filter { it.finalized }.sumOf { (it.endProgress - it.startProgress).coerceAtLeast(0.0) }
        if (activeMillis >= 60_000 && advance > 0) KeyValue("קצב משוער", "${"%.1f".format(advance * 100 * 3_600_000 / activeMillis)}% ספר לשעה")
        else KeyValue("קצב משוער", "יתעדכן לאחר קריאה פעילה")
        Text("המדד מבוסס על התקדמות וזמן פעיל, ומושפע גם מדילוגים. אין הסקת מספר מילים מעמודי PDF", style = MaterialTheme.typography.bodySmall, color = Quiet)
        KeyValue("תחילת קריאה", book.startedAt?.let { date(it).substringBefore(" ·") } ?: "לא תועד")
        KeyValue("סיום קריאה", book.finishedAt?.let { date(it).substringBefore(" ·") } ?: "לא תועד")
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { onSave(book.copy(status = if (book.status == ReadingStatus.FINISHED) ReadingStatus.READING else ReadingStatus.FINISHED, finishedAt = if (book.status == ReadingStatus.FINISHED) null else System.currentTimeMillis(), metadataEdited = true)) }) { Icon(Icons.Outlined.Check, null); Spacer(Modifier.width(6.dp)); Text(if (book.status == ReadingStatus.FINISHED) "חזרה למצב קריאה" else "סימון כספר שהושלם") }
        }
        if (book.description.isNotBlank()) { HorizontalDivider(Modifier.padding(vertical = 20.dp)); Text("על הספר", style = MaterialTheme.typography.headlineSmall); Text(book.description, Modifier.padding(top = 12.dp), style = MaterialTheme.typography.bodyLarge) }
        if (book.tags.isNotEmpty() || book.shelves.isNotEmpty()) {
            HorizontalDivider(Modifier.padding(vertical = 20.dp))
            Text("מדפים ותגיות", style = MaterialTheme.typography.headlineSmall)
            FlowRow(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                (book.shelves.map { "מדף: $it" } + book.tags).forEach { name -> BookMetadataLabel(name) }
            }
        }
        HorizontalDivider(Modifier.padding(vertical = 20.dp))
        Text("מקורות קובץ", style = MaterialTheme.typography.headlineSmall)
        snapshot.sources.filter { it.bookId == book.id }.forEach { source ->
            Text(if (source.available) "זמין במכשיר" else "אינו זמין כרגע", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp))
            Text(android.net.Uri.decode(source.uri.substringAfterLast('/')), style = MaterialTheme.typography.bodySmall, color = Quiet)
        }
        TextButton(onClick = onLocate) { Text("בחירת קובץ מחדש או שיוך עותק זהה") }
        if (sessions.isNotEmpty()) { HorizontalDivider(Modifier.padding(vertical = 20.dp)); Text("מפגשים אחרונים", style = MaterialTheme.typography.headlineSmall); sessions.sortedByDescending { it.startedAt }.take(10).forEach { session -> KeyValue(date(session.startedAt), duration(session.activeMillis)) } }
        TextButton(onClick = { removal = true }, Modifier.padding(top = 24.dp, bottom = 24.dp)) { Icon(Icons.Outlined.DeleteOutline, null); Spacer(Modifier.width(8.dp)); Text("הסרה מהספרייה") }
    }
    if (editing) BookEditor(book, onDismiss = { editing = false }, onSave = { onSave(it); editing = false })
    if (removal) AlertDialog(onDismissRequest = { removal = false }, title = { Text("להסיר את הספר מהספרייה?") }, text = { Text("קובץ המקור, ההיסטוריה וההערות נשמרים. אפשר לשייך את הספר מחדש באמצעות אותו קובץ") }, confirmButton = { Button(onClick = { removal = false; onRemove() }) { Text("הסרה מהספרייה") } }, dismissButton = { TextButton(onClick = { removal = false }) { Text("ביטול") } })
}

@Composable private fun BookMetadataLabel(text: String) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = RoundedCornerShape(6.dp), border = BorderStroke(1.dp, Rule)) {
        Text(text, Modifier.padding(horizontal = 12.dp, vertical = 6.dp), style = MaterialTheme.typography.labelLarge)
    }
}

@Composable private fun BookEditor(book: Book, onDismiss: () -> Unit, onSave: (Book) -> Unit) {
    var title by remember { mutableStateOf(book.title) }; var author by remember { mutableStateOf(book.author) }; var description by remember { mutableStateOf(book.description) }
    var series by remember { mutableStateOf(book.series) }; var volume by remember { mutableStateOf(book.volume) }; var year by remember { mutableStateOf(book.year?.toString().orEmpty()) }
    var tags by remember { mutableStateOf(book.tags.joinToString(", ")) }; var shelves by remember { mutableStateOf(book.shelves.joinToString(", ")) }
    var started by remember { mutableStateOf(book.startedAt?.let { date(it).substringBefore(" ·") }.orEmpty()) }
    var finished by remember { mutableStateOf(book.finishedAt?.let { date(it).substringBefore(" ·") }.orEmpty()) }
    fun parseDate(text: String): Long? = runCatching { LocalDate.parse(text.trim(), DateTimeFormatter.ofPattern("dd.MM.uuuu").withResolverStyle(ResolverStyle.STRICT)).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli().takeIf { it >= 0 } }.getOrNull()
    val startValue = parseDate(started); val finishValue = parseDate(finished)
    val datesValid = (started.isBlank() || startValue != null) && (finished.isBlank() || finishValue != null) && (startValue == null || finishValue == null || finishValue >= startValue)
    AlertDialog(onDismissRequest = onDismiss, title = { Text("פרטי הספר") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(title, { title = it }, label = { Text("שם הספר") }, singleLine = true)
            OutlinedTextField(author, { author = it }, label = { Text("מחבר") }, singleLine = true)
            OutlinedTextField(series, { series = it }, label = { Text("סדרה") }, singleLine = true)
            OutlinedTextField(volume, { volume = it }, label = { Text("כרך") }, singleLine = true)
            OutlinedTextField(year, { year = it }, label = { Text("שנת פרסום") }, singleLine = true, isError = year.isNotBlank() && year.toIntOrNull() == null)
            OutlinedTextField(tags, { tags = it }, label = { Text("תגיות, מופרדות בפסיקים") })
            OutlinedTextField(shelves, { shelves = it }, label = { Text("מדפים, מופרדים בפסיקים") })
            OutlinedTextField(description, { description = it }, label = { Text("תיאור") }, minLines = 3)
            OutlinedTextField(started, { started = it }, label = { Text("תחילת קריאה, יום.חודש.שנה") }, singleLine = true, isError = started.isNotBlank() && startValue == null)
            OutlinedTextField(finished, { finished = it }, label = { Text("סיום קריאה, יום.חודש.שנה") }, singleLine = true, isError = finished.isNotBlank() && finishValue == null)
            if (!datesValid) Text("יש להזין תאריך תקין בפורמט 09.10.2026. תאריך הסיום אינו יכול להקדים את ההתחלה", style = MaterialTheme.typography.bodySmall)
            Text("תיקון תאריכים אינו משנה את משכי מפגשי הקריאה", style = MaterialTheme.typography.bodySmall)
        }
    }, confirmButton = { Button(enabled = title.isNotBlank() && datesValid && (year.isBlank() || year.toIntOrNull()?.let { it in 0..9999 } == true), onClick = { onSave(book.copy(title = title.trim(), author = author.trim(), series = series.trim(), volume = volume.trim(), year = year.toIntOrNull(), description = description,
        tags = tags.split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct(), shelves = shelves.split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct(), metadataEdited = true,
        startedAt = startValue, finishedAt = finishValue, status = if (finishValue != null) ReadingStatus.FINISHED else if (startValue != null && book.status == ReadingStatus.NOT_STARTED) ReadingStatus.READING else book.status)) }) { Text("שמירה") } }, dismissButton = { TextButton(onClick = onDismiss) { Text("ביטול") } })
}

@Composable fun KeyValue(label: String, value: String) {
    if (LocalDensity.current.fontScale > 1.3f || value.length > 28) {
        Column(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(label, style = MaterialTheme.typography.bodyMedium, color = Quiet)
            Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
        }
    } else Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = Quiet); Spacer(Modifier.width(16.dp)); Text(value, Modifier.widthIn(max = 200.dp), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable fun NotebookScreen(snapshot: Snapshot, onOpen: (Book, Annotation) -> Unit, onSave: (Annotation) -> Unit, onExport: (String) -> Unit) {
    val compactTools = LocalCompactHeight.current && LocalDensity.current.fontScale > 1.3f
    var query by rememberSaveable { mutableStateOf("") }
    var bookFilter by rememberSaveable { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<Annotation?>(null) }
    var deleting by remember { mutableStateOf<Annotation?>(null) }
    var export by remember { mutableStateOf(false) }
    var choosingBook by remember { mutableStateOf(false) }
    var toolsMenu by remember { mutableStateOf(false) }
    val all = snapshot.annotations.filter { !it.deleted }
    val booksById = remember(snapshot.books) { snapshot.books.associateBy { it.id } }
    val annotatedBookIds = remember(all) { all.mapTo(hashSetOf()) { it.bookId } }
    val annotatedBooks = remember(snapshot.books, annotatedBookIds) { snapshot.books.filter { it.id in annotatedBookIds }.sortedBy { it.title } }
    val normalizedQuery = HebrewNormalizer.normalize(query)
    val notes = all.filter { a -> val book = booksById[a.bookId]; (bookFilter == null || a.bookId == bookFilter) && HebrewNormalizer.normalize("${a.quote} ${a.note} ${book?.title.orEmpty()} ${book?.author.orEmpty()}").contains(normalizedQuery) }.sortedByDescending { it.updatedAt }
    AppToolbar(if (compactTools) "מחברת" else "מחברת הקריאה") {
        if (compactTools) TextButton(onClick = { toolsMenu = true }, enabled = all.isNotEmpty(),
            modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "כלי המחברת" }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
            Icon(Icons.Outlined.Search, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("סינון", style = MaterialTheme.typography.labelLarge)
        }
        TextButton(onClick = { export = true }, enabled = all.isNotEmpty(), modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "ייצוא מחברת" }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
            Icon(Icons.Outlined.FileDownload, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("ייצוא", style = MaterialTheme.typography.labelLarge)
        }
    }
    if (!compactTools) {
    if (all.isNotEmpty()) NotebookSearch(query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp))
    if (all.isNotEmpty()) {
        NotebookBookChoice(booksById[bookFilter]?.title ?: "כל הספרים", Modifier.fillMaxWidth().padding(horizontal = 20.dp)) { choosingBook = true }
        Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp).heightIn(min = 24.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (notes.size == 1) "פריט שמור אחד" else "${notes.size} פריטים שמורים", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = Quiet)
            if (bookFilter != null || query.isNotBlank()) TextButton(onClick = { query = ""; bookFilter = null }) { Text("ניקוי סינון") }
        }
    }
    }
    if (all.isNotEmpty()) HorizontalDivider(Modifier.padding(horizontal = 24.dp), color = Rule)
    if (toolsMenu) CollectionToolsDialog("כלי המחברת", "הצגת המחברת", onDismiss = { toolsMenu = false }) {
        Text(if (notes.size == 1) "פריט שמור אחד" else "${notes.size} פריטים שמורים", style = MaterialTheme.typography.bodyMedium, color = Quiet)
        NotebookSearch(query, { query = it }, Modifier.fillMaxWidth())
        NotebookBookChoice(booksById[bookFilter]?.title ?: "כל הספרים", Modifier.fillMaxWidth()) { toolsMenu = false; choosingBook = true }
        if (bookFilter != null || query.isNotBlank()) TextButton(onClick = { query = ""; bookFilter = null }, modifier = Modifier.heightIn(min = 48.dp)) { Text("ניקוי סינון") }
    }
    if (notes.isEmpty()) Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Icon(Icons.Outlined.EditNote, null, Modifier.size(56.dp))
        Text(if (all.isEmpty()) "אין הערות שמורות" else "לא נמצאו הערות", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(top = 20.dp, bottom = 12.dp))
        Text(if (all.isEmpty()) "בחרו טקסט בזמן הקריאה כדי לשמור ציטוט או הערה. אפשר גם להוסיף סימנייה למיקום בספר" else "נסו חיפוש אחר או בחרו ספר נוסף", style = MaterialTheme.typography.bodyLarge, color = Quiet)
    } else LazyColumn(contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) { items(notes, key = { it.id }) { note ->
        val book = booksById[note.bookId]
        Column {
            Row(verticalAlignment = Alignment.Top) {
                Icon(when (note.type) { AnnotationType.BOOKMARK -> Icons.Outlined.BookmarkBorder; AnnotationType.NOTE -> Icons.Outlined.EditNote; AnnotationType.HIGHLIGHT -> Icons.Outlined.FormatQuote }, null, Modifier.padding(top = 2.dp).size(24.dp))
                Column(Modifier.weight(1f).padding(start = 10.dp)) {
                    Text(book?.title ?: "ספר לא זמין", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text("${when (note.type) { AnnotationType.BOOKMARK -> "סימנייה"; AnnotationType.NOTE -> "הערה"; AnnotationType.HIGHLIGHT -> "הדגשה" }} · ${date(note.updatedAt).substringBefore(" ·")}", style = MaterialTheme.typography.bodySmall, color = Quiet, modifier = Modifier.padding(top = 2.dp))
                }
            }
            if (note.quote.isNotBlank()) Text(note.quote, style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.padding(top = 14.dp).fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLow, RoundedCornerShape(8.dp)).padding(20.dp))
            if (note.note.isNotBlank()) {
                Text("ההערה שלי", style = MaterialTheme.typography.labelMedium, color = Quiet, modifier = Modifier.padding(top = 12.dp))
                Text(note.note, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 4.dp))
            }
            if (book != null && note.contentVersion != book.contentVersion) Text("תוכן המקור השתנה. ההערה נשמרה ונדרשת בדיקת המיקום", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 12.dp))
            FlowRow(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = { if (book != null) onOpen(book, note) }, enabled = book != null, modifier = Modifier.heightIn(min = 48.dp), contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp)) { Icon(Icons.AutoMirrored.Outlined.MenuBook, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("למיקום בספר", style = MaterialTheme.typography.labelLarge) }
                TextButton(onClick = { editing = note }, modifier = Modifier.heightIn(min = 48.dp), contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp)) { Text("עריכה", style = MaterialTheme.typography.labelLarge) }
                IconButton(onClick = { deleting = note }) { Icon(Icons.Outlined.DeleteOutline, "מחיקת הערה") }
            }
            HorizontalDivider(Modifier.padding(top = 12.dp), color = Rule)
        }
    } }
    if (choosingBook) NinaChoiceDialog("סינון לפי ספר", listOf("כל הספרים") + annotatedBooks.map { it.title },
        selectedIndex = annotatedBooks.indexOfFirst { it.id == bookFilter } + 1,
        onSelect = { bookFilter = annotatedBooks.getOrNull(it - 1)?.id; choosingBook = false }, onDismiss = { choosingBook = false })
    editing?.let { item -> var text by remember(item.id) { mutableStateOf(item.note) }
        AlertDialog(onDismissRequest = { editing = null }, title = { Text("עריכת הערה") }, text = { Column { if (item.quote.isNotBlank()) Text(item.quote, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(bottom = 12.dp)); OutlinedTextField(text, { text = it }, label = { Text("ההערה שלי") }, minLines = 4) } }, confirmButton = { Button(onClick = { onSave(item.copy(note = text)); editing = null }) { Text("שמירה") } }, dismissButton = { TextButton(onClick = { editing = null }) { Text("ביטול") } })
    }
    deleting?.let { item -> AlertDialog(onDismissRequest = { deleting = null }, title = { Text("למחוק את ההערה?") }, text = { Text("המחיקה נשמרת גם ביומן הסנכרון. קובץ הספר אינו משתנה") }, confirmButton = { Button(onClick = { onSave(item.copy(deleted = true)); deleting = null }) { Text("מחיקה") } }, dismissButton = { TextButton(onClick = { deleting = null }) { Text("ביטול") } }) }
    if (export) AlertDialog(onDismissRequest = { export = false }, title = { Text("ייצוא המחברת") }, text = { Column { Text("הקובץ יכלול את כל ${all.size} ההערות וההדגשות, את הטקסט הנבחר ואת שמות הספרים. בחרו פורמט"); Button(onClick = { export = false; onExport("notes-markdown") }, Modifier.fillMaxWidth().padding(top = 16.dp)) { Text("Markdown") }; OutlinedButton(onClick = { export = false; onExport("notes-html") }, Modifier.fillMaxWidth().padding(top = 8.dp)) { Text("HTML") } } }, confirmButton = {}, dismissButton = { TextButton(onClick = { export = false }) { Text("ביטול") } })
}

@Composable private fun NotebookSearch(query: String, onQuery: (String) -> Unit, modifier: Modifier = Modifier) {
    OutlinedTextField(query, onQuery, modifier, textStyle = MaterialTheme.typography.bodyMedium, placeholder = { Text("חיפוש בהערות ובספרים", style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        leadingIcon = { Icon(Icons.Outlined.Search, null, Modifier.size(20.dp)) }, singleLine = true,
        trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { onQuery("") }) { Icon(Icons.Outlined.Close, "ניקוי חיפוש במחברת") } })
}

@Composable private fun NotebookBookChoice(title: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(modifier.heightIn(min = 48.dp).clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onClick).semantics { contentDescription = "סינון לפי ספר" }, contentAlignment = Alignment.CenterStart) {
        Row(Modifier.heightIn(min = 32.dp).padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.FilterList, null, Modifier.size(18.dp))
            Text(title, Modifier.weight(1f).padding(horizontal = 8.dp), style = MaterialTheme.typography.labelLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Icon(Icons.Outlined.ExpandMore, null, Modifier.size(16.dp))
        }
    }
}
