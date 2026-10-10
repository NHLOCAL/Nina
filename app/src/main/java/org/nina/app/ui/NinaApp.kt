package org.nina.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Dp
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable fun NinaApp(activity: MainActivity) {
    val snapshot by activity.repository.state.collectAsStateWithLifecycle()
    val message by activity.message.collectAsStateWithLifecycle()
    val incoming by activity.incomingBackup.collectAsStateWithLifecycle()
    val restoring by activity.restoring.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val snackbars = remember { SnackbarHostState() }
    var destination by rememberSaveable { mutableIntStateOf(0) }
    val destinationState = rememberSaveableStateHolder()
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
            Scaffold(containerColor = Paper, contentWindowInsets = WindowInsets.safeDrawing, snackbarHost = { SnackbarHost(snackbars) }, bottomBar = {
                if (!expanded && detailId == null) CompactNavigation(destination) { destination = it }
            }) { padding ->
                Row(Modifier.fillMaxSize().padding(padding)) {
                    if (expanded && detailId == null) NavigationRail(containerColor = Paper, modifier = Modifier.fillMaxHeight().padding(top = 16.dp)) {
                        destinations.forEachIndexed { index, d -> NavigationRailItem(selected = destination == index, onClick = { destination = index }, icon = { Icon(d.icon, null) }, label = { Text(d.title) }) }
                    }
                    Box(Modifier.weight(1f).fillMaxHeight()) {
                    Column(Modifier.fillMaxSize()) {
                        val detail = snapshot.books.find { it.id == detailId }
                        if (detail != null) {
                            TextButton(onClick = { detailId = null }, modifier = Modifier.padding(horizontal = 16.dp).heightIn(min = 48.dp)) {
                                Icon(Icons.AutoMirrored.Outlined.ArrowBack, null); Spacer(Modifier.width(8.dp)); Text("חזרה לספרייה")
                            }
                            BookDetails(detail, snapshot, onSave = { scope.launch { activity.repository.updateBook(it); activity.message.value = "פרטי הספר נשמרו" } }, onOpen = { activity.openBook(detail) }, onRemove = { scope.launch { activity.repository.removeBook(detail.id); detailId = null } }, onLocate = { activity.chooseFileForBook(detail.id) })
                        }
                        else destinationState.SaveableStateProvider(destination) { when (destination) {
                            0 -> LibraryScreen(snapshot, onOpen = { activity.openBook(it) }, onDetails = { detailId = it.id }, onAdd = { addMenu = true }, search = { activity.repository.searchBooks(it) },
                                onSave = { book -> scope.launch { activity.repository.updateBook(book) } }, onRemove = { book -> scope.launch { activity.repository.removeBook(book.id); activity.message.value = "הספר הוסר מהספרייה" } },
                                bottomContentPadding = if (scan != null) 104.dp else 24.dp)
                            1 -> NotebookScreen(snapshot, onOpen = { book, annotation -> activity.openBook(book, annotation.locator) }, onSave = { scope.launch { activity.repository.updateAnnotation(it) } }, onExport = { activity.includeAnnotations = true; activity.export(it) })
                            2 -> StatisticsScreen(snapshot) { activity.includeAnnotations = false; activity.export("report") }
                            3 -> SettingsScreen(snapshot, activity)
                        } }
                    }
                    scan?.let { info -> ScanProgress(info, { activity.cancelScan() }, Modifier.align(Alignment.BottomCenter).padding(horizontal = 16.dp, vertical = 8.dp)) }
                    }
                }
            }
            }
        }
        if (addMenu) AlertDialog(onDismissRequest = { addMenu = false }, icon = { Icon(Icons.Outlined.Add, null) }, title = { Text("מוסיפים לספרייה") }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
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

@Composable private fun CompactNavigation(selected: Int, onSelect: (Int) -> Unit) {
    val navigationHeight = if (LocalDensity.current.fontScale >= 1.5f) 104.dp else 72.dp
    Surface(color = Paper) {
        Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))) {
            HorizontalDivider(color = Rule)
            NavigationBar(modifier = Modifier.height(navigationHeight), containerColor = Paper, tonalElevation = 0.dp,
                windowInsets = WindowInsets(0, 0, 0, 0)) {
                destinations.forEachIndexed { index, destination ->
                    NavigationBarItem(selected = selected == index, onClick = { onSelect(index) },
                        icon = { Icon(destination.icon, null) },
                        label = { Text(destination.title, maxLines = 2, fontWeight = if (selected == index) FontWeight.Bold else FontWeight.Normal) },
                        colors = NavigationBarItemDefaults.colors(indicatorColor = MaterialTheme.colorScheme.primary,
                            selectedIconColor = MaterialTheme.colorScheme.onPrimary, selectedTextColor = MaterialTheme.colorScheme.primary))
                }
            }
        }
    }
}

