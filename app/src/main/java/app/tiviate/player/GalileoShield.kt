package app.tiviate.player

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.media.MediaExtractor
import android.media.MediaMetadataRetriever
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.File
import java.io.IOException
import java.nio.FloatBuffer
import app.tiviate.BuildConfig

/**
 * Experimental local visual filter. No screenshot uploads. Missing model, unsupported
 * format or an invalid inference output is an error, never an approval.
 * Sampling is not a guarantee of detecting every unsafe frame.
 */
internal object GalileoShield {
    val enabled: Boolean get() = BuildConfig.GALILEO_SHIELD
    const val DELAY_MS = 40_000L
    const val WINDOW_MS = 120_000L
    private const val SIZE = 320
    private const val MAX_SEGMENT_US = 15_000_000L
    private fun prefs(context: Context) = context.getSharedPreferences("galileo_shield", Context.MODE_PRIVATE)
    fun strict(context: Context) = prefs(context).getBoolean("strict", true)
    fun setStrict(context: Context, settings: app.tiviate.data.AppSettings, pin: String, value: Boolean): Boolean {
        if (!app.tiviate.data.Parental.matches(settings, pin)) return false
        return prefs(context).edit().putBoolean("strict", value).commit()
    }
    // NudeNet v3 320n class order, see upstream nudenet/nudenet.py.
    private val blocked = intArrayOf(2, 3, 4, 6, 14)
    private val env by lazy { OrtEnvironment.getEnvironment() }
    private var session: OrtSession? = null

    @Synchronized fun prepare(context: Context): OrtSession = session ?: run {
            OrtSession.SessionOptions().use { options ->
                options.setIntraOpNumThreads(Runtime.getRuntime().availableProcessors().coerceIn(1, 4))
                env.createSession(GalileoModel.load(context), options).also { session = it }
            }
        }

    private val pixels = IntArray(SIZE * SIZE)
    private val rgb = FloatArray(SIZE * SIZE * 3)
    private val square by lazy { Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888) }
    private val paint by lazy { Paint(Paint.FILTER_BITMAP_FLAG) }

    @Synchronized private fun detect(context: Context, image: Bitmap): Boolean {
        val ort = prepare(context)
        run {
            val scale = SIZE.toFloat() / maxOf(image.width, image.height)
            val canvas = Canvas(square)
            canvas.drawColor(Color.BLACK)
            canvas.drawBitmap(image, null, Rect(0, 0, (image.width * scale).toInt().coerceAtLeast(1),
                (image.height * scale).toInt().coerceAtLeast(1)), paint)

            square.getPixels(pixels, 0, SIZE, 0, 0, SIZE, SIZE)
            for (i in pixels.indices) {
                rgb[i] = Color.red(pixels[i]) / 255f
                rgb[pixels.size + i] = Color.green(pixels[i]) / 255f
                rgb[2 * pixels.size + i] = Color.blue(pixels[i]) / 255f
            }
            OnnxTensor.createTensor(env, FloatBuffer.wrap(rgb), longArrayOf(1, 3, 320, 320)).use { tensor ->
                ort.run(mapOf(ort.inputNames.single() to tensor)).use { result ->
                    val batch = result[0].value as? Array<*> ?: throw IOException("Unexpected model output")
                    val channels = batch.singleOrNull() as? Array<*> ?: throw IOException("Unexpected batch")
                    if (channels.size != 22) throw IOException("Unexpected NudeNet class count")
                    val rows = channels.map { it as? FloatArray ?: throw IOException("Unexpected tensor") }
                    if (rows.any { it.size != 2100 || it.any { v -> !v.isFinite() } }) throw IOException("Invalid tensor")
                    val threshold = if (strict(context)) 0.25f else 0.35f
                    return blocked.any { klass -> rows[klass + 4].any { it >= threshold } }
                }
            }
        }
    }

    /** true only if every requested sample succeeded and none triggered the detector. */
    fun approve(context: Context, segment: File, durationUs: Long?, checkActive: () -> Unit = {}): Boolean {
        if (durationUs != null && (durationUs !in 1..MAX_SEGMENT_US || !segment.name.endsWith(".ts"))) throw IOException("Unsupported segment")
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(segment.absolutePath)
            val video = (0 until extractor.trackCount).filter {
                extractor.getTrackFormat(it).getString(android.media.MediaFormat.KEY_MIME)?.startsWith("video/") == true
            }
            if (video.size != 1) throw IOException("Expected one video track")
        } finally { extractor.release() }
        val retriever = MediaMetadataRetriever()
        val measured = try {
            retriever.setDataSource(segment.absolutePath)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                ?.times(1000) ?: throw IOException("Missing duration")
        } finally { retriever.release() }
        if (measured <= 0 || measured > 14_400_000_000L || (durationUs != null && kotlin.math.abs(measured - durationUs) > 500_000L)) throw IOException("Uncertain segment timing")
        // One continuous decode instead of seeking independently for every sample.
        // Use the longer known timeline so a truncated tail is never approved.
        return GalileoFrameDecoder.scan(segment, maxOf(measured, durationUs ?: 0L), checkActive) { frame ->
            detect(context, frame)
        }
    }
}

/** Monotonic deadline, independent of player seek position or provider clock. */
internal fun galileoMature(receivedMs: Long, nowMs: Long): Boolean =
    nowMs >= receivedMs && nowMs - receivedMs >= GalileoShield.DELAY_MS
