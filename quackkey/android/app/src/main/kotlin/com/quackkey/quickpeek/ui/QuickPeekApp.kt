package com.quackkey.quickpeek.ui

import android.database.sqlite.SQLiteException
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.quackkey.quickpeek.data.QuickPeekListWithImages
import com.quackkey.quickpeek.data.QuickPeekRepository
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import com.quackkey.quickpeek.settings.QuickPeekSettings
import androidx.compose.material3.Switch
import androidx.compose.material3.Slider
import com.quackkey.quickpeek.settings.PopupSide
import com.quackkey.quickpeek.settings.TriggerMode

@Composable
fun QuickPeekApp(
    repository: QuickPeekRepository,
    settings: QuickPeekSettings,
    accessibilityServiceEnabled: Boolean,
    onDisableForPayment: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
) {
    val lists by repository.observeLists().collectAsState(initial = emptyList())
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var selectedListId by remember { mutableStateOf<Long?>(null) }
    var listToEdit by remember { mutableStateOf<QuickPeekListWithImages?>(null) }
    var listToDelete by remember { mutableStateOf<QuickPeekListWithImages?>(null) }
    var showingCreateDialog by remember { mutableStateOf(false) }
    var showingSettings by remember { mutableStateOf(false) }

    val orderedLists = lists.sortedBy { it.list.sortOrder }
    val selectedList = orderedLists.firstOrNull { it.list.id == selectedListId }

    BackHandler(enabled = selectedList != null) {
        selectedListId = null
    }

    QuickPeekTheme {
        Scaffold(
            snackbarHost = { SnackbarHost(snackbarHostState) },
            containerColor = MaterialTheme.colorScheme.background,
        ) { contentPadding ->
            if (showingSettings) {
                SettingsScreen(
                    settings = settings,
                    accessibilityServiceEnabled = accessibilityServiceEnabled,
                    modifier = Modifier.padding(contentPadding),
                    onBack = { showingSettings = false },
                    onDisableForPayment = onDisableForPayment,
                    onOpenAccessibilitySettings = onOpenAccessibilitySettings,
                )
            } else if (selectedList != null) {
                ListDetailScreen(
                    list = selectedList,
                    repository = repository,
                    snackbarHostState = snackbarHostState,
                    modifier = Modifier.padding(contentPadding),
                    onBack = { selectedListId = null },
                )
            } else {
                HomeScreen(
                    lists = orderedLists,
                    modifier = Modifier.padding(contentPadding),
                    onOpenList = { selectedListId = it },
                    onCreateList = { showingCreateDialog = true },
                    onEditList = { listToEdit = it },
                    onDeleteList = { listToDelete = it },
                    onOpenSettings = { showingSettings = true },
                    onMoveList = { from, to ->
                        val reordered = orderedLists.toMutableList().apply {
                            add(to, removeAt(from))
                        }
                        scope.launchWithFeedback(snackbarHostState) {
                            repository.reorderLists(reordered.map { it.list.id })
                        }
                    },
                )
            }
        }
    }

    if (showingCreateDialog) {
        ListNameDialog(
            title = "Create a list",
            initialName = "",
            confirmLabel = "Create",
            onDismiss = { showingCreateDialog = false },
            onConfirm = { name ->
                showingCreateDialog = false
                scope.launchWithFeedback(snackbarHostState) {
                    repository.createList(name)
                }
            },
        )
    }

    listToEdit?.let { list ->
        ListNameDialog(
            title = "Rename list",
            initialName = list.list.name,
            confirmLabel = "Save",
            onDismiss = { listToEdit = null },
            onConfirm = { name ->
                listToEdit = null
                scope.launchWithFeedback(snackbarHostState) {
                    repository.renameList(list.list.id, name)
                }
            },
        )
    }

    listToDelete?.let { list ->
        AlertDialog(
            onDismissRequest = { listToDelete = null },
            title = { Text("Delete \"${list.list.name}\"?") },
            text = { Text("The list and its copied images will be removed from this device.") },
            confirmButton = {
                TextButton(onClick = {
                    listToDelete = null
                    scope.launchWithFeedback(snackbarHostState) {
                        repository.deleteList(list.list.id)
                    }
                }) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { listToDelete = null }) {
                    Text("Cancel")
                }
            },
        )
    }
}

