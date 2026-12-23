package app.tiviate.data.sync

import java.net.SocketTimeoutException
import javax.net.ssl.SSLHandshakeException
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class XtreamTransportTest {
    private fun reply(request: Request, code: Int = 200, location: String? = null): Response =
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("Test")
            .apply { if (location != null) header("Location", location) }
            .body("[]".toResponseBody()).build()

    @Test fun metadataDoesNotChangePlaybackClient() {
        val original = OkHttpClient.Builder().connectTimeout(8, java.util.concurrent.TimeUnit.SECONDS).build()
        val metadata = original.xtreamMetadataClient()
        assertEquals(8_000, original.connectTimeoutMillis)
        assertEquals(30_000, metadata.connectTimeoutMillis)
        assertEquals(90_000, metadata.readTimeoutMillis)
        assertFalse(metadata.followRedirects)
        assertEquals(original.proxySelector, metadata.proxySelector)
        assertEquals(original.dns, metadata.dns)
    }

    @Test fun timeoutThenSuccessWithCustomUserAgent() {
        var calls = 0
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            calls++
            assertEquals("Custom/1", chain.request().header("User-Agent"))
            if (calls == 1) throw SocketTimeoutException("test")
            reply(chain.request())
        }.build().xtreamMetadataClient()
        client.getXtreamOrThrow("http://example.test/player_api.php?action=get_live_categories", "Custom/1", "Categories").use {
            assertEquals("[]", it.body.string())
        }
        assertEquals(2, calls)
    }

    @Test fun retryStopsAndDoesNotLeakCredentials() {
        var calls = 0
        val client = OkHttpClient.Builder().addInterceptor {
            calls++
            throw SocketTimeoutException("private-password")
        }.build().xtreamMetadataClient()
        val error = runCatching {
            client.getXtreamOrThrow("http://example.test/player_api.php?password=private-password", null, "Categories")
        }.exceptionOrNull()!!
        assertTrue(error is SyncException)
        assertFalse(error.message.orEmpty().contains("private-password"))
        assertEquals(2, calls)
    }

    @Test fun redirectUpgradeAllowedButDowngradeRejected() {
        val requests = mutableListOf<String>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            requests += req.url.scheme
            reply(req, 302, if (req.url.isHttps) "http://example.test/again" else "https://example.test/secure")
        }.build().xtreamMetadataClient()
        val error = runCatching { client.getXtreamOrThrow("http://example.test/start", null, "Account") }.exceptionOrNull()
        assertTrue(error is SyncException)
        assertEquals(listOf("http", "https"), requests)
    }

    @Test fun tlsFailureIsNotRetried() {
        var calls = 0
        val client = OkHttpClient.Builder().addInterceptor {
            calls++
            throw SSLHandshakeException("certificate")
        }.build().xtreamMetadataClient()
        val error = runCatching { client.getXtreamOrThrow("https://example.test/player_api.php", null, "Account") }.exceptionOrNull()
        assertTrue(error is SyncException)
        assertEquals(1, calls)
    }
}
