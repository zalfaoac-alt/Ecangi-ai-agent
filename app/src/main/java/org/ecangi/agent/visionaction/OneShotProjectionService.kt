package org.ecangi.agent.visionaction

import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.util.DisplayMetrics
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicBoolean

/**
 * User-initiated, one-session MediaProjection capture.
 * Call from a visible Activity after createScreenCaptureIntent consent.
 * No disk writes, no persistent screen recording. JPEG is bounded to 1280px.
 */
class OneShotProjectionService : Service() {
    companion object {
        const val ACTION_CAPTURE = "org.ecangi.agent.visionaction.CAPTURE"
        const val ACTION_STOP = "org.ecangi.agent.visionaction.STOP"
        const val EXTRA_CODE = "projection_code"
        const val EXTRA_DATA = "projection_data"
        @Volatile var onCapture: ((ByteArray?, String?) -> Unit)? = null
    }
    private var projection: MediaProjection? = null
    private var reader: ImageReader? = null
    private var display: android.hardware.display.VirtualDisplay? = null
    private var thread: HandlerThread? = null
    private val finished = AtomicBoolean(false)
    private val captureStarted = AtomicBoolean(false)

    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { finish(null, "Cancelled"); return START_NOT_STICKY }
        if (intent?.action != ACTION_CAPTURE) { finish(null, "Invalid capture request"); return START_NOT_STICKY }
        if (!captureStarted.compareAndSet(false, true)) return START_NOT_STICKY
        val channel = "ignacio_vision_capture"
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(channel, "Screen capture", NotificationManager.IMPORTANCE_LOW))
        val notification = Notification.Builder(this, channel)
            .setContentTitle("Ignacio screen capture")
            .setContentText("Capturing one screen with your permission")
            .setSmallIcon(android.R.drawable.ic_menu_camera).build()
        startForeground(611, notification)
        try {
            val code = intent.getIntExtra(EXTRA_CODE, Activity.RESULT_CANCELED)
            val data = if (Build.VERSION.SDK_INT >= 33)
                intent.getParcelableExtra(EXTRA_DATA, Intent::class.java)
            else @Suppress("DEPRECATION") intent.getParcelableExtra(EXTRA_DATA)
            require(code == Activity.RESULT_OK && data != null) { "Screen capture consent missing" }
            val metrics = resources.displayMetrics
            val width = metrics.widthPixels
            val height = metrics.heightPixels
            require(width in 1..4096 && height in 1..4096) { "Display exceeds capture memory budget" }
            thread = HandlerThread("ignacio-one-shot").apply { start() }
            val handler = Handler(thread!!.looper)
            val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            projection = mgr.getMediaProjection(code, data)
            projection!!.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() { finish(null, "Projection stopped") }
            }, handler)
            reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
            reader!!.setOnImageAvailableListener({ source ->
                if (finished.get()) return@setOnImageAvailableListener
                val image = source.acquireLatestImage() ?: return@setOnImageAvailableListener
                try {
                    val plane = image.planes[0]
                    val pixelStride = plane.pixelStride
                    val rowStride = plane.rowStride
                    val paddedWidth = width + (rowStride - pixelStride * width) / pixelStride
                    val padded = Bitmap.createBitmap(paddedWidth, height, Bitmap.Config.ARGB_8888)
                    try {
                        padded.copyPixelsFromBuffer(plane.buffer)
                        val cropped = Bitmap.createBitmap(padded, 0, 0, width, height)
                        try {
                            val scale = minOf(1.0, 1280.0 / maxOf(width, height))
                            val resized = if (scale < 1.0) Bitmap.createScaledBitmap(
                                cropped, (width * scale).toInt().coerceAtLeast(1),
                                (height * scale).toInt().coerceAtLeast(1), true
                            ) else cropped
                            try {
                                val bytes = ByteArrayOutputStream(400_000).use { stream ->
                                    resized.compress(Bitmap.CompressFormat.JPEG, 72, stream)
                                    stream.toByteArray()
                                }
                                if (bytes.size > 2_000_000) finish(null, "Screenshot exceeds memory budget")
                                else finish(bytes, null)
                            } finally { if (resized !== cropped) resized.recycle() }
                        } finally { cropped.recycle() }
                    } finally { padded.recycle() }
                } catch (e: Exception) { finish(null, e.javaClass.simpleName) }
                finally { image.close() }
            }, handler)
            display = projection!!.createVirtualDisplay(
                "IgnacioOneShot", width, height, metrics.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader!!.surface, null, handler
            )
            handler.postDelayed({ finish(null, "Screenshot timeout") }, 8_000)
        } catch (e: Exception) { finish(null, e.javaClass.simpleName) }
        return START_NOT_STICKY
    }

    private fun finish(bytes: ByteArray?, error: String?) {
        if (!finished.compareAndSet(false, true)) return
        val callback = onCapture
        onCapture = null
        runCatching { callback?.invoke(bytes, error) }
        runCatching { display?.release() }
        runCatching { reader?.setOnImageAvailableListener(null, null) }
        runCatching { reader?.close() }
        runCatching { projection?.stop() }
        runCatching { thread?.quitSafely() }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }
    override fun onDestroy() {
        if (!finished.get()) finish(null, "Capture interrupted")
        super.onDestroy()
    }
}
