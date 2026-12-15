package com.arflix.tv.youtube

import android.util.Log
import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException

/** Application interceptor: automatic OkHttp redirects remain disabled. */
internal class YoutubeMediaRedirectInterceptor(private val live: Boolean = false, private val proxyOrigin: String? = null) : Interceptor {
    private fun validate(url: String) = when {
        proxyOrigin != null -> directfinYoutubeMediaUrl(url, proxyOrigin)
        live -> directYoutubeLiveUrl(url)
        else -> directYoutubeMediaUrl(url)
    }
    override fun intercept(chain: Interceptor.Chain): Response {
        var request = chain.request()
        if (request.method !in setOf("GET", "HEAD") || validate(request.url.toString()) == null) {
            throw IOException("Invalid YouTube media request")
        }
        // Directfin media grants already authorize playback. Never follow redirects or attach a reusable key.
        if (proxyOrigin != null) return chain.proceed(request.newBuilder()
            .removeHeader("X-Directfin-API-Key").removeHeader("Authorization").removeHeader("Cookie")
            .removeHeader("Proxy-Authorization").removeHeader("Host").build())
        val visited = mutableSetOf(request.url)
        var followed = 0
        while (true) {
            val response = chain.proceed(request)
            if (response.code !in setOf(301, 302, 303, 307, 308)) return response
            val target = youtubeMediaRedirect(request.url.toString(), response.header("Location"), response.code, followed, live)
            val next = target?.let { url ->
                runCatching {
                    request.newBuilder().url(url)
                        .removeHeader("Authorization").removeHeader("Cookie")
                        .removeHeader("Proxy-Authorization").removeHeader("Host")
                        .build()
                }.getOrNull()
            }
            if (next == null || validate(next.url.toString()) == null || !visited.add(next.url)) {
                // Return the original HTTP status to Media3. Never log signed URLs or response headers.
                Log.w("ArvioInvidious", "CDN redirect blocked (HTTP ${response.code}, hop ${followed + 1}; invalid destination, loop or limit)")
                return response
            }
            // Application interceptors may proceed again only after closing the previous response.
            response.close()
            followed++
            request = next // Retains the original GET/HEAD method and Range header.
        }
    }
}
