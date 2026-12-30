package app.mollyhub.screenshots

import android.app.Activity
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast

/** 快捷開關「抓文字」：撳一下抓這一屏，長按抓整頁。 */
class TextGrabTile : TileService() {
    override fun onStartListening() {
        qsTile?.apply {
            state = if (ScreenshotService.instance != null) Tile.STATE_INACTIVE else Tile.STATE_UNAVAILABLE
            label = "抓文字"
            updateTile()
        }
    }

    @Suppress("DEPRECATION")
    override fun onClick() {
        val intent = Intent(this, TextGrabActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        } else {
            startActivityAndCollapse(intent)
        }
    }
}

/** Invisible: closes the shade, hands over to the accessibility service and finishes. */
class TextGrabActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val whole = intent?.action == "android.service.quicksettings.action.QS_TILE_PREFERENCES"
        val svc = ScreenshotService.instance
        if (svc == null) Toast.makeText(this, "請先在無障礙設定開啟 MollyHub 截圖服務", Toast.LENGTH_LONG).show()
        else svc.grabText(whole)
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }
}
