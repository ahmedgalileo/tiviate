package app.tiviate.player

import java.net.SocketTimeoutException
import javax.net.ssl.SSLHandshakeException
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

class GalileoTransportTest {
    @Test fun protectedClientHasIndependentTimeoutsAndSameTrust() {
        val original = OkHttpClient()
        val client = original.protectedStreamClient()
        assertEquals(30_000, client.connectTimeoutMillis)
        assertEquals(45_000, client.readTimeoutMillis)
        assertEquals(0, client.callTimeoutMillis)
        assertFalse(client.followRedirects)
        assertEquals(original.dns, client.dns)
        assertEquals(original.proxySelector, client.proxySelector)
        assertSame(original.sslSocketFactory, client.sslSocketFactory)
        assertSame(original.hostnameVerifier, client.hostnameVerifier)
    }

    @Test fun redirectUpgradeAndNoCredentialForwardingOrDowngrade() {
        val requests = mutableListOf<okhttp3.Request>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            requests += req
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(302).message("Test")
                .header("Location", if (req.url.isHttps) "http://example.test/again" else "https://cdn.test/video")
                .body("data".toResponseBody()).build()
        }.build().protectedStreamClient()
        val error = runCatching { client.openProtectedStream("http://example.test/video", "CustomPlayer", mapOf("Authorization" to "secret", "Cookie" to "secret")) }.exceptionOrNull()
        assertTrue(error is ShieldTransportException)
        assertEquals(2, requests.size)
        assertEquals("CustomPlayer", requests[1].header("User-Agent"))
        assertNull(requests[1].header("Authorization"))
        assertNull(requests[1].header("Cookie"))
    }

    @Test fun onlyRecoverableNetworkErrorsRetryAndMessagesAreSanitized() {
        val timeout = SocketTimeoutException("private-password")
        assertTrue(canRetryProtectedConnection(timeout))
        assertFalse(canRetryProtectedConnection(SSLHandshakeException("certificate")))
        assertFalse(protectedNetworkReason(timeout).contains("private-password"))
        assertEquals("http://example.test/live/user/pw/1.m3u8", StreamFallback.otherFormat("http://example.test/live/user/pw/1.ts"))
    }

    @Test fun vodFormatsAreAcceptedForAnalysisNotAutomaticallyApproved() {
        assertEquals("mkv", shieldVodExtension("http://example.test/movie/1.MKV?token=secret"))
        assertEquals("mp4", shieldVodExtension("https://example.test/movie/1.mp4"))
        assertEquals("ts", shieldVodExtension("https://example.test/movie/1.ts"))
        assertEquals("video", shieldVodExtension("https://example.test/movie/1"))
        assertNull(shieldVodExtension("https://example.test/movie/1.m3u8"))
        assertNull(shieldVodExtension("file:///private/movie.mp4"))
    }
}
