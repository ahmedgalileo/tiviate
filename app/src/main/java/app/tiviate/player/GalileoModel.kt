package app.tiviate.player
import android.content.Context
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.zip.ZipFile
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/** Official PyPI distribution, verified on-device. No Python execution, no video upload. */
internal object GalileoModel {
    private const val URL = "https://files.pythonhosted.org/packages/1c/ee/1aa02d44ba958cc77e16ff1e41a0aac5e721037db7bf62b9c9d124917f87/nudenet-3.4.2-py3-none-any.whl"
    private const val SHA256 = "5937dbd84e5d8e5de038f08ffea5a1bb50a08475776bf2b4795914ce0eaf0331"
    private const val LIMIT = 16L * 1024 * 1024
    private fun verified(file: File): Boolean {
        if (!file.isFile || file.length() !in 1..LIMIT) return false
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { stream ->
            val buf = ByteArray(65536)
            while (true) { val n = stream.read(buf); if (n < 0) break; digest.update(buf, 0, n) }
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) } == SHA256
    }
    @Synchronized fun load(context: Context): ByteArray {
        val dir = File(context.noBackupFilesDir, "galileo-model").apply { mkdirs() }
        val cached = File(dir, "nudenet-3.4.2.whl")
        if (!verified(cached)) {
            val temp = File(dir, "download.tmp")
            temp.delete()
            val http = OkHttpClient.Builder().followRedirects(false).callTimeout(90, TimeUnit.SECONDS).build()
            try {
                http.newCall(Request.Builder().url(URL).build()).execute().use { response ->
                    if (!response.isSuccessful) throw IOException("Model download failed: HTTP ${response.code}")
                    val body = response.body ?: throw IOException("Empty model package")
                    body.byteStream().use { input -> temp.outputStream().use { output ->
                        val buffer = ByteArray(65536)
                        var total = 0L
                        while (true) { val n = input.read(buffer); if (n < 0) break; total += n
                            if (total > LIMIT) throw IOException("Model package too large")
                            output.write(buffer, 0, n)
                        }
                    } }
                }
                if (!verified(temp)) throw IOException("Model checksum mismatch")
                cached.delete()
                if (!temp.renameTo(cached)) throw IOException("Cannot store verified model")
            } finally { temp.delete() }
        }
        ZipFile(cached).use { zip ->
            val entry = zip.getEntry("nudenet/320n.onnx") ?: throw IOException("Expected model missing")
            if (entry.isDirectory || entry.size !in 1..LIMIT) throw IOException("Invalid model size")
            return zip.getInputStream(entry).use { it.readBytes() }
        }
    }
}
