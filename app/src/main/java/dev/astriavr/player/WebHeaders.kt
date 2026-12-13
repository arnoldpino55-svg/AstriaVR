package dev.astriavr.player

import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import org.json.JSONObject

/**
 * HTTP headers (Referer, User-Agent, Cookie) and the stream type captured by the browser for a web
 * video, so Media3 can open streams that check where the request comes from. Kept per URL so the
 * playlist can replay the video later.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
object WebHeaders {
    private const val PREFS = "web-headers"

    fun isWeb(uri: Uri) = uri.scheme == "http" || uri.scheme == "https"

    fun save(context: Context, url: String, headers: Map<String, String>, mime: String?) {
        val json = JSONObject().put("h", JSONObject(headers as Map<*, *>))
        if (mime != null) json.put("m", mime)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(url, json.toString()).apply()
    }

    fun headers(context: Context, url: String): Map<String, String> {
        val text = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(url, null) ?: return emptyMap()
        return runCatching {
            val h = JSONObject(text).optJSONObject("h") ?: return emptyMap()
            h.keys().asSequence().associateWith { h.getString(it) }
        }.getOrDefault(emptyMap())
    }

    private fun storedMime(context: Context, url: String): String? {
        val text = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(url, null) ?: return null
        return runCatching { JSONObject(text).optString("m").takeIf { it.isNotEmpty() } }.getOrNull()
    }

    /** Stream type from the URL: HLS (.m3u8) and DASH (.mpd) need their own Media3 parsers. */
    fun guessMime(url: String): String? {
        val path = Uri.parse(url).path?.lowercase() ?: url.lowercase()
        return when {
            path.endsWith(".m3u8") || url.lowercase().contains(".m3u8") -> MimeTypes.APPLICATION_M3U8
            path.endsWith(".mpd") -> MimeTypes.APPLICATION_MPD
            else -> null
        }
    }

    fun configure(builder: ExoPlayer.Builder, context: Context, uri: Uri) {
        if (!isWeb(uri)) return
        val all = headers(context, uri.toString())
        val http = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15000).setReadTimeoutMs(20000)
            .setDefaultRequestProperties(all.filterKeys { !it.equals("User-Agent", true) })
        all.entries.firstOrNull { it.key.equals("User-Agent", true) }?.let { http.setUserAgent(it.value) }
        builder.setMediaSourceFactory(DefaultMediaSourceFactory(DefaultDataSource.Factory(context, http)))
    }

    fun mediaItem(context: Context, uri: Uri): MediaItem {
        if (!isWeb(uri)) return MediaItem.fromUri(uri)
        val mime = storedMime(context, uri.toString()) ?: guessMime(uri.toString())
        return MediaItem.Builder().setUri(uri).apply { if (mime != null) setMimeType(mime) }.build()
    }
}
