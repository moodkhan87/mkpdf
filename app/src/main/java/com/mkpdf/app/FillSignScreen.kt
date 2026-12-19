package com.mkpdf.app

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.Canvas as AndroidCanvas
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.PointerEventPass
import kotlinx.coroutines.launch
import java.io.File

/**
 * Fill & Sign: create a signature by drawing, typing, or picking an image.
 * Returns a transparent PNG file ready for placement on the page.
 */
@Composable
fun FillSignScreen(
    onBack: () -> Unit,
    onSignatureReady: (File) -> Unit,
    onPickImage: () -> Unit,
    cacheDir: File
)
    var mode by remember { mutableStateOf("draw") } // "draw", "type", "image"
    var drawColor by remember { mutableStateOf(Color.Black) }
    var strokeWidth by remember { mutableFloatStateOf(6f) }
    val paths = remember { mutableStateListOf<List<Offset>>() }
    val currentPath = remember { mutableStateListOf<Offset>() }
    var typedText by remember { mutableStateOf("") }
    var typeColor by remember { mutableStateOf(Color.Black) }
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current

    BackHandler { onBack() }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
        // Top bar
        Surface(shadowElevation = 3.dp, color = MaterialTheme.colorScheme.surface) {
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onBack) { Text("Cancel") }
                Spacer(Modifier.weight(1f))
                Text("Create Signature", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.weight(1f))
                TextButton(onClick = {
                    scope.launch {
                        val png = when (mode) {
                            "draw" -> exportDrawing(paths, drawColor, strokeWidth, cacheDir)
                            "type" -> exportTyped(typedText, typeColor, cacheDir)
                            else -> null
                        }
                        if (png != null) onSignatureReady(png)
                    }
                }, enabled = when (mode) {
                    "draw" -> paths.isNotEmpty() || currentPath.isNotEmpty()
                    "type" -> typedText.isNotBlank()
                    else -> false
                }) { Text("Done") }
            }
        }

        // Mode tabs
        Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
            TabButton("Draw", mode == "draw") { mode = "draw" }
            TabButton("Type", mode == "type") { mode = "type" }
            TabButton("Image", mode == "image") { mode = "image" }
        }

        // Content area
        Box(Modifier.weight(1f).fillMaxWidth().padding(16.dp)) {
            when (mode) {
                "draw" -> DrawingPad(paths, currentPath, drawColor, strokeWidth)
                "type" -> TypingPad(typedText, typeColor, onTextChange = { typedText = it }, onColorChange = { typeColor = it })
                "image" -> ImagePickerPlaceholder(onPickImage)
            }
        }

        // Color picker for draw/type modes
        if (mode != "image") {
            Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically) {
                // الألوان مع تعديل درجة الأزرق
                val colors = listOf(Color.Black, Color(0xFF0F2AA8), Color.Red, Color(0xFF006400), Color(0xFF4B0082))
                colors.forEach { color ->
                    val selected = if (mode == "draw") drawColor == color else typeColor == color
                    Box(Modifier.size(36.dp).padding(4.dp)
                        .background(color, RoundedCornerShape(50))
                        .border(if (selected) 3.dp else 1.dp, if (selected) MaterialTheme.colorScheme.primary else Color.Gray, RoundedCornerShape(50))
                        .clickable { if (mode == "draw") drawColor = color else typeColor = color })
                    Spacer(Modifier.width(8.dp))
                }
                // زر المسح
                IconButton(onClick = {
                    paths.clear()
                    currentPath.clear()
                    typedText = ""
                }) {
                    Icon(MkIcons.Eraser, "Clear", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }

@Composable
private fun TabButton(label: String, selected: Boolean, onClick: () -> Unit) {
    Surface(shape = RoundedCornerShape(8.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text(label, Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun DrawingPad(
    paths: MutableList<List<Offset>>,
    currentPath: MutableList<Offset>,
    color: Color,
    strokeWidth: Float
) {
    val density = LocalDensity.current
    val strokePx = with(density) { strokeWidth.dp.toPx() }
    Canvas(Modifier.fillMaxSize().background(Color.White, RoundedCornerShape(8.dp))
        .pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown(pass = PointerEventPass.Main)
                do {
                    val event = awaitPointerEvent(PointerEventPass.Main)
                    event.changes.forEach { change ->
                        if (change.pressed) {
                            currentPath.add(change.position)
                            change.consume()
                        } else if (currentPath.isNotEmpty()) {
                            paths.add(currentPath.toList())
                            currentPath.clear()
                        }
                    }
                } while (event.changes.any { it.pressed })
                if (currentPath.isNotEmpty()) {
                    paths.add(currentPath.toList())
                    currentPath.clear()
                }
            }
        }) {
        val paint = Paint().apply {
            this.color = color.toArgb()
            this.strokeWidth = strokePx
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            isAntiAlias = true
        }
        val allPaths = paths + listOf(currentPath.toList())
        allPaths.forEach { path ->
            if (path.size < 2) return@forEach
            for (i in 1 until path.size) {
                drawContext.canvas.nativeCanvas.drawLine(
                    path[i - 1].x, path[i - 1].y,
                    path[i].x, path[i].y, paint)
            }
        }
    }
}

@Composable
private fun TypingPad(
    text: String,
    color: Color,
    onTextChange: (String) -> Unit,
    onColorChange: (Color) -> Unit
) {
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center) {
        OutlinedTextField(value = text, onValueChange = onTextChange,
            placeholder = { Text("Type your name") },
            singleLine = true,
            textStyle = androidx.compose.ui.text.TextStyle(fontStyle = FontStyle.Italic, fontSize = 32.sp, color = color),
            modifier = Modifier.fillMaxWidth().padding(16.dp))
        Text("Preview:", Modifier.padding(top = 24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(text.ifBlank { "Your Name" }, fontStyle = FontStyle.Italic, fontSize = 36.sp, color = color,
            modifier = Modifier.padding(16.dp))
    }
}

@Composable
private fun ImagePickerPlaceholder(onPickImage: () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(MkIcons.Image, "Pick image", Modifier.size(64.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(16.dp))
            Text("Select an image from your gallery", color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(16.dp))
            Button(onClick = onPickImage) { Text("Choose Image") }
        }
    }
}

private suspend fun exportDrawing(
    paths: List<List<Offset>>,
    color: Color,
    strokeWidth: Float,
    cacheDir: File
): File? {
    if (paths.isEmpty()) return null
    var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE
    var maxX = Float.MIN_VALUE; var maxY = Float.MIN_VALUE
    paths.forEach { path -> path.forEach { p ->
        if (p.x < minX) minX = p.x; if (p.y < minY) minY = p.y
        if (p.x > maxX) maxX = p.x; if (p.y > maxY) maxY = p.y
    }}
    val pad = strokeWidth * 2
    val w = (maxX - minX + pad * 2).toInt().coerceAtLeast(1)
    val h = (maxY - minY + pad * 2).toInt().coerceAtLeast(1)
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = AndroidCanvas(bmp)
    val paint = Paint().apply {
        this.color = color.toArgb()
        this.strokeWidth = strokeWidth
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        isAntiAlias = true
    }
    paths.forEach { path ->
        if (path.size < 2) return@forEach
        for (i in 1 until path.size) {
            canvas.drawLine(path[i - 1].x - minX + pad, path[i - 1].y - minY + pad,
                path[i].x - minX + pad, path[i].y - minY + pad, paint)
        }
    }
    val file = File(cacheDir, "signature_draw_${System.currentTimeMillis()}.png")
    file.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    bmp.recycle()
    return file
}

private suspend fun exportTyped(text: String, color: Color, cacheDir: File): File? {
    if (text.isBlank()) return null
    val paint = Paint().apply {
        this.color = color.toArgb()
        textSize = 64f
        isAntiAlias = true
        typeface = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.ITALIC)
    }
    val w = paint.measureText(text).toInt().coerceAtLeast(1)
    val h = 80
    val bmp = Bitmap.createBitmap(w + 16, h, Bitmap.Config.ARGB_8888)
    val canvas = AndroidCanvas(bmp)
    canvas.drawText(text, 8f, 60f, paint)
    val file = File(cacheDir, "signature_type_${System.currentTimeMillis()}.png")
    file.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    bmp.recycle()
    return file
}