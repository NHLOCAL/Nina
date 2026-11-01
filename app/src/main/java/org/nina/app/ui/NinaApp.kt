package org.nina.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.res.painterResource
import org.nina.app.R
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.platform.testTag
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
import androidx.compose.ui.draw.drawWithContent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import android.graphics.BitmapFactory

private data class Destination(val title: String, val icon: ImageVector)
private val destinations = listOf(Destination("ספרייה", Icons.AutoMirrored.Outlined.MenuBook), Destination("מחברת", Icons.AutoMirrored.Outlined.Notes), Destination("סטטיסטיקות", Icons.Outlined.BarChart), Destination("הגדרות", Icons.Outlined.Tune))
val LocalCompactHeight = staticCompositionLocalOf { false }

@OptIn(ExperimentalMaterial3Api::class)
@Composable fun NinaApp(activity: MainActivity) {
    val loadedSnapshot by activity.repository.loadedState.collectAsStateWithLifecycle()
    val snapshot = loadedSnapshot ?: Snapshot()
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
            val expanded = maxWidth >= 600.dp && LocalDensity.current.fontScale < 1.5f
            val compactHeight = maxHeight < 500.dp || maxWidth > maxHeight
            CompositionLocalProvider(LocalCompactHeight provides compactHeight) {
            Scaffold(containerColor = Paper, contentWindowInsets = WindowInsets.safeDrawing, snackbarHost = { SnackbarHost(snackbars) }, bottomBar = {
                if (!expanded && detailId == null) CompactNavigation(destination) { destination = it }
            }) { padding ->
                Row(Modifier.fillMaxSize().padding(padding)) {
                    if (expanded && detailId == null) LibraryNavigation(destination) { destination = it }
                    Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.TopCenter) {
                    Box(Modifier.widthIn(max = if (destination == 0) 1120.dp else 840.dp).fillMaxSize()) {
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
                                bottomContentPadding = if (scan != null) 104.dp else 24.dp, loaded = loadedSnapshot != null)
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
            if (restoring) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 16.dp), color = MaterialTheme.colorScheme.primary)
        } }, confirmButton = { Button(enabled = !restoring, onClick = { activity.restore(false) }) { Text("מיזוג נתונים") } }, dismissButton = {
            Row { TextButton(enabled = !restoring, onClick = { activity.dismissBackup() }) { Text("ביטול") }; TextButton(enabled = !restoring, onClick = { activity.restore(true) }) { Text("שחזור מלא") } }
        }) }
    }
}