@Composable private fun ScanProgress(info: WorkInfo, onCancel: () -> Unit, modifier: Modifier = Modifier) {
    Surface(modifier.fillMaxWidth(), color = Paper, shape = RoundedCornerShape(12.dp), border = BorderStroke(1.dp, Ink)) {
        Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.FolderOpen, null, Modifier.size(24.dp))
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text("סריקת הספרייה · ${info.progress.getInt("count", 0)} קבצים", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                Text(info.progress.getString("name").orEmpty().ifBlank { "מחפשים ספרים בתיקייה" }, style = MaterialTheme.typography.bodySmall, color = Quiet, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconButton(onClick = onCancel) { Icon(Icons.Outlined.Close, "ביטול סריקה") }
        }
    }
}

/** One contextual heading/action row; it replaces each screen's old heading. */
@Composable internal fun AppToolbar(title: String, titleExpands: Boolean = true,
    navigation: (@Composable () -> Unit)? = null, actions: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp).heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        navigation?.invoke()
        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold,
            modifier = (if (titleExpands) Modifier.weight(1f) else Modifier).semantics { heading() })
        actions()
    }
}

@Composable fun PageHeading(title: String, subtitle: String, action: (@Composable () -> Unit)? = null) {
    AppToolbar(title) { action?.invoke() }
    if (subtitle.isNotEmpty()) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Quiet,
        modifier = Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = 8.dp))
}

