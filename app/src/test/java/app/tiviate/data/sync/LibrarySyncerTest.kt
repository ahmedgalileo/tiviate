package app.tiviate.data.sync

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.tiviate.data.LibraryRepository
import app.tiviate.data.db.PlaylistEntity
import app.tiviate.data.db.PlaylistType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LibrarySyncerTest {
    private val h = SyncHarness()
    private val api = "/player_api.php?username=u&password=p&action="

    @After
    fun tearDown() = h.close()

    private fun account(): Long = runBlocking {
        h.db.playlists().insert(PlaylistEntity(name = "X", type = PlaylistType.XTREAM, xtreamServer = h.url("/").trimEnd('/'), xtreamUser = "u", xtreamPass = "p"))
    }

    private fun serve(movies: String) {
        h.routes[api + "get_vod_categories"] = { text("""[{"category_id":"2","category_name":"Drama"},{"category_id":"1","category_name":"Action"}]""") }
        h.routes[api + "get_vod_streams"] = { text(movies) }
        h.routes[api + "get_series_categories"] = { text("""[{"category_id":"5","category_name":"Crime"}]""") }
        h.routes[api + "get_series"] = { text("""[{"series_id":9,"name":"Dark","category_id":"5"}]""") }
    }

    @Test
    fun loadsMoviesAndSeriesInTheProvidersOrderAndDropsRemovedOnes() = runBlocking {
        val id = account()
        serve("""[{"stream_id":1,"name":"Fast","category_id":"1","container_extension":"mp4"},{"stream_id":2,"name":"Sad","category_id":"2"}]""")
        assertEquals(3, LibrarySyncer(h.db, h.http, clock = { 100 }).sync(id))
        assertEquals("groups in the provider's order", listOf("Drama", "Action"), h.db.vod().movieCategories(id).first().map { it.name })
        assertEquals(listOf("Crime"), h.db.vod().seriesCategories(id).first().map { it.name })
        assertEquals("Dark", h.db.vod().seriesItem(id, 9)?.name)

        serve("""[{"stream_id":2,"name":"Sad (2024)","category_id":"2"}]""")
        LibrarySyncer(h.db, h.http, clock = { 200 }).sync(id)
        assertEquals(listOf("Drama"), h.db.vod().movieCategories(id).first().map { it.name })
        assertEquals("updated in place", "Sad (2024)", h.db.vod().movie(id, 2)?.name)
    }

    @Test
    fun aFailedLoadKeepsTheLists() = runBlocking {
        val id = account()
        serve("""[{"stream_id":1,"name":"Fast","category_id":"1"}]""")
        LibrarySyncer(h.db, h.http, clock = { 100 }).sync(id)
        h.routes[api + "get_vod_streams"] = { text("busy", code = 503) }
        assertTrue(runCatching { LibrarySyncer(h.db, h.http, clock = { 200 }).sync(id) }.isFailure)
        assertEquals("Fast", h.db.vod().movie(id, 1)?.name)
    }

    @Test
    fun m3uPlaylistsHaveNoLibrary() = runBlocking {
        val id = h.db.playlists().insert(PlaylistEntity(name = "M", type = PlaylistType.M3U_URL, url = "http://x"))
        assertEquals(0, LibrarySyncer(h.db, h.http).sync(id))
    }

    /** An Xtream panel's M3U link (…/get.php?username=…&password=…) stays M3U, with the account's films and series. */
    @Test
    fun anXtreamPanelsM3uLinkLoadsMoviesAndSeries() = runBlocking {
        val id = h.db.playlists().insert(
            PlaylistEntity(name = "M", type = PlaylistType.M3U_URL, url = h.url("/get.php?username=u&password=p&type=m3u_plus&output=ts")),
        )
        serve("""[{"stream_id":1,"name":"Fast","category_id":"1","container_extension":"mp4"}]""")
        assertEquals(2, LibrarySyncer(h.db, h.http, clock = { 100 }).sync(id))
        assertEquals("Dark", h.db.vod().seriesItem(id, 9)?.name)
        val film = h.db.vod().movie(id, 1)!!
        val p = h.db.playlists().get(id)!!
        assertEquals("films play from the panel", h.url("/movie/u/p/1.mp4"), LibraryRepository(h.db, h.http).moviePlay(p, film, 0).url)
    }

    /** The link was changed to one that isn't a panel's: its films and series can't be played any more, so they go. */
    @Test
    fun aLinkThatIsNoLongerAPanelsDropsItsTitles() = runBlocking {
        val id = h.db.playlists().insert(PlaylistEntity(name = "M", type = PlaylistType.M3U_URL, url = h.url("/get.php?username=u&password=p")))
        serve("""[{"stream_id":1,"name":"Fast","category_id":"1"}]""")
        LibrarySyncer(h.db, h.http, clock = { 100 }).sync(id)
        h.db.playlists().update(h.db.playlists().get(id)!!.copy(url = h.url("/list.m3u")))
        assertEquals(0, LibrarySyncer(h.db, h.http, clock = { 200 }).sync(id))
        assertEquals(0, h.db.vod().libraryCount(id).first())
    }

    /** Sam: films loaded but Series stayed empty, with nothing to say why. Each list loads on its own, and the reason is kept. */
    @Test
    fun oneListFailingStillLoadsTheOtherAndSaysWhy() = runBlocking {
        val id = account()
        serve("""[{"stream_id":1,"name":"Fast","category_id":"1"}]""")
        h.routes[api + "get_vod_streams"] = { text("busy", code = 503) }
        val syncer = LibrarySyncer(h.db, h.http, clock = { 100 })
        assertTrue(runCatching { syncer.sync(id) }.isFailure)
        assertEquals("series still load", "Dark", h.db.vod().seriesItem(id, 9)?.name)
        assertEquals("Movies: HTTP 503 / خطأ استجابة السيرفر", syncer.problems.value[id])

        serve("""[{"stream_id":1,"name":"Fast","category_id":"1"}]""")
        syncer.sync(id)
        assertEquals(null, syncer.problems.value[id])
    }

    /** An expired account answers with its status instead of the list: the titles stay, and the reason is shown. */
    @Test
    fun aRefusedLoginKeepsTheTitlesAndSaysWhy() = runBlocking {
        val id = account()
        serve("""[{"stream_id":1,"name":"Fast","category_id":"1"}]""")
        val syncer = LibrarySyncer(h.db, h.http, clock = { 100 })
        syncer.sync(id)
        h.routes[api + "get_vod_streams"] = { text("""{"user_info":{"auth":0,"status":"Expired"}}""") }
        h.routes[api + "get_series"] = { text("""{"user_info":{"auth":0,"status":"Expired"}}""") }
        val again = LibrarySyncer(h.db, h.http, clock = { 200 })
        assertTrue(runCatching { again.sync(id) }.isFailure)
        assertEquals("Fast", h.db.vod().movie(id, 1)?.name)
        assertEquals("Dark", h.db.vod().seriesItem(id, 9)?.name)
        assertTrue("the reason is kept", again.problems.value[id].orEmpty().contains("subscription"))
    }

    /** imd-tv idea (0.7.4): What to load. Movies off: the films go, and are not asked for; series still load. */
    @Test
    fun moviesTurnedOffAreNotLoaded() = runBlocking {
        val id = account()
        serve("""[{"stream_id":1,"name":"Fast","category_id":"1"}]""")
        LibrarySyncer(h.db, h.http, clock = { 100 }).sync(id)
        h.db.playlists().update(h.db.playlists().get(id)!!.copy(loadMovies = false))
        h.routes.remove(api + "get_vod_streams") // asking for films would now fail
        assertEquals(1, LibrarySyncer(h.db, h.http, clock = { 200 }).sync(id))
        assertEquals(emptyList<String>(), h.db.vod().movieCategories(id).first().map { it.name })
        assertEquals("Dark", h.db.vod().seriesItem(id, 9)?.name)
    }
}
