/*
 * SPDX-FileCopyrightText: 2026 KDE Connect contributors
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.plugins.screencast

import android.media.projection.MediaProjectionManager
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import org.kde.kdeconnect.KdeConnect
import org.kde.kdeconnect.base.BaseActivity
import org.kde.kdeconnect.extensions.viewBinding
import org.kde.kdeconnect_tp.R
import org.kde.kdeconnect_tp.databinding.ActivityScreencastBinding

/**
 * Shows the computer's screen and offers to share this phone's screen in return.
 */
class ScreencastActivity : BaseActivity<ActivityScreencastBinding>() {

    override val binding: ActivityScreencastBinding by viewBinding(ActivityScreencastBinding::inflate)

    private lateinit var plugin: ScreencastPlugin
    private var sharing = false

    private val capturePermission = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val data = result.data
        if (result.resultCode == RESULT_OK && data != null) {
            ScreenCaptureService.start(this, result.resultCode, data, plugin.device.deviceId)
            setSharing(true)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        plugin = KdeConnect.getInstance().getDevicePlugin<ScreencastPlugin>(intent.getStringExtra(EXTRA_DEVICE_ID))
            ?: return finish()

        plugin.frameListener = { frame -> binding.preview.setImageBitmap(frame) }

        binding.shareButton.setOnClickListener {
            if (sharing) {
                ScreenCaptureService.stop(this)
                setSharing(false)
            } else {
                startSharing()
            }
        }

        binding.showDesktopButton.setOnClickListener { plugin.requestStream() }

        // The computer asked for this screen (for example because a call came in), so go
        // straight to the capture consent dialog instead of waiting for another tap
        if (intent.getBooleanExtra(EXTRA_AUTO_START, false)) {
            startSharing()
        }
    }

    private fun startSharing() {
        if (sharing) return
        val manager = getSystemService(MediaProjectionManager::class.java)
        capturePermission.launch(manager.createScreenCaptureIntent())
    }

    override fun onDestroy() {
        // onCreate returns early when the plugin is missing, so this may never be assigned
        if (this::plugin.isInitialized) {
            plugin.frameListener = null
        }
        if (sharing) {
            ScreenCaptureService.stop(this)
        }
        super.onDestroy()
    }

    private fun setSharing(active: Boolean) {
        sharing = active
        binding.shareButton.setText(if (active) R.string.screencast_stop_sharing else R.string.screencast_share)
        binding.status.setText(if (active) R.string.screencast_sharing_this_device else R.string.screencast_waiting)
    }

    companion object {
        const val EXTRA_DEVICE_ID = "deviceId"
        const val EXTRA_AUTO_START = "autoStart"
    }
}
