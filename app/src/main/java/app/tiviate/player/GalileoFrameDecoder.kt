package app.tiviate.player

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ImageFormat
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.SystemClock
import java.io.File
import java.io.IOException
import kotlin.math.max

/** A sample must cover the timeline, not merely be the nearest keyframe. */
internal class GalileoFrameCoverage(private val durationUs: Long) {
    private var first = Long.MIN_VALUE
    private var last = Long.MIN_VALUE
    private var sampled = Long.MIN_VALUE
    fun needsSample(pts: Long): Boolean {
        if (pts < 0 || (last != Long.MIN_VALUE && pts <= last)) throw IOException("Invalid decoded frame order")
        if (first == Long.MIN_VALUE) first = pts
        if (last != Long.MIN_VALUE && pts - last > 250_000L) throw IOException("Gap in decoded frames")
        last = pts
        if (sampled != Long.MIN_VALUE && pts - sampled > 250_000L) throw IOException("Gap in analyzed frames")
        return sampled == Long.MIN_VALUE || pts - sampled >= 200_000L
    }
    fun sampled(pts: Long) {
        if (pts != last) throw IOException("Invalid analyzed frame")
        sampled = pts
    }
    fun complete() {
        if (first == Long.MIN_VALUE || sampled == Long.MIN_VALUE || last - first + 250_000L < durationUs ||
            first + durationUs - sampled > 250_000L) throw IOException("Incomplete analyzed video")
    }
}

/**
 * Decode a continuous sequence once. Never substitute an earlier keyframe for a failed
 * sample. Output timestamps must correspond to compressed input frames; decoder EOS
 * with missing frames is an error, not an approval.
 */
