package app.tiviate.player

import android.content.Context
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/** Experimental progressive MP4 VOD: complete private download + scan, only wholly approved titles play. */
internal object GalileoVod {
    private const val MAX_BYTES = 1024L * 1024 * 1024
    private const val RESERVE = 256L * 1024 * 1024
    suspend fun prepare(context: Context, http: OkHttpClient, url: String, userAgent: String, headers: Map<String, String>): File =
        withContext(Dispatchers.IO) {
            val scope = this
            val dir = File(context.cacheDir, "shield-vod").apply { mkdirs() }
            if (dir.usableSpace < RESERVE) throw IOException("Insufficient private storage")
            val file = File.createTempFile("vod-", ".mp4", dir)
            var keep = false
            try {
                val req = Request.Builder().url(url).header("User-Agent", userAgent).apply {
                    headers.forEach { (key, value) -> header(key, value) }
                }.build()
                http.newCall(req).execute().use { response ->
                    if (!response.isSuccessful) throw IOException("Video download failed")
                    val body = response.body ?: throw IOException("Empty video")
                    val declared = body.contentLength()
                    if (declared > MAX_BYTES || (declared > 0 && declared + RESERVE > dir.usableSpace)) throw IOException("Video too large")
                    body.byteStream().use { input -> file.outputStream().use { out ->
                        val buffer = ByteArray(65536)
                        var total = 0L
                        while (true) { scope.ensureActive(); val n = input.read(buffer); if (n < 0) break
                            total += n
                            if (total > MAX_BYTES || dir.usableSpace < RESERVE) throw IOException("Video storage limit")
                            out.write(buffer, 0, n)
                        }
                        if (total == 0L || (declared >= 0 && declared != total)) throw IOException("Incomplete video")
                    } }
                }
                scope.ensureActive()
                if (!GalileoShield.approve(context, file, null) { scope.ensureActive() }) throw IOException("Title blocked by Galileo Shield")
                scope.ensureActive()
                keep = true
                file
            } finally { if (!keep) file.delete() }
        }
}
