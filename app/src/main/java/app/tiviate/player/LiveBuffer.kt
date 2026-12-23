package app.tiviate.player

import app.tiviate.data.record.Hls
import java.io.File
import java.io.IOException
import java.util.Locale
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/**
 * Rewind live TV (Settings → Playback, off by default; a Tevium idea): Tiviate itself takes the live stream into
 * short segments on the device and the player plays them as a live HLS list, so the seek bar reaches back
 * [windowMs] on any channel. A plain MPEG-TS stream is cut at its keyframes ([TsSegmenter]); an HLS one has its
 * segments copied as they come. It is the one connection to the provider, as before. Encrypted HLS isn't buffered.
 */
class LiveBuffer(private val dir: File, private val http: OkHttpClient, val windowMs: Long, private val shieldContext: android.content.Context? = null) {
    private class Segment(val sequence: Long, val file: File, val durationUs: Long, val discontinuity: Boolean)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private val segments = ArrayDeque<Segment>()
    private data class Pending(val file: File, val durationUs: Long, val receivedMs: Long, val discontinuity: Boolean)
    private val pending = ArrayDeque<Pending>()
    private var incomingSequence = 0L
    private var blockedBefore = false
    private var nextSequence = 0L
    private var droppedDiscontinuities = 0
    private var init: String? = null
    private var newConnection = false
    private var job: Job? = null
    @Volatile var shieldFailure: String? = null
        private set
    @Volatile var shieldStatus: String? = null
        private set

    /** Still taking the stream in (false once it stopped for good: the engine then starts it again). */
    @Volatile var alive = false
        private set

    /** Starts taking [url] in; the local list once [READY] segments are there, or null when it can't (the channel then plays as usual). */
    suspend fun start(url: String, userAgent: String, headers: Map<String, String>): String? {
        stop()
        shieldFailure = null
        shieldStatus = if (shieldContext != null) "Galileo Shield: preparing model" else null
        synchronized(lock) {
            segments.clear()
            pending.clear()
            incomingSequence = 0L
            blockedBefore = false
            nextSequence = 0
            droppedDiscontinuities = 0
            init = null
            newConnection = false
        }
        dir.deleteRecursively()
        if (!dir.mkdirs() || dir.usableSpace < MIN_FREE) {
            shieldFailure = "Insufficient private storage"
            return null
        }
        val ready = CompletableDeferred<Boolean>()
        alive = true
        job = scope.launch {
            try {
                if (shieldContext != null) {
                    GalileoShield.prepare(shieldContext)
                    shieldStatus = "Galileo Shield: analyzing and buffering (40 seconds minimum)"
                }
                fill(url, userAgent, headers) { if (synchronized(lock) { segments.size } >= READY) ready.complete(true) }
            } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
            catch (e: Exception) {
                // No provider URL, credentials or private cache paths in diagnostics.
                if (shieldContext != null) {
                    shieldFailure = when {
                        shieldStatus == "Galileo Shield: preparing model" -> "Protection model unavailable"
                        e is IllegalStateException -> "Frame analysis or protected buffer failed"
                        e is IOException -> "Stream read or format failed"
                        else -> "Protection pipeline failed"
                    }
                    app.tiviate.data.EventLog.problem("Shield", "${shieldFailure}: ${e.javaClass.simpleName}/${e.cause?.javaClass?.simpleName.orEmpty()}")
                }
            } finally {
                alive = false
                ready.complete(false)
            }
        }
        if (withTimeoutOrNull(if (shieldContext != null) 120_000L else START_TIMEOUT_MS) { ready.await() } != true) {
            if (shieldContext != null && shieldFailure == null) shieldFailure = "Protected stream did not become ready"
            stop()
            return null
        }
        return File(dir, PLAYLIST).toURI().toString()
    }

    /** Stops taking the stream in; [clear] also deletes what was kept. */
    fun stop() {
        job?.cancel()
        job = null
        alive = false
    }

    fun clear() {
        stop()
        dir.deleteRecursively()
    }

    private suspend fun fill(url: String, userAgent: String, headers: Map<String, String>, onAdded: () -> Unit) {
        val first = get(url, userAgent, headers)
        val source = first.body.source()
        source.request(16)
        val head = source.buffer.snapshot(minOf(16L, source.buffer.size).toInt()).utf8()
        val claimsHls = url.substringBefore('?').endsWith(".m3u8") || first.header("Content-Type").orEmpty().contains("mpegurl", ignoreCase = true)
        // Report #178: a ".m3u8" link that streams video (TS packets start with 'G', 0x47) isn't a list; read as one it
        // grew to 272 MB and ran out of memory. A list is also never read past 2 MB.
        val hls = Hls.isPlaylist(head) || (claimsHls && !head.startsWith("G"))
        if (hls) fillHls(url, first.use { playlistText(it) }, userAgent, headers, onAdded) else fillPlain(url, first, userAgent, headers, onAdded)
    }

