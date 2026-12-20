package com.ishar.doom

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.SurfaceView
import android.view.View
import android.webkit.CookieManager
import android.widget.FrameLayout
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector

/**
 * One reusable ExoPlayer for the native video handoff (Doom 1.0.12).
 *
 * Rules, from the Fase 0 verdict:
 * - Hardware decoders only: a software decode on this 32-bit TV would
 *   stutter, so OMX.google / c2.android decoders are filtered out. If
 *   no hardware decoder exists for the stream, the attempt fails and the
 *   caller falls back to the page player instead of playing badly.
 * - H264 capped at 1080p: the track selector refuses anything larger,
 *   so a 4K variant never starts a decode the TV cannot finish.
 * - Cookies from the WebView are sent with the stream request, so an
 *   authenticated playlist can load without a separate login.
 * - Each source gets 15 s to reach READY; a timeout counts as a failure
 *   and moves to the next source in the chain.
 *
 * The player renders into its own [view] (a SurfaceView in a fullscreen
 * FrameLayout). It owns no keys: Back is handled by the activity, which
 * calls [close].
 */
internal class NativeVideoPlayer(
    context: Context,
    private val userAgent: String,
    private val chain: VideoSourceChain,
    private val startPositionMs: Long,
    private val onClosed: (positionMs: Long) -> Unit,
    private val onFailed: () -> Unit,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val appContext = context.applicationContext
    private var closed = false

    private val trackSelector = DefaultTrackSelector(appContext).apply {
        parameters = DefaultTrackSelector.Parameters.Builder(appContext)
            .setMaxVideoSize(1920, 1080)
            .build()
    }

    // Cookie computed once from the first source: every source in the chain
    // is video.twimg.com (one host), so the cookie is the same for all of
    // them. The media source factory can only be set on ExoPlayer.Builder
    // at build time — there is no per-attempt setter on ExoPlayer itself.
    private val mediaSourceFactory: DefaultMediaSourceFactory = run {
        val firstUrl = chain.current()?.url
        val cookie = firstUrl?.let { CookieManager.getInstance().getCookie(it) }
        val dataSourceFactory = DefaultHttpDataSource.Factory()
            .setUserAgent(userAgent)
            .apply {
                if (!cookie.isNullOrBlank()) {
                    setDefaultRequestProperties(mapOf("Cookie" to cookie))
                }
            }
        DefaultMediaSourceFactory(dataSourceFactory)
    }

    private val player: ExoPlayer = ExoPlayer.Builder(appContext)
        .setRenderersFactory(
            DefaultRenderersFactory(appContext)
                .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF)
                .setMediaCodecSelector(HardwareOnlyMediaCodecSelector()),
        )
        .setTrackSelector(trackSelector)
        .setMediaSourceFactory(mediaSourceFactory)
        .build()

    val view: View = FrameLayout(appContext).apply {
        setBackgroundColor(android.graphics.Color.BLACK)
        addView(
            SurfaceView(appContext).also { surface ->
                player.setVideoSurfaceView(surface)
            },
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            ),
        )
    }

    private val timeoutRunnable = Runnable {
        if (!closed) onAttemptFailed()
    }

    private val listener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_READY) {
                mainHandler.removeCallbacks(timeoutRunnable)
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            onAttemptFailed()
        }
    }

    init {
        player.addListener(listener)
        loadCurrent()
    }

    fun togglePlayback() {
        if (closed) return
        if (player.isPlaying) player.pause() else player.play()
    }

    fun pause() {
        if (!closed) player.pause()
    }

    fun play() {
        if (!closed) player.play()
    }

    val isPlaying: Boolean get() = !closed && player.isPlaying
    val currentPositionMs: Long get() = if (closed) 0L else player.currentPosition

    /** User pressed Back: stop, release, report where playback reached. */
    fun close() {
        if (closed) return
        closed = true
        val position = player.currentPosition
        mainHandler.removeCallbacks(timeoutRunnable)
        player.removeListener(listener)
        player.release()
        onClosed(position)
    }

    /** Silent release (activity is being destroyed): no callbacks. */
    fun release() {
        if (closed) return
        closed = true
        mainHandler.removeCallbacks(timeoutRunnable)
        player.removeListener(listener)
        player.release()
    }

    private fun loadCurrent() {
        val source = chain.current() ?: run {
            closed = true
            onFailed()
            return
        }
        player.setMediaItem(MediaItem.fromUri(Uri.parse(source.url)))
        player.seekTo(startPositionMs)
        player.prepare()
        player.play()
        mainHandler.removeCallbacks(timeoutRunnable)
        mainHandler.postDelayed(timeoutRunnable, ATTEMPT_TIMEOUT_MILLIS)
    }

    private fun onAttemptFailed() {
        if (closed) return
        mainHandler.removeCallbacks(timeoutRunnable)
        val next = chain.advance()
        if (next == null) {
            closed = true
            player.removeListener(listener)
            player.release()
            onFailed()
        } else {
            loadCurrent()
        }
    }

    /**
     * Hardware decoders only: software decoders (OMX.google.*, c2.android.*)
     * are dropped, so a stream with no hardware decoder fails cleanly
     * instead of stuttering through software on the TV.
     */
    private class HardwareOnlyMediaCodecSelector(
        private val fallback: MediaCodecSelector = MediaCodecSelector.DEFAULT,
    ) : MediaCodecSelector {
        override fun getDecoderInfos(
            mimeType: String,
            requiresSecureDecoder: Boolean,
            requiresTunnelingDecoder: Boolean,
        ): List<MediaCodecInfo> =
            fallback.getDecoderInfos(mimeType, requiresSecureDecoder, requiresTunnelingDecoder)
                .filter { info ->
                    !info.name.startsWith("OMX.google.") &&
                        !info.name.startsWith("c2.android.")
                }
    }

    private companion object {
        const val ATTEMPT_TIMEOUT_MILLIS = 15_000L
    }
}
