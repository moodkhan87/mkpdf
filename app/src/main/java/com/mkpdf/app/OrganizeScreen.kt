@file:OptIn(ExperimentalFoundationApi::class)

package com.mkpdf.app

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import android.view.HapticFeedbackConstants
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyGridState

@Composable
fun OrganizeScreen(
    doc: Document, ui: UiState, vm: EditorViewModel,
    onBack: () -> Unit,
    onAddBlank: () -> Unit,
    onAddFromPdf: () -> Unit,
    onAddImage: () -> Unit,
    onDelete: (List<Int>) -> Unit,
    onExtract: (List<Int>) -> Unit,
    onRotate: (List<Int>, Int) -> Unit,
    onExportJpeg: (List<Int>) -> Unit,
    onPrint: () -> Unit
) {
    var selected by remember(doc.handle) { mutableStateOf<Set<Int>>(emptySet()) }
    var addMenu by remember { mutableStateOf(false) }
    var deleteAsk by remember { mutableStateOf(false) }
    val busy = ui.busy
    val hasSel = selected.isNotEmpty()
    val view = LocalView.current
    val scope = rememberCoroutineScope()

    // ---- Local order: updated instantly in onMove so the library sees no flicker. ----
    var localOrder by remember(doc.handle) { mutableStateOf((0 until doc.pages.size).toList()) }
    // Sync from engine when generation changes (after any edit settles).
    LaunchedEffect(doc.handle, doc.generation) {
        localOrder = (0 until doc.pages.size).toList()
        selected = emptySet()
    }

    // ---- Bitmap cache: keyed by page identity, survives reorders. ----
    val bitmapCache = remember(doc.handle) { mutableMapOf<Int, Bitmap>() }
    // Evict entries for pages that no longer exist.
    LaunchedEffect(doc.pages.size) {
        val valid = (0 until doc.pages.size).toSet()
        bitmapCache.keys.retainAll(valid)
    }

    val gridState = rememberLazyGridState()
    val reorderableState = rememberReorderableLazyGridState(gridState) { from, to ->
        // Update local order IMMEDIATELY — before this lambda returns — so the library
        // sees the new arrangement and does not flicker.
        localOrder = localOrder.toMutableList().apply {
            add(to.index, removeAt(from.index))
        }
        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        // Send to engine in the background; generation change will re-sync above.
        scope.launch { vm.movePage(from.index, to.index) }
    }

    BackHandler { onBack() }

    Column(Modifier.fillMaxSize()) {
        Surface(shadowElevation = 3.dp, color = MaterialTheme.colorScheme.surface) {
            Column {
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack, enabled = !busy) { Icon(MkIcons.ArrowBack, "Back") }
                    Text("${doc.name}${if (doc.dirty) " *" else ""}",
                        Modifier.weight(1f).padding(horizontal = 8.dp),
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.titleMedium)
                    IconButton(onClick = { vm.edit("undo") }, enabled = doc.undo && !busy) { Icon(MkIcons.Undo, "Undo") }
                    IconButton(onClick = onPrint, enabled = !busy) { Icon(MkIcons.Print, "Print") }
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(if (selected.isEmpty()) "No page selected"
                         else "${selected.size} page${if (selected.size > 1) "s" else ""} selected",
                        Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = {
                        selected = if (selected.size == localOrder.size) emptySet() else localOrder.toSet()
                    }, enabled = !busy && localOrder.isNotEmpty()) {
                        Text(if (selected.size == localOrder.size) "Clear all" else "Select all")
                    }
                    Checkbox(checked = localOrder.isNotEmpty() && selected.size == localOrder.size,
                        onCheckedChange = { checked -> selected = if (checked) localOrder.toSet() else emptySet() },
                        enabled = !busy && localOrder.isNotEmpty())
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }

        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            state = gridState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            items(count = localOrder.size, key = { "${doc.handle}:${localOrder[it]}" }) { slot ->
                val pageIndex = localOrder[slot]
                ReorderableItem(reorderableState, key = "${doc.handle}:$pageIndex") { isDragging ->
                    val elevation = if (isDragging) 8.dp else 0.dp
                    Surface(shadowElevation = elevation, shape = RoundedCornerShape(4.dp)) {
                        PageThumbCached(doc, pageIndex, vm, bitmapCache, selected.contains(pageIndex), busy,
                            onToggle = { selected = if (selected.contains(pageIndex)) selected - pageIndex else selected + pageIndex },
                            dragHandle = Modifier.longPressDraggableHandle(
                                onDragStarted = { view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS) },
                                onDragStopped = { view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP) }
                            ))
                    }
                }
            }
        }

        Surface(shadowElevation = 8.dp, color = MaterialTheme.colorScheme.surface) {
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically) {
                Box {
                    BarAction("Add", MkIcons.Add, !busy) { addMenu = true }
                    DropdownMenu(addMenu, { addMenu = false }) {
                        DropdownMenuItem(text = { Text("Blank page") }, onClick = { addMenu = false; onAddBlank() })
                        DropdownMenuItem(text = { Text("From PDF") }, onClick = { addMenu = false; onAddFromPdf() })
                        DropdownMenuItem(text = { Text("From image") }, onClick = { addMenu = false; onAddImage() })
                    }
                }
                BarAction("Delete", MkIcons.Delete, !busy && hasSel) { deleteAsk = true }
                BarAction("Extract", MkIcons.Extract, !busy && hasSel) { onExtract(selected.sorted()) }
                BarAction("Rotate R", MkIcons.RotateRight, !busy && hasSel) { onRotate(selected.sorted(), 90) }
                BarAction("Rotate L", MkIcons.RotateLeft, !busy && hasSel) { onRotate(selected.sorted(), 270) }
                BarAction("JPEG", MkIcons.Image, !busy && hasSel) { onExportJpeg(selected.sorted()) }
            }
        }
    }

    if (deleteAsk) AlertDialog(
        onDismissRequest = { deleteAsk = false },
        title = { Text("Delete pages?") },
        text = { Text("Delete ${selected.size} selected page${if (selected.size > 1) "s" else ""}? You can undo this.") },
        confirmButton = { TextButton(onClick = { deleteAsk = false; onDelete(selected.sorted()) }) { Text("Delete") } },
        dismissButton = { TextButton(onClick = { deleteAsk = false }) { Text("Cancel") } })
}

