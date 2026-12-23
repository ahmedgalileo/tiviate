package app.tiviate.player

import android.content.Context
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Call

/** Progressive file VOD: complete private download + scan, only wholly approved titles play. */
internal fun shieldVodExtension(url: String): String? {
    val path = url.toHttpUrlOrNull()?.pathSegments?.lastOrNull() ?: return null
    val suffix = path.substringAfterLast('.', "").lowercase(java.util.Locale.ROOT)
    return when (suffix) {
        "mp4", "m4v", "mkv", "webm", "ts", "mov", "avi", "mpg", "mpeg" -> suffix
        "" -> "video" // Content is still checked by the platform extractor and decoder.
        else -> null
    }
}
internal object GalileoVod {
    private const val MAX_BYTES = 4L * 1024 * 1024 * 1024
    private const val RESERVE = 256L * 1024 * 1024
    suspend fun prepare(context: Context, http: OkHttpClient, url: String, userAgent: String, headers: Map<String, String>, onCall: (Call) -> Unit = {}, status: (String) -> Unit = {}): File =
        withContext(Dispatchers.IO) {
            val scope = this
            val dir = File(context.cacheDir, "shield-vod").apply { mkdirs() }
            if (dir.usableSpace < RESERVE) throw IOException("Insufficient private storage")
            val extension = shieldVodExtension(url) ?: throw IOException("Unsupported video container")
            val file = File.createTempFile("vod-", ".$extension", dir)
            var keep = false
            try {
                GalileoShield.prepare(context)
                status("Galileo Shield: downloading video")
                val client = http.protectedStreamClient()
                val response = try { client.openProtectedStream(url, userAgent, headers, onCall) }
                    catch (e: IOException) {
                        scope.ensureActive()
                        if (!canRetryProtectedConnection(e)) throw e
                        client.openProtectedStream(url, userAgent, headers, onCall)
                    }
                response.use {
                    val body = it.body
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
                status("Galileo Shield: scanning full video")
                if (!GalileoShield.approve(context, file, null) { scope.ensureActive() }) throw ShieldTransportException("VOD blocked by protection")
                scope.ensureActive()
                keep = true
                file
            } finally { if (!keep) file.delete() }
        }
}