@Composable
private fun HomeScreen(
    lists: List<QuickPeekListWithImages>,
    modifier: Modifier = Modifier,
    onOpenList: (Long) -> Unit,
    onCreateList: () -> Unit,
    onEditList: (QuickPeekListWithImages) -> Unit,
    onDeleteList: (QuickPeekListWithImages) -> Unit,
    onMoveList: (Int, Int) -> Unit,
    onOpenSettings: () -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 24.dp),
    ) {
        Spacer(Modifier.height(38.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column {
                Text(
                    "QuickPeek",
                    fontSize = 36.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = (-1.2).sp,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Text(
                    "Your images, one quick press away.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(onClick = onOpenSettings) {
                Text("Settings")
            }
        }
        Spacer(Modifier.height(28.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("Your lists", style = MaterialTheme.typography.titleLarge)
            Pressable(
                onClick = onCreateList,
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(start = 12.dp),
            ) {
                Text(
                    "New list",
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 11.dp),
                    color = MaterialTheme.colorScheme.onPrimary,
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
        Spacer(Modifier.height(14.dp))
        if (lists.isEmpty()) {
            EmptyListsState(onCreateList)
        } else {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                itemsIndexed(lists, key = { _, list -> list.list.id }) { index, list ->
                    ListCard(
                        list = list,
                        canMoveUp = index > 0,
                        canMoveDown = index < lists.lastIndex,
                        onClick = { onOpenList(list.list.id) },
                        onRename = { onEditList(list) },
                        onDelete = { onDeleteList(list) },
                        onMoveUp = { onMoveList(index, index - 1) },
                        onMoveDown = { onMoveList(index, index + 1) },
                    )
                }
            }
        }
    }
}

@Composable
private fun ListCard(
    list: QuickPeekListWithImages,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onClick: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val images = list.images.sortedBy { it.sortOrder }
    val cover = images.firstOrNull()

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 2.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .pressScale(onClick = onClick)
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (cover == null) {
                Box(
                    modifier = Modifier
                        .size(68.dp)
                        .background(
                            MaterialTheme.colorScheme.surfaceVariant,
                            RoundedCornerShape(18.dp),
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("QP", color = MaterialTheme.colorScheme.primary)
                }
            } else {
                Thumbnail(
                    path = cover.thumbnailPath,
                    modifier = Modifier.size(68.dp),
                    shape = RoundedCornerShape(18.dp),
                    contentDescription = "${list.list.name} cover",
                )
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 16.dp, end = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    list.list.name,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "${images.size} ${if (images.size == 1) "image" else "images"}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Box {
                TextButton(onClick = { menuExpanded = true }) {
                    Text("More")
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                ) {
                    DropdownMenuItem(
                        text = { Text("Rename") },
                        onClick = {
                            menuExpanded = false
                            onRename()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Move up") },
                        enabled = canMoveUp,
                        onClick = {
                            menuExpanded = false
                            onMoveUp()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Move down") },
                        enabled = canMoveDown,
                        onClick = {
                            menuExpanded = false
                            onMoveDown()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Delete") },
                        onClick = {
                            menuExpanded = false
                            onDelete()
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun EmptyListsState(onCreateList: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier.padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("A little space for your favorites", style = MaterialTheme.typography.titleMedium)
            Text(
                "Make a list, add a few images, and they’ll be ready when you need them.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
            TextButton(onClick = onCreateList) {
                Text("Create your first list")
            }
        }
    }
}

@Composable
private fun ListNameDialog(
    title: String,
    initialName: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var name by remember(initialName) { mutableStateOf(initialName) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            TextField(
                value = name,
                onValueChange = { name = it },
                singleLine = true,
                label = { Text("List name") },
            )
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank(),
                onClick = { onConfirm(name) },
            ) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}

@Composable
private fun SettingsScreen(
    settings: QuickPeekSettings,
    accessibilityServiceEnabled: Boolean,
    modifier: Modifier = Modifier,
    onBack: () -> Unit,
    onDisableForPayment: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
) {
    val preferences by settings.preferences.collectAsState(initial = null)
    val scope = rememberCoroutineScope()
    val current = preferences

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Spacer(Modifier.height(22.dp))
        TextButton(onClick = onBack) { Text("‹  Your lists") }
        Text("Settings", style = MaterialTheme.typography.headlineLarge)
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("Payments and banking apps", style = MaterialTheme.typography.titleMedium)
                Text(
                    if (accessibilityServiceEnabled) {
                        "QuickPeek accessibility is on. Some UPI or banking apps block payments while third-party accessibility services are enabled."
                    } else {
                        "QuickPeek accessibility is off. Re-enable it here after your payment if you want to use the volume-key popup again."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (accessibilityServiceEnabled) {
                    TextButton(onClick = onDisableForPayment) {
                        Text("Turn off QuickPeek for payment")
                    }
                } else {
                    TextButton(onClick = onOpenAccessibilitySettings) {
                        Text("Open Accessibility settings to re-enable")
                    }
                }
                Text(
                    "This only disables QuickPeek. It does not change other accessibility services. Follow any instructions shown by your payment app; some banks may still ask for a restart.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (current != null) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Trigger enabled")
                            Text(
                                when {
                                    !accessibilityServiceEnabled -> "Accessibility access off"
                                    current.paused -> "Paused"
                                    current.active -> "Service ready"
                                    else -> "Trigger disabled"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = current.active,
                            onCheckedChange = { scope.launch { settings.setActive(it) } },
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("Pause trigger")
                        Switch(
                            checked = current.paused,
                            onCheckedChange = { scope.launch { settings.setPaused(it) } },
                        )
                    }
                }
            }

            Surface(
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Trigger")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { scope.launch { settings.setTriggerMode(TriggerMode.SINGLE) } }) {
                            Text(if (current.triggerMode == TriggerMode.SINGLE) "Single · selected" else "Single")
                        }
                        TextButton(onClick = { scope.launch { settings.setTriggerMode(TriggerMode.DOUBLE) } }) {
                            Text(if (current.triggerMode == TriggerMode.DOUBLE) "Double · selected" else "Double")
                        }
                    }
                    Text("Popup side")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { scope.launch { settings.setPopupSide(PopupSide.LEFT) } }) {
                            Text(if (current.popupSide == PopupSide.LEFT) "Left · selected" else "Left")
                        }
                        TextButton(onClick = { scope.launch { settings.setPopupSide(PopupSide.RIGHT) } }) {
                            Text(if (current.popupSide == PopupSide.RIGHT) "Right · selected" else "Right")
                        }
                    }
                    Text("Auto-hide: ${current.timeoutSeconds} seconds")
                    Slider(
                        value = current.timeoutSeconds.toFloat(),
                        onValueChange = { scope.launch { settings.setTimeoutSeconds(it.toInt()) } },
                        valueRange = 1f..10f,
                        steps = 8,
                    )
                }
            }

            Surface(
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Haptics")
                        Switch(
                            checked = current.haptics,
                            onCheckedChange = { scope.launch { settings.setHaptics(it) } },
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Block screenshots")
                            Text(
                                "Applies to the floating viewer.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = current.blockScreenshots,
                            onCheckedChange = { scope.launch { settings.setBlockScreenshots(it) } },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickPeekTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val colors = if (dark) {
        darkColorScheme(
            primary = Color(0xFFB7CBBE),
            secondary = Color(0xFFCAD6CC),
            background = Color(0xFF171A18),
            surface = Color(0xFF242925),
            surfaceVariant = Color(0xFF333A35),
        )
    } else {
        lightColorScheme(
            primary = Color(0xFF526C5C),
            onPrimary = Color.White,
            secondary = Color(0xFF6D8576),
            background = Color(0xFFF7F6F2),
            surface = Color.White,
            surfaceVariant = Color(0xFFE9EDE8),
        )
    }
    MaterialTheme(colorScheme = colors, content = content)
}

@Composable
internal fun Pressable(
    onClick: () -> Unit,
    shape: Shape,
    color: Color,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = modifier.pressScale(onClick),
        shape = shape,
        color = color,
    ) {
        content()
    }
}

@Composable
private fun Modifier.pressScale(onClick: () -> Unit): Modifier {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.975f else 1f,
        animationSpec = spring(),
        label = "press scale",
    )
    return graphicsLayer {
        scaleX = scale
        scaleY = scale
    }.clickable(
        interactionSource = interactionSource,
        indication = null,
        onClick = onClick,
    )
}

internal fun CoroutineScope.launchWithFeedback(
    snackbarHostState: SnackbarHostState,
    action: suspend () -> Unit,
) = launch {
    try {
        action()
    } catch (exception: IOException) {
        snackbarHostState.showSnackbar(
            message = exception.message ?: "Could not access that image.",
            duration = SnackbarDuration.Long,
        )
    } catch (exception: SQLiteException) {
        snackbarHostState.showSnackbar(
            message = exception.message ?: "Your changes could not be saved.",
            duration = SnackbarDuration.Long,
        )
    } catch (exception: IllegalArgumentException) {
        snackbarHostState.showSnackbar(
            message = exception.message ?: "Check the list name and try again.",
            duration = SnackbarDuration.Long,
        )
    } catch (exception: SecurityException) {
        snackbarHostState.showSnackbar(
            message = exception.message ?: "QuickPeek could not access the selected image.",
            duration = SnackbarDuration.Long,
        )
    }
}