    private fun playlistText(response: Response): String {
        val source = response.body.source()
        if (source.request(MAX_PLAYLIST_BYTES + 1)) throw java.io.IOException("Not a playlist: over 2 MB")
        return source.buffer.readUtf8()
    }

    private suspend fun fillPlain(url: String, first: Response, userAgent: String, headers: Map<String, String>, onAdded: () -> Unit) {
        var response: Response? = first
        var failures = 0
        val bytes = ByteArray(64 * 1024)
        while (true) {
            coroutineContext.ensureActive()
            val r = response ?: runCatching { get(url, userAgent, headers) }.getOrNull()
            response = null
            var got = 0L
            if (r != null) {
                // Each connection gets its own cutter: the stream's clock may start over, so the next segment says so.
                synchronized(lock) { newConnection = segments.isNotEmpty() }
                val segmenter = TsSegmenter(TARGET_US, requireKeyframes = shieldContext != null) { segment, us -> add("ts", us) { out -> segment.writeTo(out) }; onAdded() }
                try {
                    val input = r.body.byteStream()
                    while (true) {
                        coroutineContext.ensureActive()
                        val n = input.read(bytes)
                        if (n < 0) break
                        segmenter.write(bytes, 0, n)
                        got += n
                    }
                } catch (e: IOException) {
                    // Dropped: opened again below.
                } finally {
                    r.close()
                }
            }
            failures = if (got > WORKING_BYTES) 1 else failures + 1
            if (failures > MAX_FAILURES) throw IOException("The channel kept stopping")
            delay(RETRY_MS)
        }
    }

    private suspend fun fillHls(url: String, firstText: String, userAgent: String, headers: Map<String, String>, onAdded: () -> Unit) {
        var playlistUrl = url
        var text = firstText
        if (Hls.isMaster(text)) {
            // TOX3 reports (Go3 Sport HD): kept without its separate sound, the channel played silent with no language
            // to pick. Such a channel plays as usual, without Rewind.
            if (Hls.separateAudio(text)) throw IOException("Separate audio isn't kept")
            playlistUrl = Hls.bestVariant(text, url) ?: throw IOException("No variant")
            text = get(playlistUrl, userAgent, headers).use { it.body.string() }
        }
        var last = -1L
        var failures = 0
        while (true) {
            coroutineContext.ensureActive()
            val media = Hls.media(text, playlistUrl)
            if (media.encrypted) throw IOException("Encrypted streams aren't kept")
            if (shieldContext != null && media.init != null) throw IOException("Galileo Shield: fragmented MP4 not supported")
            media.init?.let { uri -> if (init == null) { File(dir, "init.mp4").writeBytes(get(uri, userAgent, headers).use { it.body.bytes() }); init = "init.mp4" } }
            for (s in media.segments) {
                if (s.sequence <= last) continue
                last = s.sequence
                // Stream the segment to its private file rather than retaining a second HD copy in RAM.
                get(s.uri, userAgent, headers).use { response ->
                    add(if (media.init != null) "m4s" else "ts", s.durationMs * 1000) { out ->
                        response.body.byteStream().use { input ->
                            val bytes = ByteArray(64 * 1024)
                            var written = 0L
                            while (true) {
                                if (!alive) throw kotlinx.coroutines.CancellationException("Buffer stopped")
                                val n = input.read(bytes)
                                if (n < 0) break
                                written += n
                                if (written > 32L * 1024 * 1024) throw IOException("Segment exceeds storage limit")
                                out.write(bytes, 0, n)
                            }
                            if (written == 0L) throw IOException("Empty segment")
                        }
                    }
                }
                onAdded()
            }
            if (media.ended) return
            delay((media.targetDurationMs / 2).coerceIn(1_000, 6_000))
            text = try {
                get(playlistUrl, userAgent, headers).use { it.body.string() }.also { failures = 0 }
            } catch (e: IOException) {
                if (++failures > MAX_FAILURES) throw e
                text
            }
        }
    }

