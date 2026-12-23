package app.tiviate.data.sync

import android.os.Build
import app.tiviate.BuildConfig
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.net.Inet4Address
import java.net.InetAddress
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

object HttpClients {

    val defaultUserAgent: String =
        "${app.tiviate.APP_NAME}/${BuildConfig.VERSION_NAME} (Linux; Android ${Build.VERSION.RELEASE}) ExoPlayerLib/1.11.1"

    /**
     * One shared client (one connection pool) for playlists, guides, logos and streams.
     * Follows http↔https redirects, which IPTV providers and CDNs use heavily.
     */
    fun create(userAgent: String = defaultUserAgent): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .retryOnConnectionFailure(true)
        .dns(Ipv4FirstDns())
        .cookieJar(SessionCookies())
        .addInterceptor { chain ->
            val req = chain.request()
            chain.proceed(if (req.header("User-Agent") == null) req.newBuilder().header("User-Agent", userAgent).build() else req)
        }
        .build()
}

/**
 * Lists IPv4 addresses before IPv6 ones. Networks with half-working IPv6 (and the Android emulator)
 * accept IPv6 connections that never deliver data, which stalls logos and streams; IPv6 stays as the
 * fallback when a host has no IPv4 address or IPv4 fails.
 */
class Ipv4FirstDns(private val delegate: Dns = Dns.SYSTEM) : Dns {
    override fun lookup(hostname: String): List<InetAddress> {
        val (v4, other) = delegate.lookup(hostname).partition { it is Inet4Address }
        return v4 + other
    }
}

/**
 * The cookies servers set, sent back to them until Tiviate closes, as browsers and other players do: some providers set
 * a session cookie on one request (a playlist, an "activate" channel) and refuse the streams without it. Memory only.
 */
class SessionCookies : okhttp3.CookieJar {
    // Many connections at once: a CopyOnWriteArrayList's removeAll {} from two of them closed Tiviate (report #249).
    private val jar = ArrayList<okhttp3.Cookie>()

    @Synchronized
    override fun saveFromResponse(url: okhttp3.HttpUrl, cookies: List<okhttp3.Cookie>) {
        for (c in cookies) {
            jar.removeAll { it.name == c.name && it.domain == c.domain && it.path == c.path }
            if (c.expiresAt > System.currentTimeMillis()) jar += c
        }
    }

    @Synchronized
    override fun loadForRequest(url: okhttp3.HttpUrl): List<okhttp3.Cookie> {
        val now = System.currentTimeMillis()
        jar.removeAll { it.expiresAt <= now }
        return jar.filter { it.matches(url) }
    }
}

/** A sync failure with a message suitable to show the user. */
class SyncException(message: String, cause: Throwable? = null) : IOException(message, cause)

/** Executes a GET and returns the open response; throws [SyncException] for non-2xx statuses. */
internal fun OkHttpClient.getOrThrow(url: String, userAgent: String?, what: String): Response {
    val request = Request.Builder().url(url).apply { if (!userAgent.isNullOrBlank()) header("User-Agent", userAgent) }.build()
    val response = try {
        newCall(request).execute()
    } catch (e: IOException) {
        throw SyncException("$what download failed: ${e.message ?: e.javaClass.simpleName}", e)
    }
    if (!response.isSuccessful) {
        response.close()
        throw SyncException("$what download failed: HTTP ${response.code}")
    }
    return response
}


/** Xtream metadata has its own limits; never change the player/shield transport. */
internal fun OkHttpClient.xtreamMetadataClient(): OkHttpClient = newBuilder()
    .connectTimeout(30, TimeUnit.SECONDS)
    .readTimeout(90, TimeUnit.SECONDS)
    .callTimeout(120, TimeUnit.SECONDS)
    .followRedirects(false) // Handle redirects explicitly to prohibit HTTPS -> HTTP.
    .retryOnConnectionFailure(true) // System DNS, proxy selector and alternative IP routes.
    .build()

private const val XTREAM_USER_AGENT = "GalileoSafeIPTV/1.0 (Linux; Android) ExoPlayerLib/1.11.1"

internal fun IOException.isXtreamConnectionFailure(): Boolean =
    this is java.net.ConnectException || this is java.net.SocketTimeoutException ||
        this is java.net.NoRouteToHostException || this is java.net.UnknownHostException

/** A bounded retry for GET metadata only; no credentials or raw exception text in UI/log messages. */
internal fun OkHttpClient.getXtreamOrThrow(url: String, userAgent: String?, what: String): Response {
    var request = try {
        Request.Builder().url(url).header("User-Agent", userAgent?.takeIf { it.isNotBlank() } ?: XTREAM_USER_AGENT).build()
    } catch (e: IllegalArgumentException) {
        throw SyncException("$what: invalid server address / عنوان السيرفر غير صحيح")
    }
    var redirects = 0
    var retried = false
    while (true) {
        val response = try {
            newCall(request).execute()
        } catch (e: IOException) {
            if (!retried && e.isXtreamConnectionFailure()) {
                retried = true
                continue
            }
            val reason = when (e) {
                is javax.net.ssl.SSLException -> "TLS certificate or handshake error / خطأ شهادة أو اتصال مشفر"
                is java.net.UnknownHostException -> "DNS lookup failed / تعذر الوصول لاسم السيرفر"
                is java.net.SocketTimeoutException -> "Connection or response timed out / انتهت مهلة الاتصال أو الرد"
                is java.net.ConnectException, is java.net.NoRouteToHostException -> "Cannot reach server (check network, port or proxy) / تعذر الاتصال بالسيرفر"
                else -> "Network request failed / فشل طلب الشبكة"
            }
            throw SyncException("$what: ${request.url.host}:${request.url.port} - $reason", e)
        }
        if (response.isSuccessful) return response
        val code = response.code
        if (code in listOf(301, 302, 303, 307, 308)) {
            val next = response.header("Location")?.let { request.url.resolve(it) }
            response.close()
            if (next == null || ++redirects > 5 || (request.url.isHttps && !next.isHttps)) {
                throw SyncException("$what: unsafe or invalid redirect / إعادة توجيه غير آمنة أو غير صالحة")
            }
            request = request.newBuilder().url(next).build()
            continue
        }
        response.close()
        if (!retried && code in listOf(502, 503, 504)) {
            retried = true
            continue
        }
        throw SyncException("$what: HTTP $code / خطأ استجابة السيرفر")
    }
}
