package app.tiviate.data

import androidx.room.withTransaction
import app.tiviate.core.match.NameEditor
import app.tiviate.core.xtream.XtreamAccount
import app.tiviate.core.xtream.XtreamCredentials
import app.tiviate.core.xtream.XtreamJson
import app.tiviate.core.xtream.XtreamUrls
import app.tiviate.core.xtream.xtreamCredentialsFromM3uUrl
import app.tiviate.data.db.EpgOrigin
import app.tiviate.data.db.EpgSourceEntity
import app.tiviate.data.db.PlaylistEntity
import app.tiviate.data.db.PlaylistType
import app.tiviate.data.db.TiviateDatabase
import app.tiviate.data.sync.EpgSyncer
import app.tiviate.data.sync.PlaylistSyncer
import app.tiviate.data.sync.SyncScheduler
import app.tiviate.data.sync.getXtreamOrThrow
import app.tiviate.data.sync.xtreamMetadataClient
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

sealed interface SyncProgress {
    data class Channels(val count: Int) : SyncProgress
    data class Guide(val programmes: Int) : SyncProgress
    data class Failed(val message: String) : SyncProgress
    data object Done : SyncProgress
}

class PlaylistRepository(
    private val db: TiviateDatabase,
    private val http: OkHttpClient,
    private val playlistSyncer: PlaylistSyncer,
    private val epgSyncer: EpgSyncer,
    private val clock: () -> Long = System::currentTimeMillis,
    /** Movies & Series (Xtream); loaded in [scope] after the channels, so nothing waits for them. */
    private val librarySyncer: app.tiviate.data.sync.LibrarySyncer? = null,
    private val scope: kotlinx.coroutines.CoroutineScope? = null,
    /** When this version of Tiviate was installed: playlists loaded before that are loaded again once. */
    private val appUpdatedAt: () -> Long = { 0L },
    /** "Tidier channel names" (Settings, off by default). */
    private val plainNames: suspend () -> Boolean = { false },
    /** How long Delete waits for a playlist update to finish before it deletes anyway (GitHub #90). */
    private val deleteWaitMs: Long = 10_000,
) {
    /**
     * Playlists being deleted leave the list at once: a 174,000-channel playlist took long enough to delete that Delete
     * seemed to do nothing, and tapping it again started a second delete (GitHub #164).
     */
    private val deleting = kotlinx.coroutines.flow.MutableStateFlow<Set<Long>>(emptySet())

    val playlists: Flow<List<PlaylistEntity>> = kotlinx.coroutines.flow.combine(db.playlists().observeAll(), deleting) { all, gone ->
        if (gone.isEmpty()) all else all.filter { it.id !in gone }
    }

    /**
     * One writer at a time per kind: overlapping playlist loads would delete each other's freshly written channels
     * (stale-stamp cleanup), overlapping guide loads would write into the same next guide generation. Each kind has
     * its own lock, so a big guide (or a long Movies & Series list) still downloading never holds up loading or
     * deleting a playlist (GitHub #90: a new playlist sat on "Connecting to your provider" and Delete did nothing).
     */
    private val syncLock = Mutex()
    private val guideLock = Mutex()
    private val libraryLock = Mutex()

    suspend fun get(id: Long): PlaylistEntity? = db.playlists().get(id)

    suspend fun addM3uUrl(name: String, url: String, epgUrl: String?, userAgent: String?): Long =
        db.playlists().insert(
            PlaylistEntity(name = name, type = PlaylistType.M3U_URL, url = url.trim(), epgUrl = epgUrl.blankToNull(), userAgent = userAgent.blankToNull()),
        )

    suspend fun addM3uFile(name: String, uri: String, epgUrl: String?): Long =
        db.playlists().insert(PlaylistEntity(name = name, type = PlaylistType.M3U_FILE, url = uri, epgUrl = epgUrl.blankToNull()))

    /** [backups]: the provider's other addresses, as typed ([app.tiviate.core.xtream.XtreamServers.parse]). */
    suspend fun addXtream(name: String, creds: XtreamCredentials, preferHls: Boolean, userAgent: String? = null, backups: String? = null): Long =
        db.playlists().insert(
            PlaylistEntity(
                name = name,
                type = PlaylistType.XTREAM,
                xtreamServer = XtreamUrls.normalizeServer(creds.server),
                xtreamUser = creds.username.trim(),
                xtreamPass = creds.password,
                preferHls = preferHls,
                userAgent = userAgent.blankToNull(),
                xtreamBackupServers = backupList(backups),
            ),
        )

    private fun backupList(text: String?) = app.tiviate.core.xtream.XtreamServers.parse(text).joinToString(", ").ifEmpty { null }

    /** A Stalker portal: its address (as the provider wrote it) and the MAC address the provider registered. */
    /** [box]: the serial number and device ID some portals check ([app.tiviate.data.stalker.StalkerBox]), or null. */
    suspend fun addStalker(name: String, portal: String, mac: String, userAgent: String? = null, box: String? = null): Long =
        db.playlists().insert(
            PlaylistEntity(name = name, type = PlaylistType.STALKER, url = portal.trim(), xtreamUser = mac, xtreamPass = box, userAgent = userAgent.blankToNull()),
        )

    suspend fun updateStalker(id: Long, name: String, portal: String, mac: String, userAgent: String?, box: String? = null) = edit(id) {
        it.copy(name = name.trim().ifEmpty { it.name }, url = portal.trim(), xtreamUser = mac, xtreamPass = box, userAgent = userAgent.blankToNull())
    }

    /** Saves edited details; the next sync uses them (favorites and history follow the channels' stable keys). */
    suspend fun updateM3uUrl(id: Long, name: String, url: String, epgUrl: String?, userAgent: String?) = db.withTransaction {
        edit(id) { it.copy(name = name.trim().ifEmpty { it.name }, url = url.trim(), epgUrl = epgUrl.blankToNull(), userAgent = userAgent.blankToNull()) }
        // A panel link's (get.php) films and series play with its login only. A link without one takes them away now:
        // the next library update may fail and would leave titles that cannot play.
        if (xtreamCredentialsFromM3uUrl(url.trim()) == null) { db.vod().deleteMovies(id); db.vod().deleteSeries(id) }
    }

    /** Names editor: saves the lists and renames the playlist's channels right away. */
    suspend fun setNameEditor(id: Long, prefixes: String?, suffixes: String?) {
        edit(id) { it.copy(namePrefixes = prefixes.blankToNull(), nameSuffixes = suffixes.blankToNull()) }
        val p = db.playlists().get(id) ?: return
        renameAll(p, plainNames())
    }

    /**
     * "Tidier channel names" turned on or off ([on]): every playlist's names again (renames kept), and the rows that
     * only separate the list ("##### UK SPORTS #####") hidden, or shown again.
     */
    suspend fun applyPlainNames(on: Boolean) {
        for (p in db.playlists().all()) {
            renameAll(p, on)
            db.channels().setSeparatorsHidden(p.id, on, db.channels().nameRows(p.id).filter { NameEditor.isSeparator(it.originalName ?: it.name) }.map { it.id })
        }
    }

    /** What to load from a playlist (Live TV, Movies, Series); the next update follows it. */
    suspend fun setLoad(id: Long, live: Boolean, movies: Boolean, series: Boolean) = edit(id) { it.copy(loadLive = live, loadMovies = movies, loadSeries = series) }

    /** "Match guides more loosely" turned on or off: every playlist's channels matched to their guides again. */
    suspend fun relinkGuides(loose: Boolean, idOnly: Boolean) {
        for (p in db.playlists().all()) app.tiviate.data.sync.EpgLinker(db, clock, loose, idOnly).relink(p.id)
    }

    private suspend fun renameAll(p: PlaylistEntity, plain: Boolean) {
        val pre = NameEditor.parse(p.namePrefixes)
        val suf = NameEditor.parse(p.nameSuffixes)
        db.withTransaction {
            for (row in db.channels().nameRows(p.id)) {
                if (row.renamed) continue
                val cleaned = NameEditor.clean(row.originalName ?: row.name, pre, suf, plain)
                if (cleaned != row.name) db.channels().setName(row.id, cleaned, renamed = false)
            }
        }
    }

    suspend fun updateM3uFile(id: Long, name: String, uri: String, epgUrl: String?) = edit(id) {
        it.copy(name = name.trim().ifEmpty { it.name }, url = uri, epgUrl = epgUrl.blankToNull())
    }

    /** [preferHls] / [userAgent] null = keep as is; a blank User-Agent clears it. */
    suspend fun updateXtream(id: Long, name: String, creds: XtreamCredentials, preferHls: Boolean? = null, userAgent: String? = null, backups: String? = null) = edit(id) {
        it.copy(
            name = name.trim().ifEmpty { it.name },
            xtreamServer = XtreamUrls.normalizeServer(creds.server),
            xtreamUser = creds.username.trim(),
            xtreamPass = creds.password,
            preferHls = preferHls ?: it.preferHls,
            userAgent = if (userAgent == null) it.userAgent else userAgent.blankToNull(),
            xtreamBackupServers = if (backups == null) it.xtreamBackupServers else backupList(backups),
        )
    }

    private suspend fun edit(id: Long, change: (PlaylistEntity) -> PlaylistEntity) {
        val p = db.playlists().get(id) ?: return
        db.playlists().update(change(p).copy(lastError = null))
    }

    /** Playlist first, then its guide. Guide failures are recorded per source and never fail the playlist. */
    fun sync(playlistId: Long): Flow<SyncProgress> = channelFlow {
        send(SyncProgress.Channels(0))
        try {
            syncLock.withLock { playlistSyncer.sync(playlistId) { trySend(SyncProgress.Channels(it)) } }
            send(SyncProgress.Guide(0))
            // Titles do not wait for the potentially slow XMLTV guide.
            syncLibraryLater(playlistId)
            guideLock.withLock { epgSyncer.syncForPlaylist(playlistId) { trySend(SyncProgress.Guide(it)) } }
            send(SyncProgress.Done)
            EventLog.note("Playlist", "$playlistId loaded")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e.message?.let { it.startsWith("Categories:") || it.startsWith("Channels:") } == true) syncLibraryLater(playlistId)
            EventLog.note("Playlist", "$playlistId failed: ${e.message ?: e.javaClass.simpleName}")
            send(SyncProgress.Failed(e.message ?: "Sync failed"))
        }
    }

    /** Why a playlist's films or series last failed to load, by playlist. */
    val libraryProblems: kotlinx.coroutines.flow.StateFlow<Map<Long, String>> =
        librarySyncer?.problems ?: kotlinx.coroutines.flow.MutableStateFlow(emptyMap())

    /** Loads Movies & Series again in the background (the empty tab's Try again). */
    fun reloadLibrary(playlistId: Long) = syncLibraryLater(playlistId)

    private fun syncLibraryLater(playlistId: Long) {
        val syncer = librarySyncer ?: return
        scope?.launch { libraryLock.withLock { runCatching { syncer.sync(playlistId) } } }
    }

    suspend fun refreshGuide(playlistId: Long) = guideLock.withLock { epgSyncer.syncForPlaylist(playlistId) }

    /** The guide update running now (any of them: Settings, the daily one, a playlist's), null when none. */
    val guideProgress get() = epgSyncer.progress

    /** The playlist's channels only (a restore applies its channel choices to them; the guide can come later). */
    suspend fun syncChannels(playlistId: Long) = syncLock.withLock { playlistSyncer.sync(playlistId) {} }

    /** After a restore: each playlist's guide and Movies & Series, in the background. */
    fun loadGuidesAndLibraries() {
        scope?.launch { for (p in db.playlists().all()) { runCatching { refreshGuide(p.id) }; syncLibraryLater(p.id) } }
    }

    @Volatile private var guideLastsUntil = 0L

    /**
     * Providers often publish the guide one day at a time. When what is stored ends within 3 hours,
     * fetch it again — at most once an hour — so tomorrow appears as soon as the provider has it.
     */
    suspend fun refreshGuideIfRunningOut(playlistId: Long): Boolean {
        val now = clock()
        // Finding the guide's end scans the whole programme table; once it is known to last, skip until then.
        if (now < guideLastsUntil) return false
        val latest = db.epg().latestStop() ?: return false
        if (latest > now + 3 * 3_600_000L) { guideLastsUntil = latest - 3 * 3_600_000L; return false }
        val lastUpdate = db.epg().sourcesFor(playlistId).mapNotNull { it.lastSyncAt }.maxOrNull() ?: 0L
        if (now - lastUpdate < 3_600_000L) return false
        runCatching { refreshGuide(playlistId) }
        return true
    }

    val epgSources = db.epg().observeSources()

    suspend fun addEpgSource(url: String): Long {
        val clean = url.trim()
        val name = clean.substringAfter("://").substringBefore('/').ifBlank { "Guide" }
        val priority = (db.epg().observeSources().first().filter { it.origin == EpgOrigin.MANUAL }.maxOfOrNull { it.priority } ?: -1) + 1
        return db.epg().insertSource(EpgSourceEntity(url = clean, name = name, origin = EpgOrigin.MANUAL, priority = priority))
    }

    suspend fun renameEpgSource(id: Long, name: String) {
        val clean = name.trim().takeIf { it.isNotEmpty() } ?: return
        db.epg().source(id)?.let { db.epg().updateSource(it.copy(name = clean)) }
    }

    /**
     * Turns a guide source off or on, also the playlist's own (GitHub #54: its guide kept the channels from the one
     * the viewer added). The channels are linked again at once; an updated guide follows on the next update.
     */
    suspend fun setEpgSourceEnabled(id: Long, enabled: Boolean, loose: Boolean = false, idOnly: Boolean = false) {
        db.epg().source(id)?.let { db.epg().updateSource(it.copy(enabled = enabled)) }
        relinkGuides(loose, idOnly)
    }

    /** Moves an added guide link one place up or down: when two links have the same channel, the higher one wins. */
    suspend fun moveEpgSource(id: Long, up: Boolean) {
        val manual = db.epg().observeSources().first().filter { it.origin == EpgOrigin.MANUAL }.toMutableList()
        val i = manual.indexOfFirst { it.id == id }
        val j = if (up) i - 1 else i + 1
        if (i < 0 || j !in manual.indices) return
        java.util.Collections.swap(manual, i, j)
        db.withTransaction { manual.forEachIndexed { k, s -> db.epg().setSourcePriority(s.id, k) } }
    }

    /** "Clear guide data": every programme goes and the guide loads again from scratch. */
    suspend fun clearGuide(playlistId: Long) = guideLock.withLock {
        val sources = db.epg().observeSources().first()
        db.withTransaction { sources.forEach { db.epg().deleteProgrammes(it.id) } }
        sources.forEach { s -> db.epg().source(s.id)?.let { db.epg().updateSource(it.copy(lastSyncAt = null)) } }
        epgSyncer.syncForPlaylist(playlistId)
    }

    suspend fun deleteEpgSource(id: Long) {
        db.withTransaction {
            db.epg().deleteProgrammes(id)
            db.epg().deleteChannels(id)
            db.epg().deleteSource(id)
        }
    }

    suspend fun channelCount(playlistId: Long): Int = db.channels().count(playlistId)

    /** "Turn off": the playlist stays with its channels but is not updated, offered for switching or used as a backup. */
    suspend fun setEnabled(playlistId: Long, on: Boolean) = db.playlists().setEnabled(playlistId, on)

    /** Moves a playlist one place up or down in Settings and in the playlist switcher. */
    suspend fun move(playlistId: Long, up: Boolean) = db.withTransaction {
        val list = db.playlists().all().toMutableList()
        val i = list.indexOfFirst { it.id == playlistId }
        val j = if (up) i - 1 else i + 1
        if (i < 0 || j !in list.indices) return@withTransaction
        java.util.Collections.swap(list, i, j)
        // Negative positions: playlists added later (position 0) still come last.
        list.forEachIndexed { k, p -> db.playlists().setSortIndex(p.id, k - list.size) }
    }

    suspend fun clearHistory(playlistId: Long) = db.history().clear(playlistId)

    suspend fun syncAll() {
        val enabled = db.playlists().all().filter { it.enabled }.map { it.id }
        syncLock.withLock { for (id in enabled) runCatching { playlistSyncer.sync(id) } }
        guideLock.withLock { runCatching { epgSyncer.syncPlaylists(enabled) } } // shared guide links download once
        libraryLock.withLock { for (id in enabled) runCatching { librarySyncer?.sync(id) } }
    }

    /**
     * The scheduled update (background job, and once when Tiviate starts): playlists that are due
     * under [mode], then the guide. At start the guide only updates when [guideOnStart] is on and it
     * is over an hour old, or when a playlist was just reloaded.
     */
    suspend fun scheduledUpdate(mode: PlaylistUpdate, atStart: Boolean, guideOnStart: Boolean) {
        val enabled = db.playlists().all().filter { it.enabled }
        val now = clock()
        val due = enabled.filter { SyncScheduler.playlistDue(mode, it.lastSyncAt, now, atStart, appUpdatedAt()) }
        // Only playlists that did reload bring the guide along: one whose server is gone stays due, and its failed reload
        // made every start and every return from the home screen download all the guides again (Fire TV reports 280–295).
        val reloaded = syncLock.withLock { due.filter { p -> runCatching { playlistSyncer.sync(p.id) }.isSuccess } }
        if (!atStart || reloaded.isNotEmpty() || SyncScheduler.shouldSyncOnStart(guideOnStart, oldestGuideUpdate(enabled), now)) {
            guideLock.withLock { runCatching { epgSyncer.syncPlaylists(enabled.map { it.id }) } } // shared guide links download once
        }
        libraryLock.withLock { for (p in reloaded) runCatching { librarySyncer?.sync(p.id) } }
    }

    /** Is there anything for the start-up update to do? */
    suspend fun needsStartSync(mode: PlaylistUpdate, guideOnStart: Boolean): Boolean {
        val enabled = db.playlists().all().filter { it.enabled }
        val now = clock()
        return enabled.any { SyncScheduler.playlistDue(mode, it.lastSyncAt, now, atStart = true, appUpdatedAt()) } ||
            (enabled.isNotEmpty() && SyncScheduler.shouldSyncOnStart(guideOnStart, oldestGuideUpdate(enabled), now))
    }

    /** When the least recently updated guide source of these playlists was updated; null if one never was. */
    private suspend fun oldestGuideUpdate(playlists: List<PlaylistEntity>): Long? {
        val sources = playlists.flatMap { db.epg().sourcesFor(it.id) }.filter { it.enabled }
        if (sources.isEmpty()) return playlists.minOfOrNull { it.lastSyncAt ?: return null }
        // A source that keeps failing (HTTP 512 on a Fire TV, reports 283–295) never gets a newer time: it isn't counted while
        // others work, or every start and wake downloaded all the other guides again. The scheduled update still tries it.
        return sources.filter { it.lastError == null }.ifEmpty { sources }.minOf { it.lastSyncAt ?: return null }
    }

    /**
     * Waits for a playlist load that may be writing this playlist's channels, but not for ever: one that hangs (a
     * stuck link, a picture picked as the playlist file) must not leave a playlist that can't be deleted (GitHub #90).
     * A load that ends after the delete leaves nothing behind (the syncers check that their playlist still exists).
     */
    suspend fun delete(playlistId: Long) {
        // A second tap while it runs starts no second delete.
        if (playlistId in deleting.getAndUpdate { it + playlistId }) return
        try { deleteOnce(playlistId) } finally { deleting.update { it - playlistId } }
    }

    private suspend fun deleteOnce(playlistId: Long) {
        // tryLock, not lock() inside a timeout: a timeout landing just after lock() succeeded would keep the lock.
        val started = System.nanoTime()
        var locked = syncLock.tryLock()
        while (!locked && System.nanoTime() - started < deleteWaitMs * 1_000_000) {
            kotlinx.coroutines.delay(50)
            locked = syncLock.tryLock()
        }
        if (!locked) EventLog.note("Playlist", "$playlistId deleted while a load was still running")
        try {
            deleteRows(playlistId)
        } finally {
            if (locked) syncLock.unlock()
        }
    }

    private suspend fun deleteRows(playlistId: Long) {
        db.withTransaction {
            db.epg().autoSource(playlistId)?.let { src ->
                db.epg().deleteProgrammes(src.id)
                db.epg().deleteChannels(src.id)
                db.epg().deleteSource(src.id)
            }
            db.channels().deleteAll(playlistId)
            db.vod().deleteMovies(playlistId)
            db.vod().deleteSeries(playlistId)
            db.vod().clearProgress(playlistId)
            db.vod().clearMarks(playlistId)
            db.vod().uncache(LibraryRepository.SERIES_INFO, "$playlistId|")
            db.vod().uncache(LibraryRepository.VOD_INFO, "$playlistId|")
            db.vod().uncache(LibraryRepository.NEXT_UP, "$playlistId:")
            db.vod().clearPrefs(playlistId)
            db.organise().clearMembersOfPlaylist(playlistId)
            db.organise().clearCustomGroups(playlistId)
            db.organise().clearGroupPrefs(playlistId)
            db.favorites().clear(playlistId)
            db.history().clear(playlistId)
            db.playlists().delete(playlistId)
        }
    }

    suspend fun xtreamAccount(playlistId: Long): XtreamAccount? = withContext(Dispatchers.IO) {
        val p = db.playlists().get(playlistId) ?: return@withContext null
        // Report 292: an M3U link with the panel's login in it (get.php?username=…) is the same account: its expiry too.
        val creds = when (p.type) {
            PlaylistType.XTREAM -> XtreamCredentials(p.xtreamServer.orEmpty(), p.xtreamUser.orEmpty(), p.xtreamPass.orEmpty())
            PlaylistType.M3U_URL -> p.url?.let(::xtreamCredentialsFromM3uUrl)
            else -> null
        } ?: return@withContext null
        runCatching { http.xtreamMetadataClient().getXtreamOrThrow(XtreamUrls.api(creds), p.userAgent, "Account").use { XtreamJson.account(it.body.source()) } }.getOrNull()
    }

    private fun String?.blankToNull() = this?.trim()?.takeIf { it.isNotEmpty() }
}
