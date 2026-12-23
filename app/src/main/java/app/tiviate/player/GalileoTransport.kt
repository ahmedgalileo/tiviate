package app.tiviate.player

import java.io.IOException
import java.net.SocketTimeoutException
import java.net.ConnectException
import java.net.UnknownHostException
import java.net.NoRouteToHostException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

internal class ShieldTransportException(val reason: String, cause: Throwable? = null) : IOException(reason, cause)

/** Keep the app's DNS, cookie jar, proxy and certificate validation. No total timeout for a live body. */
internal fun OkHttpClient.protectedStreamClient(): OkHttpClient = newBuilder()
    .connectTimeout(30, TimeUnit.SECONDS)
    .readTimeout(45, TimeUnit.SECONDS)
    .callTimeout(0, TimeUnit.SECONDS)
    .followRedirects(false)
    .retryOnConnectionFailure(true)
    .build()

internal fun protectedNetworkReason(error: Throwable): String = when (error) {
    is ShieldTransportException -> error.reason
    is SSLException -> "Protected stream TLS validation failed"
    is UnknownHostException -> "Protected stream DNS lookup failed"
    is SocketTimeoutException -> "Protected stream connection or response timed out"
    is ConnectException, is NoRouteToHostException -> "Protected stream server unreachable"
    else -> "Stream read or format failed"
}

internal fun canRetryProtectedConnection(error: IOException): Boolean =
    error is SocketTimeoutException || error is ConnectException ||
        error is NoRouteToHostException || error is UnknownHostException ||
        (error is ShieldTransportException && error.reason in setOf("Protected stream HTTP 404", "Protected stream HTTP 415", "Protected stream HTTP 502", "Protected stream HTTP 503", "Protected stream HTTP 504"))

/** Explicit redirects allow HTTPS upgrades, never downgrades; drop provider secrets on origin change. */
internal fun OkHttpClient.openProtectedStream(
    url: String, userAgent: String, headers: Map<String, String>, onCall: (Call) -> Unit = {},
): Response {
    var request = Request.Builder().url(url).header("User-Agent", userAgent).apply {
        headers.forEach { (k, v) -> header(k, v) }
    }.build()
    var redirects = 0
    while (true) {
        val call = newCall(request)
        onCall(call)
        val response = call.execute()
        if (response.isSuccessful) return response
        val code = response.code
        if (code in setOf(301, 302, 303, 307, 308)) {
            val next = response.header("Location")?.let { request.url.resolve(it) }
            response.close()
            if (next == null || ++redirects > 5 || (request.url.isHttps && !next.isHttps))
                throw ShieldTransportException("Protected stream redirect rejected")
            val sameOrigin = next.scheme == request.url.scheme && next.host == request.url.host && next.port == request.url.port
            request = if (sameOrigin) request.newBuilder().url(next).build()
                else Request.Builder().url(next).header("User-Agent", userAgent).build()
            continue
        }
        response.close()
        throw ShieldTransportException("Protected stream HTTP $code")
    }
}