fun progress(snapshot: Snapshot, bookId: String): Double = snapshot.positions.filter { it.bookId == bookId }.maxByOrNull { it.updatedAt }?.progression ?: 0.0
fun statusLabel(status: ReadingStatus): String = when (status) { ReadingStatus.NOT_STARTED -> "טרם נקרא"; ReadingStatus.READING -> "בקריאה"; ReadingStatus.FINISHED -> "הושלם" }
fun duration(value: Long): String { val minutes = value / 60000; val minuteText = if (minutes % 60 == 1L) "דקה אחת" else "${minutes % 60} דקות"; return if (minutes < 60) minuteText else (if (minutes / 60 == 1L) "שעה אחת" else "${minutes / 60} שעות") + (if (minutes % 60 > 0) " ו-$minuteText" else "") }
fun date(value: Long): String = if (value <= 0) "טרם נשמר" else Instant.ofEpochMilli(value).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("dd.MM.yyyy · HH:mm"))

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable internal fun LibraryScreen(snapshot: Snapshot, onOpen: (Book) -> Unit, onDetails: (Book) -> Unit, onAdd: () -> Unit, search: suspend (String) -> Set<String>,
    onSave: (Book) -> Unit, onRemove: (Book) -> Unit, bottomContentPadding: Dp = 24.dp) {
    val compact = LocalCompactHeight.current
    val fontScale = LocalDensity.current.fontScale
    var query by rememberSaveable { mutableStateOf("") }
    var statusFilter by rememberSaveable { mutableStateOf("כל המצבים") }
    var formatFilter by rememberSaveable { mutableStateOf("כל הפורמטים") }
    var shelf by rememberSaveable { mutableStateOf("כל המדפים") }
    var filterMenu by remember { mutableStateOf(false) }
    var viewMenu by remember { mutableStateOf(false) }
    var view by rememberSaveable { mutableIntStateOf(if (compact && fontScale >= 1.5f) 1 else 0) }
    var folderId by rememberSaveable { mutableStateOf<String?>(null) }
    var sort by rememberSaveable { mutableIntStateOf(0) }; var sortMenu by remember { mutableStateOf(false) }
    var showSearch by rememberSaveable { mutableStateOf(!compact) }
    var menuBookId by rememberSaveable { mutableStateOf<String?>(null) }
    var removalBookId by rememberSaveable { mutableStateOf<String?>(null) }
    var indexedMatches by remember { mutableStateOf(emptySet<String>()) }
    LaunchedEffect(query, snapshot.books) { indexedMatches = if (query.isBlank()) emptySet() else search(query) }
    val allBooks = snapshot.books.filter { !it.hidden }
    val folders = remember(allBooks, snapshot.sources) { libraryFolders(allBooks, snapshot.sources) }
    val currentFolder = folders.firstOrNull { it.id == folderId }
    LaunchedEffect(folders) { if (folderId != null && currentFolder == null) folderId = null }
    BackHandler(view == 2 && folderId != null && menuBookId == null && removalBookId == null) { folderId = currentFolder?.parentId }
    val books = allBooks.filter { b ->
        val haystack = HebrewNormalizer.normalize(listOf(b.title, b.author, b.series, b.tags.joinToString(" ")).joinToString(" "))
        (haystack.contains(HebrewNormalizer.normalize(query)) || b.id in indexedMatches) && (statusFilter == "כל המצבים" || statusLabel(b.status) == statusFilter) && (formatFilter == "כל הפורמטים" || b.format.name == formatFilter) && (shelf == "כל המדפים" || shelf in b.shelves)
    }.let { list -> when (sort) { 1 -> list.sortedBy { it.title }; 2 -> list.sortedBy { it.author }; 3 -> list.sortedByDescending { progress(snapshot, it.id) }; 4 -> list.sortedByDescending { b -> snapshot.sessions.filter { it.bookId == b.id }.sumOf { it.activeMillis } }; else -> list.sortedByDescending { b -> snapshot.positions.filter { it.bookId == b.id }.maxOfOrNull { it.updatedAt } ?: b.updatedAt } } }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val inlineSearch = allBooks.isNotEmpty() && maxWidth >= 560.dp && fontScale <= 1.3f
        Column {
            AppToolbar("ספרייה", titleExpands = !inlineSearch) {
                if (inlineSearch) LibrarySearch(query, { query = it }, Modifier.weight(1f))
                else if (allBooks.isNotEmpty()) IconButton(onClick = { showSearch = !showSearch }) { Icon(Icons.Outlined.Search, if (showSearch) "סגירת חיפוש" else "פתיחת חיפוש") }
                FilledTonalButton(onClick = onAdd, modifier = Modifier.heightIn(min = 48.dp), contentPadding = PaddingValues(horizontal = 12.dp)) {
                    Icon(Icons.Outlined.Add, null, Modifier.size(20.dp)); Spacer(Modifier.width(4.dp)); Text("הוספה")
                }
            }
            if (allBooks.isNotEmpty() && !inlineSearch && showSearch) LibrarySearch(query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 24.dp))
        }
    }
    if (allBooks.isEmpty()) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 32.dp, vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Icon(Icons.AutoMirrored.Outlined.MenuBook, null, Modifier.size(76.dp), tint = Ink)
            Text("אין ספרים בספרייה", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(top = 24.dp, bottom = 12.dp))
            Text("בחרו קובץ EPUB, PDF, TXT או DOCX, או תיקייה לסריקה", style = MaterialTheme.typography.bodyLarge, color = Quiet)
            Button(onClick = onAdd, modifier = Modifier.padding(top = 28.dp).heightIn(min = 52.dp)) { Text("הוספת הספר הראשון") }
        }
        return
    }
    val shelves = allBooks.flatMap { it.shelves }.distinct().sorted()
    val activeFilters = listOfNotNull(statusFilter.takeUnless { it == "כל המצבים" },
        formatFilter.takeUnless { it == "כל הפורמטים" }, shelf.takeUnless { it == "כל המדפים" })
    val sortNames = listOf("עדכון אחרון", "שם הספר", "מחבר", "התקדמות", "זמן קריאה")
    val viewNames = listOf("כריכות", "רשימה", "תיקיות")
    val visibleCount = if (view == 2 && currentFolder != null) books.count { it.id in currentFolder.descendantBookIds } else books.size
    FlowRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.Center,
        horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(Modifier.heightIn(min = 48.dp).padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
            Text(bookCount(visibleCount), style = MaterialTheme.typography.labelLarge, color = Quiet)
        }
        TextButton(onClick = { filterMenu = true }, modifier = Modifier.heightIn(min = 48.dp)) {
            Icon(Icons.Outlined.FilterList, null, Modifier.size(20.dp)); Spacer(Modifier.width(6.dp))
            Text("סינון: ${activeFilters.joinToString(" · ").ifBlank { "הכול" }}")
        }
        Box {
            TextButton(onClick = { sortMenu = true }, modifier = Modifier.heightIn(min = 48.dp)) {
                Icon(Icons.AutoMirrored.Outlined.Sort, null, Modifier.size(20.dp)); Spacer(Modifier.width(6.dp))
                Text("מיון: ${sortNames[sort]}")
            }
            DropdownMenu(sortMenu, { sortMenu = false }) {
                sortNames.forEachIndexed { index, name -> DropdownMenuItem(text = { Text(name) },
                    modifier = Modifier.heightIn(min = 48.dp).semantics { selected = sort == index },
                    leadingIcon = { if (sort == index) Icon(Icons.Outlined.Check, null) },
                    onClick = { sort = index; sortMenu = false }) }
            }
        }
        Box {
            TextButton(onClick = { viewMenu = true }, modifier = Modifier.heightIn(min = 48.dp)) {
                Icon(when (view) { 1 -> Icons.AutoMirrored.Outlined.ViewList; 2 -> Icons.Outlined.FolderOpen; else -> Icons.Outlined.GridView }, null, Modifier.size(20.dp))
                Spacer(Modifier.width(6.dp)); Text("תצוגה: ${viewNames[view]}")
            }
            DropdownMenu(viewMenu, { viewMenu = false }) {
                viewNames.forEachIndexed { index, name -> DropdownMenuItem(text = { Text(name) },
                    modifier = Modifier.heightIn(min = 48.dp).semantics { selected = view == index; contentDescription = "תצוגת $name" },
                    leadingIcon = { if (view == index) Icon(Icons.Outlined.Check, null) },
                    onClick = { view = index; viewMenu = false }) }
            }
        }
        if (activeFilters.isNotEmpty()) TextButton(onClick = { statusFilter = "כל המצבים"; formatFilter = "כל הפורמטים"; shelf = "כל המדפים" },
            modifier = Modifier.heightIn(min = 48.dp)) { Text("ניקוי סינון") }
    }
    HorizontalDivider(Modifier.padding(horizontal = 24.dp), color = Rule)
    if (filterMenu) LibraryFiltersDialog(statusFilter, formatFilter, shelf, shelves,
        onStatus = { statusFilter = it }, onFormat = { formatFilter = it }, onShelf = { shelf = it },
        onClear = { statusFilter = "כל המצבים"; formatFilter = "כל הפורמטים"; shelf = "כל המדפים" }, onDismiss = { filterMenu = false })
    if (view == 2) {
        LibraryFolderBreadcrumbs(currentFolder, folders, onNavigate = { folderId = it })
        val bookIds = books.mapTo(hashSetOf()) { it.id }
        val children = folders.filter { it.parentId == folderId && it.descendantBookIds.any { id -> id in bookIds } }.sortedBy { it.name }
        val folderBooks = books.filter { it.id in currentFolder?.bookIds.orEmpty() }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 4.dp, bottom = bottomContentPadding)) {
            items(children, key = { "folder:${it.id}" }) { folder ->
                LibraryFolderRow(folder, folder.descendantBookIds.count { it in bookIds }) { folderId = folder.id }
                HorizontalDivider(color = Rule)
            }
            items(folderBooks, key = { "book:${it.id}" }) { book ->
                LibraryBookRow(book, snapshot, onOpen) { menuBookId = it.id }
                HorizontalDivider(color = Rule)
            }
            if (children.isEmpty() && folderBooks.isEmpty()) item {
                Column(Modifier.fillMaxWidth().padding(vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Outlined.SearchOff, null, Modifier.size(40.dp))
                    Text("לא נמצאו ספרים בתיקייה", Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleMedium)
                    if (query.isNotBlank() || activeFilters.isNotEmpty()) TextButton(onClick = { query = ""; statusFilter = "כל המצבים"; formatFilter = "כל הפורמטים"; shelf = "כל המדפים" }) { Text("ניקוי חיפוש וסינון") }
                }
            }
        }
    } else if (books.isEmpty()) Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(Icons.Outlined.SearchOff, null, Modifier.size(48.dp)); Text("לא נמצאו ספרים", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(top = 16.dp)); TextButton(onClick = { query = ""; statusFilter = "כל המצבים"; formatFilter = "כל הפורמטים"; shelf = "כל המדפים" }) { Text("ניקוי חיפוש וסינון") }
    }
    else if (view == 0) LazyVerticalGrid(columns = GridCells.Adaptive(155.dp), modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 24.dp, end = 24.dp, bottom = bottomContentPadding, top = 8.dp), horizontalArrangement = Arrangement.spacedBy(18.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
        items(books, key = { it.id }) { book -> BookTile(book, snapshot, onOpen, onOptions = { menuBookId = it.id }) }
    } else LazyColumn(contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 8.dp, bottom = bottomContentPadding)) { items(books, key = { it.id }) { book ->
        LibraryBookRow(book, snapshot, onOpen) { menuBookId = it.id }; HorizontalDivider()
    } }
    snapshot.books.find { it.id == menuBookId }?.let { book ->
        BookActions(book, snapshot, onDismiss = { menuBookId = null }, onOpen = { menuBookId = null; onOpen(book) },
            onDetails = { menuBookId = null; onDetails(book) }, onStatus = { status ->
                val now = System.currentTimeMillis()
                onSave(book.copy(status = status, startedAt = if (status == ReadingStatus.NOT_STARTED) null else book.startedAt ?: if (status == ReadingStatus.READING) now else null,
                    finishedAt = if (status == ReadingStatus.FINISHED) book.finishedAt ?: now else null, metadataEdited = true))
                menuBookId = null
            }, onRemove = { menuBookId = null; removalBookId = book.id })
    }
    snapshot.books.find { it.id == removalBookId }?.let { book ->
        AlertDialog(onDismissRequest = { removalBookId = null }, icon = { Icon(Icons.Outlined.DeleteOutline, null) }, title = { Text("להסיר את הספר מהספרייה?") },
            text = { Text("${book.title}\n\nקובץ המקור, ההיסטוריה וההערות נשמרים. אפשר לשייך את הספר מחדש באמצעות אותו קובץ") },
            confirmButton = { Button(onClick = { removalBookId = null; onRemove(book) }) { Text("הסרה מהספרייה") } },
            dismissButton = { TextButton(onClick = { removalBookId = null }) { Text("ביטול") } })
    }
}

