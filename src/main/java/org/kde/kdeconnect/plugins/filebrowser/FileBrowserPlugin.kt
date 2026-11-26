/*
 * SPDX-FileCopyrightText: 2026 KDE Connect contributors
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.plugins.filebrowser

import android.content.Intent
import android.os.Handler
import android.os.Looper
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import org.kde.kdeconnect.NetworkPacket
import org.kde.kdeconnect.plugins.Plugin
import org.kde.kdeconnect.plugins.PluginFactory.LoadablePlugin
import org.kde.kdeconnect_tp.R
import java.io.File

/**
 * Browses the paired computer's files, mirroring the desktop plugin at plugins/filebrowser in
 * kdeconnect-kde.
 *
 * Downloads are not handled here: the computer answers a download request with a normal share
 * packet, which is saved by [org.kde.kdeconnect.plugins.share.SharePlugin].
 */
@LoadablePlugin
class FileBrowserPlugin : Plugin() {

    data class Entry(val name: String, val path: String, val isDir: Boolean, val size: Long)

    data class Listing(val path: String, val parent: String, val entries: List<Entry>, val error: String?)

    /**
     * Set by [FileBrowserActivity] while it is visible. Listings are delivered on the main
     * thread, because packets can be handled on any thread.
     */
    @Volatile
    var listingListener: ((Listing) -> Unit)? = null

    override val displayName: String
        get() = context.resources.getString(R.string.pref_plugin_filebrowser)

    override val description: String
        get() = context.resources.getString(R.string.pref_plugin_filebrowser_desc)

    /** An empty path asks for the computer's home directory. */
    fun requestDirectory(path: String) {
        sendPath(PACKET_TYPE_FILEBROWSER_REQUEST, path)
    }

    fun requestDownload(path: String) {
        sendPath(PACKET_TYPE_FILEBROWSER_DOWNLOAD, path)
    }

    private fun sendPath(type: String, path: String) {
        if (!isDeviceInitialized) return
        val np = NetworkPacket(type)
        np["path"] = path
        device.sendPacket(np)
    }

    override fun onPacketReceived(np: NetworkPacket): Boolean {
        if (np.type != PACKET_TYPE_FILEBROWSER_LISTING) return false

        val path = np.getString("path")
        val parent = np.getString("parent", path)
        val entries = np.getJsonArray("entries")?.mapNotNull { element ->
            val entry = element as? JsonObject ?: return@mapNotNull null
            val name = entry["name"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            Entry(
                name = name,
                path = File(path, name).path,
                isDir = entry["dir"]?.jsonPrimitive?.booleanOrNull ?: false,
                size = entry["size"]?.jsonPrimitive?.longOrNull ?: 0L,
            )
        } ?: emptyList()

        val listing = Listing(path, parent, entries, np.getStringOrNull("error"))
        Handler(Looper.getMainLooper()).post { listingListener?.invoke(listing) }
        return true
    }

    override fun getUiButtons(): List<PluginUiButton> = listOf(
        PluginUiButton(context.getString(R.string.filebrowser_open), R.drawable.ic_filebrowser) { parentActivity ->
            val intent = Intent(parentActivity, FileBrowserActivity::class.java)
            intent.putExtra(FileBrowserActivity.EXTRA_DEVICE_ID, device.deviceId)
            parentActivity.startActivity(intent)
        }
    )

    override val supportedPacketTypes: Array<String> = arrayOf(PACKET_TYPE_FILEBROWSER_LISTING)

    override val outgoingPacketTypes: Array<String> = arrayOf(
        PACKET_TYPE_FILEBROWSER_REQUEST,
        PACKET_TYPE_FILEBROWSER_DOWNLOAD
    )

    companion object {
        const val PACKET_TYPE_FILEBROWSER_REQUEST = "kdeconnect.filebrowser.request"
        const val PACKET_TYPE_FILEBROWSER_LISTING = "kdeconnect.filebrowser.listing"
        const val PACKET_TYPE_FILEBROWSER_DOWNLOAD = "kdeconnect.filebrowser.download"
    }
}
