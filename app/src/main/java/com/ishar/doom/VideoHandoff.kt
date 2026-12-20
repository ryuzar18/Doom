package com.ishar.doom

import java.net.URI

/**
 * Native video handoff (Doom 1.0.12): when X's immersive viewer is open,
 * try playing the current video in ExoPlayer (hardware decode on the TV)
 * instead of the WebView. Everything here is pure Kotlin so it is unit
 * testable; the Android parts live in [NativeVideoPlayer] and
 * [BrowserFrame].
 *
 * What the source could prove, and what it could not (Fase 0 verdict):
 * the sniffer sees every subresource, cookies are available to ExoPlayer,
 * and video.twimg.com is never blocked — but whether X sets <video>.src
 * to blob: (MSE), whether the playlist needs a guest token beyond the
 * cookie, and whether the TV decodes in hardware can only be learned by
 * trying. So a failed native attempt always falls back to the page player
 * ([NativeVideoSession.pageOnly]): the video keeps playing in the WebView.
 */

/** One playable stream: an HLS playlist or a direct mp4 file. */
internal enum class VideoSourceKind {
    HLS,
    MP4,
}

internal data class VideoSource(val kind: VideoSourceKind, val url: String)

internal object VideoSourceSniffer {
    /**
     * Accepts only video streams from X's own media host. Anything else —
     * images, other hosts, blob: URLs (MSE, unplayable outside the page),
     * plain http — is not a handoff candidate.
     */
    fun sniff(url: String?): VideoSource? {
        if (url.isNullOrBlank()) return null
        val uri = runCatching { URI(url) }.getOrNull() ?: return null
        if (!uri.scheme.equals("https", ignoreCase = true)) return null
        if (uri.host?.lowercase() != "video.twimg.com") return null
        val path = uri.path?.lowercase() ?: return null
        return when {
            path.endsWith(".m3u8") -> VideoSource(VideoSourceKind.HLS, url)
            path.endsWith(".mp4") -> VideoSource(VideoSourceKind.MP4, url)
            else -> null
        }
    }
}

internal object VideoHandoff {
    const val MAX_SOURCES = 3

    /**
     * Ordered sources for one handoff attempt. The page video's own
     * currentSrc comes first when it is a direct http(s) file (mp4, or an
     * .m3u8 the page itself resolved); sniffed network URLs follow.
     * A blob: src is skipped — ExoPlayer cannot play an MSE blob.
     * Duplicates are dropped and the list is capped at [MAX_SOURCES].
     */
    fun buildSources(pageVideoSrc: String?, sniffed: List<VideoSource>): List<VideoSource> {
        val ordered = mutableListOf<VideoSource>()
        val pageSource = pageVideoSrc
            ?.takeIf { it.startsWith("https://") }
            ?.let { VideoSourceSniffer.sniff(it) }
        if (pageSource != null) ordered.add(pageSource)
        for (candidate in sniffed) {
            if (ordered.none { it.url == candidate.url }) ordered.add(candidate)
        }
        return ordered.take(MAX_SOURCES)
    }
}

/**
 * Walks the ordered sources one by one: each attempt gets one source,
 * and one failure moves to the next. At most [VideoHandoff.MAX_SOURCES]
 * attempts, each with its own 15 s timeout (enforced by the player).
 */
internal class VideoSourceChain(sources: List<VideoSource>) {
    private val ordered = sources.take(VideoHandoff.MAX_SOURCES)
    private var index = 0

    val size: Int get() = ordered.size
    val attemptsMade: Int get() = index

    fun current(): VideoSource? = ordered.getOrNull(index)

    /** Moves to the next source; null when none is left. */
    fun advance(): VideoSource? {
        index++
        return current()
    }

    fun exhausted(): Boolean = index >= ordered.size
}

/**
 * Per-viewer-session native playback state. A failed native attempt
 * marks the current viewer session page-only: the video stays in the
 * WebView and no further handoff is attempted until the viewer closes
 * and a new video opens.
 */
internal class NativeVideoSession {
    var pageOnly: Boolean = false
        private set

    fun markNativeFailed() {
        pageOnly = true
    }

    fun onViewerClosed() {
        pageOnly = false
    }

    fun retryAllowed(): Boolean = pageOnly
}

/**
 * Last browser position, saved before the renderer process dies and
 * restored after the activity recreates. Serialized as
 * "scrollY\\nurl" so it survives in SharedPreferences as one string;
 * parse returns null for anything malformed instead of crashing.
 */
internal data class SavedBrowserPosition(val url: String, val scrollY: Int) {
    fun serialize(): String = "$scrollY\n$url"

    companion object {
        fun parse(raw: String?): SavedBrowserPosition? {
            if (raw.isNullOrBlank()) return null
            val newline = raw.indexOf('\n')
            if (newline <= 0) return null
            val scrollY = raw.substring(0, newline).toIntOrNull() ?: return null
            if (scrollY < 0) return null
            val url = raw.substring(newline + 1)
            if (url.isBlank() || !url.startsWith("https://")) return null
            return SavedBrowserPosition(url = url, scrollY = scrollY)
        }
    }
}