    /** A new segment; the oldest go once the rest still fill the window (or while storage runs short); then the list. */
    private fun add(extension: String, durationUs: Long, write: (java.io.OutputStream) -> Unit) = synchronized(lock) {
        if (shieldContext != null) {
            if (!alive || dir.usableSpace < RESERVE || pending.size >= 250) throw IllegalStateException("Shield buffer unavailable")
            val file = File(dir, "pending_${incomingSequence++}.$extension")
            file.outputStream().use(write)
            val received = android.os.SystemClock.elapsedRealtime()
            val approved = try { GalileoShield.approve(shieldContext, file, durationUs) { if (!alive) throw kotlinx.coroutines.CancellationException("Shield stopped") } }
                catch (cancel: kotlinx.coroutines.CancellationException) { file.delete(); throw cancel }
                catch (e: Exception) { file.delete(); throw IllegalStateException("Shield analysis unavailable", e) }
            if (!alive) { file.delete(); throw IllegalStateException("Shield stopped") }
            if (approved) {
                pending.addLast(Pending(file, durationUs, received, newConnection || blockedBefore))
                blockedBefore = false
            } else {
                file.delete()
                blockedBefore = true
            }
            newConnection = false
            val now = android.os.SystemClock.elapsedRealtime()
            while (pending.isNotEmpty() && galileoMature(pending.first().receivedMs, now)) {
                val item = pending.removeFirst()
                val seq = nextSequence++
                val approvedFile = File(dir, "seg_$seq.ts")
                if (!item.file.renameTo(approvedFile)) throw IllegalStateException("Cannot publish analyzed segment")
                segments.addLast(Segment(seq, approvedFile, item.durationUs, item.discontinuity))
            }
            if (segments.isEmpty()) return@synchronized
        } else {
            val sequence = nextSequence++
            val file = File(dir, "seg_$sequence.$extension").apply { outputStream().use(write) }
            segments.addLast(Segment(sequence, file, durationUs, newConnection))
            newConnection = false
        }
        var total = segments.sumOf { it.durationUs }
        while (segments.size > READY && (total - segments.first().durationUs >= windowMs * 1000 || dir.usableSpace < RESERVE)) {
            val old = segments.removeFirst()
            total -= old.durationUs
            if (old.discontinuity) droppedDiscontinuities++
            old.file.delete()
        }
        writePlaylist()
    }

    private fun writePlaylist() {
        val target = maxOf(1, segments.maxOf { Math.ceil(it.durationUs / 1e6).toInt() })
        val text = buildString {
            append("#EXTM3U\n#EXT-X-VERSION:").append(if (init != null) 6 else 3).append('\n')
            append("#EXT-X-TARGETDURATION:").append(target).append('\n')
            append("#EXT-X-MEDIA-SEQUENCE:").append(segments.first().sequence).append('\n')
            append("#EXT-X-DISCONTINUITY-SEQUENCE:").append(droppedDiscontinuities).append('\n')
            init?.let { append("#EXT-X-MAP:URI=\"").append(it).append("\"\n") }
            for (s in segments) {
                if (s.discontinuity) append("#EXT-X-DISCONTINUITY\n")
                append(String.format(Locale.US, "#EXTINF:%.3f,\n", s.durationUs / 1e6)).append(s.file.name).append('\n')
            }
        }
        // Replaced whole, so the player never reads half a list.
        val tmp = File(dir, "$PLAYLIST.tmp").apply { writeText(text) }
        val list = File(dir, PLAYLIST)
        if (!tmp.renameTo(list)) { list.delete(); tmp.renameTo(list) }
    }

    private fun get(url: String, userAgent: String, headers: Map<String, String>): Response {
        val request = Request.Builder().url(url).header("User-Agent", userAgent).apply { headers.forEach { (k, v) -> header(k, v) } }.build()
        val response = http.newCall(request).execute()
        if (!response.isSuccessful) {
            response.close()
            throw IOException("HTTP ${response.code}")
        }
        return response
    }

    companion object {
        private const val MAX_PLAYLIST_BYTES = 2L * 1024 * 1024
        const val PLAYLIST = "live.m3u8"
        /** Segments before the player starts. */
        private const val READY = 2
        private const val TARGET_US = 2_000_000L
        private const val START_TIMEOUT_MS = 20_000L
        private const val MAX_FAILURES = 8
        private const val RETRY_MS = 3_000L
        private const val WORKING_BYTES = 1_000_000L
        /** Not started with less free; the oldest go early below [RESERVE]. */
        private const val MIN_FREE = 300L * 1024 * 1024
        private const val RESERVE = 200L * 1024 * 1024
    }
}
