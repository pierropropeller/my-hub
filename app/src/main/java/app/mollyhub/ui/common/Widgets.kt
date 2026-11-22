package app.mollyhub.ui.common

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.mollyhub.ui.theme.Molly
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun SectionTitle(title: String) {
    Text(title, color = Molly.Pink, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(start = 16.dp, top = 20.dp, bottom = 6.dp))
}

@Composable
fun ToggleRow(title: String, sub: String?, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = if (enabled) Molly.Text else Molly.TextDim)
            if (sub != null) Text(sub, style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
        }
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
}

@Composable
fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = Molly.TextDim, modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp))
}

data class LaunchableApp(val packageName: String, val label: String)

fun launchableApps(context: Context): List<LaunchableApp> {
    val pm = context.packageManager
    return pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), PackageManager.MATCH_ALL)
        .map { LaunchableApp(it.activityInfo.packageName, it.loadLabel(pm).toString()) }
        .filter { it.packageName != context.packageName }
        .distinctBy { it.packageName }
        .sortedBy { it.label.lowercase() }
}

/** Bottom sheet with a searchable list of installed apps and checkboxes. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppPickerSheet(title: String, initial: Set<String>, onDismiss: () -> Unit, onDone: (Set<String>) -> Unit) {
    val context = LocalContext.current
    val apps by produceState(emptyList<LaunchableApp>()) { value = withContext(Dispatchers.IO) { launchableApps(context) } }
    var picked by remember { mutableStateOf(initial) }
    var query by remember { mutableStateOf("") }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Molly.Surface) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            TextButton(onClick = { onDone(picked) }) { Text("完成（${picked.size}）") }
        }
        OutlinedTextField(query, { query = it }, singleLine = true, label = { Text("搜尋") },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp))
        val shown = apps.filter { query.isBlank() || it.label.contains(query, true) || it.packageName.contains(query, true) }
            .sortedByDescending { it.packageName in initial }
        LazyColumn(Modifier.fillMaxWidth().fillMaxHeight(0.75f)) {
            items(shown, key = { it.packageName }) { a ->
                val on = a.packageName in picked
                Row(
                    Modifier.fillMaxWidth().clickable { picked = if (on) picked - a.packageName else picked + a.packageName }
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AppIcon(a.packageName, 32.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(a.label)
                        Text(a.packageName, style = MaterialTheme.typography.labelSmall, color = Molly.TextDim)
                    }
                    Checkbox(checked = on, onCheckedChange = null)
                }
            }
        }
    }
}
