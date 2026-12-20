package com.ishar.doom

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoHandoffTest {

    @Test
    fun snifferAcceptsOnlyVideoTwimgStreams() {
        assertEquals(
            VideoSource(VideoSourceKind.HLS, "https://video.twimg.com/amplify_video/123/720x720/abc.m3u8"),
            VideoSourceSniffer.sniff("https://video.twimg.com/amplify_video/123/720x720/abc.m3u8"),
        )
        assertEquals(
            VideoSource(VideoSourceKind.MP4, "https://video.twimg.com/amplify_video/123/720x720/abc.mp4"),
            VideoSourceSniffer.sniff("https://video.twimg.com/amplify_video/123/720x720/abc.mp4"),
        )
        // Query strings do not change the kind: the path still ends .mp4.
        assertEquals(
            VideoSourceKind.MP4,
            VideoSourceSniffer.sniff("https://video.twimg.com/ext_tw_video/1/pu/vid/avc1/720x720/x.mp4?tag=12")?.kind,
        )
    }

    @Test
    fun snifferRejectsEverythingElse() {
        listOf(
            null,
            "",
            // Blob URLs are MSE: unplayable outside the page.
            "blob:https://x.com/1234-5678",
            // Wrong host, even a sibling twimg host.
            "https://pbs.twimg.com/media/xyz.mp4",
            "https://abs.twimg.com/emoji/v2/svg/1f600.svg",
            "https://x.com/video.mp4",
            // Plain http can never load (no cleartext traffic).
            "http://video.twimg.com/amplify_video/123/abc.mp4",
            // Not a video stream.
            "https://video.twimg.com/amplify_video/123/abc.jpg",
            "https://video.twimg.com/amplify_video/123/abc.ts",
            "https://video.twimg.com/amplify_video/123/abc",
            // Lookalike host.
            "https://video.twimg.com.evil.example/abc.mp4",
            "not a url",
        ).forEach { url -> assertNull(url, VideoSourceSniffer.sniff(url)) }
    }

    @Test
    fun handoffPrefersPageSourceThenSniffedAndCapsAtThree() {
        val sniffed = listOf(
            VideoSource(VideoSourceKind.HLS, "https://video.twimg.com/a/1.m3u8"),
            VideoSource(VideoSourceKind.MP4, "https://video.twimg.com/a/2.mp4"),
            VideoSource(VideoSourceKind.MP4, "https://video.twimg.com/a/3.mp4"),
            VideoSource(VideoSourceKind.MP4, "https://video.twimg.com/a/4.mp4"),
        )
        val sources = VideoHandoff.buildSources(
            "https://video.twimg.com/a/2.mp4",
            sniffed,
        )
        assertEquals(3, sources.size)
        // The page video's own src comes first; the duplicate is dropped.
        assertEquals("https://video.twimg.com/a/2.mp4", sources[0].url)
        assertEquals("https://video.twimg.com/a/1.m3u8", sources[1].url)
        assertEquals("https://video.twimg.com/a/3.mp4", sources[2].url)
    }

    @Test
    fun handoffSkipsBlobPageSource() {
        val sources = VideoHandoff.buildSources(
            "blob:https://x.com/1234-5678",
            listOf(VideoSource(VideoSourceKind.HLS, "https://video.twimg.com/a/1.m3u8")),
        )
        assertEquals(1, sources.size)
        assertEquals("https://video.twimg.com/a/1.m3u8", sources[0].url)
    }

    @Test
    fun handoffWithNoCandidatesIsEmpty() {
        assertTrue(VideoHandoff.buildSources(null, emptyList()).isEmpty())
        assertTrue(VideoHandoff.buildSources("blob:https://x.com/1", emptyList()).isEmpty())
    }

    @Test
    fun fallbackChainWalksSourcesAndStopsAfterThree() {
        val chain = VideoSourceChain(
            listOf(
                VideoSource(VideoSourceKind.HLS, "https://video.twimg.com/a/1.m3u8"),
                VideoSource(VideoSourceKind.MP4, "https://video.twimg.com/a/2.mp4"),
                VideoSource(VideoSourceKind.MP4, "https://video.twimg.com/a/3.mp4"),
                VideoSource(VideoSourceKind.MP4, "https://video.twimg.com/a/4.mp4"),
            ),
        )
        assertEquals(3, chain.size)
        assertFalse(chain.exhausted())
        assertEquals("https://video.twimg.com/a/1.m3u8", chain.current()?.url)
        assertEquals("https://video.twimg.com/a/2.mp4", chain.advance()?.url)
        assertEquals(1, chain.attemptsMade)
        assertEquals("https://video.twimg.com/a/3.mp4", chain.advance()?.url)
        assertNull(chain.advance())
        assertTrue(chain.exhausted())
    }

    @Test
    fun pageOnlySticksUntilViewerCloses() {
        val session = NativeVideoSession()
        assertFalse(session.pageOnly)
        session.markNativeFailed()
        assertTrue(session.pageOnly)
        assertTrue(session.retryAllowed())
        // A new video (viewer closed and reopened) gets a fresh attempt.
        session.onViewerClosed()
        assertFalse(session.pageOnly)
    }

    @Test
    fun savedPositionRoundTripsAndRejectsGarbage() {
        val saved = SavedBrowserPosition("https://x.com/home", 1234)
        assertEquals(saved, SavedBrowserPosition.parse(saved.serialize()))
        assertEquals(
            SavedBrowserPosition("https://x.com/i/lists/123", 0),
            SavedBrowserPosition.parse("0\nhttps://x.com/i/lists/123"),
        )
        listOf(
            null,
            "",
            "no-newline",
            "abc\nhttps://x.com/home",
            "-5\nhttps://x.com/home",
            "10\nhttp://x.com/home",
            "10\n",
            "10\nx.com/home",
        ).forEach { raw -> assertNull(raw, SavedBrowserPosition.parse(raw)) }
    }

    @Test
    fun backClosesNativeVideoBeforeFullscreenOrHistory() {
        assertEquals(
            BackAction.CLOSE_NATIVE_VIDEO,
            NavigationPolicy.resolveBack(
                isFullscreen = true,
                webViewCanGoBack = true,
                isNativeVideo = true,
            ),
        )
        assertEquals(
            BackAction.HIDE_FULLSCREEN,
            NavigationPolicy.resolveBack(
                isFullscreen = true,
                webViewCanGoBack = true,
                isNativeVideo = false,
            ),
        )
    }
}
