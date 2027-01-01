package com.phonepilot.android.quick

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.phonepilot.android.service.FloatingBallService

/** Quick Settings tile: toggle the AI控制悬浮球 (no terminal, no root needed for the overlay). */
class PhonePilotTileService : TileService() {
    override fun onStartListening() = updateTile()
    override fun onTileAdded() = updateTile()

    override fun onClick() {
        if (isLocked) unlockAndRun { toggle() } else toggle()
    }

    private fun toggle() {
        if (FloatingBallService.running.value) {
            FloatingBallService.stop(this)
            setTileState(false)
        } else {
            FloatingBallService.start(this)
            setTileState(true)
        }
    }

    private fun updateTile() = setTileState(FloatingBallService.running.value)

    private fun setTileState(active: Boolean) {
        val tile = qsTile ?: return
        tile.label = "AI悬浮球"
        tile.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.updateTile()
    }
}
