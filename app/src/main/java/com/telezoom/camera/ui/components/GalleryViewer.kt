package com.telezoom.camera.ui.components

import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.telezoom.camera.camera.MediaRepository
import com.telezoom.camera.ui.GalleryItem
import com.telezoom.camera.ui.theme.OpticColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

@Composable
fun GalleryViewer(
    items: List<GalleryItem>,
    selectedIndex: Int,
    onSelectIndex: (Int) -> Unit,
    onDelete: (GalleryItem) -> Unit,
    onClose: () -> Unit
) {
    if (items.isEmpty()) {
        onClose()
        return
    }
    val safeIndex = selectedIndex.coerceIn(0, items.lastIndex)
    val item = items[safeIndex]
    val context = LocalContext.current

    var bitmap by remember(item.uri) { mutableStateOf<Bitmap?>(null) }
    var scale by remember(item.uri) { mutableFloatStateOf(1f) }
    var panX by remember(item.uri) { mutableFloatStateOf(0f) }
    var panY by remember(item.uri) { mutableFloatStateOf(0f) }
    var confirmDelete by remember { mutableStateOf(false) }

    LaunchedEffect(item.uri) {
        bitmap = withContext(Dispatchers.IO) {
            if (item.isVideo) {
                MediaRepository.loadThumbnail(context, item, 1080)
            } else {
                MediaRepository.loadImageForPreview(context, item.uri, 2000)
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(OpticColors.Void)
    ) {
        // Zoomable media viewport.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(item.uri) {
                    if (!item.isVideo) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            val nextScale = (scale * zoom).coerceIn(1f, 8f)
                            scale = nextScale
                            if (nextScale > 1.01f) {
                                val maxShift = size.width * (nextScale - 1f) * 0.5f
                                panX = (panX + pan.x).coerceIn(-maxShift, maxShift)
                                val maxShiftY = size.height * (nextScale - 1f) * 0.5f
                                panY = (panY + pan.y).coerceIn(-maxShiftY, maxShiftY)
                            } else {
                                panX = 0f
                                panY = 0f
                            }
                        }
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            bitmap?.let { bmp ->
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = item.displayName,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                            translationX = panX
                            translationY = panY
                        }
                )
            }
            if (item.isVideo) {
                IconButton(
                    onClick = {
                        val play = Intent(Intent.ACTION_VIEW).apply {
                            setDataAndType(item.uri, "video/*")
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        runCatching { context.startActivity(play) }
                    },
                    modifier = Modifier
                        .size(68.dp)
                        .background(OpticColors.SurfaceGlass, CircleShape)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = "Play video",
                        tint = Color.White,
                        modifier = Modifier.size(38.dp)
                    )
                }
            }
        }

        // Top toolbar.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            IconButton(
                onClick = onClose,
                modifier = Modifier.background(OpticColors.SurfaceGlass, CircleShape)
            ) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = Color.White)
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = item.displayName,
                    color = OpticColors.TextPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val meta = buildString {
                    if (item.width > 0 && item.height > 0) append("${item.width}×${item.height}")
                    if (item.sizeBytes > 0L) {
                        if (isNotEmpty()) append(" • ")
                        append(String.format(Locale.US, "%.1f MB", item.sizeBytes / (1024f * 1024f)))
                    }
                    append(" • ${safeIndex + 1}/${items.size}")
                }
                Text(text = meta, color = OpticColors.TextSecondary, fontSize = 11.sp)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                IconButton(
                    onClick = {
                        val share = Intent(Intent.ACTION_SEND).apply {
                            type = if (item.isVideo) "video/*" else "image/jpeg"
                            putExtra(Intent.EXTRA_STREAM, item.uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        runCatching { context.startActivity(Intent.createChooser(share, "Share capture")) }
                    },
                    modifier = Modifier.background(OpticColors.SurfaceGlass, CircleShape)
                ) {
                    Icon(Icons.Rounded.Share, contentDescription = "Share", tint = Color.White)
                }
                IconButton(
                    onClick = { confirmDelete = true },
                    modifier = Modifier.background(OpticColors.SurfaceGlass, CircleShape)
                ) {
                    Icon(Icons.Rounded.Delete, contentDescription = "Delete", tint = OpticColors.RecordCrimson)
                }
            }
        }

        // Bottom carousel navigation controls.
        if (items.size > 1) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 22.dp)
                    .background(OpticColors.SurfaceGlass, RoundedCornerShape(24.dp))
                    .padding(horizontal = 8.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                IconButton(
                    enabled = safeIndex > 0,
                    onClick = { onSelectIndex(safeIndex - 1) }
                ) {
                    Icon(
                        Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                        contentDescription = "Previous",
                        tint = if (safeIndex > 0) Color.White else Color.White.copy(alpha = 0.25f)
                    )
                }
                Text(
                    text = "${safeIndex + 1} / ${items.size}",
                    color = OpticColors.TextPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
                IconButton(
                    enabled = safeIndex < items.lastIndex,
                    onClick = { onSelectIndex(safeIndex + 1) }
                ) {
                    Icon(
                        Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                        contentDescription = "Next",
                        tint = if (safeIndex < items.lastIndex) Color.White else Color.White.copy(alpha = 0.25f)
                    )
                }
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            containerColor = OpticColors.SurfaceElevated,
            title = { Text("Delete this capture?", color = OpticColors.TextPrimary) },
            text = {
                Text(
                    "It will be permanently removed from your device gallery.",
                    color = OpticColors.TextSecondary
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDelete = false
                        onDelete(item)
                    }
                ) {
                    Text("Delete", color = OpticColors.RecordCrimson)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) {
                    Text("Cancel", color = OpticColors.TextPrimary)
                }
            }
        )
    }
}
