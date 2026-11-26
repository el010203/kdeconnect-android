/*
 * SPDX-FileCopyrightText: 2026 KDE Connect contributors
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.plugins.filebrowser

import android.os.Bundle
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.activity.addCallback
import org.kde.kdeconnect.KdeConnect
import org.kde.kdeconnect.base.BaseActivity
import org.kde.kdeconnect.extensions.viewBinding
import org.kde.kdeconnect_tp.R
import org.kde.kdeconnect_tp.databinding.ActivityFilebrowserBinding
import java.util.Locale

/**
 * Browses the paired computer's files: tapping a folder opens it, tapping a file downloads it.
 */
class FileBrowserActivity : BaseActivity<ActivityFilebrowserBinding>() {

    override val binding: ActivityFilebrowserBinding by viewBinding(ActivityFilebrowserBinding::inflate)

    private var plugin: FileBrowserPlugin? = null
    private lateinit var adapter: ArrayAdapter<String>
    private var entries: List<FileBrowserPlugin.Entry> = emptyList()
    private var currentPath = ""
    private var parentPath = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        plugin = KdeConnect.getInstance().getDevicePlugin<FileBrowserPlugin>(intent.getStringExtra(EXTRA_DEVICE_ID))
        if (plugin == null) {
            finish()
            return
        }

        adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, mutableListOf())
        binding.list.adapter = adapter
        binding.list.setOnItemClickListener { _, _, position, _ ->
            val entry = entries.getOrNull(position) ?: return@setOnItemClickListener
            if (entry.isDir) {
                plugin?.requestDirectory(entry.path)
            } else {
                plugin?.requestDownload(entry.path)
                Toast.makeText(this, getString(R.string.filebrowser_downloading, entry.name), Toast.LENGTH_SHORT).show()
            }
        }

        plugin?.listingListener = ::showListing
        plugin?.requestDirectory("")

        onBackPressedDispatcher.addCallback(this) {
            if (parentPath.isNotEmpty() && parentPath != currentPath) {
                plugin?.requestDirectory(parentPath)
            } else {
                finish()
            }
        }
    }

    override fun onDestroy() {
        plugin?.listingListener = null
        super.onDestroy()
    }

    private fun showListing(listing: FileBrowserPlugin.Listing) {
        currentPath = listing.path
        parentPath = listing.parent
        entries = listing.entries

        binding.path.text = listing.path
        adapter.clear()
        adapter.addAll(listing.entries.map(::label))
        binding.status.text = listing.error ?: if (listing.entries.isEmpty()) getString(R.string.filebrowser_empty) else ""
    }

    private fun label(entry: FileBrowserPlugin.Entry): String {
        return if (entry.isDir) {
            "${entry.name}/"
        } else {
            "${entry.name}  (${formatSize(entry.size)})"
        }
    }

    private fun formatSize(bytes: Long): String {
        if (bytes < 1024) {
            return "$bytes B"
        }
        val units = arrayOf("kB", "MB", "GB", "TB")
        var value = bytes / 1024.0
        var unit = 0
        while (value >= 1024 && unit < units.lastIndex) {
            value /= 1024
            unit++
        }
        return String.format(Locale.getDefault(), "%.1f %s", value, units[unit])
    }

    companion object {
        const val EXTRA_DEVICE_ID = "deviceId"
    }
}
