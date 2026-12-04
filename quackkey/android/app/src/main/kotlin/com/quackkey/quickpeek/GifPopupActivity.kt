package com.quackkey.quickpeek

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.gif.AnimatedImageDecoder
import com.quackkey.quickpeek.data.SnoopyGifCollection
import kotlinx.coroutines.launch
import java.io.IOException

class GifPopupActivity : ComponentActivity() {
    private val preferences by lazy {
        getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE)
    }

    private var gifs by mutableStateOf<List<SnoopyGifCollection.LocalGif>>(emptyList())
    private var monitorRunning by mutableStateOf(false)
    private var overlayAllowed by mutableStateOf(false)
    private var isFetching by mutableStateOf(false)
    private var statusMessage by mutableStateOf("")
    private var monitorStateReceiverRegistered = false

    private val monitorStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == VolumeGifMonitorService.ACTION_MONITOR_STATE) {
                monitorRunning = preferences.getBoolean(KEY_MONITOR_RUNNING, false)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        monitorRunning = preferences.getBoolean(KEY_MONITOR_RUNNING, false)
        overlayAllowed = Settings.canDrawOverlays(this)

        setContent {
            SnoopyStoreTheme {
                SnoopyStoreScreen(
                    gifs = gifs,
                    monitorRunning = monitorRunning,
                    overlayAllowed = overlayAllowed,
                    isFetching = isFetching,
                    statusMessage = statusMessage,
                    onToggleMonitor = { toggleMonitor() },
                    onFetchCollection = { fetchCollection() },
                    onDeleteGif = { deleteGif(it) },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        monitorRunning = preferences.getBoolean(KEY_MONITOR_RUNNING, false)
        overlayAllowed = Settings.canDrawOverlays(this)
        refreshGifs()
    }

    override fun onStart() {
        super.onStart()
        val filter = IntentFilter(VolumeGifMonitorService.ACTION_MONITOR_STATE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(
                monitorStateReceiver,
                filter,
                Context.RECEIVER_NOT_EXPORTED,
            )
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(monitorStateReceiver, filter)
        }
        monitorStateReceiverRegistered = true
        monitorRunning = preferences.getBoolean(KEY_MONITOR_RUNNING, false)
    }

    override fun onStop() {
        if (monitorStateReceiverRegistered) {
            unregisterReceiver(monitorStateReceiver)
            monitorStateReceiverRegistered = false
        }
        super.onStop()
    }

    private fun refreshGifs() {
        lifecycleScope.launch {
            gifs = SnoopyGifCollection.localGifs(this@GifPopupActivity)
        }
    }

    private fun fetchCollection() {
        if (isFetching) return
        isFetching = true
        statusMessage = "Checking the Snoopy Store…"
        lifecycleScope.launch {
            try {
                val result = SnoopyGifCollection.fetchLatest(this@GifPopupActivity)
                gifs = SnoopyGifCollection.localGifs(this@GifPopupActivity)
                statusMessage = when {
                    result.total == 0 -> "No GIFs were found in the collection."
                    result.downloaded == 0 -> "Your collection is already up to date."
                    else -> "Added ${result.downloaded} new or updated GIFs."
                }
            } catch (exception: IOException) {
                statusMessage = exception.message ?: "Could not fetch the GIF collection."
            } finally {
                isFetching = false
            }
        }
    }

    private fun deleteGif(gif: SnoopyGifCollection.LocalGif) {
        lifecycleScope.launch {
            try {
                SnoopyGifCollection.delete(this@GifPopupActivity, gif.relativePath)
                gifs = SnoopyGifCollection.localGifs(this@GifPopupActivity)
                statusMessage = "Removed ${gif.file.name} from your device."
            } catch (exception: IOException) {
                statusMessage = exception.message ?: "Could not delete this GIF."
            }
        }
    }

    private fun toggleMonitor() {
        if (monitorRunning) {
            try {
                ContextCompat.startForegroundService(
                    this,
                    Intent(this, VolumeGifMonitorService::class.java)
                        .setAction(VolumeGifMonitorService.ACTION_STOP),
                )
                monitorRunning = false
                preferences.edit().putBoolean(KEY_MONITOR_RUNNING, false).apply()
                statusMessage = "The volume popup service is off."
            } catch (exception: IllegalStateException) {
                statusMessage = exception.message ?: "Could not stop the service."
            } catch (exception: SecurityException) {
                statusMessage = exception.message ?: "Could not stop the service."
            }
            return
        }

        if (!Settings.canDrawOverlays(this)) {
            overlayAllowed = false
            statusMessage = "Allow Snoopy Store to display over other apps, then try again."
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName"),
                ),
            )
            return
        }
        if (gifs.isEmpty()) {
            statusMessage = "Fetch the GIF collection before starting the service."
            return
        }

        try {
            ContextCompat.startForegroundService(
                this,
                Intent(this, VolumeGifMonitorService::class.java),
            )
            monitorRunning = true
            preferences.edit().putBoolean(KEY_MONITOR_RUNNING, true).apply()
            statusMessage = "The volume popup service is on."
        } catch (exception: IllegalStateException) {
            statusMessage = exception.message ?: "Could not start the service."
        } catch (exception: SecurityException) {
            statusMessage = exception.message ?: "Could not start the service."
        }
    }

    companion object {
        const val PREFERENCES_NAME = "quickpeek_gif_monitor"
        const val KEY_POPUP_SIDE = "popup_side"
        const val KEY_MONITOR_RUNNING = "monitor_running"
        const val KEY_GIF_NEXT_INDEX = "gif_next_index"
    }
}

