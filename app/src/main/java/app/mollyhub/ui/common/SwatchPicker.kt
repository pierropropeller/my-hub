package app.mollyhub.ui.common

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.mollyhub.ui.theme.Molly
import app.mollyhub.ui.theme.TagColors

/** The ten tag colours of board 41b as tappable circles; the picked one has a ring. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SwatchPicker(key: String, modifier: Modifier = Modifier, size: Dp = 44.dp) {
    val context = LocalContext.current
    val cur = TagColors.of(key)?.name
    FlowRow(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp), maxItemsInEachRow = 5) {
        TagColors.swatches.forEach { w ->
            // Fill = the tag's tint, outline = its ink (the colour of text and icons on it); the picked one gets an outer ring.
            Box(Modifier.size(size).clip(CircleShape)
                .border(2.dp, if (cur == w.name) Molly.Text else Color.Transparent, CircleShape)
                .clickable { TagColors.set(context, key, w.name) }.padding(5.dp)
                .clip(CircleShape).background(w.bg).border(2.dp, w.fg, CircleShape))
        }
    }
}

/** 通知分類 tag colours (chip fill, text). Unpicked categories keep the pink tag. */
fun notifTagColors(categoryId: Long?): Pair<Color, Color> =
    categoryId?.let { TagColors.of("通:$it") }?.let { it.bg to it.fg } ?: (Molly.PinkContainer to Molly.OnPinkContainer)
