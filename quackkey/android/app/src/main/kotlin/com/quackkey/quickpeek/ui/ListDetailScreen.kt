package com.quackkey.quickpeek.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import coil3.compose.AsyncImage
import com.quackkey.quickpeek.data.QuickPeekImageEntity
import com.quackkey.quickpeek.data.QuickPeekListWithImages
import com.quackkey.quickpeek.data.QuickPeekRepository
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@Composable
fun ListDetailScreen(
    list: QuickPeekListWithImages,
    repository: QuickPeekRepository,
    snackbarHostState: SnackbarHostState,
    modifier: Modifier = Modifier,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val gridState = rememberLazyGridState()
    var orderedImages by remember(list.list.id) {
        mutableStateOf(list.images.sortedBy { it.sortOrder })
    }
    var hiddenImageIds by remember(list.list.id) { mutableStateOf(emptySet<Long>()) }
    val visibleImages = orderedImages.filterNot { it.id in hiddenImageIds }

    LaunchedEffect(list.images) {
        orderedImages = list.images.sortedBy { it.sortOrder }
    }

    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(MAX_IMAGES_PER_PICK),
    ) { uris ->
        if (uris.isNotEmpty()) {
            scope.launchWithFeedback(snackbarHostState) {
                repository.addImages(list.list.id, uris)
            }
        }
    }

    val latestImages by rememberUpdatedState(visibleImages)
    val latestMove by rememberUpdatedState<(Int, Int) -> Unit> { from, to ->
        val fromId = latestImages.getOrNull(from)?.id
        val toId = latestImages.getOrNull(to)?.id
        val fromIndex = orderedImages.indexOfFirst { it.id == fromId }
        val toIndex = orderedImages.indexOfFirst { it.id == toId }
        if (fromIndex >= 0 && toIndex >= 0 && fromIndex != toIndex) {
            orderedImages = orderedImages.toMutableList().apply {
                add(toIndex, removeAt(fromIndex))
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 24.dp),
    ) {
        Spacer(Modifier.height(22.dp))
        TextButton(onClick = onBack) {
            Text("‹  Your lists")
        }
        Spacer(Modifier.height(8.dp))
        Text(
            list.list.name,
            style = MaterialTheme.typography.headlineLarge,
            maxLines = 2,
        )
        Text(
            "${visibleImages.size} ${if (visibleImages.size == 1) "image" else "images"}",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyLarge,
        )
        Spacer(Modifier.height(18.dp))
        Pressable(
            onClick = {
                picker.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                )
            },
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.primary,
        ) {
            Text(
                "Add images",
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 13.dp),
                color = MaterialTheme.colorScheme.onPrimary,
                style = MaterialTheme.typography.labelLarge,
            )
        }
        Spacer(Modifier.height(16.dp))

        if (visibleImages.isEmpty()) {
            EmptyImagesState(
                onAddImages = {
                    picker.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                    )
                },
            )
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 104.dp),
                state = gridState,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                items(visibleImages, key = { it.id }) { image ->
                    ImageTile(
                        image = image,
                        gridState = gridState,
                        currentImages = latestImages,
                        onMove = latestMove,
                        onDragFinished = {
                            scope.launchWithFeedback(snackbarHostState) {
                                repository.reorderImages(orderedImages)
                            }
                        },
                        onDelete = {
                            deleteImage(
                                image = image,
                                repository = repository,
                                snackbarHostState = snackbarHostState,
                                scope = scope,
                                onHidden = { id, hidden ->
                                    hiddenImageIds = if (hidden) {
                                        hiddenImageIds + id
                                    } else {
                                        hiddenImageIds - id
                                    }
                                },
                            )
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun ImageTile(
    image: QuickPeekImageEntity,
    gridState: androidx.compose.foundation.lazy.grid.LazyGridState,
    currentImages: List<QuickPeekImageEntity>,
    onMove: (Int, Int) -> Unit,
    onDragFinished: () -> Unit,
    onDelete: () -> Unit,
) {
    val latestImages by rememberUpdatedState(currentImages)
    val latestMove by rememberUpdatedState(onMove)
    var dragPointer by remember(image.id) { mutableStateOf(Offset.Zero) }
    var dragStarted by remember(image.id) { mutableStateOf(false) }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .pointerInput(image.id) {
                detectDragGesturesAfterLongPress(
                    onDragStart = { localStart ->
                        val item = gridState.layoutInfo.visibleItemsInfo
                            .firstOrNull { it.key == image.id }
                        if (item != null) {
                            dragPointer = Offset(
                                item.offset.x + localStart.x,
                                item.offset.y + localStart.y,
                            )
                            dragStarted = true
                        }
                    },
                    onDragEnd = {
                        if (dragStarted) onDragFinished()
                        dragStarted = false
                    },
                    onDragCancel = {
                        if (dragStarted) onDragFinished()
                        dragStarted = false
                    },
                ) { change, dragAmount ->
                    change.consume()
                    if (dragStarted) {
                        dragPointer += dragAmount
                        val target = gridState.layoutInfo.visibleItemsInfo.firstOrNull { item ->
                            dragPointer.x in item.offset.x.toFloat()..
                                (item.offset.x + item.size.width).toFloat() &&
                                dragPointer.y in item.offset.y.toFloat()..
                                (item.offset.y + item.size.height).toFloat()
                        }
                        val targetId = target?.key as? Long
                        val from = latestImages.indexOfFirst { it.id == image.id }
                        val to = latestImages.indexOfFirst { it.id == targetId }
                        if (from >= 0 && to >= 0 && from != to) {
                            latestMove(from, to)
                        }
                    }
                }
            },
    ) {
        Thumbnail(
            path = image.thumbnailPath,
            modifier = Modifier.fillMaxSize(),
            shape = RoundedCornerShape(20.dp),
            contentDescription = "Image thumbnail",
        )
        TextButton(
            onClick = onDelete,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(4.dp)
                .size(34.dp)
                .semantics { contentDescription = "Remove image" },
        ) {
            Text("×", fontSize = 22.sp, color = Color.White)
        }
    }
}

@Composable
private fun EmptyImagesState(onAddImages: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier.padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("No images yet", style = MaterialTheme.typography.titleMedium)
            Text(
                "Choose images from your library. QuickPeek keeps a private copy on this device.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
            TextButton(onClick = onAddImages) {
                Text("Choose images")
            }
        }
    }
}

@Composable
fun Thumbnail(
    path: String,
    modifier: Modifier = Modifier,
    shape: androidx.compose.ui.graphics.Shape = RoundedCornerShape(16.dp),
    contentDescription: String?,
) {
    AsyncImage(
        model = File(path),
        contentDescription = contentDescription,
        contentScale = ContentScale.Crop,
        modifier = modifier
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant),
    )
}

private fun deleteImage(
    image: QuickPeekImageEntity,
    repository: QuickPeekRepository,
    snackbarHostState: SnackbarHostState,
    scope: CoroutineScope,
    onHidden: (Long, Boolean) -> Unit,
) {
    scope.launchWithFeedback(snackbarHostState) {
        val removed = repository.removeImageForUndo(image.id) ?: return@launchWithFeedback
        onHidden(removed.id, true)
        val result = snackbarHostState.showSnackbar(
            message = "Image removed",
            actionLabel = "Undo",
            withDismissAction = true,
            duration = SnackbarDuration.Short,
        )
        try {
            if (result == androidx.compose.material3.SnackbarResult.ActionPerformed) {
                repository.restoreImage(removed)
            } else {
                repository.permanentlyDeleteImage(removed)
            }
        } finally {
            onHidden(removed.id, false)
        }
    }
}

private const val MAX_IMAGES_PER_PICK = 100
