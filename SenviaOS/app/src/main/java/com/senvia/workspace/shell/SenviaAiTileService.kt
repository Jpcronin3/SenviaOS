package com.senvia.workspace.shell

import android.content.ComponentName
import android.content.Context
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.senvia.workspace.R
import com.senvia.workspace.core.SenviaWorkspaceRoot

/**
 * Public Android Quick Settings `TileService` synchronized with `SenviaTelemetry.ai`.
 * Works natively on the stock NUU X7 ROM without replacing `SystemUI.apk`.
 */
class SenviaAiTileService : TileService() {

    private val aiListener = SenviaTelemetry.AiListener { _, _ ->
        syncTileUi()
    }

    override fun onStartListening() {
        super.onStartListening()
        SenviaWorkspaceRoot.get(this).telemetry.addAiListener(aiListener)
        syncTileUi()
    }

    override fun onStopListening() {
        SenviaWorkspaceRoot.get(this).telemetry.removeAiListener(aiListener)
        super.onStopListening()
    }

    override fun onClick() {
        super.onClick()
        SenviaWorkspaceRoot.get(this).telemetry.toggleAi()
        syncTileUi()
    }

    private fun syncTileUi() {
        val tile = qsTile ?: return
        val ready = SenviaWorkspaceRoot.get(this).telemetry.ai == SenviaTelemetry.AI_READY
        tile.label = getString(R.string.senvia_ai_tile_label)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = getString(if (ready) R.string.senvia_ai_tile_ready else R.string.senvia_ai_tile_paused)
        }
        tile.icon = Icon.createWithResource(this, R.drawable.ic_qs_senvia_ai)
        tile.state = if (ready) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.updateTile()
    }

    companion object {
        fun requestTileSync(context: Context) {
            runCatching {
                requestListeningState(
                    context,
                    ComponentName(context, SenviaAiTileService::class.java),
                )
            }
        }
    }
}
