package app.mollyhub.ui.common

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.provider.Settings
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import app.mollyhub.notifications.NotificationLogService
import app.mollyhub.ui.theme.Molly
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val iconCache = LruCache<String, Bitmap>(128)
private val missing = mutableSetOf<String>()

/**
 * The app's own system icon, drawn as-is (its own adaptive shape, no plate or frame).
 * Uninstalled apps draw nothing but keep the space so rows stay aligned.
 */
@Composable
fun AppIcon(packageName: String, size: Dp = 36.dp, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val px = with(androidx.compose.ui.platform.LocalDensity.current) { size.roundToPx() }
    // produceState keeps its last value when the key changes, so a row reused for another app (list
    // reordered after adding / removing one) showed the previous app's icon. Start each package fresh.
    val bmp = produceState(initialValue = iconCache.get(packageName), packageName) {
        value = iconCache.get(packageName)
        if (value != null || packageName in missing) return@produceState
        value = withContext(Dispatchers.IO) {
            try {
                context.packageManager.getApplicationIcon(packageName).toBitmap(px, px).also {
                    iconCache.put(packageName, it)
                }
            } catch (e: PackageManager.NameNotFoundException) {
                missing += packageName
                null
            }
        }
    }.value
    Box(modifier.size(size)) {
        if (bmp != null) Image(bmp.asImageBitmap(), contentDescription = null, modifier = Modifier.size(size))
    }
}

private val labelCache = android.util.LruCache<String, String>(300)

/** The app's name as the system shows it; the package name only for apps that are gone. */
fun appLabel(context: android.content.Context, packageName: String): String = labelCache.get(packageName) ?: runCatching {
    val pm = context.packageManager
    pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString()
}.getOrNull()?.also { labelCache.put(packageName, it) } ?: packageName

@Composable
fun EmptyState(icon: ImageVector, title: String, body: String, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(icon, contentDescription = null, tint = Molly.Pink, modifier = Modifier.size(44.dp))
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(body, style = MaterialTheme.typography.bodyMedium, color = Molly.TextDim, textAlign = TextAlign.Center)
        }
    }
}

object Permissions {
    fun screenshotServiceEnabled(context: Context): Boolean {
        val flat = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        val me = ComponentName(context, app.mollyhub.screenshots.ScreenshotService::class.java)
        return flat.split(":").any { ComponentName.unflattenFromString(it) == me }
    }

    fun usageAccessGranted(context: Context): Boolean {
        val ops = context.getSystemService(android.app.AppOpsManager::class.java)
        val mode = ops.unsafeCheckOpNoThrow(
            android.app.AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), context.packageName,
        )
        return mode == android.app.AppOpsManager.MODE_ALLOWED
    }

    fun notificationAccessGranted(context: Context): Boolean {
        val flat = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners") ?: return false
        val me = ComponentName(context, NotificationLogService::class.java)
        return flat.split(":").any { ComponentName.unflattenFromString(it) == me }
    }
}
