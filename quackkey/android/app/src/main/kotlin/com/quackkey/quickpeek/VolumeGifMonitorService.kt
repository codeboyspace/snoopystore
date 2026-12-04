package com.quackkey.quickpeek

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.PixelFormat
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.app.KeyguardManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import androidx.core.app.NotificationCompat
import com.quackkey.quickpeek.data.SnoopyGifCollection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import kotlin.math.max

class VolumeGifMonitorService : Service() {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var receiverRegistered = false
    private var popupView: View? = null
    private var currentDrawable: Drawable? = null
    private var lastPopupAt = 0L

    private val volumeChangedReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val stream = intent.getIntExtra(EXTRA_VOLUME_STREAM_TYPE, -1)
            val current = intent.getIntExtra(EXTRA_VOLUME_STREAM_VALUE, -1)
            val previous = intent.getIntExtra(EXTRA_PREV_VOLUME_STREAM_VALUE, -1)
            if (stream < 0 || current < 0 || previous < 0 || current == previous) return
            showPopup()
        }
    }

    private val hidePopup = Runnable { removePopup() }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopMonitoring()
            return START_NOT_STICKY
        }
        if (!Settings.canDrawOverlays(this)) {
            Log.e(TAG, "Overlay permission is missing; stopping volume monitor")
            stopSelf(startId)
            return START_NOT_STICKY
        }
        startForeground(NOTIFICATION_ID, buildNotification())
        if (!receiverRegistered) {
            val filter = IntentFilter(VOLUME_CHANGED_ACTION)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(volumeChangedReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("DEPRECATION")
                registerReceiver(volumeChangedReceiver, filter)
            }
            receiverRegistered = true
        }
        getSharedPreferences(
            GifPopupActivity.PREFERENCES_NAME,
            MODE_PRIVATE,
        ).edit().putBoolean(GifPopupActivity.KEY_MONITOR_RUNNING, true).apply()
        sendMonitorStateChanged()
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        mainHandler.removeCallbacks(hidePopup)
        removePopup()
        if (receiverRegistered) {
            unregisterReceiver(volumeChangedReceiver)
            receiverRegistered = false
        }
        getSharedPreferences(
            GifPopupActivity.PREFERENCES_NAME,
            MODE_PRIVATE,
        ).edit().putBoolean(GifPopupActivity.KEY_MONITOR_RUNNING, false).apply()
        sendMonitorStateChanged()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun stopMonitoring() {
        getSharedPreferences(
            GifPopupActivity.PREFERENCES_NAME,
            MODE_PRIVATE,
        ).edit().putBoolean(GifPopupActivity.KEY_MONITOR_RUNNING, false).apply()
        sendMonitorStateChanged()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun sendMonitorStateChanged() {
        sendBroadcast(
            Intent(ACTION_MONITOR_STATE).setPackage(packageName),
        )
    }

    private fun showPopup() {
        if (!Settings.canDrawOverlays(this)) {
            Log.e(TAG, "Overlay permission was revoked; stopping volume monitor")
            stopMonitoring()
            return
        }
        val keyguard = getSystemService(KeyguardManager::class.java)
        if (keyguard?.isKeyguardLocked == true) return
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastPopupAt < POPUP_DEBOUNCE_MS) return
        lastPopupAt = now

        mainHandler.removeCallbacks(hidePopup)
        serviceScope.launch {
            try {
                val gifs = SnoopyGifCollection.localGifs(this@VolumeGifMonitorService)
                if (gifs.isEmpty()) {
                    Log.w(TAG, "No GIF collection is available")
                    return@launch
                }
                val preferences = getSharedPreferences(
                    GifPopupActivity.PREFERENCES_NAME,
                    MODE_PRIVATE,
                )
                val index = SnoopyGifCollection.gifIndex(
                    preferences.getInt(GifPopupActivity.KEY_GIF_NEXT_INDEX, 0),
                    gifs.size,
                )
                preferences.edit()
                    .putInt(GifPopupActivity.KEY_GIF_NEXT_INDEX, (index + 1) % gifs.size)
                    .apply()
                val drawable = withContext(Dispatchers.IO) { decodeGif(gifs[index].file) }
                displayPopup(drawable)
            } catch (exception: IOException) {
                Log.e(TAG, "Could not decode selected GIF", exception)
            }
        }
    }

    @Throws(IOException::class)
    private fun decodeGif(file: File): Drawable {
        if (!file.isFile) throw IOException("Selected GIF no longer exists.")
        val maxDimension = (POPUP_MAX_DIMENSION_DP * resources.displayMetrics.density).toInt()
        val source = ImageDecoder.createSource(file)
        return ImageDecoder.decodeDrawable(source) { decoder, info, _ ->
            val imageWidth = info.size.width
            val imageHeight = info.size.height
            val largestDimension = max(imageWidth, imageHeight).coerceAtLeast(1)
            val scale = maxDimension.toFloat() / largestDimension
            decoder.setTargetSize(
                (imageWidth * scale).toInt().coerceAtLeast(1),
                (imageHeight * scale).toInt().coerceAtLeast(1),
            )
        }
    }

    private fun displayPopup(drawable: Drawable) {
        val manager = getSystemService(WindowManager::class.java)
        val image = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            setBackgroundColor(Color.TRANSPARENT)
            imageAlpha = 255
            imageTintList = null
            colorFilter = null
            alpha = 1f
            setImageDrawable(drawable)
        }
        drawable.alpha = 255
        drawable.colorFilter = null
        if (drawable is AnimatedImageDrawable) drawable.start()
        val side = getSharedPreferences(
            GifPopupActivity.PREFERENCES_NAME,
            MODE_PRIVATE,
        ).getString(GifPopupActivity.KEY_POPUP_SIDE, "left")
        val gravity = Gravity.CENTER_VERTICAL or
            if (side == "right") Gravity.RIGHT else Gravity.LEFT
        val params = WindowManager.LayoutParams(
            dp(POPUP_MAX_DIMENSION_DP),
            dp(POPUP_MAX_DIMENSION_DP),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.RGBA_8888,
        ).apply {
            this.gravity = gravity
            x = dp(12)
            y = 0
            alpha = 1f
            dimAmount = 0f
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                blurBehindRadius = 0
            }
        }

        removePopup()
        try {
            manager.addView(image, params)
            popupView = image
            currentDrawable = drawable
            mainHandler.postDelayed(hidePopup, POPUP_DURATION_MS)
        } catch (exception: WindowManager.BadTokenException) {
            Log.e(TAG, "Could not add popup window", exception)
        } catch (exception: SecurityException) {
            Log.e(TAG, "Overlay permission was revoked", exception)
        }
    }

    private fun removePopup() {
        val view = popupView ?: return
        popupView = null
        (getSystemService(Context.WINDOW_SERVICE) as WindowManager).removeView(view)
        (currentDrawable as? AnimatedImageDrawable)?.stop()
        currentDrawable = null
    }

    private fun buildNotification(): Notification {
        val stopIntent = PendingIntent.getService(
            this,
            0,
            Intent(this, VolumeGifMonitorService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("Snoopy Store")
            .setContentText("Showing a saved GIF when the volume changes")
            .setOngoing(true)
            .addAction(0, "Stop", stopIntent)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Volume monitor",
                NotificationManager.IMPORTANCE_LOW,
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    companion object {
        const val ACTION_STOP = "com.quackkey.quickpeek.action.STOP_VOLUME_MONITOR"
        private const val TAG = "QuickPeekVolumeMonitor"
        private const val CHANNEL_ID = "quickpeek_volume_monitor"
        private const val NOTIFICATION_ID = 121
        private const val VOLUME_CHANGED_ACTION = "android.media.VOLUME_CHANGED_ACTION"
        private const val EXTRA_VOLUME_STREAM_TYPE = "android.media.EXTRA_VOLUME_STREAM_TYPE"
        private const val EXTRA_VOLUME_STREAM_VALUE = "android.media.EXTRA_VOLUME_STREAM_VALUE"
        private const val EXTRA_PREV_VOLUME_STREAM_VALUE =
            "android.media.EXTRA_PREV_VOLUME_STREAM_VALUE"
        const val ACTION_MONITOR_STATE =
            "com.quackkey.quickpeek.action.MONITOR_STATE"
        private const val POPUP_MAX_DIMENSION_DP = 150
        private const val POPUP_DURATION_MS = 2500L
        private const val POPUP_DEBOUNCE_MS = 250L
    }
}
