package app.tiviate.core.xtream

import com.squareup.moshi.JsonReader
import okio.BufferedSource

/**
 * Streaming readers for Xtream Codes `player_api.php` responses. Panels disagree on whether
 * numbers are JSON numbers or strings, so every scalar is read leniently.
 */
object XtreamJson {

    fun account(src: BufferedSource): XtreamAccount {
        val r = xtreamReader(src)
        var account = XtreamAccount(null, null, null, null, authorized = false, allowedFormats = emptyList())
        if (r.peek() != JsonReader.Token.BEGIN_OBJECT) return account
        r.beginObject()
        var timezone: String? = null
        while (r.hasNext()) {
            when (r.nextName()) {
                "user_info" -> if (r.peek() == JsonReader.Token.BEGIN_OBJECT) account = readUserInfo(r) else r.skipValue()
                "server_info" -> if (r.peek() == JsonReader.Token.BEGIN_OBJECT) timezone = readTimezone(r) else r.skipValue()
                else -> r.skipValue()
            }
        }
        r.endObject()
        return account.copy(timezone = timezone)
    }

    private fun readTimezone(r: JsonReader): String? {
        var zone: String? = null
        r.beginObject()
        while (r.hasNext()) if (r.nextName() == "timezone") zone = scalar(r)?.takeIf { it.isNotBlank() } else r.skipValue()
        r.endObject()
        return zone
    }

    private fun readUserInfo(r: JsonReader): XtreamAccount {
        var auth = false
        var status: String? = null
        var exp: Long? = null
        var max: Int? = null
        var active: Int? = null
        var formats = emptyList<String>()
        r.beginObject()
        while (r.hasNext()) {
            when (r.nextName()) {
                "auth" -> auth = scalar(r).let { it == "1" || it.equals("true", ignoreCase = true) }
                "status" -> status = scalar(r)
                "exp_date" -> exp = scalar(r)?.toLongValue()?.takeIf { it > 0 }?.times(1_000L)
                "max_connections" -> max = scalar(r)?.toLongValue()?.toInt()
                "active_cons" -> active = scalar(r)?.toLongValue()?.toInt()
                "allowed_output_formats" -> formats = stringArray(r)
                else -> r.skipValue()
            }
        }
        r.endObject()
        return XtreamAccount(status, exp, max, active, auth, formats)
    }

    fun categories(src: BufferedSource): List<XtreamCategory> {
        val r = xtreamReader(src)
        val out = ArrayList<XtreamCategory>()
        if (r.peek() != JsonReader.Token.BEGIN_ARRAY) throw java.io.IOException("Invalid Xtream category response / استجابة تصنيفات غير صالحة")
        r.beginArray()
        while (r.hasNext()) {
            if (r.peek() != JsonReader.Token.BEGIN_OBJECT) { r.skipValue(); continue }
            var id: String? = null
            var name: String? = null
            r.beginObject()
            while (r.hasNext()) {
                when (r.nextName()) {
                    "category_id" -> id = scalar(r)
                    "category_name" -> name = scalar(r)
                    else -> r.skipValue()
                }
            }
            r.endObject()
            if (!id.isNullOrBlank() && !name.isNullOrBlank()) out += XtreamCategory(id, name.trim())
        }
        r.endArray()
        return out
    }

    /** Emits each valid live stream; returns how many were emitted. Malformed items are skipped. */
    fun liveStreams(src: BufferedSource, onStream: (XtreamLiveStream) -> Unit): Int {
        val r = xtreamReader(src)
        if (r.peek() != JsonReader.Token.BEGIN_ARRAY) return 0
        var count = 0
        r.beginArray()
        while (r.hasNext()) {
            if (r.peek() != JsonReader.Token.BEGIN_OBJECT) { r.skipValue(); continue }
            var id: Long? = null
            var num: Int? = null
            var name: String? = null
            var icon: String? = null
            var epg: String? = null
            var cat: String? = null
            var cats = emptyList<String>()
            var archive = false
            var archiveDays: Int? = null
            r.beginObject()
            while (r.hasNext()) {
                when (r.nextName()) {
                    "stream_id" -> id = scalar(r)?.toLongValue()
                    "num" -> num = scalar(r)?.toLongValue()?.toInt()
                    "name" -> name = scalar(r)?.trim()
                    "stream_icon" -> icon = scalar(r)?.trim()?.ifEmpty { null }
                    "epg_channel_id" -> epg = scalar(r)?.trim()?.ifEmpty { null }
                    "category_id" -> cat = scalar(r)?.ifEmpty { null }
                    "category_ids" -> cats = idList(r)
                    "tv_archive" -> archive = scalar(r).let { it == "1" || it.equals("true", ignoreCase = true) }
                    "tv_archive_duration" -> archiveDays = scalar(r)?.toLongValue()?.toInt()
                    else -> r.skipValue()
                }
            }
            r.endObject()
            val streamId = id ?: continue
            // Newer panels list every group of a stream in category_ids; some leave category_id empty then.
            val primary = cat ?: cats.firstOrNull()
            val others = cats.filter { it != primary }.distinct()
            onStream(XtreamLiveStream(streamId, num, name?.ifEmpty { null } ?: "Channel $streamId", icon, epg, primary, archive, archiveDays, others))
            count++
        }
        r.endArray()
        return count
    }

    /** Reads any scalar as a string; objects/arrays are skipped and read as null. */
    private fun scalar(r: JsonReader): String? = when (r.peek()) {
        JsonReader.Token.STRING, JsonReader.Token.NUMBER -> r.nextString()
        JsonReader.Token.BOOLEAN -> r.nextBoolean().toString()
        JsonReader.Token.NULL -> r.nextNull<Unit>().let { null }
        else -> { r.skipValue(); null }
    }

    /** A list of ids: a JSON array, or text such as "[1,7]" or "1,7" (panels send all three). */
    private fun idList(r: JsonReader): List<String> {
        val raw = if (r.peek() == JsonReader.Token.BEGIN_ARRAY) stringArray(r) else scalar(r)?.trim('[', ']', ' ')?.split(',').orEmpty()
        return raw.map { it.trim().trim('"').trim() }.filter { it.isNotEmpty() }
    }

    private fun stringArray(r: JsonReader): List<String> {
        if (r.peek() != JsonReader.Token.BEGIN_ARRAY) { r.skipValue(); return emptyList() }
        val out = ArrayList<String>()
        r.beginArray()
        while (r.hasNext()) scalar(r)?.let { out += it }
        r.endArray()
        return out
    }

    private fun String.toLongValue(): Long? = trim().toLongOrNull() ?: trim().toDoubleOrNull()?.toLong()
}
