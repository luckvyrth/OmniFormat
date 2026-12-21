package com.omniformat.app.system

import android.app.PendingIntent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.annotation.RequiresApi

/**
 * Android Quick Settings Tile ("OmniFormat 快转"):
 * Pull down the notification shade from any app and tap once to jump straight into OmniFormat's
 * offline file picker.
 */
@RequiresApi(Build.VERSION_CODES.N)
class OmniQuickImportTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        qsTile?.let { tile ->
            tile.state = Tile.STATE_INACTIVE
            tile.updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        val launchPicker = Runnable {
            val intent = OmniShortcutManager.buildQuickImportIntent(this)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val pi = PendingIntent.getActivity(
                    this,
                    REQUEST_CODE_QS_IMPORT,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                startActivityAndCollapse(pi)
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(intent)
            }
        }
        if (isLocked) {
            unlockAndRun(launchPicker)
        } else {
            launchPicker.run()
        }
    }

    companion object {
        private const val REQUEST_CODE_QS_IMPORT = 9101
    }
}
