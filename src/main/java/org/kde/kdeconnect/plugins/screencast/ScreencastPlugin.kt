/*
 * SPDX-FileCopyrightText: 2026 KDE Connect contributors
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.plugins.screencast

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import org.kde.kdeconnect.NetworkPacket
import org.kde.kdeconnect.plugins.Plugin
import org.kde.kdeconnect.plugins.PluginFactory.LoadablePlugin
import org.kde.kdeconnect_tp.R

/**
 * Shares screens with the paired computer in both directions.
 *
 * Frames are JPEG images carried as the payload of a normal packet, mirroring
 * the desktop plugin at plugins/screencast in kdeconnect-kde.
 */
@LoadablePlugin
class ScreencastPlugin : Plugin() {

    override val displayName: String
        get() = context.resources.getString(R.string.pref_plugin_screencast)

    override val description: String
        get() = context.resources.getString(R.string.pref_plugin_screencast_desc)

    /**
     * Set by [ScreencastActivity] while it is visible, so received frames can be drawn.
     * Frames are delivered on the main thread, because packets can be handled on any thread.
     */
    @Volatile
    var frameListener: ((Bitmap) -> Unit)? = null

    override fun onPacketReceived(np: NetworkPacket): Boolean {
        when (np.type) {
            PACKET_TYPE_SCREENCAST_FRAME -> {
                val payload = np.payload ?: return false
                // The payload owns its stream, so it is decoded without closing it
                val input = payload.inputStream ?: return false
                val frame = BitmapFactory.decodeStream(input) ?: return false

                val listener = frameListener
                if (listener != null) {
                    Handler(Looper.getMainLooper()).post { listener.invoke(frame) }
                }
                return true
            }
            PACKET_TYPE_SCREENCAST_REQUEST -> {
                // Never capture without the user asking: the activity asks for the system
                // capture consent, so accepting it is the user's decision
                openActivity(autoStart = true)
                return true
            }
            PACKET_TYPE_SCREENCAST_STOP -> {
                ScreenCaptureService.stop(context)
                return true
            }
        }
        return false
    }

    fun openActivity(autoStart: Boolean = false) {
        if (!isDeviceInitialized) return
        val intent = Intent(context, ScreencastActivity::class.java)
            .putExtra(ScreencastActivity.EXTRA_DEVICE_ID, device.deviceId)
            .putExtra(ScreencastActivity.EXTRA_AUTO_START, autoStart)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    /** Asks the paired computer for its screen. */
    fun requestStream() {
        if (isDeviceInitialized) {
            device.sendPacket(NetworkPacket(PACKET_TYPE_SCREENCAST_REQUEST))
        }
    }

    /** Called by [ScreenCaptureService] for every captured frame. */
    fun sendFrame(jpeg: ByteArray) {
        if (!isDeviceInitialized) return

        val np = NetworkPacket(PACKET_TYPE_SCREENCAST_FRAME)
        np.payload = NetworkPacket.Payload(jpeg)
        device.sendPacket(np)
    }

    /** Stops sharing this screen, for example because the call it was started for ended. */
    fun stopSharing() {
        ScreenCaptureService.stop(context)
        if (isDeviceInitialized) {
            device.sendPacket(NetworkPacket(PACKET_TYPE_SCREENCAST_STOP))
        }
    }

    override fun getUiButtons(): List<PluginUiButton> = listOf(
        PluginUiButton(context.getString(R.string.screencast_open), R.drawable.ic_screencast) {
            openActivity()
        }
    )

    override val supportedPacketTypes: Array<String> = arrayOf(
        PACKET_TYPE_SCREENCAST_REQUEST,
        PACKET_TYPE_SCREENCAST_FRAME,
        PACKET_TYPE_SCREENCAST_STOP
    )

    override val outgoingPacketTypes: Array<String> = arrayOf(
        PACKET_TYPE_SCREENCAST_REQUEST,
        PACKET_TYPE_SCREENCAST_FRAME,
        PACKET_TYPE_SCREENCAST_STOP
    )

    companion object {
        const val PACKET_TYPE_SCREENCAST_REQUEST = "kdeconnect.screencast.request"
        const val PACKET_TYPE_SCREENCAST_FRAME = "kdeconnect.screencast.frame"
        const val PACKET_TYPE_SCREENCAST_STOP = "kdeconnect.screencast.stop"
    }
}
