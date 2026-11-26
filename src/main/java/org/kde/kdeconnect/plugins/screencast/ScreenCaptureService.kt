/*
 * SPDX-FileCopyrightText: 2026 KDE Connect contributors
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.plugins.screencast

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import org.kde.kdeconnect.KdeConnect
import org.kde.kdeconnect.helpers.NotificationHelper
import org.kde.kdeconnect_tp.R
import java.io.ByteArrayOutputStream

/**
 * Captures this device's screen with MediaProjection and hands the frames to [ScreencastPlugin].
 *
 * Since Android 14 the projection may only be obtained once a foreground service of type
 * mediaProjection is running, so the order in [onStartCommand] matters: become foreground
 * first, then call getMediaProjection(), then register the callback, then create the display.
 */
class ScreenCaptureService : Service() {

    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private var deviceId: String? = null
    private var lastFrameTime = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        thread = HandlerThread("ScreencastCapture").also { it.start() }
        handler = Handler(thread!!.looper)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Stopping must not go through startForeground(): on Android 14 a mediaProjection
        // foreground service may only be started while a capture consent is held
        if (intent == null || intent.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }

        // Required before getMediaProjection(), and within 5 seconds of being started
        try {
            startForeground()
        } catch (e: SecurityException) {
            // The system refused the foreground service type
            stopSelf()
            return START_NOT_STICKY
        } catch (e: IllegalStateException) {
            // Starting a foreground service is not allowed from the current app state
            stopSelf()
            return START_NOT_STICKY
        }

        val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
        val resultData = IntentCompat.getParcelableExtra(intent, EXTRA_RESULT_DATA, Intent::class.java)
        deviceId = intent.getStringExtra(EXTRA_DEVICE_ID)
        if (resultData == null || deviceId == null) {
            stopSelf()
            return START_NOT_STICKY
        }

        val manager = getSystemService(MediaProjectionManager::class.java)
        // A consent Intent may only be used once, and the permission may have been revoked
        val mediaProjection: MediaProjection? = try {
            manager.getMediaProjection(resultCode, resultData)
        } catch (e: SecurityException) {
            null
        }
        if (mediaProjection == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        projection = mediaProjection

        // createVirtualDisplay() throws IllegalStateException without a registered callback
        mediaProjection.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                stopSelf()
            }
        }, handler)

        val metrics = resources.displayMetrics
        val reader = ImageReader.newInstance(metrics.widthPixels, metrics.heightPixels, PixelFormat.RGBA_8888, 2)
        imageReader = reader
        reader.setOnImageAvailableListener({ r -> onFrameAvailable(r) }, handler)

        virtualDisplay = try {
            mediaProjection.createVirtualDisplay(
                "kdeconnect-screencast",
                metrics.widthPixels,
                metrics.heightPixels,
                metrics.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface,
                null,
                handler
            )
        } catch (e: IllegalStateException) {
            null
        } catch (e: SecurityException) {
            null
        }

        if (virtualDisplay == null) {
            stopSelf()
            return START_NOT_STICKY
        }

        return START_NOT_STICKY
    }

    private fun onFrameAvailable(reader: ImageReader) {
        val image = reader.acquireLatestImage() ?: return
        try {
            val now = SystemClock.elapsedRealtime()
            if (now - lastFrameTime < FRAME_INTERVAL_MS) {
                return
            }
            lastFrameTime = now

            val plugin = deviceId?.let { KdeConnect.getInstance().getDevicePlugin<ScreencastPlugin>(it) } ?: return

            val plane = image.planes[0]
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val rowPadding = rowStride - pixelStride * image.width

            var bitmap = Bitmap.createBitmap(
                image.width + rowPadding / pixelStride,
                image.height,
                Bitmap.Config.ARGB_8888
            )
            plane.buffer.rewind()
            bitmap.copyPixelsFromBuffer(plane.buffer)
            if (bitmap.width != image.width) {
                val cropped = Bitmap.createBitmap(bitmap, 0, 0, image.width, image.height)
                bitmap.recycle()
                bitmap = cropped
            }

            val jpeg = ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, jpeg)
            bitmap.recycle()

            plugin.sendFrame(jpeg.toByteArray())
        } finally {
            image.close()
        }
    }

    private fun startForeground() {
        val notification = NotificationCompat.Builder(this, NotificationHelper.Channels.DEFAULT)
            .setContentTitle(getString(R.string.pref_plugin_screencast))
            .setContentText(getString(R.string.screencast_notification_text))
            .setSmallIcon(R.drawable.ic_notification)
            .setOngoing(true)
            .build()

        // The type has to match the manifest declaration, or startForeground() throws
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
    }

    override fun onDestroy() {
        imageReader?.close()
        imageReader = null
        virtualDisplay?.release()
        virtualDisplay = null
        projection?.stop()
        projection = null
        thread?.quitSafely()
        thread = null
        super.onDestroy()
    }

    companion object {
        private const val ACTION_START = "org.kde.kdeconnect.plugins.screencast.START"
        private const val ACTION_STOP = "org.kde.kdeconnect.plugins.screencast.STOP"
        private const val EXTRA_RESULT_CODE = "resultCode"
        private const val EXTRA_RESULT_DATA = "resultData"
        private const val EXTRA_DEVICE_ID = "deviceId"
        private const val NOTIFICATION_ID = 42
        private const val FRAME_INTERVAL_MS = 200L
        private const val JPEG_QUALITY = 60

        fun start(context: Context, resultCode: Int, resultData: Intent, deviceId: String) {
            val intent = Intent(context, ScreenCaptureService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_RESULT_DATA, resultData)
                putExtra(EXTRA_DEVICE_ID, deviceId)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, ScreenCaptureService::class.java).apply {
                action = ACTION_STOP
            }
            try {
                context.startService(intent)
            } catch (e: IllegalStateException) {
                // The service is not running, so there is nothing to stop
            }
        }
    }
}