private fun bookCount(count: Int) = if (count == 1) "ספר אחד" else "$count ספרים"

@OptIn(ExperimentalLayoutApi::class)
@Composable private fun LibraryFiltersDialog(status: String, format: String, shelf: String, shelves: List<String>,
    onStatus: (String) -> Unit, onFormat: (String) -> Unit, onShelf: (String) -> Unit, onClear: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(onDismissRequest = onDismiss, title = { Text("סינון הספרייה") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Text("מצב קריאה", style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                (listOf("כל המצבים") + ReadingStatus.entries.map(::statusLabel)).forEach { name ->
                    LibraryFilter(name, status == name) { onStatus(name) }
                }
            }
            HorizontalDivider(Modifier.padding(vertical = 12.dp))
            Text("פורמט", style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                (listOf("כל הפורמטים") + BookFormat.entries.map { it.name }).forEach { name ->
                    LibraryFilter(name, format == name) { onFormat(name) }
                }
            }
            if (shelves.isNotEmpty()) {
                HorizontalDivider(Modifier.padding(vertical = 12.dp))
                Text("מדף", style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    (listOf("כל המדפים") + shelves).forEach { name -> LibraryFilter(name, shelf == name) { onShelf(name) } }
                }
            }
        }
    }, confirmButton = { TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) { Text("סיום") } },
        dismissButton = { TextButton(onClick = onClear, modifier = Modifier.heightIn(min = 48.dp)) { Text("ניקוי סינון") } })
}

