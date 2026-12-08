package app.mollyhub.bili

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.nio.ByteBuffer

/** Remuxing without re-encoding: DASH video + audio → one mp4, and an mp4's audio → m4a chunks for transcription. */
object BiliMedia {
    private class Src(val ex: MediaExtractor, val outTrack: Int)

    private fun track(ex: MediaExtractor, prefix: String): Int =
        (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith(prefix) == true } ?: -1

    /** Joins a video-only and an audio-only file (either may be null) into [out]. */
    fun mux(video: File?, audio: File?, out: File) {
        val muxer = MediaMuxer(out.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        val srcs = mutableListOf<Src>()
        try {
            for ((f, kind) in listOf(video to "video/", audio to "audio/")) {
                f ?: continue
                val ex = MediaExtractor().apply { setDataSource(f.path) }
                val t = track(ex, kind)
                if (t < 0) { ex.release(); continue }
                ex.selectTrack(t)
                srcs += Src(ex, muxer.addTrack(ex.getTrackFormat(t)))
            }
            if (srcs.isEmpty()) throw BiliException("下載的檔案裡沒有影像或聲音")
            muxer.start()
            val buf = ByteBuffer.allocateDirect(8 * 1024 * 1024)
            val info = MediaCodec.BufferInfo()
            val active = srcs.toMutableList()
            while (active.isNotEmpty()) {
                // Interleave by timestamp so players can stream the result.
                val s = active.minBy { it.ex.sampleTime }
                buf.clear()
                val n = s.ex.readSampleData(buf, 0)
                if (n < 0) { active.remove(s); continue }
                val flags = if (s.ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                info.set(0, n, s.ex.sampleTime, flags)
                muxer.writeSampleData(s.outTrack, buf, info)
                s.ex.advance()
            }
            muxer.stop()
        } finally {
            srcs.forEach { runCatching { it.ex.release() } }
            runCatching { muxer.release() }
        }
    }

    /** The audio track of [src] cut into m4a files of ≤ [chunkSec] seconds each; returns (file, start second). */
    fun audioChunks(src: File, dir: File, chunkSec: Int): List<Pair<File, Double>> {
        dir.mkdirs()
        dir.listFiles()?.forEach { it.delete() }
        val ex = MediaExtractor().apply { setDataSource(src.path) }
        val out = mutableListOf<Pair<File, Double>>()
        var muxer: MediaMuxer? = null
        var outTrack = -1
        try {
            val t = track(ex, "audio/")
            if (t < 0) throw BiliException("影片沒有聲音軌")
            ex.selectTrack(t)
            val fmt = ex.getTrackFormat(t)
            val buf = ByteBuffer.allocateDirect(1024 * 1024)
            val info = MediaCodec.BufferInfo()
            var chunkStartUs = -1L
            while (true) {
                buf.clear()
                val n = ex.readSampleData(buf, 0)
                if (n < 0) break
                val ts = ex.sampleTime
                if (muxer == null || ts - chunkStartUs >= chunkSec * 1_000_000L) {
                    muxer?.let { it.stop(); it.release() }
                    chunkStartUs = ts
                    val f = File(dir, "part%03d.m4a".format(out.size))
                    muxer = MediaMuxer(f.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                    outTrack = muxer.addTrack(fmt)
                    muxer.start()
                    out += f to ts / 1e6
                }
                info.set(0, n, ts - chunkStartUs, MediaCodec.BUFFER_FLAG_KEY_FRAME)
                muxer.writeSampleData(outTrack, buf, info)
                ex.advance()
            }
            muxer?.let { it.stop(); it.release() }
            muxer = null
        } finally {
            runCatching { muxer?.release() }
            runCatching { ex.release() }
        }
        return out
    }
}
