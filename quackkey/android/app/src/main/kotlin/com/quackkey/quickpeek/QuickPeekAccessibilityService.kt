package com.quackkey.quickpeek

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.PixelFormat
import android.app.KeyguardManager
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Gravity
import android.view.KeyEvent
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.Composable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.unit.dp
import androidx.compose.ui.layout.ContentScale
import coil3.compose.AsyncImage
import com.quackkey.quickpeek.data.QuickPeekDatabase
import com.quackkey.quickpeek.data.QuickPeekListWithImages
import com.quackkey.quickpeek.settings.PopupSide
import com.quackkey.quickpeek.settings.QuickPeekPreferences
import com.quackkey.quickpeek.settings.QuickPeekSettings
import com.quackkey.quickpeek.settings.TriggerMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.File
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner

const val ACTION_DISABLE_FOR_PAYMENT =
    "com.quackkey.quickpeek.action.DISABLE_ACCESSIBILITY_FOR_PAYMENT"

class QuickPeekAccessibilityService : AccessibilityService() {
    private val handler = Handler(Looper.getMainLooper())
    private var windowManager: WindowManager? = null
    private var overlayView: ComposeView? = null
    private var overlayOwner: OverlayOwner? = null
    private var overlayParams: WindowManager.LayoutParams? = null
    private var lastTriggerAtMs = 0L
    private var triggerStartedAtMs = 0L
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var lists by mutableStateOf(emptyList<QuickPeekListWithImages>())
    private var viewerList by mutableStateOf<QuickPeekListWithImages?>(null)
    private var preferences = QuickPeekPreferences()
    private var doublePressPendingAt = 0L
    private var callActive = false
    private var paymentPauseReceiverRegistered = false