@Composable private fun LibraryFolderBreadcrumbs(current: LibraryFolder?, folders: List<LibraryFolder>, onNavigate: (String?) -> Unit) {
    if (current == null) return
    val ancestors = remember(current, folders) {
        generateSequence(current) { folder -> folders.firstOrNull { it.id == folder.parentId } }.toList().asReversed()
    }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { onNavigate(current.parentId) }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "תיקיית האב") }
        TextButton(onClick = { onNavigate(null) }) { Text("כל התיקיות") }
        ancestors.forEach { folder ->
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, Modifier.size(16.dp), tint = Quiet)
            TextButton(onClick = { onNavigate(folder.id) }) {
                Text(folder.name, fontWeight = if (folder.id == current.id) FontWeight.Bold else FontWeight.Normal,
                    modifier = if (folder.id == current.id) Modifier.semantics { heading() } else Modifier)
            }
        }
    }
}

@Composable private fun LibraryFolderRow(folder: LibraryFolder, count: Int, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 64.dp).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Outlined.Folder, null, Modifier.size(28.dp)); Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(folder.name, style = MaterialTheme.typography.titleMedium)
            Text(bookCount(count), style = MaterialTheme.typography.bodySmall, color = Quiet)
        }
        Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = Quiet)
    }
}

@Composable private fun LibraryBookRow(book: Book, snapshot: Snapshot, onOpen: (Book) -> Unit, onOptions: (Book) -> Unit) {
    Row(Modifier.fillMaxWidth().combinedClickable(onClick = { onOpen(book) }, onLongClick = { onOptions(book) }, onLongClickLabel = "אפשרויות הספר").padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.AutoMirrored.Outlined.MenuBook, null, Modifier.size(32.dp)); Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(book.title, style = MaterialTheme.typography.titleLarge)
            Text("${book.author.ifBlank { "מחבר לא ידוע" }} · ${book.format}", style = MaterialTheme.typography.bodyMedium, color = Quiet)
            Text("${statusLabel(book.status)} · ${(progress(snapshot, book.id) * 100).toInt()}%", style = MaterialTheme.typography.labelMedium)
        }
        IconButton(onClick = { onOptions(book) }) { Icon(Icons.Outlined.MoreHoriz, "אפשרויות ${book.title}") }
    }
}

