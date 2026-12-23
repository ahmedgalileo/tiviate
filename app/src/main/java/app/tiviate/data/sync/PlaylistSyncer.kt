package app.tiviate.data.sync

import app.tiviate.core.m3u.M3uParser
import app.tiviate.core.match.NameEditor
import app.tiviate.core.match.StableKeyAssigner
import app.tiviate.core.xtream.XtreamCredentials
import app.tiviate.core.xtream.XtreamJson
import app.tiviate.core.xtream.XtreamUrls
import app.tiviate.data.db.ChannelEntity
import app.tiviate.data.db.PlaylistEntity
import app.tiviate.data.db.PlaylistType
import app.tiviate.data.db.TiviateDatabase
import java.io.InputStream
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okio.buffer
import okio.source

data class PlaylistSyncResult(val channels: Int, val skipped: Int, val detectedEpgUrl: String?, val serverTimezone: String? = null)

/**
 * Downloads and parses a playlist straight into the database in batches. Rows are stamped with
 * this sync's time; rows from earlier syncs are deleted only after the whole playlist was read,
 * so a failed sync never empties the channel list.
 */
class PlaylistSyncer(
    private val db: TiviateDatabase,
    private val http: OkHttpClient,
    private val openLocal: (String) -> InputStream,
    private val clock: () -> Long = System::currentTimeMillis,
    /** "Don't load hidden groups" (Settings): their channels aren't stored, so they get no guide either. */
    private val skipHiddenGroups: suspend () -> Boolean = { false },
    /** "Give a channel's repeats one number" (Settings): off by default, so learned numbers never move. */
    private val oneNumberForRepeats: suspend () -> Boolean = { false },
    /** "Tidier channel names" (Settings, off by default): plain letters, and separator rows hidden as they arrive. */
    private val plainNames: suspend () -> Boolean = { false },
    /** "Match guides more loosely" (Settings, off by default). */
    private val looseGuideMatch: suspend () -> Boolean = { false },
    private val guideIdOnly: suspend () -> Boolean = { false },
    private val stalker: app.tiviate.data.stalker.StalkerPortal = app.tiviate.data.stalker.StalkerPortal(http),
) {

    /**
     * Playlists and Xtream channel lists are one big download, and panels often build them before sending a byte:
     * the shared client's 20 s read timeout cut them off ("Playlist download failed: timeout"). Same pool, longer waits.
     */
    private val slowHttp: OkHttpClient = http.newBuilder()
        .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
        .readTimeout(90, java.util.concurrent.TimeUnit.SECONDS)
        .build()

    private val xtreamHttp = http.xtreamMetadataClient()

    suspend fun sync(playlistId: Long, onProgress: (Int) -> Unit = {}): PlaylistSyncResult = withContext(Dispatchers.IO) {
        val playlist = db.playlists().get(playlistId) ?: throw SyncException("Playlist not found")
        val stamp = clock()
        // What to load: Live TV off (a films-only account) keeps no channels and asks for none.
        if (!playlist.loadLive) {
            db.channels().deleteAll(playlist.id)
            db.playlists().markSynced(playlist.id, stamp, null)
            return@withContext PlaylistSyncResult(0, 0, null)
        }
        try {
            val writer = ChannelWriter(playlist.id, stamp, onProgress)
            val keepOneNumber = oneNumberForRepeats()
            val prefixes = NameEditor.parse(playlist.namePrefixes)
            val suffixes = NameEditor.parse(playlist.nameSuffixes)
            val plain = plainNames()
            writer.cleanName = { NameEditor.clean(it, prefixes, suffixes, plain) }
            writer.hideSeparators = plain
            if (skipHiddenGroups()) writer.skipGroups = db.organise().hiddenGroupNames(playlist.id).toHashSet()
            val result = when (playlist.type) {
                PlaylistType.M3U_URL -> syncM3uUrl(playlist, writer, keepOneNumber)
                PlaylistType.M3U_FILE -> openLocal(requireNotNull(playlist.url)).use { syncM3u(it, writer, keepOneNumber) }
                PlaylistType.XTREAM -> syncXtream(playlist, writer)
                PlaylistType.STALKER -> syncStalker(playlist, writer)
            }
            writer.flush()
            // Deleted while it loaded (GitHub #90: Delete no longer waits for a load that hangs): leave nothing behind.
            if (db.playlists().get(playlist.id) == null) {
                db.channels().deleteAll(playlist.id)
                throw SyncException("Playlist not found")
            }
            // An empty answer (expired account page, provider hiccup) must not wipe the viewer's channels
            // and everything set up on them: keep what is stored and report it.
            if (writer.count == 0) throw SyncException("The provider sent no channels. Your channels were kept; try again later.")
            db.channels().deleteStale(playlist.id, keepStamp = stamp)
            db.playlists().markSynced(playlist.id, stamp, result.detectedEpgUrl)
            result.serverTimezone?.let { db.playlists().setServerTimezone(playlist.id, it) }
            EpgLinker(db, clock, looseGuideMatch(), guideIdOnly()).relink(playlist.id)
            result
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val error = e as? SyncException ?: SyncException(e.message ?: e.javaClass.simpleName, e)
            db.playlists().setError(playlist.id, error.message)
            throw error
        }
    }

    /**
     * An M3U link. A panel's get.php link that times out or is refused (many panels answer get.php with a made-up status
     * such as HTTP 884, or take longer than any read timeout to build a big list) loads the same channels through the
     * panel's JSON API (player_api.php) with the login in the link: TiviMate and other players do the same.
     */
    private fun syncM3uUrl(p: PlaylistEntity, writer: ChannelWriter, keepOneNumber: Boolean): PlaylistSyncResult {
        val url = requireNotNull(p.url)
        val panel = app.tiviate.core.xtream.xtreamCredentialsFromM3uUrl(url)
        return try {
            slowHttp.getOrThrow(url, p.userAgent, "Playlist").use { syncM3u(it.body.byteStream(), writer, keepOneNumber) }
                // An error page instead of a list (blocked get.php): the API may still answer.
                .also { if (writer.count == 0 && panel != null) throw SyncException("Playlist download failed: no channels in the answer") }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (panel == null) throw e
            // A note, not a problem report: the provider's link failed and Tiviate carried on (report 312 was noise).
            app.tiviate.data.EventLog.note("Sync", "${p.name}: the M3U link failed (${e.message}); loading through the panel's API")
            try {
                // Keys as the M3U gives them, so favourites, numbers and hidden channels stay on their channels.
                syncXtream(p, writer.restart(), panel, m3uKeys = true)
            } catch (api: CancellationException) {
                throw api
            } catch (api: Exception) {
                throw SyncException("${e.message}. The panel's API failed too: ${api.message}", e)
            }
        }
    }

    private fun syncM3u(input: InputStream, writer: ChannelWriter, keepOneNumber: Boolean): PlaylistSyncResult {
        val keys = StableKeyAssigner()
        var epgUrl: String? = null
        // With the setting on, a channel listed several times (multi-source) keeps one number — its
        // repeats are its extra links, not extra channels. Off by default: learned numbers stay put.
        var autoNumber = 0
        val numbers = HashMap<String, Int>()
        val stats = M3uParser.parse(
            input.source().buffer(),
            onHeader = { header -> if (epgUrl == null) epgUrl = header.epgUrls.joinToString(",").ifEmpty { null } },
        ) { e ->
            val position = writer.count + 1
            val key = keys.keyFor(null, e.tvgId, e.name, e.groupTitle)
            writer.add(
                ChannelEntity(
                    playlistId = writer.playlistId,
                    stableKey = key,
                    number = e.tvgChno ?: (if (keepOneNumber) numbers.getOrPut(key.replace(REPEAT_SUFFIX, "")) { ++autoNumber } else position),
                    name = e.name,
                    groupName = e.groupTitle,
                    logoUrl = e.tvgLogo,
                    streamUrl = e.url,
                    tvgId = e.tvgId,
                    tvgName = e.tvgName,
                    userAgent = e.userAgent,
                    referrer = e.referrer,
                    headers = app.tiviate.core.m3u.StoredHeaders.encode(e.headers),
                    epgRef = null,
                    logoFallback = null,
                    catchupDays = e.catchupDays,
                    catchupType = e.catchup,
                    catchupSource = e.catchupSource,
                    drmScheme = e.drmScheme,
                    drmLicense = e.drmLicense,
                    manifestType = e.manifestType,
                    sortIndex = position,
                    syncStamp = writer.stamp,
                ),
            )
        }
        return PlaylistSyncResult(stats.entries, stats.skipped, epgUrl)
    }

    private fun syncXtream(
        p: PlaylistEntity,
        writer: ChannelWriter,
        login: XtreamCredentials? = null,
        m3uKeys: Boolean = false,
    ): PlaylistSyncResult {
        val main = login?.server?.let(XtreamUrls::normalizeServer) ?: XtreamUrls.normalizeServer(requireNotNull(p.xtreamServer))
        var creds = login?.copy(server = main) ?: XtreamCredentials(main, requireNotNull(p.xtreamUser), requireNotNull(p.xtreamPass))
        fun account(c: XtreamCredentials) = xtreamHttp.getXtreamOrThrow(XtreamUrls.api(c), p.userAgent, "Account").use { XtreamJson.account(it.body.source()) }
        val account = try {
            account(creds)
        } catch (e: SyncException) {
            // Backup addresses belong to Xtream accounts; an M3U link has none to move to.
            if (login != null) throw e
            // The server doesn't answer: the provider's other addresses. The one that answers becomes the
            // server, so live TV, films and the guide all use it; the old one waits as a backup for next time.
            val backups = app.tiviate.core.xtream.XtreamServers.parse(p.xtreamBackupServers).filter { it != main }
            // Try the same host on standard HTTPS after an HTTP transport failure.
            // Never downgrade HTTPS or guess custom ports.
            val uri = runCatching { java.net.URI(main) }.getOrNull() ?: throw e
            val upgrade = if ((e.cause as? java.io.IOException)?.isXtreamConnectionFailure() == true &&
                uri.scheme == "http" && (uri.port == -1 || uri.port == 80) && uri.host != null)
                "https://${uri.host}" else null
            val candidates = (listOfNotNull(upgrade) + backups).distinct()
                .filter { uri.scheme != "https" || it.startsWith("https://", ignoreCase = true) }
            val (alt, found) = candidates.firstNotNullOfOrNull { b ->
                runCatching { account(creds.copy(server = b)) }.getOrNull()?.takeIf { it.authorized }?.let { b to it }
            } ?: throw e
            creds = creds.copy(server = alt)
            db.playlists().moveServerBlocking(p.id, alt, (listOf(main) + backups.filter { it != alt }).joinToString(", "))
            app.tiviate.data.EventLog.note("Sync", "${p.name}: the server didn't answer (${e.message}); ${java.net.URI(alt).host} did, and is the server now")
            found
        }
        if (!account.authorized) throw SyncException("Xtream login failed — check the server, username and password")
        val ext = XtreamUrls.preferredExtension(account.allowedFormats, p.preferHls)

        // If a fresh account's category endpoint is down, recover group names from
        // its authenticated M3U instead. Keep existing grouped channels untouched;
        // never replace their group identities with approximate ones.
        var fallbackGroups = emptyMap<Long, String>()
        val categoryList = try {
            xtreamHttp.getXtreamOrThrow(XtreamUrls.api(creds, "get_live_categories"), p.userAgent, "Categories")
                .use { XtreamJson.categories(it.body.source()) }
        } catch (cancel: CancellationException) { throw cancel }
        catch (err: Exception) {
            if (login != null || db.channels().hasGroupsBlocking(p.id)) throw err
            fallbackGroups = try { m3uGroupNames(creds, ext, p.userAgent) }
                catch (cancel: CancellationException) { throw cancel }
                catch (_: Exception) { throw err }
            if (fallbackGroups.isEmpty()) throw err
            app.tiviate.data.EventLog.note("Sync", "Live category endpoint unavailable; using authenticated M3U group names")
            emptyList()
        }
        // No groups this time although the playlist had them: a provider error page, not a real change.
        // Going on would strip every channel of its group (and bring back channels of hidden groups).
        if (categoryList.isEmpty() && db.channels().hasGroupsBlocking(p.id)) {
            throw SyncException("The provider didn't send its groups. Your channels were kept; try again later.")
        }
        val categories = categoryList.associate { it.id to it.name }
        // A stream's id written another way finds its category by the one spelling, but only when no category has
        // the id exactly as written: "07" and "7" can be two different categories, and then each keeps its own.
        val byForm = HashMap<String, String>().apply { categoryList.forEach { putIfAbsent(categoryKey(it.id), it.id) } }
        fun categoryOf(id: String) = if (id in categories) id else byForm[categoryKey(id)]
        // Groups show in the provider's category order (not where their first channel happens to be):
        // each category gets a band of sort positions, and channels keep the provider's order inside it.
        val rank = HashMap<String, Int>().apply { categoryList.forEach { putIfAbsent(it.id, size) } }
        val band = Int.MAX_VALUE.toLong() / (categoryList.size + 2)

        val keys = StableKeyAssigner()
        // Where each stream already shows, as one number per stream and group (lists run to 100,000 streams).
        val groupNumber = HashMap<String, Long>().apply { categories.values.forEach { putIfAbsent(it, size.toLong()) } }
        fun place(streamId: Long, group: String) = streamId * 1_048_576 + groupNumber.getOrPut(group) { groupNumber.size.toLong() }
        val placed = HashSet<Long>()
        val placedByIds = HashSet<Long>()
        var loaded = 0
        // The whole channel list in one answer: big accounts take a while to send it.
        val count = xtreamHttp.getXtreamOrThrow(XtreamUrls.api(creds, "get_live_streams"), p.userAgent, "Channels").use { response ->
            XtreamJson.liveStreams(response.body.source()) { s ->
                // provider "num" values often repeat; list order keeps number entry unambiguous. A channel listed in
                // several groups has one number: its rows are one channel, and later channels keep their numbers.
                val position = loaded + 1
                val before = writer.count
                fun row(key: String, categoryId: String?, group: String?) = ChannelEntity(
                    playlistId = writer.playlistId,
                    stableKey = key,
                    number = position,
                    name = s.name,
                    groupName = group,
                    logoUrl = s.icon,
                    streamUrl = XtreamUrls.live(creds, s.streamId, ext),
                    tvgId = s.epgChannelId,
                    tvgName = null,
                    userAgent = null,
                    referrer = null,
                    epgRef = null,
                    logoFallback = null,
                    catchupDays = if (s.tvArchive) s.tvArchiveDays else null,
                    catchupType = if (s.tvArchive) "xc" else null,
                    sortIndex = (if (fallbackGroups.isNotEmpty()) position.toLong() else (categoryId?.let(rank::get) ?: categoryList.size) * band + position)
                        .coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
                    syncStamp = writer.stamp,
                )
                // Newer panels put a stream in several groups (category_ids). Its first known group keeps the key it
                // always had ("x:<id>"), so favourites and history stay attached; each other group gets a row of its own
                // ("x:<id>@<category>", not a "#k" repeat, so "Play a channel's repeats as its sources" keeps it in that group).
                val ids = (listOfNotNull(s.categoryId) + s.otherCategoryIds).map { categoryOf(it) ?: it }
                val primary = ids.firstOrNull { it in categories } ?: s.categoryId
                val group = primary?.let(categories::get) ?: fallbackGroups[s.streamId]
                if (fallbackGroups.isNotEmpty() && group == null) return@liveStreams // never expose a channel with unknown recovered group
                // Some panels also list the stream once per group as separate items: a group category_ids already
                // gave it is not added again, but a plain repeat in the same group still is (it gets "#k" as before).
                val primarySlot = group?.let { place(s.streamId, it) }
                if (primarySlot == null || primarySlot !in placedByIds) {
                    writer.add(row(keys.keyFor(if (m3uKeys) null else s.streamId, s.epgChannelId, s.name, group), primary, group))
                    primarySlot?.let(placed::add)
                }
                for (id in ids) {
                    val other = categories[id] ?: continue
                    val slot = place(s.streamId, other)
                    if (!placed.add(slot)) continue
                    placedByIds += slot
                    writer.add(row("x:${s.streamId}@$id", id, other))
                }
                if (writer.count > before) loaded++
            }
        }
        return PlaylistSyncResult(count, 0, XtreamUrls.xmltv(creds), account.timezone)
    }

    private fun m3uGroupNames(creds: XtreamCredentials, ext: String, userAgent: String?): Map<Long, String> {
        val url = XtreamUrls.api(creds).replace("/player_api.php?", "/get.php?") + "&type=m3u_plus&output=" +
            if (ext == "m3u8") "m3u8" else "ts"
        val groups = LinkedHashMap<Long, String>()
        xtreamHttp.getXtreamOrThrow(url, userAgent, "Playlist categories").use { response ->
            M3uParser.parse(response.body.source(), onHeader = {}) { entry ->
                val path = entry.url.toHttpUrlOrNull()?.pathSegments ?: return@parse
                val live = (path.size == 4 && path[0] == "live" && path[1] == creds.username && path[2] == creds.password) ||
                    (path.size == 3 && path[0] == creds.username && path[1] == creds.password)
                if (!live) return@parse
                val id = path.last().substringBefore('.').toLongOrNull() ?: return@parse
                val group = entry.groupTitle?.takeIf { it.isNotBlank() } ?: return@parse
                if (groups.size >= 200_000) throw SyncException("Playlist categories exceed limit")
                groups.putIfAbsent(id, group)
            }
        }
        return groups
    }

    /** Panels write one category id as 7, "7", 7.0, "07" or " 7 " in their two lists: one spelling so they match. */
    private fun categoryKey(id: String): String {
        val t = id.trim()
        return t.toLongOrNull()?.toString() ?: t.toDoubleOrNull()?.takeIf { it % 1.0 == 0.0 && kotlin.math.abs(it) < 1e15 }?.toLong()?.toString() ?: t
    }

    /** A Stalker portal's channels, in its genres; each link is made when played (portal links expire). */
    private fun syncStalker(p: PlaylistEntity, writer: ChannelWriter): PlaylistSyncResult {
        val portal = requireNotNull(p.url)
        val lineup = stalker.lineup(portal, requireNotNull(p.xtreamUser), p.userAgent, p.xtreamPass)
        val root = portal.trim().substringBefore("://", "http") + "://" + portal.trim().substringAfter("://").substringBefore('/')
        for (c in lineup.channels) {
            val position = writer.count + 1
            writer.add(
                ChannelEntity(
                    playlistId = writer.playlistId,
                    stableKey = "k:${c.id}",
                    number = c.number ?: position,
                    name = c.name,
                    groupName = c.genreId?.let(lineup.groups::get),
                    // Some portals give their logos as paths on the portal itself.
                    logoUrl = c.logo?.let { if (it.startsWith("/")) root + it else it },
                    streamUrl = app.tiviate.data.stalker.StalkerLinks.of(p.id, c.cmd, c.id, c.tempLink),
                    tvgId = c.xmltvId,
                    tvgName = null,
                    userAgent = null,
                    referrer = null,
                    epgRef = null,
                    logoFallback = null,
                    // GitHub #111: the portal's archive, played through its own guide (Catchup.STALKER).
                    catchupDays = c.archiveDays,
                    catchupType = c.archiveDays?.let { app.tiviate.core.catchup.Catchup.STALKER },
                    sortIndex = position,
                    syncStamp = writer.stamp,
                ),
            )
        }
        // The portal's own guide comes with the guide update (EpgSyncer.PORTAL_GUIDE), unless the playlist names an XMLTV link.
        return PlaylistSyncResult(writer.count, 0, null)
    }

    /** Buffers rows and writes them in transactions of [BATCH] to keep memory flat on large playlists. */
    private inner class ChannelWriter(val playlistId: Long, val stamp: Long, private val onProgress: (Int) -> Unit) {
        private val buffer = ArrayList<ChannelEntity>(BATCH)
        var cleanName: (String) -> String = { it }
        var skipGroups: Set<String> = emptySet()
        var hideSeparators = false
        var count = 0
            private set

        /** Keeps the playlist's own name, shows the cleaned one, and dates new channels. */
        fun add(row: ChannelEntity) {
            if (row.groupName != null && row.groupName in skipGroups) return
            buffer += row.copy(originalName = row.name, name = cleanName(row.name), addedAt = stamp, hidden = row.hidden || (hideSeparators && NameEditor.isSeparator(row.name)))
            count++
            if (buffer.size >= BATCH) flush()
        }

        /** Starts over for a second source after the first failed part way: rows already written are overwritten by key. */
        fun restart(): ChannelWriter {
            buffer.clear()
            count = 0
            return this
        }

        fun flush() {
            if (buffer.isEmpty()) return
            db.channels().upsertBlocking(playlistId, ArrayList(buffer))
            buffer.clear()
            onProgress(count)
        }
    }

    private companion object {
        const val BATCH = 500
        /** The "#k" StableKeyAssigner gives the k-th row of the same channel (compiled once: lists run to 100,000 rows). */
        val REPEAT_SUFFIX = Regex("""#\d+$""")
    }
}
