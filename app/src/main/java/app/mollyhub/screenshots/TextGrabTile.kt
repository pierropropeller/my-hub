package app.mollyhub.screenshots

import android.app.Activity
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast

/**
 * Quick settings tile 「抓文字」. Tap: read the screen under the shade once. Long-press (the system opens this
 * tile's preferences activity): scroll the page to the end and read it all.
 */
class TextGrabTile : TileService() {
    override fun onStartListening() {
        qsTile?.apply {
            state = if (ScreenshotService.instance != null) Tile.STATE_INACTIVE else Tile.STATE_UNAVAILABLE
            label = "抓文字"
            updateTile()
        }
    }

    override fun onClick() {
        // The shade has to close first, so go through a see-through activity that collapses it.
        val i = Intent(this, TextGrabActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        } else {
            @Suppress("DEPRECATION", "StartActivityAndCollapseDeprecated")
            startActivityAndCollapse(i)
        }
    }
}

/** No UI: hands the request to the accessibility service and gets out of the way at once. */
class TextGrabActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val page = intent?.action == TileService.ACTION_QS_TILE_PREFERENCES
        val svc = ScreenshotService.instance
        if (svc == null) Toast.makeText(this, "請先在無障礙設定開啟 MollyHub 截圖服務", Toast.LENGTH_LONG).show()
        else svc.captureTextFromTile(page)
        finish()
        @Suppress("DEPRECATION") overridePendingTransition(0, 0)
    }
}