@Composable private fun LibrarySearch(query: String, onQuery: (String) -> Unit, modifier: Modifier = Modifier) {
    OutlinedTextField(query, onQuery, modifier, placeholder = { Text("חיפוש ספר, מחבר או תגית", maxLines = 1, overflow = TextOverflow.Ellipsis) },
        leadingIcon = { Icon(Icons.Outlined.Search, null) }, singleLine = true,
        trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { onQuery("") }) { Icon(Icons.Outlined.Close, "ניקוי חיפוש") } })
}

@Composable private fun LibraryFilter(title: String, selected: Boolean, icon: ImageVector? = null, onClick: () -> Unit) {
    Column(Modifier.selectable(selected = selected, role = Role.RadioButton, onClick = onClick).heightIn(min = 48.dp).padding(horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            icon?.let { Icon(it, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)) }
            Text(title, style = MaterialTheme.typography.labelLarge, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal, color = if (selected) Ink else Quiet)
        }
        Box(Modifier.padding(top = 6.dp).height(2.dp).width(28.dp).background(if (selected) Ink else Color.Transparent))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun BookActions(book: Book, snapshot: Snapshot, onDismiss: () -> Unit, onOpen: () -> Unit, onDetails: () -> Unit,
    onStatus: (ReadingStatus) -> Unit, onRemove: () -> Unit) {
    val sheetHeight = LocalConfiguration.current.screenHeightDp.dp * .5f
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Paper,
            dragHandle = null) {
            Column(Modifier.fillMaxWidth().heightIn(max = sheetHeight).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))) {
                Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp, top = 8.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(book.title, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
                        Text("${book.format.name} · ${statusLabel(book.status)}", style = MaterialTheme.typography.bodySmall, color = Quiet, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    IconButton(onClick = onDismiss) { Icon(Icons.Outlined.Close, "סגירת אפשרויות הספר") }
                }
                HorizontalDivider(color = Rule)
                LazyColumn(Modifier.fillMaxWidth(), contentPadding = PaddingValues(bottom = 8.dp)) {
                    item { BookAction(Icons.AutoMirrored.Outlined.MenuBook, if (progress(snapshot, book.id) > 0) "המשך קריאה" else "פתיחת הספר", onOpen) }
                    item { BookAction(Icons.Outlined.Info, "פרטים, תגיות ומדפים", onDetails) }
                    item { Text("מצב קריאה", Modifier.padding(start = 24.dp, end = 24.dp, top = 12.dp, bottom = 4.dp), style = MaterialTheme.typography.labelLarge, color = Quiet) }
                    items(ReadingStatus.entries) { status ->
                        Row(Modifier.fillMaxWidth().selectable(selected = book.status == status, role = Role.RadioButton, onClick = { onStatus(status) }).heightIn(min = 48.dp).padding(horizontal = 24.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(when (status) { ReadingStatus.NOT_STARTED -> Icons.Outlined.Book; ReadingStatus.READING -> Icons.AutoMirrored.Outlined.MenuBook; ReadingStatus.FINISHED -> Icons.Outlined.DoneAll }, null)
                            Text(statusLabel(status), Modifier.weight(1f).padding(horizontal = 16.dp), style = MaterialTheme.typography.bodyLarge, fontWeight = if (book.status == status) FontWeight.Bold else FontWeight.Normal)
                            RadioButton(selected = book.status == status, onClick = null)
                        }
                    }
                    item { HorizontalDivider(Modifier.padding(vertical = 8.dp), color = Rule); BookAction(Icons.Outlined.DeleteOutline, "הסרה מהספרייה", onRemove) }
                }
            }
    }
}