@Composable
private fun SnoopyStoreTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = StoreCoral,
            onPrimary = Color.White,
            secondary = StoreGreen,
            onSecondary = Color.White,
            background = StoreCream,
            onBackground = StoreInk,
            surface = StorePaper,
            onSurface = StoreInk,
            error = StoreCoral,
        ),
        content = content,
    )
}

@Composable
private fun SnoopyStoreScreen(
    gifs: List<SnoopyGifCollection.LocalGif>,
    monitorRunning: Boolean,
    overlayAllowed: Boolean,
    isFetching: Boolean,
    statusMessage: String,
    onToggleMonitor: () -> Unit,
    onFetchCollection: () -> Unit,
    onDeleteGif: (SnoopyGifCollection.LocalGif) -> Unit,
) {
    val context = LocalContext.current
    val imageLoader = remember(context) {
        ImageLoader.Builder(context.applicationContext)
            .components { add(AnimatedImageDecoder.Factory()) }
            .build()
    }
    var previewGif by remember { mutableStateOf<SnoopyGifCollection.LocalGif?>(null) }
    var deleteCandidate by remember { mutableStateOf<SnoopyGifCollection.LocalGif?>(null) }
    val rows = remember(gifs) { gifs.chunked(2) }

    DisposableEffect(imageLoader) {
        onDispose { imageLoader.shutdown() }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(StoreCream),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 22.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        item { GreetingCard() }
        item {
            ServiceCard(
                monitorRunning = monitorRunning,
                overlayAllowed = overlayAllowed,
                hasGifs = gifs.isNotEmpty(),
                onToggleMonitor = onToggleMonitor,
            )
        }
        item {
            FetchCard(
                isFetching = isFetching,
                statusMessage = statusMessage,
                onFetchCollection = onFetchCollection,
            )
        }
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column {
                    Text(
                        "YOUR GIF SHELF",
                        color = StoreGreen,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.8.sp,
                    )
                    Text(
                        "Collection",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.ExtraBold,
                    )
                }
                Text(
                    "${gifs.size} ${if (gifs.size == 1) "GIF" else "GIFs"}",
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(Color(0xFFFFE6D9))
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    color = StoreCoral,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                )
            }
        }
        if (gifs.isEmpty()) {
            item { EmptyShelf() }
        } else {
            items(rows) { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { gif ->
                        GifCard(
                            gif = gif,
                            imageLoader = imageLoader,
                            modifier = Modifier.weight(1f),
                            onPreview = { previewGif = gif },
                            onDelete = { deleteCandidate = gif },
                        )
                    }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
        item {
            Text(
                "GIFs are saved on this device. Tap Fetch new collection whenever you want to check for updates.",
                modifier = Modifier.padding(vertical = 6.dp),
                color = StoreMuted,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }

    previewGif?.let { gif ->
        Dialog(onDismissRequest = { previewGif = null }) {
            Surface(
                shape = RoundedCornerShape(28.dp),
                color = StorePaper,
                shadowElevation = 12.dp,
            ) {
                Column(Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            gif.file.name,
                            modifier = Modifier.weight(1f),
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            "×",
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable { previewGif = null }
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                            color = StoreMuted,
                            fontSize = 24.sp,
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    AsyncImage(
                        model = gif.file,
                        imageLoader = imageLoader,
                        contentDescription = gif.file.name,
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(1f)
                            .clip(RoundedCornerShape(20.dp))
                            .background(Color(0xFFF3F0E9)),
                    )
                    TextButton(
                        onClick = {
                            previewGif = null
                            deleteCandidate = gif
                        },
                        modifier = Modifier.align(Alignment.End),
                    ) {
                        Text("Delete GIF", color = StoreCoral)
                    }
                }
            }
        }
    }

    deleteCandidate?.let { gif ->
        AlertDialog(
            onDismissRequest = { deleteCandidate = null },
            title = { Text("Remove this GIF?") },
            text = { Text("${gif.file.name} will be removed from this device.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        deleteCandidate = null
                        onDeleteGif(gif)
                    },
                ) {
                    Text("Remove", color = StoreCoral)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteCandidate = null }) {
                    Text("Keep it")
                }
            },
            containerColor = StorePaper,
        )
    }
}

