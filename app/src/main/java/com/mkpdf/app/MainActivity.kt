package com.mkpdf.app

import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.math.abs
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import java.text.DateFormat
import java.util.Date
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.shadow
import android.graphics.Bitmap

class MainActivity : ComponentActivity() {
    private val vm: EditorViewModel by viewModels()
    private var externalUri by mutableStateOf<Uri?>(null)
private fun handleViewIntent(i: android.content.Intent?) {
        if (i?.action != android.content.Intent.ACTION_VIEW) return
        val uri = i.data ?: return
        // Take the persistable grant NOW, while the incoming Intent still carries its flags.
        // Asking later (from a bare Uri) is rejected, which is why externally opened files
        // used to disappear from Recent files after a restart.
        val flags = i.flags and (android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        if (flags != 0) {
            runCatching { contentResolver.takePersistableUriPermission(uri, flags) }
        }
        externalUri = uri
        i.action = null
}
    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleViewIntent(intent)
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val settings = AppSettings(this)
        if (savedInstanceState == null) handleViewIntent(intent)
        setContent {
            var mode by remember { mutableStateOf(settings.themeMode()) }
            val dark = when (mode) {
                ThemeMode.DARK -> true
                ThemeMode.LIGHT -> false
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
            }
            val scheme = if (dark) darkColorScheme(
                primary = androidx.compose.ui.graphics.Color(0xFF4DB6A8),
                onPrimary = androidx.compose.ui.graphics.Color(0xFF00201C)
            ) else lightColorScheme(primary = androidx.compose.ui.graphics.Color(0xFF005B50))
            val view = LocalView.current
            SideEffect {
                val w = this@MainActivity.window
                w.statusBarColor = scheme.surface.toArgb()
                w.navigationBarColor = scheme.surface.toArgb()
                val controller = WindowCompat.getInsetsController(w, view)
                controller.isAppearanceLightStatusBars = !dark
                controller.isAppearanceLightNavigationBars = !dark
            }
            MaterialTheme(colorScheme = scheme) {
                Surface(Modifier.fillMaxSize()) {
                    EditorApp(vm, mode, { m -> settings.setThemeMode(m); mode = m }, externalUri, { externalUri = null })
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditorApp(vm: EditorViewModel, themeMode: ThemeMode, onTheme: (ThemeMode) -> Unit, external: Uri?, onExternalHandled: () -> Unit) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val doc = ui.doc
    val listState = rememberLazyListState()
    val pageCount = doc?.pages?.size ?: 0
    // The current page is the one whose centre is closest to the middle of the screen.
    val page by remember(pageCount) {
        derivedStateOf {
            val info = listState.layoutInfo
            val mid = (info.viewportStartOffset + info.viewportEndOffset) / 2
            val best = info.visibleItemsInfo.minByOrNull { abs(it.offset + it.size / 2 - mid) }?.index ?: 0
            best.coerceIn(0, (pageCount - 1).coerceAtLeast(0))
        }
    }
    var menu by remember { mutableStateOf(false) }
    var searchOpen by remember { mutableStateOf(false) }
    var dialog by remember { mutableStateOf("") }
    var importPages by remember { mutableStateOf<List<Int>?>(null) }
    var importAt by remember { mutableIntStateOf(0) }
    var imageRect by remember { mutableStateOf<List<Double>?>(null) }
    var imageAsPage by remember { mutableStateOf(false) }
    var imagePage by remember { mutableIntStateOf(0) }
    var selectedField by remember { mutableStateOf<String?>(null) }
    var combineBefore by remember { mutableStateOf(false) }
    var combineItems by remember { mutableStateOf<List<Pair<String, Uri?>>>(emptyList()) }
    var splitRanges by remember { mutableStateOf<List<IntRange>>(emptyList()) }
    var discardAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    var closeAsk by remember { mutableStateOf(false) }
        var closeAfterSave by remember { mutableStateOf(false) }
        var exitAfter by remember { mutableStateOf(false) }
        var exiting by remember { mutableStateOf(false) }
        var passwordInput by remember { mutableStateOf("") }
        var showPassword by remember { mutableStateOf(false) }
    var pendingLink by remember { mutableStateOf<String?>(null) }
    var organizeOpen by remember { mutableStateOf(false) }
    var organizePages by remember { mutableStateOf<List<Int>>(emptyList()) }
    var organizeMode by remember { mutableStateOf("") }
    var clearHistoryAsk by remember { mutableStateOf(false) }
    var fabOpen by remember { mutableStateOf(false) }
    var openForOrganize by remember { mutableStateOf(false) }
    var sheetEntry by remember { mutableStateOf<RecentFile?>(null) }
    var fillSignOpen by remember { mutableStateOf(false) }
    var signatureBitmap by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    var signaturePage by remember { mutableIntStateOf(-1) }
    var openForFillSign by remember { mutableStateOf(false) }
    var fillSignOpen by remember { mutableStateOf(false) }
    var signatureBitmap by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    var signaturePage by remember { mutableIntStateOf(-1) }
    val searchFocus = remember { FocusRequester() }
    fun replaceSafely(action: () -> Unit) { if (doc?.dirty == true) discardAction = action else action() }
    fun closeSearch() { searchOpen = false; vm.search("") }
    fun requestClose() { if (doc?.dirty == true) closeAsk = true else vm.closeDocument() }
        fun exitApp() { (context as? android.app.Activity)?.finishAffinity() }
    fun requestExit() {
        if (doc == null) exitApp()
        else if (doc.dirty) { exitAfter = true; closeAsk = true }
        else { exiting = true; vm.closeDocument() }
    }

    val open = rememberLauncherForActivityResult(OpenPdfWithWrite()) { it?.let(vm::open) }
    // Same picker, but the file is routed straight to the Organize screen once it opens.
    val openToOrganize = rememberLauncherForActivityResult(OpenPdfWithWrite()) { uri ->
        if (uri == null) openForOrganize = false else { openForOrganize = true; vm.open(uri) }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { if (it == null) { closeAfterSave = false; exiting = false } else vm.saveAs(it) }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let { uri -> vm.importPdf(uri, importAt, importPages) } }
    val images = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let { uri -> vm.importImage(uri, imagePage, imageRect, imageAsPage) } }
    val signatureImagePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try {
                // Decode and convert to PNG in cache
                val inputStream = context.contentResolver.openInputStream(uri)
                val bitmap = android.graphics.BitmapFactory.decodeStream(inputStream)
                inputStream?.close()
                if (bitmap != null) {
                    val file = java.io.File(context.cacheDir, "sig_img_${System.currentTimeMillis()}.png")
                    file.outputStream().use { out -> bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out) }
                    // Trigger the same logic as Draw/Type done
                    signatureBitmap = bitmap
                    signaturePage = page
                    fillSignOpen = false // Close the creation screen
                }
            } catch (e: Exception) { e.printStackTrace() }
        }
    }
        val combine = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { picked ->
        val added = picked.map { u ->
            val name = context.contentResolver.query(u, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { c -> if (c.moveToFirst()) c.getString(0) else null } ?: u.lastPathSegment ?: "PDF"
            name to u
        }
        combineItems = combineItems + added
        if (combineItems.isNotEmpty()) dialog = "combineOrder"
    }
    val split = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { it?.let { tree -> vm.splitRanges(tree, splitRanges) } }

    val organizeTree = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        if (tree != null) {
            if (organizeMode == "jpeg") vm.exportJpeg(tree, organizePages) else vm.extractPages(tree, organizePages)
        }
    }
    
