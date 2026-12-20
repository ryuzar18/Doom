package com.ishar.doom

import android.content.Context
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Remote selector config (Doom 1.0.14, Fase 4).
 *
 * The numbers the X page automation tunes by — viewer path, snap search
 * depth, visibility thresholds, volume cap — used to be hardcoded in
 * [XPageAutomation]. They now live in a versioned JSON file in this repo
 * (config/selectors-v1.json), so when X changes its DOM the config can be
 * updated in the repo without shipping a new APK.
 *
 * Trust rules, enforced by [SelectorConfig.resolve]:
 * - The downloaded bytes must match the SHA-256 published next to the
 *   config (config/selectors-v1.json.sha256). A mismatch is rejected.
 * - The downloaded version must not be older than the config already in
 *   use. An older version is rejected.
 * - Any failure (offline, bad hash, bad JSON) keeps the bundled config:
 *   the app never runs without a config and never trusts an unverified one.
 *
 * Everything here is pure Kotlin except [SelectorConfigLoader], which does
 * the network and file I/O on the caller's (background) thread.
 */
internal data class SelectorConfig(
    val version: Int,
    val viewerPath: String,
    val snapSearchDepth: Int,
    val scrollSlackPx: Int,
    val visibilityThreshold: Double,
    val minVisibleFraction: Double,
    val viewerFillFraction: Double,
    val controlsIdleMs: Long,
    val volumeCap: Double,
) {
    companion object {
        /** The values the automation used when they were hardcoded. */
        val DEFAULT = SelectorConfig(
            version = 1,
            viewerPath = "/mediaviewer",
            snapSearchDepth = 12,
            scrollSlackPx = 40,
            visibilityThreshold = 0.25,
            minVisibleFraction = 0.05,
            viewerFillFraction = 0.9,
            controlsIdleMs = 3_500L,
            volumeCap = 0.5,
        )

        /** Minimal flat-JSON parser for our own generated file. Null on anything malformed. */
        fun parse(json: String?): SelectorConfig? {
            if (json.isNullOrBlank()) return null
            val version = intField(json, "version") ?: return null
            val viewerPath = stringField(json, "viewerPath") ?: return null
            val snapSearchDepth = intField(json, "snapSearchDepth") ?: return null
            val scrollSlackPx = intField(json, "scrollSlackPx") ?: return null
            val visibilityThreshold = doubleField(json, "visibilityThreshold") ?: return null
            val minVisibleFraction = doubleField(json, "minVisibleFraction") ?: return null
            val viewerFillFraction = doubleField(json, "viewerFillFraction") ?: return null
            val controlsIdleMs = longField(json, "controlsIdleMs") ?: return null
            val volumeCap = doubleField(json, "volumeCap") ?: return null
            if (version < 1 || viewerPath.isBlank() || snapSearchDepth < 1 ||
                scrollSlackPx < 0 || visibilityThreshold <= 0.0 ||
                visibilityThreshold > 1.0 || minVisibleFraction < 0.0 ||
                minVisibleFraction > 1.0 || viewerFillFraction <= 0.0 ||
                viewerFillFraction > 1.0 || controlsIdleMs < 0 || volumeCap <= 0.0 ||
                volumeCap > 1.0
            ) {
                return null
            }
            return SelectorConfig(
                version = version,
                viewerPath = viewerPath,
                snapSearchDepth = snapSearchDepth,
                scrollSlackPx = scrollSlackPx,
                visibilityThreshold = visibilityThreshold,
                minVisibleFraction = minVisibleFraction,
                viewerFillFraction = viewerFillFraction,
                controlsIdleMs = controlsIdleMs,
                volumeCap = volumeCap,
            )
        }

        /** Lowercase hex SHA-256 of the exact bytes. */
        fun sha256Hex(bytes: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
            return digest.joinToString("") { "%02x".format(it) }
        }

        /**
         * The config to use. The remote text wins only when its bytes match
         * the published hash AND its version is not older than [current].
         * Anything else keeps [current].
         */
        fun resolve(current: SelectorConfig, remoteJson: String?, remoteHashHex: String?): SelectorConfig {
            if (remoteJson.isNullOrBlank() || remoteHashHex.isNullOrBlank()) return current
            val remoteBytes = remoteJson.toByteArray(Charsets.UTF_8)
            if (sha256Hex(remoteBytes) != remoteHashHex.trim().lowercase()) return current
            val remote = parse(remoteJson) ?: return current
            if (remote.version < current.version) return current
            return remote
        }

        private fun stringField(json: String, name: String): String? {
            val match = Regex("\"$name\"\\s*:\\s*\"([^\"]*)\"").find(json) ?: return null
            return match.groupValues[1]
        }

        private fun numberField(json: String, name: String): String? {
            val match = Regex("\"$name\"\\s*:\\s*([0-9]+(?:\\.[0-9]+)?)").find(json) ?: return null
            return match.groupValues[1]
        }

        private fun intField(json: String, name: String): Int? =
            numberField(json, name)?.toIntOrNull()

        private fun longField(json: String, name: String): Long? =
            numberField(json, name)?.toLongOrNull()

        private fun doubleField(json: String, name: String): Double? =
            numberField(json, name)?.toDoubleOrNull()
    }
}

/** Downloads the remote config, verifies it, and keeps a local cache. Runs on the caller's thread. */
internal object SelectorConfigLoader {
    const val REMOTE_CONFIG_URL =
        "https://raw.githubusercontent.com/ryuzar18/Doom/main/config/selectors-v1.json"
    const val REMOTE_HASH_URL =
        "https://raw.githubusercontent.com/ryuzar18/Doom/main/config/selectors-v1.json.sha256"
    const val BUNDLED_ASSET = "selectors-v1.json"
    const val CACHED_FILE = "selectors-v1.json"
    private const val CONNECT_TIMEOUT_MILLIS = 5_000
    private const val READ_TIMEOUT_MILLIS = 5_000

    /**
     * Load order: cached file (if any) -> bundled asset -> [SelectorConfig.DEFAULT].
     * Then the remote file is tried once; a verified, not-older remote config
     * replaces the result and is written to the cache for the next launch.
     * Never throws: every failure returns the best config found so far.
     */
    fun load(context: Context): SelectorConfig {
        var current = SelectorConfig.DEFAULT
        runCatching {
            val cached = File(context.filesDir, CACHED_FILE)
            if (cached.exists()) {
                SelectorConfig.parse(cached.readText())?.let { current = it }
            }
        }
        runCatching {
            context.assets.open(BUNDLED_ASSET).bufferedReader().use { reader ->
                SelectorConfig.parse(reader.readText())?.let { bundled ->
                    if (bundled.version >= current.version) current = bundled
                }
            }
        }
        val remoteJson = runCatching { fetchText(REMOTE_CONFIG_URL) }.getOrNull()
        val remoteHash = runCatching { fetchText(REMOTE_HASH_URL) }.getOrNull()
        val resolved = SelectorConfig.resolve(current, remoteJson, remoteHash)
        if (resolved !== current && remoteJson != null) {
            runCatching {
                File(context.filesDir, CACHED_FILE).writeText(remoteJson)
            }
        }
        return resolved
    }

    private fun fetchText(urlString: String): String? {
        val connection = URL(urlString).openConnection() as? HttpURLConnection ?: return null
        connection.connectTimeout = CONNECT_TIMEOUT_MILLIS
        connection.readTimeout = READ_TIMEOUT_MILLIS
        connection.setRequestProperty("User-Agent", "Doom-TV-App")
        return try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) return null
            connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }
}
