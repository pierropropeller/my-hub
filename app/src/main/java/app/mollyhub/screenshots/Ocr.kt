package app.mollyhub.screenshots

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * On-device text recognition. The Chinese and Japanese models (both bundled, both also read Latin)
 * run on the same image; each line is taken from whichever model was more confident about it.
 */
object Ocr {
    private val zh by lazy { TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build()) }
    private val ja by lazy { TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build()) }

    private suspend fun run(r: TextRecognizer, image: InputImage): Text = suspendCancellableCoroutine { cont ->
        r.process(image)
            .addOnSuccessListener { cont.resume(it) }
            .addOnFailureListener { cont.resumeWithException(it) }
    }

    suspend fun read(bitmap: Bitmap): String = coroutineScope {
        val image = InputImage.fromBitmap(bitmap, 0)
        val a = async { runCatching { run(zh, image) }.getOrNull() }
        val b = async { runCatching { run(ja, image) }.getOrNull() }
        val zhText = a.await()
        val jaText = b.await()
        if (zhText == null && jaText == null) throw IllegalStateException("OCR failed")
        merge(lines(zhText), lines(jaText)).joinToString("\n").trim()
    }

    data class OcrLine(val text: String, val confidence: Float, val top: Int, val left: Int, val bottom: Int)

    private fun lines(t: Text?): List<OcrLine> = t?.textBlocks.orEmpty().flatMap { it.lines }.mapNotNull { l ->
        val box = l.boundingBox ?: return@mapNotNull null
        OcrLine(l.text, l.confidence, box.top, box.left, box.bottom)
    }

    /**
     * For each line one model found, look for the other model's line in the same place and keep the
     * more confident one. Lines only one model found are kept too. Result is in reading order.
     */
    fun merge(primary: List<OcrLine>, other: List<OcrLine>): List<String> {
        val used = HashSet<Int>()
        val out = ArrayList<OcrLine>()
        for (p in primary) {
            val i = other.indices.firstOrNull { it !in used && overlaps(p, other[it]) }
            if (i == null) { out += p; continue }
            used += i
            out += if (other[i].confidence > p.confidence) other[i] else p
        }
        other.forEachIndexed { i, o -> if (i !in used && out.none { overlaps(it, o) }) out += o }
        return out.sortedWith(compareBy({ it.top / 20 }, { it.left })).map { it.text }
    }

    private fun overlaps(a: OcrLine, b: OcrLine): Boolean {
        val h = minOf(a.bottom, b.bottom) - maxOf(a.top, b.top)
        return h > 0 && h >= 0.5 * minOf(a.bottom - a.top, b.bottom - b.top) && kotlin.math.abs(a.left - b.left) < 60
    }
}
