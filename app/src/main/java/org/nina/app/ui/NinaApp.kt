package org.nina.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.work.WorkInfo
import androidx.work.WorkManager
import java.time.*
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.launch
import org.nina.app.MainActivity
import org.nina.core.*
import org.nina.app.documents.CoverStore
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.layout.ContentScale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import android.graphics.BitmapFactory

private data class Destination(val title: String, val icon: ImageVector)
private val destinations = listOf(Destination("ספרייה", Icons.AutoMirrored.Outlined.MenuBook), Destination("מחברת", Icons.AutoMirrored.Outlined.Notes), Destination("סטטיסטיקות", Icons.Outlined.BarChart), Destination("הגדרות", Icons.Outlined.Tune))
val LocalCompactHeight = staticCompositionLocalOf { false }

/* THESIS: A Hebrew reading folio: generous text and precise ink rules.
 * OWN-WORLD: grayscale paper, serif headings, native Material actions, no decorative animation.
 * STORY: choose a source, return to reading, retain private history.
 * FIRST VIEWPORT: Nina wordmark, library title and import action, genuine books or guided empty state.
 * FORM: Hebrew literary journal, candidate 4, seed 282303f6.
 * FINISH: unreviewed and undocumented is unfinished; this build ends with the finish review, the verdict, and DESIGN.md
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable fun NinaApp(activity: MainActivity) {
    val snapshot by activity.repository.state.collectAsStateWithLifecycle()
    val message by activity.message.collectAsStateWithLifecycle()
    val incoming by activity.incomingBackup.collectAsStateWithLifecycle()
    val restoring by activity.restoring.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val snackbars = remember { SnackbarHostState() }
    var destination by rememberSaveable { mutableIntStateOf(0) }
    var detailId by rememberSaveable { mutableStateOf<String?>(null) }
    var addMenu by remember { mutableStateOf(false) }
    val work by remember { WorkManager.getInstance(activity).getWorkInfosForUniqueWorkFlow("library-scan") }.collectAsStateWithLifecycle(emptyList())
    val scan = work.firstOrNull { !it.state.isFinished }
    LaunchedEffect(message) { message?.let { snackbars.showSnackbar(it); if (activity.message.value == it) activity.message.value = null } }
    LaunchedEffect(work) {
        work.filter { it.state == WorkInfo.State.FAILED }.firstOrNull()?.outputData?.getString("error")?.let { activity.message.value = it }
        work.filter { it.state == WorkInfo.State.SUCCEEDED }.firstOrNull()?.outputData?.getString("warning")?.takeIf { it.isNotBlank() }?.let { activity.message.value = it }
    }
    BackHandler(detailId != null || destination != 0) { if (detailId != null) detailId = null else destination = 0 }

    NinaTheme {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val expanded = maxWidth >= 720.dp
            val compactHeight = maxHeight < 500.dp || maxWidth > maxHeight
            CompositionLocalProvider(LocalCompactHeight provides compactHeight) {
            Scaffold(containerColor = Paper, snackbarHost = { SnackbarHost(snackbars) }, topBar = {
                Column {
                    Row(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)).heightIn(min = if (compactHeight) 36.dp else 44.dp).padding(horizontal = 16.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (detailId != null) IconButton(onClick = { detailId = null }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "חזרה לספרייה") }
                        Text("נינה", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        if (compactHeight) {
                            Text(" · ", style = MaterialTheme.typography.titleMedium, color = Quiet)
                            Text(snapshot.books.find { it.id == detailId }?.title ?: destinations[destination].title, style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        } else Spacer(Modifier.weight(1f))
                    }
                    HorizontalDivider(color = Ink, thickness = 1.dp)
                }
            }, bottomBar = {
                if (!expanded && detailId == null) NavigationBar(containerColor = Paper, tonalElevation = 0.dp) {
                    destinations.forEachIndexed { index, d -> NavigationBarItem(selected = destination == index, onClick = { destination = index }, icon = { Icon(d.icon, null) }, label = { Text(d.title) }, colors = NavigationBarItemDefaults.colors(indicatorColor = Color(0xffe4e4de))) }
                }
            }) { padding ->
                Row(Modifier.fillMaxSize().padding(padding)) {
                    if (expanded && detailId == null) NavigationRail(containerColor = Paper, modifier = Modifier.fillMaxHeight().padding(top = 16.dp)) {
                        destinations.forEachIndexed { index, d -> NavigationRailItem(selected = destination == index, onClick = { destination = index }, icon = { Icon(d.icon, null) }, label = { Text(d.title) }) }
                    }
                    Column(Modifier.weight(1f).fillMaxHeight()) {
                        scan?.let { info ->
                            Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text("סריקה · ${info.progress.getInt("count", 0)} קבצים\n${info.progress.getString("name").orEmpty()}", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                TextButton(onClick = { activity.cancelScan() }) { Text("ביטול סריקה") }
                            }
                            LinearProgressIndicator(Modifier.fillMaxWidth(), color = Ink)
                        }
                        val detail = snapshot.books.find { it.id == detailId }
                        if (detail != null) BookDetails(detail, snapshot, onSave = { scope.launch { activity.repository.updateBook(it); activity.message.value = "פרטי הספר נשמרו" } }, onOpen = { activity.openBook(detail) }, onRemove = { scope.launch { activity.repository.removeBook(detail.id); detailId = null } }, onLocate = { activity.chooseFileForBook(detail.id) })
                        else when (destination) {
                            0 -> LibraryScreen(snapshot, onOpen = { activity.openBook(it) }, onDetails = { detailId = it.id }, onAdd = { addMenu = true }, search = { activity.repository.searchBooks(it) })
                            1 -> NotebookScreen(snapshot, onOpen = { book, annotation -> activity.openBook(book, annotation.locator) }, onSave = { scope.launch { activity.repository.updateAnnotation(it) } }, onExport = { activity.includeAnnotations = true; activity.export(it) })
                            2 -> StatisticsScreen(snapshot) { activity.includeAnnotations = false; activity.export("report") }
                            3 -> SettingsScreen(snapshot, activity)
                        }
                    }
                }
            }
            }
        }
        if (addMenu) AlertDialog(onDismissRequest = { addMenu = false }, icon = { Icon(Icons.Outlined.Add, null) }, title = { Text("מוסיפים לספרייה") }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("הספרים נשארים במקום שבחרתם. נינה שומרת את המיקום, ההערות וההיסטוריה בנפרד")
                Button(onClick = { addMenu = false; activity.chooseFile() }, Modifier.fillMaxWidth()) { Icon(Icons.AutoMirrored.Outlined.InsertDriveFile, null); Spacer(Modifier.width(8.dp)); Text("בחירת קובץ") }
                OutlinedButton(onClick = { addMenu = false; activity.chooseFolder() }, Modifier.fillMaxWidth()) { Icon(Icons.Outlined.FolderOpen, null); Spacer(Modifier.width(8.dp)); Text("בחירת תיקייה או כרטיס SD") }
                Text("EPUB · PDF · TXT · DOCX", style = MaterialTheme.typography.labelLarge)
            }
        }, confirmButton = {}, dismissButton = { TextButton(onClick = { addMenu = false }) { Text("סגירה") } })
        incoming?.let { backup -> AlertDialog(onDismissRequest = { if (!restoring) activity.dismissBackup() }, title = { Text("שחזור גיבוי") }, text = { Column {
            Text("הגיבוי נבדק ונמצא תקין. הוא כולל ${backup.snapshot.books.size} ספרים, ${backup.snapshot.sessions.size} מפגשים, ${backup.snapshot.annotations.count { !it.deleted }} הערות ו-${backup.attachments.size} קובצי ספרים או כריכות.\n\nמיזוג שומר גם את המידע הקיים ומונע כפילויות. שחזור מלא מחליף את המידע המקומי, לאחר שמירת נקודת שחזור במכשיר")
            if (restoring) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 16.dp), color = Ink)
        } }, confirmButton = { Button(enabled = !restoring, onClick = { activity.restore(false) }) { Text("מיזוג נתונים") } }, dismissButton = {
            Row { TextButton(enabled = !restoring, onClick = { activity.dismissBackup() }) { Text("ביטול") }; TextButton(enabled = !restoring, onClick = { activity.restore(true) }) { Text("שחזור מלא") } }
        }) }
    }
}

@Composable fun PageHeading(title: String, subtitle: String, action: (@Composable () -> Unit)? = null) {
    val compact = LocalCompactHeight.current
    if (compact && action == null) return
    Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = if (compact) 2.dp else 14.dp, bottom = if (compact) 2.dp else 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            if (!compact) Text(title, style = MaterialTheme.typography.headlineMedium)
            if (subtitle.isNotEmpty()) Text(subtitle, style = if (compact) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium, color = Quiet, modifier = Modifier.padding(top = if (compact) 0.dp else 4.dp), maxLines = if (compact) 1 else 2, overflow = TextOverflow.Ellipsis)
        }
        action?.invoke()
    }
}

fun progress(snapshot: Snapshot, bookId: String): Double = snapshot.positions.filter { it.bookId == bookId }.maxByOrNull { it.updatedAt }?.progression ?: 0.0
fun statusLabel(status: ReadingStatus): String = when (status) { ReadingStatus.NOT_STARTED -> "טרם נקרא"; ReadingStatus.READING -> "בקריאה"; ReadingStatus.FINISHED -> "הושלם" }
fun duration(value: Long): String { val minutes = value / 60000; val minuteText = if (minutes % 60 == 1L) "דקה אחת" else "${minutes % 60} דקות"; return if (minutes < 60) minuteText else (if (minutes / 60 == 1L) "שעה אחת" else "${minutes / 60} שעות") + (if (minutes % 60 > 0) " ו-$minuteText" else "") }
fun date(value: Long): String = if (value <= 0) "טרם נשמר" else Instant.ofEpochMilli(value).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("dd.MM.yyyy · HH:mm"))

@OptIn(ExperimentalLayoutApi::class)
@Composable private fun LibraryScreen(snapshot: Snapshot, onOpen: (Book) -> Unit, onDetails: (Book) -> Unit, onAdd: () -> Unit, search: suspend (String) -> Set<String>) {
    var query by remember { mutableStateOf("") }; var filter by remember { mutableStateOf("הכול") }; var shelf by remember { mutableStateOf("כל המדפים") }
    var grid by remember { mutableStateOf(true) }; var sort by remember { mutableIntStateOf(0) }; var sortMenu by remember { mutableStateOf(false) }
    val compact = LocalCompactHeight.current
    var showSearch by remember { mutableStateOf(false) }
    var indexedMatches by remember { mutableStateOf(emptySet<String>()) }
    LaunchedEffect(query, snapshot.books) { indexedMatches = if (query.isBlank()) emptySet() else search(query) }
    val allBooks = snapshot.books.filter { !it.hidden }
    val books = allBooks.filter { b ->
        val haystack = HebrewNormalizer.normalize(listOf(b.title, b.author, b.series, b.tags.joinToString(" ")).joinToString(" "))
        (haystack.contains(HebrewNormalizer.normalize(query)) || b.id in indexedMatches) && (filter == "הכול" || statusLabel(b.status) == filter || b.format.name == filter) && (shelf == "כל המדפים" || shelf in b.shelves)
    }.let { list -> when (sort) { 1 -> list.sortedBy { it.title }; 2 -> list.sortedBy { it.author }; 3 -> list.sortedByDescending { progress(snapshot, it.id) }; 4 -> list.sortedByDescending { b -> snapshot.sessions.filter { it.bookId == b.id }.sumOf { it.activeMillis } }; else -> list.sortedByDescending { b -> snapshot.positions.filter { it.bookId == b.id }.maxOfOrNull { it.updatedAt } ?: b.updatedAt } } }
    PageHeading("הספרייה שלי", if (allBooks.isEmpty()) "כל הספרים, במקום אחד" else "${allBooks.size} ספרים · נשמרים במכשיר") {
        FilledTonalButton(onClick = onAdd) { Icon(Icons.Outlined.Add, null); Spacer(Modifier.width(4.dp)); Text("הוספה") }
    }
    if (allBooks.isEmpty()) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 32.dp, vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Icon(Icons.AutoMirrored.Outlined.MenuBook, null, Modifier.size(76.dp), tint = Ink)
            Text("הספר הבא שלכם\nמתחיל כאן", style = MaterialTheme.typography.headlineLarge, modifier = Modifier.padding(top = 28.dp, bottom = 16.dp))
            Text("בחרו קובץ או תיקייה, ונינה תארגן את הספרים שלכם. הקריאה, הסימניות וההערות זמינות גם ללא חיבור לרשת", style = MaterialTheme.typography.bodyLarge, color = Quiet)
            Button(onClick = onAdd, modifier = Modifier.padding(top = 28.dp).heightIn(min = 52.dp)) { Text("הוספת הספר הראשון") }
            Text("ללא חשבון. בלי להזיז את הקבצים", style = MaterialTheme.typography.bodySmall, color = Quiet, modifier = Modifier.padding(top = 16.dp))
        }
        return
    }
    if (!compact || showSearch) OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 24.dp), placeholder = { Text("חיפוש ספר, מחבר או תגית") }, leadingIcon = { Icon(Icons.Outlined.Search, null) }, singleLine = true,
        trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Outlined.Close, "ניקוי חיפוש") } })
    Row(Modifier.fillMaxWidth().padding(top = if (compact) 0.dp else 12.dp).horizontalScroll(rememberScrollState()).padding(horizontal = 24.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("הכול", "בקריאה", "הושלם", "טרם נקרא", "EPUB", "PDF", "TXT", "DOCX").forEach { text -> FilterChip(selected = filter == text, onClick = { filter = text }, label = { Text(text) }) }
    }
    val shelves = allBooks.flatMap { it.shelves }.distinct().sorted()
    if (shelves.isNotEmpty()) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 24.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        (listOf("כל המדפים") + shelves).forEach { text -> FilterChip(selected = shelf == text, onClick = { shelf = text }, label = { Text(text) }, leadingIcon = { Icon(Icons.Outlined.Folder, null, Modifier.size(16.dp)) }) }
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("${books.size} ספרים", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, color = Quiet)
        if (compact) IconButton(onClick = { showSearch = !showSearch }) { Icon(Icons.Outlined.Search, if (showSearch) "סגירת חיפוש" else "פתיחת חיפוש") }
        Box {
            TextButton(onClick = { sortMenu = true }) { Icon(Icons.AutoMirrored.Outlined.Sort, null, Modifier.size(20.dp)); Spacer(Modifier.width(6.dp)); Text(listOf("עדכון אחרון", "שם הספר", "מחבר", "התקדמות", "זמן קריאה")[sort]) }
            DropdownMenu(sortMenu, { sortMenu = false }) { listOf("עדכון אחרון", "שם הספר", "מחבר", "התקדמות", "זמן קריאה").forEachIndexed { index, name -> DropdownMenuItem(text = { Text(name) }, onClick = { sort = index; sortMenu = false }) } }
        }
        IconButton(onClick = { grid = !grid }) { Icon(if (grid) Icons.AutoMirrored.Outlined.ViewList else Icons.Outlined.GridView, if (grid) "מעבר לרשימה" else "מעבר לכריכות") }
    }
    if (books.isEmpty()) Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(Icons.Outlined.SearchOff, null, Modifier.size(48.dp)); Text("לא נמצאו ספרים", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(top = 16.dp)); TextButton(onClick = { query = ""; filter = "הכול"; shelf = "כל המדפים" }) { Text("ניקוי חיפוש וסינון") }
    }
    else if (grid) LazyVerticalGrid(columns = GridCells.Adaptive(155.dp), modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 24.dp, end = 24.dp, bottom = 24.dp, top = 8.dp), horizontalArrangement = Arrangement.spacedBy(18.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
        items(books, key = { it.id }) { book -> BookTile(book, snapshot, onOpen, onDetails) }
    } else LazyColumn(contentPadding = PaddingValues(horizontal = 24.dp, vertical = 8.dp)) { items(books, key = { it.id }) { book ->
        Row(Modifier.fillMaxWidth().clickable { onOpen(book) }.padding(vertical = 18.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.AutoMirrored.Outlined.MenuBook, null, Modifier.size(32.dp)); Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) { Text(book.title, style = MaterialTheme.typography.titleLarge); Text("${book.author.ifBlank { "מחבר לא ידוע" }} · ${book.format}", style = MaterialTheme.typography.bodyMedium, color = Quiet); Text("${statusLabel(book.status)} · ${(progress(snapshot, book.id) * 100).toInt()}%", style = MaterialTheme.typography.labelMedium) }
            IconButton(onClick = { onDetails(book) }) { Icon(Icons.Outlined.MoreHoriz, "פרטי ${book.title}") }
        }; HorizontalDivider()
    } }
}

@Composable private fun BookTile(book: Book, snapshot: Snapshot, onOpen: (Book) -> Unit, onDetails: (Book) -> Unit) {
    val available = snapshot.sources.any { it.bookId == book.id && it.available }
    val context = LocalContext.current
    val cover by produceState<ImageBitmap?>(initialValue = null, book.id, book.updatedAt) {
        value = withContext(Dispatchers.IO) {
            val file = CoverStore(context).file(book.id)
            if (!file.isFile || file.length() > 4 * 1024 * 1024) return@withContext null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0 || bounds.outWidth > 20_000 || bounds.outHeight > 20_000) return@withContext null
            val options = BitmapFactory.Options().apply { inSampleSize = 1; while (bounds.outWidth / inSampleSize > 480 || bounds.outHeight / inSampleSize > 640) inSampleSize *= 2 }
            BitmapFactory.decodeFile(file.path, options)?.asImageBitmap()
        }
    }
    Column {
        if (cover != null) Image(cover!!, "כריכת ${book.title}", Modifier.fillMaxWidth().aspectRatio(if (LocalCompactHeight.current) 1.12f else .74f).border(1.dp, Rule).clickable { onOpen(book) },
            contentScale = ContentScale.Fit, colorFilter = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) }))
        else Column(Modifier.fillMaxWidth().aspectRatio(if (LocalCompactHeight.current) 1.12f else .74f).background(if (book.status == ReadingStatus.READING) Ink else MaterialTheme.colorScheme.surfaceVariant).border(1.dp, Ink).clickable { onOpen(book) }.padding(18.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Text(book.format.name, style = MaterialTheme.typography.labelSmall, color = if (book.status == ReadingStatus.READING) Color.White else Quiet)
            Text(book.title, style = MaterialTheme.typography.headlineSmall, maxLines = 5, overflow = TextOverflow.Ellipsis, color = if (book.status == ReadingStatus.READING) Color.White else Ink)
            Column { HorizontalDivider(color = if (book.status == ReadingStatus.READING) Rule else Ink); Text(book.author.ifBlank { "מחבר לא ידוע" }, style = MaterialTheme.typography.labelLarge, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 10.dp), color = if (book.status == ReadingStatus.READING) Color.White else Quiet) }
        }
        if (cover != null) Text(book.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(top = 8.dp)) { Text(if (!available) "קובץ לא זמין" else statusLabel(book.status), style = MaterialTheme.typography.labelLarge); Text("${(progress(snapshot, book.id) * 100).toInt()}% נקראו", style = MaterialTheme.typography.bodySmall, color = Quiet) }
            IconButton(onClick = { onDetails(book) }) { Icon(Icons.Outlined.MoreHoriz, "פרטי ${book.title}") }
        }
        if (progress(snapshot, book.id) > 0) LinearProgressIndicator(progress = { progress(snapshot, book.id).toFloat() }, modifier = Modifier.fillMaxWidth().height(2.dp), color = Ink, trackColor = Rule)
    }
}
