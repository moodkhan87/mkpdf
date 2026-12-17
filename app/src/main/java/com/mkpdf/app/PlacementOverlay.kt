package com.mkpdf.app

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/**
 * Reusable placement overlay for signatures, images, and text.
 * Shows a floating bitmap that can be dragged and resized (corner handle, aspect ratio locked).
 * Returns the final rectangle in PAGE coordinates (points, origin top-left) when placed.
 *
 * @param bitmap The image to place (signature, photo, etc.)
 * @param pageWidthPx Page width in pixels at current zoom
 * @param pageHeightPx Page height in pixels at current zoom
 * @param pageWidthPt Page width in PDF points
 * @param pageHeightPt Page height in PDF points
 * @param pageRotation Page rotation in degrees (0, 90, 180, 270)
 * @param initialCenterX Initial center X in page pixels (defaults to page center)
 * @param initialCenterY Initial center Y in page pixels (defaults to page center)
 * @param initialScale Initial scale relative to page width (defaults to 0.3 = 30% of page width)
 * @param onPlace Called with (rectInPoints) when user taps ✓
 * @param onCancel Called when user taps ✕
 */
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

    // Overlay state: position and size in PIXELS relative to the page container
    val initW = pageWidthPx * initialScale
    val initH = initW * bitmap.height / bitmap.width
    var offsetX by remember { mutableFloatStateOf((initialCenterX ?: pageWidthPx / 2f) - initW / 2f) }
    var offsetY by remember { mutableFloatStateOf((initialCenterY ?: pageHeightPx / 2f) - initH / 2f) }
    var width by remember { mutableFloatStateOf(initW) }
    var height by remember { mutableFloatStateOf(initH) }

    // Minimum size to prevent disappearing
    val minSize = with(density) { 40.dp.toPx() }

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
                .size(with(density) { 24.dp.toDp() })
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
            Canvas(Modifier.size(with(density) { 12.dp.toDp() })) {
                drawLine(Color.White, Offset(0f, size.height), Offset(size.width, 0f), strokeWidth = 2f)
                drawLine(Color.White, Offset(size.width * 0.5f, size.height), Offset(size.width, size.height * 0.5f), strokeWidth = 2f)
            }
        }

        // Action buttons (top-right of the overlay)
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
                    // Convert pixel rect to PDF points
                    val scaleX = pageWidthPt / pageWidthPx
                    val scaleY = pageHeightPt / pageHeightPx
                    val left = offsetX * scaleX
                    val top = offsetY * scaleY
                    val right = (offsetX + width) * scaleX
                    val bottom = (offsetY + height) * scaleY
                    // PDF coordinates: origin bottom-left, but our engine uses top-left for widgets/images
                    onPlace(listOf(left.toDouble(), top.toDouble(), right.toDouble(), bottom.toDouble()))
                },
                Modifier.size(with(density) { 36.dp.toDp() }).background(Color(0xFF4CAF50), CircleShape)
            ) {
                Icon(MkIcons.Check, "Place", tint = Color.White, modifier = Modifier.size(with(density) { 20.dp.toDp() }))
            }
            Spacer(Modifier.width(8.dp))
            IconButton(
                onClick = onCancel,
                Modifier.size(with(density) { 36.dp.toDp() }).background(Color(0xFFF44336), CircleShape)
            ) {
                Icon(MkIcons.Close, "Cancel", tint = Color.White, modifier = Modifier.size(with(density) { 20.dp.toDp() }))
            }
        }
    }
}