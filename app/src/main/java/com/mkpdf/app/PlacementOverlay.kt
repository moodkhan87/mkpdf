package com.mkpdf.app

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

@Composable
fun PlacementOverlay(
    bitmap: Bitmap,
    pageWidthPx: Float,
    pageHeightPx: Float,
    pageWidthPt: Float,
    pageHeightPt: Float,
    pageRotation: Int,
    initialCenterX: Float? = null,
    initialCenterY: Float? = null,
    initialScale: Float = 0.3f,
    onPlace: (rect: List<Double>) -> Unit,
    onCancel: () -> Unit
) {
    val density = LocalDensity.current
    var containerSize by remember { mutableStateOf(IntSize.Zero) }

    val initW = pageWidthPx * initialScale
    val initH = initW * bitmap.height / bitmap.width
    var offsetX by remember { mutableFloatStateOf((initialCenterX ?: pageWidthPx / 2f) - initW / 2f) }
    var offsetY by remember { mutableFloatStateOf((initialCenterY ?: pageHeightPx / 2f) - initH / 2f) }
    var width by remember { mutableFloatStateOf(initW) }
    var height by remember { mutableFloatStateOf(initH) }

    val minSize = with(density) { 40.dp.toPx() }
    val handleSize = 24.dp
    val btnSize = 36.dp
    val iconSize = 20.dp

    Box(Modifier.fillMaxSize().onSizeChanged { containerSize = it }) {
        // The overlay image
        Box(
            Modifier
                .offset { IntOffset(offsetX.roundToInt(), offsetY.roundToInt()) }
                .size(with(density) { width.toDp() }, with(density) { height.toDp() })
                .border(2.dp, Color(0xFF3A86FF), RoundedCornerShape(4.dp))
                .pointerInput(bitmap, pageWidthPx, pageHeightPx) {
                    detectDragGestures { change, dragAmount ->
                        change.consume()
                        offsetX = (offsetX + dragAmount.x).coerceIn(0f, pageWidthPx - width)
                        offsetY = (offsetY + dragAmount.y).coerceIn(0f, pageHeightPx - height)
                    }
                }
        ) {
            Image(
                bitmap.asImageBitmap(),
                "Signature preview",
                Modifier.fillMaxSize(),
                contentScale = ContentScale.FillBounds
            )
        }

        // Corner resize handle (bottom-right)
        Box(
            Modifier
                .align(Alignment.TopStart)
                .offset {
                    IntOffset(
                        (offsetX + width - with(density) { 12.dp.toPx() }).roundToInt(),
                        (offsetY + height - with(density) { 12.dp.toPx() }).roundToInt()
                    )
                }
                .size(handleSize)
                .background(Color(0xFF3A86FF), CircleShape)
                .border(2.dp, Color.White, CircleShape)
                .pointerInput(bitmap, pageWidthPx, pageHeightPx) {
                    detectDragGestures { change, dragAmount ->
                        change.consume()
                        val newW = (width + dragAmount.x).coerceAtLeast(minSize)
                        val newH = newW * bitmap.height / bitmap.width
                        if (offsetX + newW <= pageWidthPx && offsetY + newH <= pageHeightPx) {
                            width = newW
                            height = newH
                        }
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            Canvas(Modifier.size(12.dp)) {
                drawLine(Color.White, Offset(0f, size.height), Offset(size.width, 0f), strokeWidth = 2f)
                drawLine(Color.White, Offset(size.width * 0.5f, size.height), Offset(size.width, size.height * 0.5f), strokeWidth = 2f)
            }
        }

        // Action buttons
        Row(
            Modifier
                .align(Alignment.TopStart)
                .offset {
                    IntOffset(
                        (offsetX + width + with(density) { 8.dp.toPx() }).roundToInt(),
                        offsetY.roundToInt()
                    )
                }
        ) {
            IconButton(
                onClick = {
                    val scaleX = pageWidthPt / pageWidthPx
                    val scaleY = pageHeightPt / pageHeightPx
                    // Overlay rect in display points (origin top-left, Y increases down).
                    val dLeft = offsetX * scaleX
                    val dTop = offsetY * scaleY
                    val dRight = (offsetX + width) * scaleX
                    val dBottom = (offsetY + height) * scaleY
                    // Convert to PDF user space (origin bottom-left, Y increases up),
                    // and undo the page's display rotation so the placed rect
                    // matches the visual position the user chose.
                    val rot = ((pageRotation % 360) + 360) % 360
                    val W = pageWidthPt
                    val H = pageHeightPt
                    val userRect = when (rot) {
                        90  -> listOf(dTop, dLeft, dBottom, dRight)
                        180 -> listOf(W - dRight, H - dBottom, W - dLeft, H - dTop)
                        270 -> listOf(W - dBottom, H - dRight, W - dTop, H - dLeft)
                        else -> listOf(dLeft, H - dBottom, dRight, H - dTop)
                    }
                    onPlace(userRect.map { it.toDouble() })
                },
                Modifier.size(btnSize).background(Color(0xFF4CAF50), CircleShape)
            ) {
                Icon(MkIcons.Check, "Place", tint = Color.White, modifier = Modifier.size(iconSize))
            }
            Spacer(Modifier.width(8.dp))
            IconButton(
                onClick = onCancel,
                Modifier.size(btnSize).background(Color(0xFFF44336), CircleShape)
            ) {
                Icon(MkIcons.Close, "Cancel", tint = Color.White, modifier = Modifier.size(iconSize))
            }
        }
    }
}