@Composable
private fun BarAction(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, enabled: Boolean, onClick: () -> Unit) {
    Column(
        Modifier.widthIn(min = 64.dp).clickable(enabled = enabled, onClick = onClick).padding(vertical = 4.dp, horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(icon, label, Modifier.size(20.dp),
            tint = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.35f))
        Spacer(Modifier.height(2.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center, maxLines = 1,
            color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.35f))
    }
}

/** Renders a page thumbnail using a shared bitmap cache so reordering never re-renders. */
@Composable
private fun PageThumbCached(
    doc: Document, pageIndex: Int, vm: EditorViewModel,
    cache: MutableMap<Int, Bitmap>, isSelected: Boolean, busy: Boolean,
    onToggle: () -> Unit, dragHandle: Modifier = Modifier
) {
    val page = doc.pages.getOrNull(pageIndex) ?: return
    var bmp by remember(doc.handle, pageIndex) { mutableStateOf(cache[pageIndex]) }
    LaunchedEffect(doc.handle, doc.generation, pageIndex) {
        if (bmp != null) return@LaunchedEffect
        try {
            delay(20)
            val rendered = vm.render(doc, pageIndex, 300)
            cache[pageIndex] = rendered
            bmp = rendered
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { }
    }
    val ratio = (page.height / page.width).coerceIn(0.5f, 2.2f)
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(1f / ratio)
                .then(dragHandle)
                .background(if (isSelected) Color(0xFF4A5560) else Color(0xFF2B2F2E), RoundedCornerShape(4.dp))
                .clickable(enabled = !busy, onClick = onToggle)
                .padding(8.dp),
            contentAlignment = Alignment.Center
        ) {
            bmp?.let {
                Image(it.asImageBitmap(), "Page ${pageIndex + 1}", Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            } ?: Text("…", color = Color.Gray)
            Box(
                Modifier.align(Alignment.TopEnd).padding(2.dp).size(22.dp)
                    .background(if (isSelected) Color(0xFFE53935) else Color(0xCC1C1F1E), RoundedCornerShape(3.dp))
                    .border(1.5.dp, if (isSelected) Color(0xFFE53935) else Color(0xFFB8C0BE), RoundedCornerShape(3.dp)),
                contentAlignment = Alignment.Center
            ) {
                if (isSelected) Icon(MkIcons.Check, "Selected", Modifier.size(16.dp), tint = Color.White)
            }
        }
        Spacer(Modifier.height(4.dp))
        Text("${pageIndex + 1}", style = MaterialTheme.typography.bodyMedium,
            color = if (isSelected) Color(0xFFE53935) else MaterialTheme.colorScheme.onSurface)
    }
}
