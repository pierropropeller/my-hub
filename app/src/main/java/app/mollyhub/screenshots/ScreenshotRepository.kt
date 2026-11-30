package app.mollyhub.screenshots

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import app.mollyhub.data.ConfigStore
import app.mollyhub.data.MollyDb
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

class ScreenshotRepository(private val context: Context, db: MollyDb, private val config: ConfigStore) {
    val dao = db.screenshots()
    private val dir get() = File(context.filesDir, "screenshots")
    private val dayFmt = DateTimeFormatter.ofPattern("yyyyMMdd")
    private val timeFmt = DateTimeFormatter.ofPattern("HHmmss")

    /** Saves a captured frame as JPEG and records it. Runs OCR right away if it's turned on. */
    suspend fun save(bitmap: Bitmap, pkg: String?, trigger: String, takenAt: Long = System.currentTimeMillis(),
                     openedAt: Long? = null, screenText: String? = null): Long {
        val now = takenAt
        val z = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault())
        val folder = File(dir, z.format(dayFmt)).apply { mkdirs() }
        val file = File(folder, "${z.format(timeFmt)}_${now % 1000}_${trigger}_${pkg ?: "unknown"}.jpg")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        val label = pkg?.let {
            try { context.packageManager.getApplicationLabel(context.packageManager.getApplicationInfo(it, 0)).toString() }
            catch (_: PackageManager.NameNotFoundException) { it }
        }
        val id = dao.insert(ScreenshotEntity(takenAt = now, packageName = pkg, appLabel = label, trigger = trigger,
            path = file.absolutePath, width = bitmap.width, height = bitmap.height, openedAt = openedAt, screenText = screenText))
        if (config.screenshotsNow().ocrEnabled) {
            runCatching { dao.setOcr(id, Ocr.read(bitmap)) }.onFailure { Log.w("MollyHub", "OCR failed", it) }
            ocrBacklog(5) // pick up anything an earlier failure left behind
        }
        return id
    }

    /** Back-fills OCR for screenshots taken before OCR was switched on. */
    suspend fun ocrBacklog(limit: Int = 30) {
        if (!config.screenshotsNow().ocrEnabled) return
        dao.needingOcr(limit).forEach { s ->
            val bmp = s.path?.let { BitmapFactory.decodeFile(it) } ?: return@forEach
            runCatching { dao.setOcr(s.id, Ocr.read(bmp)) }
        }
    }

    /** Phone only: the file goes, the record stays (so the Notion copy is still listed). */
    suspend fun deleteFromPhone(ids: List<Long>) {
        dao.byIds(ids).forEach { it.path?.let { p -> File(p).delete() } }
        dao.clearPaths(ids)
    }

    /** Everywhere: file, record, and — via [onNotion] — the Notion image block. */
    suspend fun deleteEverywhere(ids: List<Long>, onNotion: suspend (blockId: String) -> Unit) {
        dao.byIds(ids).forEach { s ->
            s.path?.let { File(it).delete() }
            s.notionBlockId?.let { runCatching { onNotion(it) } }
        }
        dao.deleteIds(ids)
    }
}