@Composable private fun BookAction(icon: ImageVector, title: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 52.dp).padding(horizontal = 24.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null)
        Text(title, Modifier.padding(start = 16.dp), style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable private fun BookTile(book: Book, snapshot: Snapshot, onOpen: (Book) -> Unit, onOptions: (Book) -> Unit) {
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
    Column(Modifier.combinedClickable(onClick = { onOpen(book) }, onLongClick = { onOptions(book) }, onLongClickLabel = "אפשרויות הספר")) {
        if (cover != null) Image(cover!!, "כריכת ${book.title}", Modifier.fillMaxWidth().aspectRatio(if (LocalCompactHeight.current) 1.12f else .74f).border(1.dp, Rule),
            contentScale = ContentScale.Fit, colorFilter = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) }))
        else Column(Modifier.fillMaxWidth().aspectRatio(if (LocalCompactHeight.current) 1.12f else .74f).background(if (book.status == ReadingStatus.READING) Ink else MaterialTheme.colorScheme.surfaceVariant).border(1.dp, Ink).padding(18.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Text(book.format.name, style = MaterialTheme.typography.labelSmall, color = if (book.status == ReadingStatus.READING) Color.White else Quiet)
            Text(book.title, style = MaterialTheme.typography.headlineSmall, maxLines = 5, overflow = TextOverflow.Ellipsis, color = if (book.status == ReadingStatus.READING) Color.White else Ink)
            Column { HorizontalDivider(color = if (book.status == ReadingStatus.READING) Rule else Ink); Text(book.author.ifBlank { "מחבר לא ידוע" }, style = MaterialTheme.typography.labelLarge, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 10.dp), color = if (book.status == ReadingStatus.READING) Color.White else Quiet) }
        }
        if (cover != null) Text(book.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(top = 8.dp)) { Text(if (!available) "קובץ לא זמין" else statusLabel(book.status), style = MaterialTheme.typography.labelLarge); Text("${(progress(snapshot, book.id) * 100).toInt()}% נקראו", style = MaterialTheme.typography.bodySmall, color = Quiet) }
            IconButton(onClick = { onOptions(book) }) { Icon(Icons.Outlined.MoreHoriz, "אפשרויות ${book.title}") }
        }
        if (progress(snapshot, book.id) > 0) LinearProgressIndicator(progress = { progress(snapshot, book.id).toFloat() }, modifier = Modifier.fillMaxWidth().height(2.dp), color = Ink, trackColor = Rule)
    }
}