    private val dismissOverlay = Runnable { removeOverlay() }
    private val paymentPauseReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == ACTION_DISABLE_FOR_PAYMENT) {
                Log.i(TAG, "Accessibility service disabled by the user for payment")
                removeOverlay()
                disableSelf()
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        serviceInfo = serviceInfo.apply {
            flags = flags or AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS
        }
        registerPaymentPauseReceiver()
        windowManager = getSystemService(WindowManager::class.java)
        serviceScope.launch {
            QuickPeekDatabase.get(applicationContext).quickPeekDao().observeLists().collect {
                lists = it.sortedBy { list -> list.list.sortOrder }
            }
        }
        serviceScope.launch {
            QuickPeekSettings(applicationContext).preferences.collect { preferences = it }
        }
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            val telephony = getSystemService(TelephonyManager::class.java)
            try {
                telephony?.registerTelephonyCallback(
                    mainExecutor,
                    object : TelephonyCallback(), TelephonyCallback.CallStateListener {
                        override fun onCallStateChanged(state: Int) {
                            callActive = state != TelephonyManager.CALL_STATE_IDLE
                        }
                    },
                )
            } catch (exception: SecurityException) {
                Log.w(TAG, "Call-state access is unavailable; continuing without call detection", exception)
            }
        }
        Log.i(TAG, "Accessibility service connected; key-event filtering enabled")
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (viewerList != null || overlayView != null) {
                removeOverlay()
                return true
            }
        }
        if (
            event.action != KeyEvent.ACTION_DOWN ||
            event.repeatCount != 0 ||
            (event.keyCode != KeyEvent.KEYCODE_VOLUME_UP &&
                event.keyCode != KeyEvent.KEYCODE_VOLUME_DOWN)
        ) {
            return false
        }
        if (!preferences.active || preferences.paused) return false
        val keyguard = getSystemService(KeyguardManager::class.java)
        if (keyguard?.isKeyguardLocked == true || callActive) return false

        val now = SystemClock.uptimeMillis()
        if (preferences.triggerMode == TriggerMode.DOUBLE) {
            if (doublePressPendingAt == 0L) {
                doublePressPendingAt = now
                handler.postDelayed({ doublePressPendingAt = 0L }, 350)
                return false
            }
            if (now - doublePressPendingAt > 350) {
                doublePressPendingAt = now
                return false
            }
            doublePressPendingAt = 0L
        }
        if (now - lastTriggerAtMs >= DEBOUNCE_MS) {
            lastTriggerAtMs = now
            triggerStartedAtMs = now
            val label = if (event.keyCode == KeyEvent.KEYCODE_VOLUME_UP) "Volume up" else "Volume down"
            Log.i(TAG, "Key received: $label; repeat=${event.repeatCount}")
            showOverlay(label)
        }

        return false
    }

    override fun onAccessibilityEvent(event: android.view.accessibility.AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        handler.removeCallbacks(dismissOverlay)
        removeOverlay()
        if (paymentPauseReceiverRegistered) {
            unregisterReceiver(paymentPauseReceiver)
            paymentPauseReceiverRegistered = false
        }
        windowManager = null
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun showOverlay(label: String) {
        handler.removeCallbacks(dismissOverlay)
        if (overlayView == null) {
            val manager = windowManager ?: return
            val owner = OverlayOwner()
            val view = ComposeView(this).apply {
                setViewTreeLifecycleOwner(owner)
                setViewTreeViewModelStoreOwner(owner)
                setViewTreeSavedStateRegistryOwner(owner)
                setViewCompositionStrategy(
                    ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed,
                )
                setContent {
                    MaterialTheme {
                        PopupOverlay(
                            lists = lists,
                            onFirstFrame = ::logFirstFrame,
                            onDismiss = ::removeOverlay,
                            onOpenViewer = ::openViewer,
                        )
                    }
                }
            }
            val params = WindowManager.LayoutParams(
                dp(300),
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    if (preferences.blockScreenshots) WindowManager.LayoutParams.FLAG_SECURE else 0,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = if (preferences.popupSide == PopupSide.LEFT) {
                    Gravity.START or Gravity.CENTER_VERTICAL
                } else {
                    Gravity.END or Gravity.CENTER_VERTICAL
                }
                x = dp(16)
            }
            overlayParams = params

            try {
                manager.addView(view, params)
                overlayOwner = owner
                overlayView = view
                Log.i(TAG, "Overlay added")
            } catch (exception: WindowManager.BadTokenException) {
                owner.destroy()
                Log.e(TAG, "System rejected accessibility overlay", exception)
                return
            }
        } else {
            overlayView?.setContent {
                MaterialTheme {
                    PopupOverlay(
                        lists = lists,
                        onFirstFrame = ::logFirstFrame,
                        onDismiss = ::removeOverlay,
                        onOpenViewer = ::openViewer,
                    )
                }
            }
        }
        handler.postDelayed(dismissOverlay, preferences.timeoutSeconds * 1000L)
    }

    private fun logFirstFrame() {
        val latency = SystemClock.uptimeMillis() - triggerStartedAtMs
        Log.i(TAG, "Overlay first frame after ${latency}ms")
    }

    private fun openViewer(list: QuickPeekListWithImages) {
        handler.removeCallbacks(dismissOverlay)
        viewerList = list
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                if (preferences.blockScreenshots) WindowManager.LayoutParams.FLAG_SECURE else 0,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.FILL
        }
        overlayParams = params
        overlayView?.let { view ->
            try {
                windowManager?.updateViewLayout(view, params)
                view.setContent {
                    MaterialTheme {
                        ViewerOverlay(
                            list = list,
                            onClose = ::removeOverlay,
                        )
                    }
                }
            } catch (exception: IllegalArgumentException) {
                Log.w(TAG, "Could not expand viewer overlay", exception)
            }
        }
    }

    private fun removeOverlay() {
        handler.removeCallbacks(dismissOverlay)
        val view = overlayView ?: return
        try {
            windowManager?.removeView(view)
        } catch (exception: IllegalArgumentException) {
            Log.w(TAG, "Overlay was already detached", exception)
        }
        overlayView = null
        viewerList = null
        overlayOwner?.destroy()
        overlayOwner = null
        Log.i(TAG, "Overlay removed")
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    private fun registerPaymentPauseReceiver() {
        if (paymentPauseReceiverRegistered) return
        val filter = IntentFilter(ACTION_DISABLE_FOR_PAYMENT)
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            registerReceiver(paymentPauseReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(paymentPauseReceiver, filter)
        }
        paymentPauseReceiverRegistered = true
    }

    private class OverlayOwner :
        LifecycleOwner,
        SavedStateRegistryOwner,
        ViewModelStoreOwner {

        private val lifecycleRegistry = LifecycleRegistry(this)
        private val savedStateController = SavedStateRegistryController.create(this)
        override val viewModelStore = ViewModelStore()
        override val lifecycle: Lifecycle = lifecycleRegistry
        override val savedStateRegistry: SavedStateRegistry
            get() = savedStateController.savedStateRegistry

        init {
            savedStateController.performAttach()
            savedStateController.performRestore(null)
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }

        fun destroy() {
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
            viewModelStore.clear()
        }
    }

    private companion object {
        const val TAG = "QuickPeekSpike"
        const val DEBOUNCE_MS = 300L
        const val AUTO_HIDE_MS = 3_000L
    }
}

