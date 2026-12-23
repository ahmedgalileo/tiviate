package app.tiviate.data.sync

import app.tiviate.core.xtream.XtreamCategory
import app.tiviate.core.xtream.XtreamCredentials
import app.tiviate.core.xtream.XtreamJson
import app.tiviate.core.xtream.XtreamUrls
import app.tiviate.core.xtream.XtreamVodJson
import app.tiviate.data.LibraryRepository
import app.tiviate.data.db.MovieEntity
import app.tiviate.data.db.PlaylistEntity
import app.tiviate.data.db.SeriesEntity
import app.tiviate.data.db.TiviateDatabase
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

/**
 * Movies & Series of an Xtream account. Loaded after the live channels (which never wait for it);
 * a failure leaves the previous lists in place.
 */
class LibrarySyncer(
    private val db: TiviateDatabase,
    private val http: OkHttpClient,
    private val clock: () -> Long = System::currentTimeMillis,
    private val stalker: app.tiviate.data.stalker.StalkerPortal = app.tiviate.data.stalker.StalkerPortal(http),
) {
    private val _problems = MutableStateFlow<Map<Long, String>>(emptyMap())
    /** Why the last load of a playlist's films or series failed (shown on an empty Movies & Series tab). */
    val problems: StateFlow<Map<Long, String>> = _problems

    /** Big panels take a while to start sending these lists: more patience than for the live channels. */
    private val slow = http.xtreamMetadataClient()

    /**
     * Returns how many films and series were loaded (0 for playlists without an Xtream login). Films and series load on their own:
     * one failing keeps that list as it was and still loads the other; it then throws the first failure.
     */
    suspend fun sync(playlistId: Long): Int = withContext(Dispatchers.IO) {
        val p = db.playlists().get(playlistId) ?: return@withContext 0
        if (p.type == app.tiviate.data.db.PlaylistType.STALKER) return@withContext syncPortal(p).also { LibraryRepository.markAdult(db, p.id, emptySet(), emptySet(), clock()) }
        val creds = LibraryRepository.libraryCreds(p) ?: run {
            // An M3U link edited away from a panel's: what the old one loaded can't be played any more.
            db.vod().deleteMovies(p.id)
            db.vod().deleteSeries(p.id)
            return@withContext 0
        }
        val stamp = clock()
        // What to load (Settings → Playlists): a list turned off is emptied, not asked for.
        val adultMovies = HashSet<Long>()
        val adultSeries = HashSet<Long>()
        val movies = if (p.loadMovies) runCatching { syncMovies(p, creds, stamp, adultMovies) } else runCatching { db.vod().deleteMovies(p.id); 0 }
        val series = if (p.loadSeries) runCatching { syncSeries(p, creds, stamp, adultSeries) } else runCatching { db.vod().deleteSeries(p.id); 0 }
        // Deleted while its films loaded (GitHub #90): nothing of it stays.
        if (db.playlists().get(p.id) == null) {
            db.vod().deleteMovies(p.id)
            db.vod().deleteSeries(p.id)
            return@withContext 0
        }
        val failure = movies.exceptionOrNull() ?: series.exceptionOrNull()
        _problems.update { if (failure == null) it - p.id else it + (p.id to (failure.message ?: failure.javaClass.simpleName)) }
        if (failure is CancellationException) throw failure
        failure?.let { throw it }
        LibraryRepository.markAdult(db, p.id, adultMovies, adultSeries, clock())
        movies.getOrThrow() + series.getOrThrow()
    }

    private fun syncMovies(p: PlaylistEntity, creds: XtreamCredentials, stamp: Long, adult: MutableSet<Long>): Int {
        val http = slow
        val movieCats = rank(http.getXtreamOrThrow(XtreamUrls.api(creds, "get_vod_categories"), p.userAgent, "Movie groups").use { XtreamJson.categories(it.body.source()) })
        val movies = ArrayList<MovieEntity>(BATCH)
        var position = 0
        val movieCount = http.getXtreamOrThrow(XtreamUrls.api(creds, "get_vod_streams"), p.userAgent, "Movies").use { response ->
            XtreamVodJson.movies(response.body.source()) { m ->
                val (category, rank) = movieCats[m.categoryId] ?: (null to movieCats.size)
                movies += MovieEntity(p.id, m.streamId, m.name, category, m.poster, m.rating, m.extension, m.addedAt, sortIndex(rank, ++position), stamp)
                if (m.adult) adult += m.streamId
                if (movies.size >= BATCH) { db.vod().upsertMoviesBlocking(ArrayList(movies)); movies.clear() }
            }
        }
        if (movies.isNotEmpty()) db.vod().upsertMoviesBlocking(movies)
        // Only after the list arrived in full: what the provider dropped goes.
        db.vod().deleteStaleMoviesBlocking(p.id, stamp)
        return movieCount
    }

    private fun syncSeries(p: PlaylistEntity, creds: XtreamCredentials, stamp: Long, adult: MutableSet<Long>): Int {
        val http = slow
        val seriesCats = rank(http.getXtreamOrThrow(XtreamUrls.api(creds, "get_series_categories"), p.userAgent, "Series groups").use { XtreamJson.categories(it.body.source()) })
        val series = ArrayList<SeriesEntity>(BATCH)
        var position = 0
        val seriesCount = http.getXtreamOrThrow(XtreamUrls.api(creds, "get_series"), p.userAgent, "Series").use { response ->
            XtreamVodJson.series(response.body.source()) { s ->
                val (category, rank) = seriesCats[s.categoryId] ?: (null to seriesCats.size)
                series += SeriesEntity(
                    p.id, s.seriesId, s.name, category, s.cover, s.plot, s.rating, s.genre, s.year, sortIndex(rank, ++position), stamp,
                    backdrop = s.backdrop, trailer = s.trailer, lastModified = s.lastModified, castNames = s.cast, director = s.director,
                )
                if (s.adult) adult += s.seriesId
                if (series.size >= BATCH) { db.vod().upsertSeriesBlocking(ArrayList(series)); series.clear() }
            }
        }
        if (series.isNotEmpty()) db.vod().upsertSeriesBlocking(series)
        db.vod().deleteStaleSeriesBlocking(p.id, stamp)
        return seriesCount
    }

    /**
     * A Stalker portal's films and series (GitHub #108): its film list, and its series list where it has one apart (older
     * portals list series among the films, marked as series). Each title keeps the portal's command ([MovieEntity.extension]
     * for a film); the link is made when it plays.
     */
    private fun syncPortal(p: PlaylistEntity): Int {
        val portal = p.url ?: return 0
        val mac = p.xtreamUser ?: return 0
        val stamp = clock()
        val root = portal.trim().substringBefore("://", "http") + "://" + portal.trim().substringAfter("://").substringBefore('/')
        fun picture(u: String?) = u?.takeIf { it.isNotBlank() }?.let { if (it.startsWith("/")) root + it else it }
        val result = runCatching {
            var films = 0
            var shows = 0
            if (p.loadMovies || p.loadSeries) {
                val groups = rank(stalker.categories(portal, mac, p.userAgent, p.xtreamPass, "vod").map { (id, name) -> XtreamCategory(id, name) })
                val movies = ArrayList<MovieEntity>(BATCH)
                val oldSeries = ArrayList<SeriesEntity>()
                var position = 0
                stalker.titles(portal, mac, p.userAgent, p.xtreamPass, "vod") { page ->
                    for (v in page) {
                        val (category, rank) = v.categoryId?.let(groups::get) ?: (null to groups.size)
                        val id = titleId(v.id)
                        if (v.isSeries) {
                            // shortcut: a series opens its seasons by its numeric id; one with another kind of id is left out.
                            if (p.loadSeries && v.id.toLongOrNull() != null) oldSeries += series(p, v, id, category, sortIndex(rank, ++position), stamp, ::picture)
                        } else if (p.loadMovies && v.cmd != null) {
                            movies += MovieEntity(p.id, id, v.name, category, picture(v.poster), v.rating, v.cmd.orEmpty(), v.addedAt, sortIndex(rank, ++position), stamp)
                            if (movies.size >= BATCH) { db.vod().upsertMoviesBlocking(ArrayList(movies)); movies.clear() }
                        }
                    }
                }
                if (movies.isNotEmpty()) db.vod().upsertMoviesBlocking(movies)
                if (oldSeries.isNotEmpty()) db.vod().upsertSeriesBlocking(oldSeries)
                films = position - oldSeries.size
                shows = oldSeries.size
            }
            if (p.loadSeries) {
                val groups = rank(stalker.categories(portal, mac, p.userAgent, p.xtreamPass, "series").map { (id, name) -> XtreamCategory(id, name) })
                val list = ArrayList<SeriesEntity>(BATCH)
                var position = 0
                stalker.titles(portal, mac, p.userAgent, p.xtreamPass, "series") { page ->
                    for (v in page) {
                        val (category, rank) = v.categoryId?.let(groups::get) ?: (null to groups.size)
                        if (v.id.toLongOrNull() == null) continue // see above: seasons are asked for by a numeric id
                        list += series(p, v, titleId(v.id), category, sortIndex(rank, ++position), stamp, ::picture)
                        if (list.size >= BATCH) { db.vod().upsertSeriesBlocking(ArrayList(list)); list.clear() }
                    }
                }
                if (list.isNotEmpty()) db.vod().upsertSeriesBlocking(list)
                shows += position
            }
            films to shows
        }
        // Only after the lists arrived: what the portal dropped (or a list turned off) goes.
        result.onSuccess {
            db.vod().deleteStaleMoviesBlocking(p.id, stamp)
            db.vod().deleteStaleSeriesBlocking(p.id, stamp)
        }
        val failure = result.exceptionOrNull()
        _problems.update { if (failure == null) it - p.id else it + (p.id to (failure.message ?: failure.javaClass.simpleName)) }
        if (failure is CancellationException) throw failure
        failure?.let { throw it }
        return result.getOrThrow().let { (films, shows) -> films + shows }
    }

    private fun series(p: PlaylistEntity, v: app.tiviate.core.stalker.StalkerVod, id: Long, category: String?, sort: Int, stamp: Long, picture: (String?) -> String?) =
        SeriesEntity(
            p.id, id, v.name, category, picture(v.poster), v.plot, v.rating, v.genre, v.year, sort, stamp,
            castNames = v.cast, director = v.director, lastModified = v.addedAt,
        )

    /** Category id → (name, position in the provider's order). */
    private fun rank(list: List<XtreamCategory>): Map<String, Pair<String, Int>> =
        list.withIndex().associate { (i, c) -> c.id to (c.name to i) }

    companion object {
        private const val BATCH = 500

        /**
         * A portal's title id as the number the library keys titles by: its own when it is one, else a stable hash of it
         * (some portals use "123:1"-like ids).
         */
        fun titleId(id: String): Long = id.toLongOrNull() ?: (id.hashCode().toLong() and 0x7FFFFFFFL) + (1L shl 40)
        /** Items keep the provider's order inside their category; categories keep theirs. */
        private const val BAND = 1_000_000

        private fun sortIndex(rank: Int, position: Int): Int =
            (rank.toLong() * BAND + position % BAND).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }
}
