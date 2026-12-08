package app.mollyhub.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import app.mollyhub.ui.theme.Molly
import app.mollyhub.ui.theme.dl
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/** What the bar offers after a tap on 未分類 / 待定 (boards 47 / 47a): 建規則 and 復原. */
data class UndoOffer(val text: String, val ruleLabel: String? = "建規則", val onRule: (() -> Unit)?, val onUndo: () -> Unit, val key: Long = System.nanoTime())

/** A dark bar at the bottom with two actions; goes away by itself after 8 s. */
@Composable
fun UndoBar(offer: UndoOffer, onDone: () -> Unit, modifier: Modifier = Modifier) {
    LaunchedEffect(offer.key) { delay(8_000); onDone() }
    Row(modifier.fillMaxWidth().padding(12.dp).shadow(8.dp, RoundedCornerShape(14.dp)).clip(RoundedCornerShape(14.dp))
        .background(Color(0xFF322B30)).padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(offer.text, color = Color.White, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.weight(1f).padding(vertical = 8.dp))
        if (offer.onRule != null && offer.ruleLabel != null) Text(offer.ruleLabel, color = Color(0xFFFFB0D0), fontSize = 13.sp, fontWeight = FontWeight.ExtraBold,
            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { offer.onRule.invoke(); onDone() }.padding(horizontal = 10.dp, vertical = 10.dp))
        Text("復原", color = Color(0xFFCAC4D0), fontSize = 13.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { offer.onUndo(); onDone() }.padding(horizontal = 10.dp, vertical = 10.dp))
    }
}

/** Small outlined / filled pill button used on 未分類 and 待定 rows. */
@Composable
fun PillButton(text: String, filled: Boolean = false, accent: Boolean = false, onClick: () -> Unit) {
    val shape = RoundedCornerShape(15.dp)
    Text(text, fontSize = 12.sp, fontWeight = FontWeight.Bold,
        color = when { filled -> Molly.OnPink; accent -> Molly.PinkText; else -> Molly.TextDim },
        modifier = Modifier.clip(shape).background(if (filled) Molly.Pink else Color.Transparent)
            .border(1.dp, when { filled -> Color.Transparent; accent -> dl(0xFF8A4A68, 0xFFE8A6C3); else -> dl(0xFF4A4550, 0xFFD9C9D1) }, shape)
            .clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 7.dp))
}
