package app.tiviate.player

import java.io.ByteArrayOutputStream

/**
 * Cuts a live MPEG-TS stream into HLS segments (Rewind live TV, 0.7.4): at a keyframe of the video (the first stream
 * when there is no video) once [targetUs] have passed, with the time its PTS say. Each segment starts with the
 * stream's PAT and PMT, so it plays on its own after a seek. Packets before the first keyframe are dropped.
 */
class TsSegmenter(
    private val targetUs: Long = 2_000_000,
    /** Past this a segment ends at the next picture, keyframe or not; at twice this with nowhere to cut, it is dropped. */
    private val maxBytes: Int = 16 * 1024 * 1024,
    private val requireKeyframes: Boolean = false,
    /** A finished segment, written straight from its buffer (report 297: a copy of it ran a Fire TV out of memory). */
    private val onSegment: (segment: ByteArrayOutputStream, durationUs: Long) -> Unit,
) {
    private val packet = ByteArray(PACKET)
    private var filled = 0
    private var pat: ByteArray? = null
    private var pmt: ByteArray? = null
    private var pmtPid = -1
    private var mainPid = -1
    private var mainType = -1
    private var current: ByteArrayOutputStream? = null
    private var startPts = -1L
    /** Seen at least once: then only keyframes start a segment. */
    private var keyframes = false

    fun write(data: ByteArray, offset: Int, length: Int) {
        var at = offset
        val end = offset + length
        while (at < end) {
            if (filled == 0) {
                // Find the next sync byte (a stream joined mid-packet, or a lost byte).
                while (at < end && data[at] != SYNC) at++
                if (at == end) return
            }
            val n = minOf(PACKET - filled, end - at)
            System.arraycopy(data, at, packet, filled, n)
            filled += n
            at += n
            if (filled == PACKET) {
                filled = 0
                packet(packet)
            }
        }
    }

    private fun packet(p: ByteArray) {
        val pid = ((p[1].toInt() and 0x1F) shl 8) or (p[2].toInt() and 0xFF)
        val start = p[1].toInt() and 0x40 != 0
        val adaptation = (p[3].toInt() shr 4) and 0x3
        val payload = if (adaptation and 2 != 0) 5 + (p[4].toInt() and 0xFF) else 4
        // A table is kept only when it fits its packet: broken ones pointed past the 188 bytes (crash reports, 0.8.0).
        if (payload < PACKET) when {
            pid == 0 && start -> if (readPat(p, payload)) pat = p.copyOf()
            pid == pmtPid && start -> if (readPmt(p, payload)) pmt = p.copyOf()
            pid == mainPid && start && payload + 14 <= PACKET -> pts(p, payload)?.let { pts ->
                val keyframe = (adaptation and 2 != 0 && (p[4].toInt() and 0xFF) > 0 && p[5].toInt() and 0x40 != 0) || (requireKeyframes && isIdr(p, payload))
                if (keyframe) keyframes = true
                // A channel that stops marking keyframes (or whose clock stalls) grew one segment until the box ran out
                // of memory (crash reports, 0.9.7, Fire TV): past maxBytes any picture start ends it.
                val tooBig = (current?.size() ?: 0) >= maxBytes
                if (requireKeyframes) {
                    // Only independently decodable segments may enter the protected analyzer.
                    // Never publish a forced non-keyframe cut.
                    if (tooBig && !keyframe) { current = null; startPts = -1L }
                    if (keyframe) cutAt(pts, force = false)
                } else if (keyframe || !keyframes || tooBig) cutAt(pts, force = tooBig)
            }
        }
        val segment = current ?: return
        if (segment.size() >= 2 * maxBytes) current = null else segment.write(p, 0, PACKET) // no picture start to cut at
    }

    /** A segment may start here: the one being filled ends when it is long enough. */
    private fun cutAt(pts: Long, force: Boolean = false) {
        val tables = listOfNotNull(pat, pmt)
        if (tables.size < 2) return
        val segment = current
        if (segment != null) {
            val elapsedUs = ((pts - startPts) and PTS_MASK) * 100 / 9
            if (elapsedUs < targetUs && !force) return
            // A stalled or jumping clock says nothing useful about a forced cut's length.
            onSegment(segment, if (force && elapsedUs !in 1..MAX_SEGMENT_US) targetUs else elapsedUs)
        }
        current = ByteArrayOutputStream().also { out -> tables.forEach { out.write(it, 0, PACKET) } }
        startPts = pts
    }

    /** Finds the PMT's pid; false when the table doesn't fit its packet. */
    private fun readPat(p: ByteArray, payload: Int): Boolean {
        val section = payload + 1 + (p[payload].toInt() and 0xFF) // after the pointer field
        if (section + 8 > PACKET) return false
        var at = section + 8
        val end = minOf(section + 3 + (((p[section + 1].toInt() and 0x0F) shl 8) or (p[section + 2].toInt() and 0xFF)) - 4, PACKET - 4)
        while (at + 4 <= end) {
            val program = ((p[at].toInt() and 0xFF) shl 8) or (p[at + 1].toInt() and 0xFF)
            if (program != 0) { pmtPid = ((p[at + 2].toInt() and 0x1F) shl 8) or (p[at + 3].toInt() and 0xFF); return true }
            at += 4
        }
        return true
    }

    /** Finds the main (video) stream's pid; false when the table doesn't fit its packet. */
    private fun readPmt(p: ByteArray, payload: Int): Boolean {
        val section = payload + 1 + (p[payload].toInt() and 0xFF)
        if (section + 12 > PACKET) return false
        val end = minOf(section + 3 + (((p[section + 1].toInt() and 0x0F) shl 8) or (p[section + 2].toInt() and 0xFF)) - 4, PACKET)
        var at = section + 12 + (((p[section + 10].toInt() and 0x0F) shl 8) or (p[section + 11].toInt() and 0xFF))
        var first = -1
        while (at + 5 <= end) {
            val type = p[at].toInt() and 0xFF
            val pid = ((p[at + 1].toInt() and 0x1F) shl 8) or (p[at + 2].toInt() and 0xFF)
            if (first < 0) first = pid
            if (type in VIDEO_TYPES) { mainPid = pid; mainType = type; return true }
            at += 5 + (((p[at + 3].toInt() and 0x0F) shl 8) or (p[at + 4].toInt() and 0xFF))
        }
        mainPid = first
        return true
    }

    // Some TS panels omit the random-access indicator. Only accept a visible IDR NAL
    // at a PES boundary; a non-IDR intra picture is not sufficient for protected cuts.
    private fun isIdr(p: ByteArray, payload: Int): Boolean {
        if (mainType != 0x1B && mainType != 0x24 || payload + 9 >= PACKET) return false
        val start = payload + 9 + (p[payload + 8].toInt() and 0xFF)
        for (i in start until PACKET - 3) {
            if (p[i].toInt() != 0 || p[i + 1].toInt() != 0 || p[i + 2].toInt() != 1) continue
            val nal = p[i + 3].toInt() and 255
            if (mainType == 0x1B && nal and 31 == 5) return true
            if (mainType == 0x24 && ((nal shr 1) and 63) in 19..20) return true
        }
        return false
    }

    /** The PES header's PTS (90 kHz), or null. */
    private fun pts(p: ByteArray, at: Int): Long? {
        if (p[at].toInt() != 0 || p[at + 1].toInt() != 0 || p[at + 2].toInt() != 1 || p[at + 7].toInt() and 0x80 == 0) return null
        val b = (at + 9 until at + 14).map { p[it].toLong() and 0xFF }
        return ((b[0] shr 1) and 0x07 shl 30) or (b[1] shl 22) or ((b[2] shr 1) shl 15) or (b[3] shl 7) or (b[4] shr 1)
    }

    private companion object {
        const val PACKET = 188
        const val SYNC = 0x47.toByte()
        const val PTS_MASK = (1L shl 33) - 1
        const val MAX_SEGMENT_US = 60_000_000L
        /** MPEG-1/2, MPEG-4 part 2, H.264, H.265, AVS2/3. */
        val VIDEO_TYPES = setOf(0x01, 0x02, 0x10, 0x1B, 0x24, 0x42, 0xD2)
    }
}
