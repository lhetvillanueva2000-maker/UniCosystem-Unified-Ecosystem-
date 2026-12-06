package com.unicosystem.app.service

import android.graphics.drawable.Icon
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.unicosystem.app.R
import com.unicosystem.app.core.Prefs

/** Quick Settings tile: turns the ecosystem connection on / off. */
class UniTileService : TileService() {
    override fun onStartListening() { refresh() }

    override fun onClick() {
        Prefs.init(this)
        if (EcosystemService.running) { EcosystemService.stop(this); Prefs.set("hubEnabled", false) }
        else EcosystemService.start(this)
        qsTile?.let { it.state = if (!EcosystemService.running) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE; it.updateTile() }
        android.os.Handler(mainLooper).postDelayed({ refresh() }, 700)
    }

    private fun refresh() {
        val t = qsTile ?: return
        t.state = if (EcosystemService.running) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        t.label = "UniCosystem"
        t.icon = Icon.createWithResource(this, R.drawable.ic_tile)
        t.updateTile()
    }
}