/** A labeled bookshelf rail belongs on the leading (right) edge of a Hebrew workspace. */
@Composable private fun LibraryNavigation(selected: Int, onSelect: (Int) -> Unit) {
    Row(Modifier.fillMaxHeight()) {
        Column(Modifier.width(96.dp).fillMaxHeight().padding(horizontal = 8.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            NinaBrand(56.dp)
            Spacer(Modifier.height(8.dp))
            Text("נינה", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
            Text("מקום לקרוא", style = MaterialTheme.typography.labelSmall, color = Quiet)
            Spacer(Modifier.height(32.dp))
            destinations.forEachIndexed { index, destination ->
                val active = selected == index
                Surface(color = if (active) MaterialTheme.colorScheme.primaryContainer else Color.Transparent, contentColor = if (active) MaterialTheme.colorScheme.onPrimaryContainer else Ink,
                    border = if (active) BorderStroke(1.dp, MaterialTheme.colorScheme.primary) else null,
                    shape = MaterialTheme.shapes.small, modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
                    Column(Modifier.selectable(active, role = Role.Tab, onClick = { onSelect(index) })
                        .fillMaxWidth().heightIn(min = 72.dp).padding(vertical = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(destination.icon, null, Modifier.size(24.dp))
                        Text(destination.title, style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal)
                    }
                }
            }
        }
        VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

@Composable private fun CompactNavigation(selected: Int, onSelect: (Int) -> Unit) {
    val navigationHeight = if (LocalDensity.current.fontScale >= 1.5f) 104.dp else 72.dp
    Surface(color = Paper) {
        Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))) {
            HorizontalDivider(color = Rule)
            Row(Modifier.fillMaxWidth().heightIn(min = navigationHeight).selectableGroup()) {
                destinations.forEachIndexed { index, destination ->
                    val active = selected == index
                    Column(Modifier.weight(1f).heightIn(min = navigationHeight)
                        .selectable(active, role = Role.Tab, onClick = { onSelect(index) })
                        .padding(horizontal = 6.dp, vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Surface(color = if (active) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                            contentColor = if (active) MaterialTheme.colorScheme.onPrimaryContainer else Ink,
                            border = if (active) BorderStroke(1.dp, MaterialTheme.colorScheme.primary) else null,
                            shape = MaterialTheme.shapes.small) {
                            Box(Modifier.size(width = 48.dp, height = 32.dp), contentAlignment = Alignment.Center) {
                                Icon(destination.icon, null, Modifier.size(24.dp))
                            }
                        }
                        Text(destination.title, maxLines = 2, style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    }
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

/** The artwork is decorative when the adjacent heading already names the screen. */
@Composable private fun NinaBrand(size: Dp) {
    Image(painterResource(R.drawable.nina_brand), null, Modifier.size(size), contentScale = ContentScale.Fit)
}

/** One contextual heading/action row; it replaces each screen's old heading. */
@Composable internal fun AppToolbar(title: String, titleExpands: Boolean = true,
    navigation: (@Composable () -> Unit)? = null, actions: @Composable RowScope.() -> Unit = {}) {
    val compact = LocalCompactHeight.current
    Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = if (compact) 2.dp else 12.dp).heightIn(min = if (compact) 48.dp else 56.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        navigation?.invoke()
        if (navigation == null && LocalConfiguration.current.screenWidthDp < 600 && LocalDensity.current.fontScale < 1.5f) NinaBrand(if (compact) 32.dp else 40.dp)
        Text(title, style = if (compact) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold,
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
    onSave: (Book) -> Unit, onRemove: (Book) -> Unit, bottomContentPadding: Dp = 24.dp, loaded: Boolean = true) {
    val compact = LocalCompactHeight.current
    val fontScale = LocalDensity.current.fontScale
    val compactTools = compact && fontScale > 1.3f
    var query by rememberSaveable { mutableStateOf("") }
    var statusFilter by rememberSaveable { mutableStateOf("כל המצבים") }
    var formatFilter by rememberSaveable { mutableStateOf("כל הפורמטים") }
    var shelf by rememberSaveable { mutableStateOf("כל המדפים") }
    var filterMenu by remember { mutableStateOf(false) }
    var toolsMenu by remember { mutableStateOf(false) }
    var viewMenu by remember { mutableStateOf(false) }
    var view by rememberSaveable { mutableIntStateOf(if (compact && fontScale >= 1.5f) 1 else 0) }
    var folderId by rememberSaveable { mutableStateOf<String?>(null) }
    var sort by rememberSaveable { mutableIntStateOf(0) }; var sortMenu by remember { mutableStateOf(false) }
    var showSearch by rememberSaveable { mutableStateOf(false) }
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
        val inlineSearch = allBooks.isNotEmpty() && maxWidth >= 840.dp && fontScale <= 1.3f
        Column {
            AppToolbar("ספרייה", titleExpands = !inlineSearch) {
                if (compactTools && allBooks.isNotEmpty()) TextButton(onClick = { toolsMenu = true },
                    modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "כלי הספרייה" }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
                    Icon(Icons.Outlined.Tune, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("כלים", style = MaterialTheme.typography.labelLarge)
                }
                else if (inlineSearch) LibrarySearch(query, { query = it }, Modifier.weight(1f))
                else if (allBooks.isNotEmpty()) IconButton(onClick = { showSearch = !showSearch }) { Icon(Icons.Outlined.Search, if (showSearch) "סגירת חיפוש" else "פתיחת חיפוש") }
                OutlinedButton(onClick = onAdd, modifier = Modifier.heightIn(min = 48.dp), border = BorderStroke(1.dp, Ink), shape = MaterialTheme.shapes.small, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)) {
                    Icon(Icons.Outlined.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("הוספה", style = MaterialTheme.typography.labelLarge)
                }
            }
            if (allBooks.isNotEmpty() && !compactTools && !inlineSearch && showSearch) LibrarySearch(query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 24.dp))
        }
    }
    // Before the first database read, paint a blank page instead of the empty state (no spinner on E Ink).
    if (!loaded) { Box(Modifier.fillMaxSize().testTag("library-loading")); return }
    if (allBooks.isEmpty()) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 32.dp, vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            NinaBrand(112.dp)
            Text("אין ספרים בספרייה", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(top = 24.dp, bottom = 12.dp))
            Text("בחרו קובץ EPUB, PDF, TXT או DOCX, או תיקייה לסריקה", style = MaterialTheme.typography.bodyLarge, color = Quiet)
            Button(onClick = onAdd, modifier = Modifier.padding(top = 20.dp).heightIn(min = 48.dp), contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp)) { Icon(Icons.Outlined.Add, null, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)); Text("הוספת הספר הראשון") }
        }
        return
    }
    val shelves = allBooks.flatMap { it.shelves }.distinct().sorted()
    val activeFilters = listOfNotNull(statusFilter.takeUnless { it == "כל המצבים" },
        formatFilter.takeUnless { it == "כל הפורמטים" }, shelf.takeUnless { it == "כל המדפים" })
    val sortNames = listOf("עדכון אחרון", "שם הספר", "מחבר", "התקדמות", "זמן קריאה")
    val viewNames = listOf("כריכות", "רשימה", "תיקיות")
    val visibleCount = if (view == 2 && currentFolder != null) books.count { it.id in currentFolder.descendantBookIds } else books.size
    val filterLabel = when (activeFilters.size) { 0 -> "הכול"; 1 -> activeFilters.first(); else -> "${activeFilters.size} מסננים" }
    if (!compactTools) {
        FlowRow(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            LibraryChoiceControl("סינון", filterLabel, active = activeFilters.isNotEmpty()) { filterMenu = true }
            LibraryChoiceControl("מיון", sortNames[sort]) { sortMenu = true }
            LibraryChoiceControl("תצוגה", viewNames[view]) { viewMenu = true }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp).heightIn(min = 24.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(bookCount(visibleCount), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = Quiet)
            if (activeFilters.isNotEmpty()) TextButton(onClick = { statusFilter = "כל המצבים"; formatFilter = "כל הפורמטים"; shelf = "כל המדפים" },
                modifier = Modifier.heightIn(min = 48.dp), contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp)) { Icon(Icons.Outlined.Close, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text("ניקוי סינון", style = MaterialTheme.typography.labelLarge) }
        }
        if (activeFilters.isNotEmpty()) Text(activeFilters.joinToString(" · "), Modifier.padding(start = 24.dp, end = 24.dp, bottom = 4.dp), style = MaterialTheme.typography.bodySmall)
    }
    HorizontalDivider(Modifier.padding(horizontal = 24.dp), color = Rule)
    if (toolsMenu) CollectionToolsDialog("כלי הספרייה", "הצגת הספרים", onDismiss = { toolsMenu = false }) {
        Text(bookCount(visibleCount), style = MaterialTheme.typography.bodyMedium, color = Quiet)
        LibrarySearch(query, { query = it }, Modifier.fillMaxWidth())
        LibraryChoiceControl("סינון", filterLabel, Modifier.fillMaxWidth(), active = activeFilters.isNotEmpty(), compact = true) { toolsMenu = false; filterMenu = true }
        LibraryChoiceControl("מיון", sortNames[sort], Modifier.fillMaxWidth(), compact = true) { toolsMenu = false; sortMenu = true }
        LibraryChoiceControl("תצוגה", viewNames[view], Modifier.fillMaxWidth(), compact = true) { toolsMenu = false; viewMenu = true }
        if (activeFilters.isNotEmpty()) Text(activeFilters.joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
        if (query.isNotBlank() || activeFilters.isNotEmpty()) TextButton(onClick = { query = ""; statusFilter = "כל המצבים"; formatFilter = "כל הפורמטים"; shelf = "כל המדפים" }, modifier = Modifier.heightIn(min = 48.dp)) { Text("ניקוי חיפוש וסינון") }
    }
    if (sortMenu) NinaChoiceDialog("מיון הספרייה", sortNames, sort,
        onSelect = { sort = it; sortMenu = false }, onDismiss = { sortMenu = false })
    if (viewMenu) NinaChoiceDialog("תצוגת הספרייה", viewNames, view,
        onSelect = { view = it; viewMenu = false }, onDismiss = { viewMenu = false }, optionDescriptions = viewNames.map { "תצוגת $it" })
    if (filterMenu) LibraryFiltersDialog(statusFilter, formatFilter, shelf, shelves,
        onStatus = { statusFilter = it }, onFormat = { formatFilter = it }, onShelf = { shelf = it },
        onClear = { statusFilter = "כל המצבים"; formatFilter = "כל הפורמטים"; shelf = "כל המדפים" }, onDismiss = { filterMenu = false })
    if (view == 2) {
        if (!compactTools) LibraryFolderBreadcrumbs(currentFolder, folders, onNavigate = { folderId = it })
        val bookIds = books.mapTo(hashSetOf()) { it.id }
        val children = folders.filter { it.parentId == folderId && it.descendantBookIds.any { id -> id in bookIds } }.sortedBy { it.name }
        val folderBooks = books.filter { it.id in currentFolder?.bookIds.orEmpty() }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 4.dp, bottom = bottomContentPadding)) {
            if (compactTools && currentFolder != null) item(key = "folder-breadcrumbs") {
                LibraryFolderBreadcrumbs(currentFolder, folders, onNavigate = { folderId = it })
            }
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
    else if (view == 0) BoxWithConstraints(Modifier.fillMaxSize()) {
        val resumeBook = remember(allBooks, snapshot.positions, snapshot.sources) {
            val availableIds = snapshot.sources.filter { it.available }.mapTo(hashSetOf()) { it.bookId }
            val booksById = allBooks.associateBy { it.id }
            snapshot.positions.sortedByDescending { it.updatedAt }.distinctBy { it.bookId }.firstNotNullOfOrNull { position ->
                booksById[position.bookId]?.takeIf { it.status != ReadingStatus.FINISHED &&
                    position.progression > 0 && it.id in availableIds }
            }
        }
        val showResume = resumeBook != null && !compact && fontScale <= 1.3f && query.isBlank() && activeFilters.isEmpty()
        LazyVerticalGrid(columns = GridCells.Adaptive(if (fontScale > 1.3f) 180.dp else if (maxWidth >= 480.dp) 156.dp else 136.dp), modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 24.dp, end = 24.dp, bottom = bottomContentPadding, top = 20.dp), horizontalArrangement = Arrangement.spacedBy(20.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
        if (showResume) item(key = "continue-reading", span = { GridItemSpan(maxLineSpan) }) {
            ContinueReading(resumeBook) { onOpen(resumeBook) }
        }
        items(books, key = { it.id }) { book -> BookTile(book, snapshot, onOpen, onOptions = { menuBookId = it.id }) }
        }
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

@Composable private fun ContinueReading(book: Book, onOpen: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary), shape = MaterialTheme.shapes.medium) {
        Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onOpen)
            .semantics { contentDescription = "המשך קריאה: ${book.title}" }.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Icon(Icons.AutoMirrored.Outlined.MenuBook, null, Modifier.size(28.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("המשך מאיפה שהפסקת", style = MaterialTheme.typography.labelMedium, color = Quiet,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(book.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Icon(Icons.AutoMirrored.Outlined.ArrowForward, null, Modifier.size(24.dp))
        }
    }
}

private fun bookCount(count: Int) = if (count == 1) "ספר אחד" else "$count ספרים"

/** Collection tools move into a scrollable dialog when large text leaves little reading space. */
@Composable internal fun CollectionToolsDialog(title: String, confirmLabel: String, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    AlertDialog(onDismissRequest = onDismiss, title = { Text(title) },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp), content = content) },
        confirmButton = { TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) { Text(confirmLabel) } })
}

@Composable private fun LibraryChoiceControl(label: String, value: String, modifier: Modifier = Modifier,
    active: Boolean = false, compact: Boolean = false, onClick: () -> Unit) {
    val icon = when (label) {
        "סינון" -> Icons.Outlined.FilterList
        "מיון" -> Icons.AutoMirrored.Outlined.Sort
        else -> when (value) { "רשימה" -> Icons.AutoMirrored.Outlined.ViewList; "תיקיות" -> Icons.Outlined.FolderOpen; else -> Icons.Outlined.GridView }
    }
    Box(modifier.heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = "$label: $value" }, contentAlignment = Alignment.CenterStart) {
        Surface(color = if (active) MaterialTheme.colorScheme.surfaceContainerHigh else Color.Transparent, shape = RoundedCornerShape(6.dp)) {
            Row(Modifier.heightIn(min = 36.dp).padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(icon, null, Modifier.size(18.dp))
                Text(if (compact) "$label: $value" else if (label == "סינון" && value == "הכול") label else value,
                    modifier = if (compact) Modifier.weight(1f) else Modifier,
                    style = MaterialTheme.typography.labelLarge, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = if (compact) 2 else 1, overflow = TextOverflow.Ellipsis)
                Icon(Icons.Outlined.ExpandMore, null, Modifier.size(16.dp))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable private fun LibraryFiltersDialog(status: String, format: String, shelf: String, shelves: List<String>,
    onStatus: (String) -> Unit, onFormat: (String) -> Unit, onShelf: (String) -> Unit, onClear: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(onDismissRequest = onDismiss, title = { Text("סינון הספרייה") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Text("מצב קריאה", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(bottom = 8.dp).semantics { heading() })
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                (listOf("כל המצבים") + ReadingStatus.entries.map(::statusLabel)).forEach { name ->
                    LibraryFilter(name, status == name) { onStatus(name) }
                }
            }
            HorizontalDivider(Modifier.padding(vertical = 12.dp))
            Text("פורמט", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(bottom = 8.dp).semantics { heading() })
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                (listOf("כל הפורמטים") + BookFormat.entries.map { it.name }).forEach { name ->
                    LibraryFilter(name, format == name) { onFormat(name) }
                }
            }
            if (shelves.isNotEmpty()) {
                HorizontalDivider(Modifier.padding(vertical = 12.dp))
                Text("מדף", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(bottom = 8.dp).semantics { heading() })
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
    val available = snapshot.sources.any { it.bookId == book.id && it.available }
    val readProgress = progress(snapshot, book.id)
    Row(Modifier.fillMaxWidth().combinedClickable(onClick = { onOpen(book) }, onLongClick = { onOptions(book) }, onLongClickLabel = "אפשרויות הספר").padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Surface(Modifier.widthIn(min = 46.dp).heightIn(min = 64.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, shape = RoundedCornerShape(4.dp), border = BorderStroke(1.dp, Rule)) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Icon(Icons.AutoMirrored.Outlined.MenuBook, null, Modifier.size(22.dp))
                Text(book.format.name, style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false,
                    modifier = Modifier.padding(top = 4.dp, start = 4.dp, end = 4.dp))
            }
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(book.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(book.author.ifBlank { "מחבר לא ידוע" }, style = MaterialTheme.typography.bodyMedium, color = Quiet)
            Text("${statusLabel(book.status)}${if (readProgress > 0) " · ${(readProgress * 100).toInt()}%" else ""}", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 4.dp))
            if (!available) Text("קובץ לא זמין", style = MaterialTheme.typography.bodySmall, color = Quiet)
        }
        IconButton(onClick = { onOptions(book) }) { Icon(Icons.Outlined.MoreHoriz, "אפשרויות ${book.title}") }
    }
}

@Composable private fun LibrarySearch(query: String, onQuery: (String) -> Unit, modifier: Modifier = Modifier) {
    OutlinedTextField(query, onQuery, modifier, textStyle = MaterialTheme.typography.bodyMedium, placeholder = { Text("חיפוש ספר, מחבר או תגית", style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        leadingIcon = { Icon(Icons.Outlined.Search, null, Modifier.size(20.dp)) }, singleLine = true,
        trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { onQuery("") }) { Icon(Icons.Outlined.Close, "ניקוי חיפוש") } })
}

@Composable private fun LibraryFilter(title: String, selected: Boolean, onClick: () -> Unit) {
    Box(Modifier.selectable(selected = selected, role = Role.RadioButton, onClick = onClick).heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
        Surface(shape = RoundedCornerShape(6.dp), border = BorderStroke(1.dp, if (selected) Ink else Rule), color = if (selected) Ink else Color.Transparent, contentColor = if (selected) Paper else Ink) {
            Row(Modifier.heightIn(min = 32.dp).padding(horizontal = 10.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                if (selected) { Icon(Icons.Outlined.Check, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)) }
                Text(title, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun BookActions(book: Book, snapshot: Snapshot, onDismiss: () -> Unit, onOpen: () -> Unit, onDetails: () -> Unit,
    onStatus: (ReadingStatus) -> Unit, onRemove: () -> Unit) {
    val sheetHeight = (LocalConfiguration.current.screenHeightDp.dp * .8f).coerceAtMost(680.dp)
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState, containerColor = Paper,
            modifier = Modifier.drawWithContent {
                // An unanchored sheet can initially report an offset of zero at the top.
                if (sheetState.isVisible && runCatching { sheetState.requireOffset() }.getOrNull() != null) drawContent()
            },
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
                            Icon(when (status) { ReadingStatus.NOT_STARTED -> Icons.Outlined.Book; ReadingStatus.READING -> Icons.AutoMirrored.Outlined.MenuBook; ReadingStatus.FINISHED -> Icons.Outlined.DoneAll }, null, Modifier.size(20.dp))
                            Text(statusLabel(status), Modifier.weight(1f).padding(horizontal = 12.dp), style = MaterialTheme.typography.bodyMedium, fontWeight = if (book.status == status) FontWeight.Bold else FontWeight.Normal)
                            RadioButton(selected = book.status == status, onClick = null)
                        }
                    }
                    item { HorizontalDivider(Modifier.padding(vertical = 8.dp), color = Rule); BookAction(Icons.Outlined.DeleteOutline, "הסרה מהספרייה", onRemove) }
                }
            }
    }
}

@Composable private fun BookAction(icon: ImageVector, title: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 48.dp).padding(horizontal = 24.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(20.dp))
        Text(title, Modifier.padding(start = 12.dp), style = MaterialTheme.typography.bodyMedium)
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
        Box(Modifier.fillMaxWidth()) {
        if (cover != null) Image(cover!!, "כריכת ${book.title}", Modifier.fillMaxWidth().aspectRatio(if (LocalCompactHeight.current) 1.12f else .8f).background(MaterialTheme.colorScheme.surfaceContainerLow).border(1.dp, Rule),
            contentScale = ContentScale.Fit, colorFilter = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) }))
        else Row(Modifier.fillMaxWidth().aspectRatio(if (LocalCompactHeight.current) 1.12f else .8f)
            .background(MaterialTheme.colorScheme.surfaceContainerLow).border(1.dp, Rule).clearAndSetSemantics {}) {
            Box(Modifier.width(5.dp).fillMaxHeight().background(Ink))
            Column(Modifier.weight(1f).fillMaxHeight().padding(14.dp), verticalArrangement = Arrangement.SpaceBetween) {
                Text(book.format.name, style = MaterialTheme.typography.labelSmall, color = Quiet)
                Text(book.title.firstOrNull()?.uppercase().orEmpty(), style = MaterialTheme.typography.displayMedium,
                    fontWeight = FontWeight.Light, color = Quiet, modifier = Modifier.align(Alignment.CenterHorizontally))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    HorizontalDivider(color = Ink, modifier = Modifier.width(28.dp))
                    Text(book.author.ifBlank { "מחבר לא ידוע" }, style = MaterialTheme.typography.labelMedium, maxLines = 2, overflow = TextOverflow.Ellipsis, color = Quiet)
                }
            }
        }
            IconButton(onClick = { onOptions(book) }, modifier = Modifier.align(Alignment.TopEnd).padding(4.dp).size(48.dp)) {
                Surface(shape = CircleShape, color = Paper, border = BorderStroke(1.dp, Rule), modifier = Modifier.size(28.dp)) {
                    Box(contentAlignment = Alignment.Center) { Icon(Icons.Outlined.MoreHoriz, "אפשרויות ${book.title}", Modifier.size(18.dp)) }
                }
            }
        }
        // The typographic cover is decorative; the full actionable title lives below it.
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(book.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(if (!available) "קובץ לא זמין" else "${statusLabel(book.status)}${if (progress(snapshot, book.id) > 0) " · ${(progress(snapshot, book.id) * 100).toInt()}%" else ""}",
                    style = MaterialTheme.typography.labelMedium, color = Quiet)
            }
        }
    }
}