@Composable
private fun PopupOverlay(
    lists: List<QuickPeekListWithImages>,
    onFirstFrame: () -> Unit,
    onDismiss: () -> Unit,
    onOpenViewer: (QuickPeekListWithImages) -> Unit,
) {
    LaunchedEffect(Unit) {
        withFrameNanos { onFirstFrame() }
    }

    Surface(
        modifier = Modifier.padding(8.dp),
        shape = RoundedCornerShape(26.dp),
        color = Color(0xF2FAFAF7),
        shadowElevation = 18.dp,
        onClick = {},
    ) {
        Column(modifier = Modifier.heightIn(max = 520.dp).padding(10.dp)) {
            Text(
                "QuickPeek",
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                style = MaterialTheme.typography.titleMedium,
            )
            if (lists.isEmpty()) {
                Text(
                    "Create a list in QuickPeek.",
                    modifier = Modifier.padding(12.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                LazyColumn {
                    items(lists, key = { it.list.id }) { list ->
                        val cover = list.images.sortedBy { it.sortOrder }.firstOrNull()
                        Surface(
                            onClick = { onOpenViewer(list) },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(18.dp),
                            color = Color.Transparent,
                        ) {
                            Row(
                                modifier = Modifier.padding(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (cover == null) {
                                    Box(
                                        modifier = Modifier
                                            .size(52.dp)
                                            .background(
                                                Color(0xFFE7ECE7),
                                                RoundedCornerShape(14.dp),
                                            ),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text("QP")
                                    }
                                } else {
                                    AsyncImage(
                                        model = File(cover.thumbnailPath),
                                        contentDescription = "${list.list.name} cover",
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .size(52.dp)
                                            .graphicsLayer(shape = RoundedCornerShape(14.dp), clip = true),
                                    )
                                }
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        list.list.name,
                                        style = MaterialTheme.typography.titleSmall,
                                        maxLines = 1,
                                    )
                                    Text(
                                        "${list.images.size}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ViewerOverlay(
    list: QuickPeekListWithImages,
    onClose: () -> Unit,
) {
    val images = remember(list.list.id) { list.images.sortedBy { it.sortOrder } }
    var index by remember(list.list.id) { mutableIntStateOf(0) }
    var scale by remember(list.list.id) { mutableFloatStateOf(1f) }
    var offset by remember(list.list.id) { mutableStateOf(Offset.Zero) }
    var dismissOffset by remember(list.list.id) { mutableFloatStateOf(0f) }
    var dragDistanceX by remember(list.list.id) { mutableFloatStateOf(0f) }
    var dragDistanceY by remember(list.list.id) { mutableFloatStateOf(0f) }

    LaunchedEffect(index) {
        scale = 1f
        offset = Offset.Zero
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xCC111311))
            .pointerInput(index, scale) {
                detectTransformGestures { _, pan, zoom, _ ->
                    if (scale > 1f || zoom != 1f) {
                        scale = (scale * zoom).coerceIn(1f, 5f)
                        if (scale == 1f) offset = Offset.Zero else offset += pan
                    }
                }
            }
            .pointerInput(index, scale) {
                detectTapGestures(
                    onTap = {},
                    onDoubleTap = {
                        scale = if (scale > 1f) 1f else 2.5f
                        if (scale == 1f) offset = Offset.Zero
                    },
                )
            }
            .pointerInput(index, scale) {
                detectVerticalDragGestures(
                    onDragEnd = {
                        if (scale == 1f && dragDistanceY < -160f) {
                            onClose()
                        } else {
                            dismissOffset = 0f
                        }
                        dragDistanceY = 0f
                    },
                    onDragCancel = {
                        dismissOffset = 0f
                        dragDistanceY = 0f
                    },
                ) { _, dragAmount ->
                    if (scale == 1f && dragAmount < 0f) {
                        dragDistanceY += dragAmount
                        dismissOffset = dragDistanceY
                    }
                }
            }
            .pointerInput(index, scale) {
                detectHorizontalDragGestures(
                    onDragEnd = {
                        if (scale == 1f && dragDistanceX > 0) {
                            if (dragDistanceX < 0 && index < images.lastIndex) index++
                            if (dragDistanceX > 0 && index > 0) index--
                        }
                        dragDistanceX = 0f
                    },
                ) { _, dragAmount ->
                    if (scale == 1f) dragDistanceX += dragAmount
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        if (images.isNotEmpty()) {
            AsyncImage(
                model = File(images[index].filePath),
                contentDescription = "${list.list.name}, image ${index + 1} of ${images.size}",
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        translationX = offset.x
                        translationY = offset.y + dismissOffset
                        scaleX = scale
                        scaleY = scale
                    }
                    .pointerInput(Unit) {
                        detectHorizontalDragGestures { _, _ -> }
                    },
            )
        } else {
            Text("No images in this list.", color = Color.White)
        }

        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(18.dp)
                .background(Color(0x66000000), RoundedCornerShape(18.dp))
                .pointerInput(Unit) {
                    detectTapGestures(onTap = { onClose() })
                }
                .padding(horizontal = 14.dp, vertical = 10.dp),
        ) {
            Text("Close", color = Color.White)
        }

        Text(
            "${index + 1} / ${images.size}",
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 28.dp),
            color = Color.White,
        )
    }
}
