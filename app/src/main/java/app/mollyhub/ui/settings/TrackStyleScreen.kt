package app.mollyhub.ui.settings

import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.mollyhub.AppContainer
import app.mollyhub.data.TrackStyle
import app.mollyhub.ui.common.Label
import app.mollyhub.ui.common.FootNote
import app.mollyhub.ui.common.SubPage
import app.mollyhub.ui.common.SwitchRow
import app.mollyhub.ui.theme.Molly
import app.mollyhub.ui.timeline.TrackPainter
import app.mollyhub.ui.timeline.TrackPt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private val SAMPLE = listOf(30 to 240, 52 to 200, 70 to 205, 95 to 150, 130 to 140, 150 to 95, 190 to 100, 215 to 60, 250 to 75, 270 to 40, 310 to 55, 330 to 30)
private val COLORS = listOf(0xFFF27BB0 to "粉紅", 0xFFFFFFFF to "白", 0xFF6DD58C to "綠", 0xFFF2C94C to "黃", 0xFF7FC8FF to "藍")

/** 位置與步數 › 軌跡樣式 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TrackStyleScreen(c: AppContainer, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val st by c.features.trackStyle.collectAsState(initial = null)
    fun set(f: (TrackStyle) -> TrackStyle) { scope.launch { c.features.updateTrackStyle(f) } }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            val path = withContext(Dispatchers.IO) {
                runCatching {
                    val src = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) } ?: return@runCatching null
                    val out = File(context.filesDir, "track_stamp_${System.currentTimeMillis()}.png")
                    out.outputStream().use { TrackPainter.circleCrop(src).compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
                    // Only the newest picture is kept.
                    context.filesDir.listFiles { f -> f.name.startsWith("track_stamp_") && f != out }?.forEach { it.delete() }
                    out.absolutePath
                }.getOrNull()
            }
            if (path != null) set { it.copy(kind = "img", imagePath = path) }
        }
    }
    val s = st ?: return

    SubPage("軌跡樣式", onBack) {
        Box(Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth().height(260.dp).clip(RoundedCornerShape(20.dp)).background(Color(0xFF17141A))) {
            Canvas(Modifier.fillMaxSize()) {
                val k = minOf(size.width / 360f, size.height / 270f)
                val ox = (size.width - 360f * k) / 2; val oy = (size.height - 270f * k) / 2
                val pts = SAMPLE.mapIndexed { i, (x, y) -> TrackPt(ox + x * k, oy + y * k, i / (SAMPLE.size - 1f)) }
                drawIntoCanvas { TrackPainter.draw(it.nativeCanvas, listOf(pts to false), s, density) }
            }
            Text("預覽", style = MaterialTheme.typography.labelMedium, color = Molly.TextDim, modifier = Modifier.padding(12.dp))
        }

        Label("線條")
        Chips(listOf("line" to "實線", "feet" to "腳印", "dot" to "圓點", "heart" to "愛心", "img" to "上載圖片"), s.kind) { k ->
            if (k == "img" && s.imagePath == null) picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            else set { it.copy(kind = k) }
        }
        if (s.kind == "img") Text("換圖片", color = Molly.Pink, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp).clickable { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) })
        if (s.kind != "line") {
            Label("圖案間距")
            Chips(listOf(0 to "疏", 1 to "中", 2 to "密"), s.density) { v -> set { it.copy(density = v) } }
        }
        Label("平滑")
        Chips(listOf(0 to "折線", 1 to "少少圓", 2 to "很順"), s.smooth) { v -> set { it.copy(smooth = v) } }
        Label("顏色")
        FlowRow(Modifier.padding(horizontal = 20.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            COLORS.forEach { (v, name) ->
                val on = s.color == v
                Box(Modifier.size(36.dp).clip(CircleShape).background(Color(v))
                    .border(if (on) 3.dp else 1.dp, if (on) Molly.OnPinkContainer else Color(0xFF4A4550), CircleShape)
                    .clickable(onClickLabel = name) { set { it.copy(color = v) } })
            }
        }
        SwitchRow("越早越淡", "最早的一段淡到 15%，最新的不透明", s.fade, first = true) { v -> set { it.copy(fade = v) } }
        FootNote("平滑只影響顯示，原始 GPS 點不變。坐車或沒有訊號的一段仍是虛線，圖案只蓋在走路的路線上。地圖拉遠時圖案自動變疏，一個畫面最多約 300 個。")
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> Chips(options: List<Pair<T, String>>, selected: T, onPick: (T) -> Unit) {
    FlowRow(Modifier.padding(horizontal = 20.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        options.forEach { (v, n) ->
            val on = v == selected
            Row(Modifier.clip(RoundedCornerShape(16.dp)).background(if (on) Molly.PinkContainer else Color.Transparent)
                .border(1.dp, if (on) Color.Transparent else Color(0xFF4A4550), RoundedCornerShape(16.dp))
                .clickable { onPick(v) }.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(n, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodySmall, color = if (on) Molly.OnPinkContainer else Molly.TextDim)
            }
        }
    }
}