@Composable
private fun GreetingCard() {
    val transition = rememberInfiniteTransition(label = "greeting")
    val bob by transition.animateFloat(
        initialValue = 0f,
        targetValue = -5f,
        animationSpec = infiniteRepeatable(
            animation = tween(1250, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "greeting-bob",
    )
    val sparkle by transition.animateFloat(
        initialValue = 0.88f,
        targetValue = 1.12f,
        animationSpec = infiniteRepeatable(
            animation = tween(850, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "greeting-sparkle",
    )

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(32.dp),
        color = Color(0xFFFFEECF),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 22.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                "S N O O P Y   S T O R E",
                color = StoreGreen,
                fontSize = 11.sp,
                fontWeight = FontWeight.ExtraBold,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Hello Jaaanu",
                    modifier = Modifier.graphicsLayer { translationY = bob },
                    color = StoreInk,
                    fontFamily = FontFamily.Cursive,
                    fontWeight = FontWeight.Bold,
                    fontSize = 37.sp,
                    lineHeight = 42.sp,
                )
                Text(
                    " ✦",
                    modifier = Modifier.graphicsLayer {
                        scaleX = sparkle
                        scaleY = sparkle
                    },
                    color = StoreCoral,
                    fontSize = 25.sp,
                )
            }
            Text(
                "A little joy for every volume tap.",
                color = StoreMuted,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun ServiceCard(
    monitorRunning: Boolean,
    overlayAllowed: Boolean,
    hasGifs: Boolean,
    onToggleMonitor: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(28.dp),
        color = StorePaper,
        shadowElevation = 3.dp,
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        "VOLUME POPUP",
                        color = StoreMuted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.4.sp,
                    )
                    Text(
                        if (monitorRunning) "Service is running" else "Ready when you are",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Box(
                    modifier = Modifier
                        .size(14.dp)
                        .background(
                            if (monitorRunning) StoreGreen else Color(0xFFD8D5CC),
                            CircleShape,
                        ),
                )
            }
            Text(
                when {
                    monitorRunning -> "Every volume change shows the next GIF in your collection."
                    !overlayAllowed -> "Display-over-other-apps access is needed for the popup."
                    !hasGifs -> "Fetch your GIF collection before switching the service on."
                    else -> "Your GIFs are ready to pop up when the volume changes."
                },
                color = StoreMuted,
                style = MaterialTheme.typography.bodyMedium,
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
                    .clip(RoundedCornerShape(19.dp))
                    .background(
                        Brush.horizontalGradient(
                            if (monitorRunning) {
                                listOf(Color(0xFF3C7063), StoreGreen)
                            } else {
                                listOf(Color(0xFFFF856E), StoreCoral)
                            },
                        ),
                    )
                    .clickable(role = Role.Button, onClick = onToggleMonitor),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    if (monitorRunning) "Stop service" else "Start service",
                    color = Color.White,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

@Composable
private fun FetchCard(
    isFetching: Boolean,
    statusMessage: String,
    onFetchCollection: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(26.dp),
        color = Color(0xFFE7F0E9),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "FRESH FROM THE STORE",
                        color = StoreGreen,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.3.sp,
                    )
                    Text(
                        "Fetch new collection",
                        color = StoreInk,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Text("↻", color = StoreGreen, fontSize = 30.sp, fontWeight = FontWeight.Bold)
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(
                        Brush.horizontalGradient(listOf(StoreGreen, Color(0xFF3D7565))),
                    )
                    .clickable(
                        enabled = !isFetching,
                        role = Role.Button,
                        onClick = onFetchCollection,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                if (isFetching) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(24.dp),
                        color = Color.White,
                        strokeWidth = 2.5.dp,
                    )
                } else {
                    Text(
                        "FETCH COLLECTION",
                        color = Color.White,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 1.1.sp,
                    )
                }
            }
            AnimatedVisibility(visible = statusMessage.isNotBlank()) {
                Text(
                    statusMessage,
                    color = StoreMuted,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

@Composable
private fun EmptyShelf() {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = StorePaper,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 30.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("✦", color = StoreCoral, fontSize = 32.sp)
            Text(
                "Your shelf is waiting",
                color = StoreInk,
                fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                "Fetch the collection to save GIFs here for previews and volume popups.",
                color = StoreMuted,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun GifCard(
    gif: SnoopyGifCollection.LocalGif,
    imageLoader: ImageLoader,
    modifier: Modifier = Modifier,
    onPreview: () -> Unit,
    onDelete: () -> Unit,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(22.dp),
        color = StorePaper,
        shadowElevation = 3.dp,
        onClick = onPreview,
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .background(Color(0xFFF3F0E9)),
            ) {
                AsyncImage(
                    model = gif.file,
                    imageLoader = imageLoader,
                    contentDescription = "Preview ${gif.file.name}",
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(8.dp),
                )
                Surface(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp)
                        .size(32.dp),
                    shape = CircleShape,
                    color = Color(0xFFE96C5B),
                    onClick = onDelete,
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            "×",
                            color = Color.White,
                            fontSize = 22.sp,
                            lineHeight = 24.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
            Text(
                gif.displayName,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                color = StoreInk,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private val StoreCream = Color(0xFFF8F5EC)
private val StorePaper = Color(0xFFFFFEFA)
private val StoreInk = Color(0xFF252923)
private val StoreMuted = Color(0xFF77786F)
private val StoreCoral = Color(0xFFE65F4F)
private val StoreGreen = Color(0xFF315E50)