internal object GalileoFrameDecoder {
    private const val SIZE = 320
    private const val WAIT_US = 10_000L
    fun scan(file: File, durationUs: Long, checkActive: () -> Unit, inspect: (Bitmap) -> Boolean): Boolean {
        try {
            return decode(file, durationUs, null, checkActive, inspect)
        } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
        catch (error: Exception) {
            checkActive()
            // Some vendor codecs cannot return flexible YUV images. Retry the whole file
            // with a platform software decoder, not with fewer samples.
            val mime = MediaExtractor().let { ex ->
                try {
                    ex.setDataSource(file.absolutePath)
                    (0 until ex.trackCount).map { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME) }
                        .singleOrNull { it?.startsWith("video/") == true }
                } finally { ex.release() }
            } ?: throw IOException("Video format unavailable", error)
            val software = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.firstOrNull {
                !it.isEncoder && (it.name.startsWith("c2.android.") || it.name.startsWith("OMX.google.")) &&
                    it.supportedTypes.any { type -> type.equals(mime, true) }
            } ?: throw IOException("Frame decoder unavailable", error)
            return try { decode(file, durationUs, software.name, checkActive, inspect) }
            catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
            catch (failure: Exception) { throw IOException("Sequential frame decode or analysis failed", failure) }
        }
    }

    private fun decode(file: File, durationUs: Long, codecName: String?, checkActive: () -> Unit, inspect: (Bitmap) -> Boolean): Boolean {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        var started = false
        try {
            extractor.setDataSource(file.absolutePath)
            val tracks = (0 until extractor.trackCount).filter {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true
            }
            if (tracks.size != 1) throw IOException("Expected one video track")
            val track = tracks.single()
            val format = extractor.getTrackFormat(track)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: throw IOException("Missing video MIME")
            extractor.selectTrack(track)
            format.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            val decoder = if (codecName == null) MediaCodec.createDecoderByType(mime) else MediaCodec.createByCodecName(codecName)
            codec = decoder
            decoder.configure(format, null, null, 0)
            decoder.start()
            started = true
            var outputFormat = format
            val info = MediaCodec.BufferInfo()
            val pending = HashMap<Long, Int>()
            val coverage = GalileoFrameCoverage(durationUs)
            var inEnd = false
            var outEnd = false
            var lastProgress = SystemClock.elapsedRealtime()
            while (!outEnd) {
                checkActive()
                if (Thread.currentThread().isInterrupted) throw IOException("Frame scan interrupted")
                if (SystemClock.elapsedRealtime() - lastProgress > 15_000L) throw IOException("Frame decoder stalled")
                if (!inEnd && pending.size < 512) {
                    val index = decoder.dequeueInputBuffer(WAIT_US)
                    if (index >= 0) {
                        val input = decoder.getInputBuffer(index) ?: throw IOException("Missing input buffer")
                        input.clear()
                        val n = extractor.readSampleData(input, 0)
                        if (n < 0) {
                            decoder.queueInputBuffer(index, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inEnd = true
                        } else {
                            val pts = extractor.sampleTime
                            if (n == 0 || pts < 0 || extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_ENCRYPTED != 0)
                                throw IOException("Invalid compressed video frame")
                            pending[pts] = (pending[pts] ?: 0) + 1
                            decoder.queueInputBuffer(index, 0, n, pts, 0)
                            extractor.advance()
                        }
                        lastProgress = SystemClock.elapsedRealtime()
                    }
                }
                val index = decoder.dequeueOutputBuffer(info, WAIT_US)
                if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    outputFormat = decoder.outputFormat
                    lastProgress = SystemClock.elapsedRealtime()
                } else if (index >= 0) {
                    try {
                        if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                            val pts = info.presentationTimeUs
                            val count = pending[pts] ?: throw IOException("Unmatched decoded frame")
                            if (count == 1) pending.remove(pts) else pending[pts] = count - 1
                            if (coverage.needsSample(pts)) {
                                val image = decoder.getOutputImage(index) ?: throw IOException("Decoder did not provide a video image")
                                val bitmap = image.use { toBitmap(it, outputFormat) }
                                try {
                                    if (inspect(bitmap)) return false
                                    coverage.sampled(pts)
                                } finally { bitmap.recycle() }
                            }
                        }
                        outEnd = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    } finally { decoder.releaseOutputBuffer(index, false) }
                    lastProgress = SystemClock.elapsedRealtime()
                }
            }
            if (!inEnd || pending.isNotEmpty()) throw IOException("Missing decoded video frames")
            coverage.complete()
            return true
        } finally {
            if (started) runCatching { codec?.stop() }
            runCatching { codec?.release() }
            extractor.release()
        }
    }

    /** Scale before RGB conversion so HD/4K frames never allocate a full-size ARGB bitmap. */
    private fun toBitmap(image: Image, format: MediaFormat): Bitmap {
        if (image.format != ImageFormat.YUV_420_888 || image.planes.size != 3) throw IOException("Unsupported decoder image layout")
        val rect = image.cropRect
        if (rect.width() <= 0 || rect.height() <= 0) throw IOException("Invalid decoder image dimensions")
        val scale = SIZE.toDouble() / max(rect.width(), rect.height())
        val w = (rect.width() * scale).toInt().coerceIn(1, SIZE)
        val h = (rect.height() * scale).toInt().coerceIn(1, SIZE)
        val colorStandard = if (format.containsKey(MediaFormat.KEY_COLOR_STANDARD)) format.getInteger(MediaFormat.KEY_COLOR_STANDARD) else 0
        val full = format.containsKey(MediaFormat.KEY_COLOR_RANGE) && format.getInteger(MediaFormat.KEY_COLOR_RANGE) == MediaFormat.COLOR_RANGE_FULL
        val kr = when (colorStandard) { MediaFormat.COLOR_STANDARD_BT709 -> 0.2126; MediaFormat.COLOR_STANDARD_BT2020 -> 0.2627; else -> if (rect.height() >= 720) 0.2126 else 0.299 }
        val kb = when (colorStandard) { MediaFormat.COLOR_STANDARD_BT709 -> 0.0722; MediaFormat.COLOR_STANDARD_BT2020 -> 0.0593; else -> if (rect.height() >= 720) 0.0722 else 0.114 }
        val kg = 1.0 - kr - kb
        val planes = image.planes
        val buffers = planes.map { it.buffer.duplicate() }
        fun value(plane: Int, x: Int, y: Int): Double {
            val p = planes[plane]; val b = buffers[plane]
            val at = b.position().toLong() + y.toLong() * p.rowStride + x.toLong() * p.pixelStride
            if (at < b.position() || at >= b.limit()) throw IOException("Decoder image is incomplete")
            return (b.get(at.toInt()).toInt() and 255).toDouble()
        }
        val pixels = IntArray(w * h)
        // Box average 2x2 when downscaling, preserving detail without HD allocations.
        for (row in 0 until h) for (col in 0 until w) {
            val x0 = rect.left + col * rect.width() / w
            val y0 = rect.top + row * rect.height() / h
            val x1 = rect.left + ((col + 1) * rect.width() / w - 1).coerceAtLeast(col * rect.width() / w)
            val y1 = rect.top + ((row + 1) * rect.height() / h - 1).coerceAtLeast(row * rect.height() / h)
            fun average(plane: Int, div: Int): Double =
                (value(plane, x0/div, y0/div) + value(plane, x1/div, y0/div) +
                    value(plane, x0/div, y1/div) + value(plane, x1/div, y1/div)) / 4.0
            val y = if (full) average(0, 1) else (average(0, 1) - 16.0) * 255.0 / 219.0
            val u = (average(1, 2) - 128.0) * if (full) 1.0 else 255.0 / 224.0
            val v = (average(2, 2) - 128.0) * if (full) 1.0 else 255.0 / 224.0
            val r = y + 2 * (1 - kr) * v
            val b = y + 2 * (1 - kb) * u
            val g = (y - kr * r - kb * b) / kg
            pixels[row * w + col] = Color.rgb(r.toInt().coerceIn(0, 255), g.toInt().coerceIn(0, 255), b.toInt().coerceIn(0, 255))
        }
        return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
    }
}
