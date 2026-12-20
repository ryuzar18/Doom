package com.ishar.doom

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * In-app update via this repo's own GitHub Releases (Doom 1.0.14, Fase 4).
 *
 * Flow: on launch the app asks api.github.com for the latest release of
 * ryuzar18/Doom. When the release tag is newer than the installed
 * version, an overlay offers "Unduh & pasang". Only after the user taps
 * it does the app download the APK — from github.com/ryuzar18/Doom and
 * nowhere else — verify its SHA-256 against the .sha256 file published
 * in the same release, and only then fire the install intent. A checksum
 * mismatch deletes the file and installs nothing. There is no
 * auto-install and no other download source.
 *
 * The release is published by the build workflow (build.yml): it uploads
 * Doom_vMAJOR_MINOR_PATCH.apk plus Doom_vMAJOR_MINOR_PATCH.apk.sha256
 * (plain hex) to the vMAJOR.MINOR.PATCH tag.
 *
 * Pure logic ([parseTagName], [isNewer], [verifyChecksum]) is unit
 * tested; the network and install parts run on the caller's thread.
 */
internal data class AppUpdateInfo(
    val versionName: String,
    val tag: String,
    val apkUrl: String,
    val sha256Url: String,
)

internal object AppUpdate {
    const val REPO = "ryuzar18/Doom"
    const val LATEST_RELEASE_URL = "https://api.github.com/repos/ryuzar18/Doom/releases/latest"
    const val FILE_PROVIDER_AUTHORITY_SUFFIX = ".fileprovider"
    private const val MAX_APK_BYTES = 100L * 1024L * 1024L
    private const val CONNECT_TIMEOUT_MILLIS = 10_000
    private const val READ_TIMEOUT_MILLIS = 30_000

    /** File name the workflow publishes, e.g. Doom_v1_0_14.apk. */
    fun apkFileName(versionName: String): String =
        "Doom_v" + versionName.replace('.', '_') + ".apk"

    /** Download URLs for a release tag, e.g. v1.0.14. Only this repo, nothing else. */
    fun downloadUrls(tag: String, versionName: String): Pair<String, String> {
        val fileName = apkFileName(versionName)
        val base = "https://github.com/ryuzar18/Doom/releases/download/$tag/$fileName"
        return base to "$base.sha256"
    }

    /** tag_name from a GitHub release JSON body. Null when absent. */
    fun parseTagName(releaseJson: String?): String? {
        if (releaseJson.isNullOrBlank()) return null
        val match = Regex("\"tag_name\"\\s*:\\s*\"([^\"]+)\"").find(releaseJson) ?: return null
        return match.groupValues[1]
    }

    /** Numeric dotted-version compare: "1.0.14" is newer than "1.0.9". False on anything unparsable. */
    fun isNewer(latestVersion: String, currentVersion: String): Boolean {
        val latest = parseVersion(latestVersion) ?: return false
        val current = parseVersion(currentVersion) ?: return false
        val length = maxOf(latest.size, current.size)
        for (index in 0 until length) {
            val latestPart = latest.getOrElse(index) { 0 }
            val currentPart = current.getOrElse(index) { 0 }
            if (latestPart != currentPart) return latestPart > currentPart
        }
        return false
    }

    private fun parseVersion(version: String): List<Int>? {
        val clean = version.trim().removePrefix("v").removePrefix("V")
        if (clean.isBlank()) return null
        val parts = clean.split(".")
        if (parts.isEmpty() || parts.size > 4) return null
        return parts.map { it.toIntOrNull() ?: return null }
    }

    /**
     * One update check. [fetchText] is injected so tests can pass a canned
     * release body; the app passes a real HTTPS fetch. Null means no newer
     * release (or the check failed — indistinguishable on purpose, the app
     * just stays silent).
     */
    fun checkForUpdate(currentVersion: String, fetchText: (String) -> String?): AppUpdateInfo? {
        val tag = parseTagName(runCatching { fetchText(LATEST_RELEASE_URL) }.getOrNull())
            ?: return null
        val versionName = tag.trim().removePrefix("v").removePrefix("V")
        if (!isNewer(versionName, currentVersion)) return null
        val (apkUrl, sha256Url) = downloadUrls(tag, versionName)
        return AppUpdateInfo(
            versionName = versionName,
            tag = tag,
            apkUrl = apkUrl,
            sha256Url = sha256Url,
        )
    }

    /** True when the bytes hash to the first hex token of the published .sha256 text. */
    fun verifyChecksum(apkBytes: ByteArray, sha256Text: String?): Boolean {
        val expected = sha256Text?.trim()?.split(Regex("\\s+"))?.firstOrNull()
            ?.lowercase() ?: return false
        if (!expected.matches(Regex("[0-9a-f]{64}"))) return false
        return SelectorConfig.sha256Hex(apkBytes) == expected
    }

    /** Downloads a file, capped at [MAX_APK_BYTES]. Null on any failure. Caller runs this off the main thread. */
    fun downloadBytes(urlString: String): ByteArray? {
        val connection = runCatching {
            URL(urlString).openConnection() as HttpURLConnection
        }.getOrNull() ?: return null
        connection.connectTimeout = CONNECT_TIMEOUT_MILLIS
        connection.readTimeout = READ_TIMEOUT_MILLIS
        connection.setRequestProperty("User-Agent", "Doom-TV-App")
        return try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) return null
            val contentLength = connection.contentLengthLong
            if (contentLength > MAX_APK_BYTES) return null
            connection.inputStream.use { input ->
                val buffer = ByteArray(32 * 1024)
                val out = java.io.ByteArrayOutputStream()
                var read: Int
                var total = 0L
                while (input.read(buffer).also { read = it } != -1) {
                    total += read
                    if (total > MAX_APK_BYTES) return null
                    out.write(buffer, 0, read)
                }
                out.toByteArray()
            }
        } catch (_: Exception) {
            null
        } finally {
            connection.disconnect()
        }
    }

    /**
     * Verifies [apkBytes] against the published checksum, saves the APK to
     * the app cache, and fires the system install prompt. Returns false
     * (and saves nothing) when the checksum does not match.
     */
    fun verifySaveAndInstall(
        context: Context,
        info: AppUpdateInfo,
        apkBytes: ByteArray,
        sha256Text: String?,
    ): Boolean {
        if (!verifyChecksum(apkBytes, sha256Text)) return false
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        val file = File(dir, apkFileName(info.versionName))
        runCatching { file.writeBytes(apkBytes) }.getOrElse { return false }
        return installApk(context, file)
    }

    /** System install prompt for a file the app already verified. False when no installer answers. */
    fun installApk(context: Context, apkFile: File): Boolean {
        val uri: Uri = FileProvider.getUriForFile(
            context,
            BuildConfig.APPLICATION_ID + FILE_PROVIDER_AUTHORITY_SUFFIX,
            apkFile,
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (context !is android.app.Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching { context.startActivity(intent) }.isSuccess
    }
}
