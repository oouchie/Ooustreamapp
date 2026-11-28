package com.ooustream.iptv.player

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

/**
 * Why a stream failed, for a player that does not hand us HTTP errors (libVLC reports only
 * "EncounteredError"). One small range request, made only AFTER the player has stopped so a
 * 1-connection account never holds two connections, and closed at once.
 *
 * The customer messages are the Classic player's (`OoustreamPlaybackFragment.causeChainMessage`),
 * each of which comes from a real report.
 */
object StreamErrorProbe {

    /** What the probe saw. Kept separate from the wording so [explain] is a pure function. */
    sealed class Outcome {
        data class Http(val code: Int, val contentType: String?) : Outcome()
        data class HostUnresolved(val host: String?) : Outcome()
        object Tls : Outcome()
        object Refused : Outcome()
        object Timeout : Outcome()
        data class Other(val error: String) : Outcome()
    }

    data class Explanation(
        val message: String,
        /** True when retrying the same request can never work (4xx, a dead listing). */
        val permanent: Boolean,
        /** Diagnostic event to log, when this case has one of its own. */
        val event: String? = null,
        val detail: String = "",
    )

    const val DEAD_LISTING = "This title isn't available from your provider right now. " +
        "Try another title, or let your provider know."
    const val GENERIC = "This stream couldn't be played. Try again, or choose a different stream."

    suspend fun probe(client: OkHttpClient, url: String): Outcome = withContext(Dispatchers.IO) {
        try {
            val c = client.newBuilder().callTimeout(8, TimeUnit.SECONDS).build()
            val req = Request.Builder().url(url)
                .header("User-Agent", StreamingDataFactories.vlcUserAgent)
                .header("Range", "bytes=0-1")
                .build()
            c.newCall(req).execute().use { Outcome.Http(it.code, it.header("Content-Type")) }
        } catch (e: UnknownHostException) {
            Outcome.HostUnresolved(Regex("\"([^\"]+)\"").find(e.message.orEmpty())?.groupValues?.get(1)
                ?: e.message?.substringBefore(':')?.trim()?.takeIf { it.contains('.') })
        } catch (e: SSLException) {
            Outcome.Tls
        } catch (e: ConnectException) {
            Outcome.Refused
        } catch (e: SocketTimeoutException) {
            Outcome.Timeout
        } catch (e: java.io.InterruptedIOException) {
            Outcome.Timeout   // callTimeout
        } catch (e: Exception) {
            Outcome.Other("${e.javaClass.simpleName}: ${e.message}")
        }
    }

    /** [ourHost] = the panel host in the stream URL (a different failing host is the provider's). */
    fun explain(o: Outcome, ourHost: String?): Explanation = when (o) {
        is Outcome.Http -> explainHttp(o)
        is Outcome.HostUnresolved ->
            if (o.host != null && ourHost != null && !o.host.equals(ourHost, ignoreCase = true)) {
                Explanation(
                    "Your provider's stream server can't be reached right now. " +
                        "This isn't your internet — try again in a few minutes.",
                    permanent = false, event = "PROVIDER_STREAM_HOST_UNRESOLVED",
                    detail = "host=${o.host}, server=$ourHost"
                )
            } else Explanation("Can't reach the server. Check your WiFi or DNS settings.", permanent = false)
        Outcome.Tls -> Explanation(
            "Secure connection failed. Check your device's date and time, then try again.", permanent = false
        )
        Outcome.Refused -> Explanation(
            "Couldn't connect to the server. It may be offline — try again in a moment.", permanent = false
        )
        Outcome.Timeout -> Explanation(
            "Server is too slow to respond. Check your connection or try a different stream.", permanent = false
        )
        is Outcome.Other -> Explanation(GENERIC, permanent = false, detail = o.error)
    }

    private fun explainHttp(o: Outcome.Http): Explanation {
        val c = o.code
        return when {
            // 200/206 with an HTML body: the provider lists the title but serves nothing (v4.2.2).
            c in 200..299 && o.contentType?.contains("text/html", ignoreCase = true) == true ->
                Explanation(DEAD_LISTING, permanent = true, event = "PROVIDER_DEAD_LISTING",
                    detail = "reason=html_200, code=$c")
            c in 200..399 -> Explanation(GENERIC, permanent = false, detail = "reachable code=$c type=${o.contentType}")
            // 400 = a title the delivery node refuses to serve (v4.2.15, Professor T S5).
            c == 400 -> Explanation(DEAD_LISTING, permanent = true, event = "PROVIDER_DEAD_LISTING",
                detail = "reason=http_400")
            c == 401 || c == 403 -> Explanation(
                "Access denied. Your subscription may not include this title — contact your provider.", permanent = true)
            c == 404 -> Explanation("This title isn't available on the server. Contact your provider.", permanent = true)
            c == 407 -> Explanation(
                "Your provider refused this stream. Try again in a minute, or contact your provider.", permanent = false)
            c == 408 -> Explanation("Request timed out. Check your connection and try again.", permanent = false)
            c == 409 || c == 429 -> Explanation(
                "Too many connections on your account. Close Ooustream on your other devices and try again.",
                permanent = false)
            c == 551 -> Explanation(
                "This title is unavailable right now. Your account may have hit its connection limit — " +
                    "close Ooustream on your other devices, then try again.", permanent = false)
            c in 500..599 -> Explanation("The server is having issues. Try again in a minute.", permanent = false)
            else -> Explanation("Server returned error $c. Try again or contact your provider.", permanent = c in 400..499)
        }
    }
}