    val signatureImagePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try {
                val inputStream = context.contentResolver.openInputStream(uri)
                val bitmap = android.graphics.BitmapFactory.decodeStream(inputStream)
                inputStream?.close()
                if (bitmap != null) {
                    signatureBitmap = bitmap
                    signaturePage = page
                    fillSignOpen = false
                }
            } catch (e: Exception) { e.printStackTrace() }
        }
    }
    val openForFillSignLauncher = rememberLauncherForActivityResult(OpenPdfWithWrite()) { uri ->
        if (uri != null) {
            openForFillSign = true
            vm.open(uri)
        }
    }

    LaunchedEffect(doc?.handle) { if (doc != null) listState.scrollToItem(0) }
    LaunchedEffect(doc?.handle, openForOrganize) {
        if (doc != null && openForOrganize) { openForOrganize = false; organizeOpen = true }
    }
    LaunchedEffect(doc?.handle, openForFillSign) {
        if (doc != null && openForFillSign) {
            openForFillSign = false
            fillSignOpen = true
            signaturePage = page
        }
    }
    LaunchedEffect(ui.selectedHit, ui.hits) { ui.hits.getOrNull(ui.selectedHit)?.let { listState.animateScrollToItem(it.page) } }
    LaunchedEffect(searchOpen) { if (searchOpen) searchFocus.requestFocus() }
    LaunchedEffect(external, ui.busy) {
        val uri = external
        if (uri != null && !ui.busy) { onExternalHandled(); replaceSafely { vm.openExternal(uri) } }
    }
    BackHandler(enabled = fabOpen) { fabOpen = false }
    BackHandler(enabled = !fabOpen && !organizeOpen && (doc != null || searchOpen)) { if (searchOpen) closeSearch() else requestClose() }
    LaunchedEffect(closeAfterSave, doc?.dirty, ui.busy, ui.error) {
        if (closeAfterSave && ui.error != null) closeAfterSave = false
        else if (closeAfterSave && doc != null && !doc.dirty && !ui.busy) { closeAfterSave = false; vm.closeDocument() }
    }
        LaunchedEffect(exiting, doc) { if (exiting && doc == null) exitApp() }

    val ready = doc != null && !ui.busy

    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        if (!organizeOpen) Surface(shadowElevation = 3.dp, color = MaterialTheme.colorScheme.surface) {
            Column {
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (searchOpen) {
                        IconButton(onClick = { closeSearch() }) { Icon(MkIcons.Close, "Close search") }
                        OutlinedTextField(ui.query, { vm.search(it) }, placeholder = { Text("Search text") }, singleLine = true,
                            modifier = Modifier.weight(1f).focusRequester(searchFocus))
                        IconButton(onClick = { vm.navigateHit(-1) }, enabled = ui.hits.isNotEmpty()) { Icon(MkIcons.ArrowUp, "Previous match") }
                        IconButton(onClick = { vm.navigateHit(1) }, enabled = ui.hits.isNotEmpty()) { Icon(MkIcons.ArrowDown, "Next match") }
                    } else {
                        if (doc != null) IconButton(onClick = { requestClose() }, enabled = !ui.busy) { Icon(MkIcons.ArrowBack, "Close file") }
                        Text("${doc?.name ?: "MKpdf"}${if (doc?.dirty == true) " *" else ""}", Modifier.weight(1f).padding(horizontal = 12.dp),
                            maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                        IconButton(onClick = { searchOpen = true }, enabled = ready) { Icon(MkIcons.Search, "Search") }
                        IconButton(onClick = { vm.edit("undo") }, enabled = doc?.undo == true && !ui.busy) { Icon(MkIcons.Undo, "Undo") }
                        IconButton(onClick = { vm.edit("redo") }, enabled = doc?.redo == true && !ui.busy) { Icon(MkIcons.Redo, "Redo") }
                        IconButton(onClick = { vm.saveInPlace { save.launch(doc?.name ?: "MKpdf.pdf") } }, enabled = doc?.dirty == true && !ui.busy) { Icon(MkIcons.Save, "Save") }
                        Box {
                            IconButton(onClick = { menu = true }, enabled = !ui.busy) { Icon(MkIcons.MoreVert, "More") }
                            DropdownMenu(menu, { menu = false },
                                modifier = Modifier.widthIn(min = 220.dp)) {
                                @Composable fun item(label: String, enabled: Boolean = true, action: () -> Unit) =
                                    DropdownMenuItem(text = { Text(label) }, enabled = enabled, onClick = { menu = false; action() })
                                item("Open") { replaceSafely { open.launch(arrayOf("application/pdf")) } }
                                // item("New") { replaceSafely { vm.newDocument() } }
                                item("Save As", doc != null) { save.launch(doc?.name ?: "MKpdf.pdf") }
                                item("Close", doc != null) { requestClose() }
                                item("Rotate Right", doc != null) { vm.rotateAll(90) }
                                item("Rotate Left", doc != null) { vm.rotateAll(270) }
                                item("Edit", doc != null) { vm.loadLines(page); dialog = "lines" }
                                item("Add Text", doc != null) { dialog = "text" }
                                item("Add Image", doc != null) { dialog = "image" }
                                item("Combine files") {
                                    combineItems = if (doc != null) listOf(doc.name to null) else emptyList()
                                    combine.launch(arrayOf("application/pdf"))
                                }
                                item("Split files", doc != null) { dialog = "split" }
                                item("Organize", doc != null) { organizeOpen = true }
                                item("Fill & Sign", doc != null) { fillSignOpen = true; signaturePage = page }
                                item("Print", doc != null) { vm.prepareCopy { file, name, pages -> PrintHelper.print(context, file, name, pages) } }
                                item("Send", doc != null) { vm.prepareCopy { file, _, _ -> PrintHelper.share(context, file) } }
                                item("Exit") { requestExit() }
                                HorizontalDivider()
                                item("Theme") { dialog = "theme" }
                                item("About") { dialog = "about" }
                            }
                        }
                    }
                }
                if (ui.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
        if (!organizeOpen && searchOpen && ui.query.isNotBlank())
            Text("${if (ui.selectedHit >= 0) ui.selectedHit + 1 else 0} / ${ui.hits.size} matches${if (ui.searching) " · searching…" else ""}", Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
        if (doc == null) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                Column(Modifier.fillMaxSize()) {
                    if (ui.recents.isEmpty()) {
                        Box(Modifier.weight(1f).fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                            Text("No recent files yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    } else {
                        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 8.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Text("Recent files", Modifier.weight(1f),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            TextButton(onClick = { clearHistoryAsk = true }, enabled = !ui.busy) { Text("Clear history") }
                        }
                        LazyColumn(Modifier.weight(1f).fillMaxWidth(),
                            contentPadding = PaddingValues(bottom = 88.dp)) {
                            items(ui.recents, key = { it.uri }) { entry ->
                                Row(Modifier.fillMaxWidth().clickable(enabled = !ui.busy) { vm.openRecent(entry) }
                                    .padding(start = 16.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(entry.name, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                            style = MaterialTheme.typography.bodyLarge)
                                        Text(recentSubtitle(entry), style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    IconButton(onClick = { sheetEntry = entry }) {
                                        Icon(MkIcons.MoreVert, "More options")
                                    }
                                }
                            }
                        }
                    }
                }
                // Floating menu: only on the home screen, in the theme's primary colour.
                Column(Modifier.align(Alignment.BottomEnd).padding(16.dp),
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (fabOpen) {
                        FabOption("Fill & Sign") { fabOpen = false; openForFillSignLauncher.launch(arrayOf("application/pdf")) }
                        FabOption("Organize") { fabOpen = false; openToOrganize.launch(arrayOf("application/pdf")) }
                        FabOption("Combine files") { fabOpen = false; combineItems = emptyList(); combine.launch(arrayOf("application/pdf")) }
                        FabOption("Open") { fabOpen = false; open.launch(arrayOf("application/pdf")) }
                    }
                    Button(
                        onClick = { fabOpen = !fabOpen },
                        enabled = !ui.busy,
                        shape = RoundedCornerShape(28.dp),
                        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
                        modifier = Modifier.shadow(6.dp, RoundedCornerShape(28.dp))
                    ) {
                        Icon(if (fabOpen) MkIcons.Close else MkIcons.Menu,
                            if (fabOpen) "Close menu" else "Menu", Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(if (fabOpen) "Close" else "Menu")
                    }
                }
            }
        } else if (fillSignOpen) {
            FillSignScreen(
                onBack = { fillSignOpen = false },
                onSignatureReady = { file ->
                    // This is called when Draw or Type is done
                    val bmp = android.graphics.BitmapFactory.decodeFile(file.absolutePath)
                    if (bmp != null) {
                        signatureBitmap = bmp
                        signaturePage = page
                        fillSignOpen = false // IMPORTANT: Close the creation screen to show the overlay
                    }
                    file.delete()
                },
                onPickImage = {
                    // Trigger image picker
                    signatureImagePicker.launch(arrayOf("image/*"))
                },
                cacheDir = context.cacheDir
            )
        } else if (fillSignOpen) {
            FillSignScreen(
                onBack = { fillSignOpen = false },
                onSignatureReady = { file ->
                    val bmp = android.graphics.BitmapFactory.decodeFile(file.absolutePath)
                    if (bmp != null) {
                        signatureBitmap = bmp
                        signaturePage = page
                        fillSignOpen = false
                    }
                    file.delete()
                },
                onPickImage = { signatureImagePicker.launch(arrayOf("image/*")) },
                cacheDir = context.cacheDir
            )    
        } else if (organizeOpen) {
            OrganizeScreen(doc, ui, vm,
                onBack = { organizeOpen = false },
                onAddBlank = { dialog = "blank" },
                onAddFromPdf = { dialog = "import" },
                onAddImage = { imagePage = page; imageRect = null; imageAsPage = true; images.launch(arrayOf("image/png", "image/jpeg")) },
                onDelete = { vm.deletePages(it) },
                onExtract = { organizePages = it; organizeMode = "pdf"; organizeTree.launch(null) },
                onRotate = { pages, deg -> vm.rotatePages(pages, deg) },
                onExportJpeg = { organizePages = it; organizeMode = "jpeg"; organizeTree.launch(null) },
                onPrint = { vm.prepareCopy { file, name, pages -> PrintHelper.print(context, file, name, pages) } })
        } else {
            Box(Modifier.weight(1f)) {
                PdfPages(doc, ui, vm, listState,
                    onField = { f -> selectedField = f.name; dialog = "fields" },
                    overlayBitmap = signatureBitmap,
                    overlayPage = signaturePage,
                    onOverlayPlace = { rect ->
                        val tmpFile = java.io.File(context.cacheDir, "sig_place_${System.currentTimeMillis()}.png")
                        tmpFile.outputStream().use { out ->
                            signatureBitmap?.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
                        }
                        vm.placeSignature(signaturePage, tmpFile, rect)
                        signatureBitmap = null
                        signaturePage = -1
                    },
                    onOverlayCancel = {
                        signatureBitmap = null
                        signaturePage = -1
                    })
            }
            if (doc.notices.isNotEmpty()) Text(doc.notices.joinToString("\n"), Modifier.heightIn(max = 80.dp).padding(8.dp), color = MaterialTheme.colorScheme.error)
        }
    }

    if (discardAction != null) AlertDialog(onDismissRequest = { discardAction = null }, title = { Text("Replace the working document?") },
        text = { Text("Save a copy first if you need these edits. Continuing replaces the single local recovery slot.") },
        confirmButton = { TextButton(onClick = { val action = discardAction; discardAction = null; action?.invoke() }) { Text("Continue") } },
        dismissButton = { TextButton(onClick = { discardAction = null }) { Text("Cancel") } })
    if (clearHistoryAsk) AlertDialog(
        onDismissRequest = { clearHistoryAsk = false },
        title = { Text("Clear recent files history?") },
        text = { Text("This removes the list only. Your files will not be deleted.") },
        confirmButton = { TextButton(onClick = { clearHistoryAsk = false; vm.clearHistory() }) { Text("Clear") } },
        dismissButton = { TextButton(onClick = { clearHistoryAsk = false }) { Text("Cancel") } })
    sheetEntry?.let { entry ->
        ModalBottomSheet(onDismissRequest = { sheetEntry = null }) {
            Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 24.dp)) {
                Text(entry.name, style = MaterialTheme.typography.titleMedium,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(recentSubtitle(entry), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                HorizontalDivider()
                SheetAction(MkIcons.Share, "Share") { sheetEntry = null; vm.shareRecent(entry) { file -> PrintHelper.share(context, file) } }
                SheetAction(MkIcons.Print, "Print") { sheetEntry = null; vm.printRecent(entry) { file, name -> PrintHelper.print(context, file, name, android.print.PrintDocumentInfo.PAGE_COUNT_UNKNOWN) } }
                SheetAction(MkIcons.Info, "Properties") { sheetEntry = null; vm.loadProperties(entry) }
                SheetAction(MkIcons.Delete, "Remove from history") { sheetEntry = null; vm.forgetRecent(entry) }
            }
        }
    }
    ui.properties?.let { p ->
        AlertDialog(
            onDismissRequest = vm::dismissProperties,
            title = { Text("Properties") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    PropRow("Name", p.name)
                    PropRow("Size", if (p.size > 0) "%.2f MB".format(p.size / 1048576.0) else "Unknown")
                    PropRow("Last opened", DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(p.openedAt)))
                    if (p.modifiedAt > 0) PropRow("Last modified",
                        DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(p.modifiedAt)))
                    PropRow("Location", p.location)
                }
            },
            confirmButton = { TextButton(onClick = vm::dismissProperties) { Text("OK") } })
    }
    if (closeAsk) AlertDialog(onDismissRequest = { closeAsk = false; exitAfter = false }, title = { Text(if (exitAfter) "Exit MKpdf?" else "Close file?") },
        text = {
            Column {
                Text("This file has unsaved changes.")
                TextButton(onClick = { closeAsk = false; closeAfterSave = true; exiting = exitAfter; exitAfter = false; save.launch(doc?.name ?: "MKpdf.pdf") }) { Text("Save As") }
                TextButton(onClick = { closeAsk = false; exiting = exitAfter; exitAfter = false; vm.closeDocument() }) { Text(if (exitAfter) "Ignore changes and exit" else "Ignore changes and close") }
                TextButton(onClick = { closeAsk = false; exitAfter = false }) { Text("Cancel") }
            }
        }, confirmButton = {})
    // Password sentinels are handled by the password dialog below; never show them as raw text.
    ui.error?.takeIf { it != "PASSWORD_REQUIRED" && it != "WRONG_PASSWORD" }?.let {
        AlertDialog(onDismissRequest = vm::dismissError, title = { Text("MKpdf") }, text = { Text(it) },
            confirmButton = { TextButton(onClick = vm::dismissError) { Text("OK") } })
    }
    ui.passwordUri?.let { uri ->
        val isWrong = ui.error == "WRONG_PASSWORD"
        AlertDialog(
            onDismissRequest = {
                passwordInput = ""
		showPassword = false
                vm.clearPasswordPrompt()
            },
            title = { Text(if (isWrong) "Wrong password" else "Password required") },
            text = {
                Column {
                    if (isWrong) Text("The password is incorrect. Try again.")
                    else Text("This PDF is protected. Enter the password to open it.")
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = passwordInput,
                        onValueChange = { passwordInput = it },
                        label = { Text("Password") },
                        singleLine = true,
                        visualTransformation = if (showPassword)
                            androidx.compose.ui.text.input.VisualTransformation.None
                        else androidx.compose.ui.text.input.PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showPassword = !showPassword }) {
                                Icon(if (showPassword) MkIcons.EyeOff else MkIcons.Eye,
                                    if (showPassword) "Hide password" else "Show password")
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val pwd = passwordInput
                        passwordInput = ""
			showPassword = false
                        vm.openWithPassword(uri, pwd)
                    },
                    enabled = passwordInput.isNotBlank() && !ui.busy
                ) { Text("Open") }
            },
            dismissButton = {
                TextButton(onClick = {
                    passwordInput = ""
		    showPassword = false
                    vm.clearPasswordPrompt()
                }) { Text("Cancel") }
            }
        )
    }
    // Handle special link messages before the normal message dialog.
    LaunchedEffect(ui.message) {
        val msg = ui.message ?: return@LaunchedEffect
        when {
            msg.startsWith("GoToPage:") -> {
                val page = msg.removePrefix("GoToPage:").toIntOrNull()
                if (page != null) {
                    listState.animateScrollToItem(page.coerceIn(0, (pageCount - 1).coerceAtLeast(0)))
                }
                vm.dismissMessage()
            }
            msg.startsWith("OpenLink:") -> {
                pendingLink = msg.removePrefix("OpenLink:")
                vm.dismissMessage()
            }
        }
    }
    ui.message?.let { msg ->
        if (!msg.startsWith("GoToPage:") && !msg.startsWith("OpenLink:")) {
            AlertDialog(onDismissRequest = vm::dismissMessage, title = { Text("MKpdf") }, text = { Text(msg) }, confirmButton = { TextButton(onClick = vm::dismissMessage) { Text("OK") } })
        }
    }
    when (dialog) {
        "blank" -> PageInsertDialog("Add Blank Page", pageCount, page + 1, "Add", { dialog = "" }) { after, no ->
            dialog = ""; vm.edit("insert_blank", "at" to if (after) no else no - 1)
        }
        "import" -> PageInsertDialog("Insert Page from PDF", pageCount, page + 1, "Choose PDF", { dialog = "" }) { after, no ->
            importPages = null; importAt = if (after) no else no - 1; dialog = ""; import.launch(arrayOf("application/pdf"))
        }
        "combineOrder" -> CombineOrderDialog(combineItems, { dialog = ""; combineItems = emptyList() },
            { current -> combineItems = current; dialog = ""; combine.launch(arrayOf("application/pdf")) },
            { uris ->
                dialog = ""; combineItems = emptyList()
                if (uris.contains(null)) vm.combineIntoOpen(uris) else replaceSafely { vm.combineFiles(uris.filterNotNull()) }
            })
        "split" -> SplitDialog(pageCount, { dialog = "" }) { ranges -> splitRanges = ranges; dialog = ""; split.launch(null) }
        "text", "image" -> PlacementDialog(dialog == "image", { dialog = "" }) { text, rect, size ->
            if (dialog == "text") vm.edit("add_text", "page" to page, "text" to text, "rect" to rect, "size" to size)
            else { imagePage = page; imageRect = rect; imageAsPage = false; images.launch(arrayOf("image/png", "image/jpeg")) }
            dialog = ""
        }
        "lines" -> ExistingTextDialog(ui.lines, ui.busy, { dialog = "" }) { line, text -> vm.edit("edit_line", "page" to page, "line" to line.index, "text" to text); dialog = "" }
        "theme" -> AlertDialog(onDismissRequest = { dialog = "" }, title = { Text("Theme") },
            text = {
                Column {
                    listOf(ThemeMode.LIGHT to "Light", ThemeMode.DARK to "Dark", ThemeMode.SYSTEM to "System default").forEach { (m, label) ->
                        Row(Modifier.fillMaxWidth().clickable { onTheme(m); dialog = "" }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(themeMode == m, onClick = null)
                            Text(label, Modifier.padding(start = 12.dp))
                        }
                    }
                }
            },
            confirmButton = {}, dismissButton = { TextButton(onClick = { dialog = "" }) { Text("Close") } })
        "about" -> AlertDialog(onDismissRequest = { dialog = "" }, title = { Text("About MKpdf") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text("MKpdf is a lightweight PDF viewer and editor for Android, built on PdfCraft, the open-source PDF engine written in Rust by the ArtCraft team and contributors (github.com/storytold/pdfcraft). Many thanks to them: this app would not exist without their work.")
                    Spacer(Modifier.height(12.dp))
                    Text("MKpdf was developed with the help of an AI assistant and is still being improved. Once it is ready, its source code will be released as open source, just like the project it is based on.")
                    Spacer(Modifier.height(12.dp))
                    Text("PdfCraft © 2026 ArtCraft Team and the PdfCraft contributors. Licensed under MIT or Apache-2.0.", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = { TextButton(onClick = { dialog = "" }) { Text("OK") } })
        "fields" -> Panel("Fill AcroForm fields", { dialog = "" }) {
            if (ui.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (ui.fields.isEmpty() && !ui.busy) Text("No AcroForm fields found. This is not OCR.")
            val fields = ui.fields.sortedBy { if (it.name == selectedField) 0 else 1 }
            fields.forEach { f -> key(f.name) { FieldEditor(f, ui.busy) { vm.setField(f.name, it) } } }
        }
    }
    pendingLink?.let { url ->
        val allowed = url.startsWith("http://") || url.startsWith("https://") ||
                url.startsWith("mailto:") || url.startsWith("tel:")
        AlertDialog(
            onDismissRequest = { pendingLink = null },
            title = { Text("Open link?") },
            text = {
                Column {
                    Text("You are about to open:")
                    Spacer(Modifier.height(8.dp))
                    Text(url, style = MaterialTheme.typography.bodyMedium)
                    if (!allowed) {
                        Spacer(Modifier.height(8.dp))
                        Text("This link type is not supported.", color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {
                if (allowed) {
                    TextButton(onClick = {
                        try {
                            val intent = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))
                            context.startActivity(intent)
                        } catch (_: Exception) { }
                        pendingLink = null
                    }) { Text("Open") }
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingLink = null }) { Text("Cancel") }
            }
        )
    }
}
/** "Dec 7, 2026, 10:52 · 0.56 MB" — date of last opening plus the size reported by SAF. */
private fun recentSubtitle(entry: RecentFile): String {
    val fmt = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
    val date = fmt.format(Date(entry.openedAt))
    return if (entry.size > 0) "$date · ${"%.2f".format(entry.size / 1048576.0)} MB" else date
}
/** One action revealed above the floating Menu button, in the same primary colour. */
@Composable
private fun FabOption(label: String, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        shape = RoundedCornerShape(24.dp),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
        elevation = ButtonDefaults.buttonElevation(defaultElevation = 4.dp),
        modifier = Modifier.shadow(4.dp, RoundedCornerShape(24.dp))
    ) { Text(label, style = MaterialTheme.typography.labelLarge) }
}
/** One row in the recent-file bottom sheet. */
@Composable
private fun SheetAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, label, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(20.dp))
        Text(label, style = MaterialTheme.typography.bodyLarge)
    }
}

/** One label/value pair in the Properties dialog. */
@Composable
private fun PropRow(label: String, value: String) {
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}
