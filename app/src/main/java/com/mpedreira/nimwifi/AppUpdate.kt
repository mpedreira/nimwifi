package com.mpedreira.nimwifi

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Self-update from the project's GitHub releases (opt-in, see [UpdateSettingsStore]). Android-free
 * part: versions, reading a release, choosing the APK of this build, a client that only talks to
 * GitHub, and a download that is checked against the published SHA-256. Installing, and checking
 * the signing certificate, are in [ApkInstaller].
 *
 * What a release must carry for this to work (docs/release-process.md): the APK of each build as
 * `nimWifi-X.Y.Z.apk` (release) and `nimWifi-X.Y.Z-debug.apk` (debug), and a `SHA256SUMS` file with
 * their hashes. Without the hash nothing is offered.
 */
object AppVersions {
    private val TAG = Regex("""^v?(\d{1,4})\.(\d{1,2})\.(\d{1,2})(?:-rc\.(\d{1,2}))?$""")

    /** `v4.3.0` or `4.3.0-rc.2` → the versionCode of docs/release-process.md; null for anything else. */
    fun codeOfTag(tag: String): Int? {
        val m = TAG.matchEntire(tag.trim()) ?: return null
        val (x, y, z) = m.destructured
        val slot = m.groupValues[4].takeIf { it.isNotEmpty() }?.toInt() ?: STABLE_SLOT
        if (slot !in 1..STABLE_SLOT) return null
        val code = x.toLong() * 1_000_000 + y.toLong() * 10_000 + z.toLong() * 100 + slot
        return code.takeIf { it <= Int.MAX_VALUE }?.toInt()
    }

    fun nameOfTag(tag: String): String = tag.trim().removePrefix("v")

    private const val STABLE_SLOT = 99
}

data class ReleaseAsset(val name: String, val url: String, val size: Long)

data class LatestRelease(
    val tag: String,
    val versionCode: Int,
    val title: String,
    /** The release notes, cut to a length a dialog can show. */
    val notes: String,
    val pageUrl: String,
    val assets: List<ReleaseAsset>
) {
    val versionName: String get() = AppVersions.nameOfTag(tag)
}

/** What a check found. */
sealed interface UpdateOffer {
    data object UpToDate : UpdateOffer
    data class Available(val release: LatestRelease, val apk: ReleaseAsset, val sha256: String) : UpdateOffer
    /** A newer release exists but without the APK of this build (e.g. a debug-only release). */
    data class NoApkForThisBuild(val release: LatestRelease) : UpdateOffer
    data class Failed(val reason: String) : UpdateOffer
}

object UpdateParser {
    private const val MAX_NOTES = 1_500

    /** The answer of GitHub's `releases/latest`; null for a draft, a pre-release or anything unexpected. */
    fun parseLatest(json: String): LatestRelease? {
        val root = runCatching { JsonParser.parseString(json).asJsonObject }.getOrNull() ?: return null
        if (root.bool("draft") || root.bool("prerelease")) return null
        val tag = root.string("tag_name") ?: return null
        val code = AppVersions.codeOfTag(tag) ?: return null
        val assets = (root.get("assets")?.takeIf { it.isJsonArray }?.asJsonArray?.toList() ?: emptyList()).mapNotNull { element ->
            val asset = element.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
            ReleaseAsset(asset.string("name") ?: return@mapNotNull null, asset.string("browser_download_url") ?: return@mapNotNull null,
                asset.get("size")?.takeIf { it.isJsonPrimitive }?.asLong ?: -1L)
        }
        return LatestRelease(tag, code, root.string("name") ?: tag, (root.string("body") ?: "").trim().take(MAX_NOTES),
            root.string("html_url") ?: "", assets)
    }

    /** `SHA256SUMS`: `<64 hex>  <file name>` per line (sha256sum's format); a name starting with `*` is binary mode. */
    fun parseChecksums(text: String): Map<String, String> = text.lineSequence().mapNotNull { line ->
        val m = Regex("""^([0-9a-fA-F]{64})\s+\*?(\S+)\s*$""").matchEntire(line.trim()) ?: return@mapNotNull null
        m.groupValues[2] to m.groupValues[1].lowercase()
    }.toMap()

    private fun JsonObject.string(name: String): String? = get(name)?.takeIf { it.isJsonPrimitive }?.asString
    private fun JsonObject.bool(name: String): Boolean = get(name)?.takeIf { it.isJsonPrimitive }?.asBoolean == true
}

/** The hosts an update may be fetched from: GitHub and its release-asset CDN, over HTTPS only. */
object UpdateHosts {
    fun allowed(url: URL): Boolean {
        if (!url.protocol.equals("https", ignoreCase = true)) return false
        val host = url.host.lowercase()
        return host == "api.github.com" || host == "github.com" || host.endsWith(".githubusercontent.com")
    }
}

class UpdateCancelled : IOException("Update cancelled")

/** Plain HTTP for the update: allowed hosts only, redirects followed by hand and checked at each hop, bounded sizes. */
class UpdateHttp(
    private val open: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection },
    private val hostAllowed: (URL) -> Boolean = UpdateHosts::allowed
) {
    /** A text answer of at most [maxBytes] (the release description, the checksum file). */
    fun getText(url: String, maxBytes: Int, accept: String = "application/vnd.github+json"): String {
        var text = ""
        request(url, accept) { connection ->
            val length = connection.contentLengthLong
            if (length > maxBytes) throw IOException("Answer too large")
            text = connection.inputStream.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    if (out.size() + n > maxBytes) throw IOException("Answer too large")
                    out.write(buffer, 0, n)
                }
                out.toString(Charsets.UTF_8.name())
            }
        }
        return text
    }

    /**
     * Downloads to [dest] and checks it against [expectedSha256] (and [expectedSize] when known).
     * On any failure — a wrong hash, too many bytes, a cancel — the file is deleted.
     */
    fun downloadVerified(
        url: String, dest: File, expectedSha256: String, expectedSize: Long, maxBytes: Long,
        cancelled: AtomicBoolean = AtomicBoolean(false), onProgress: (Long, Long) -> Unit = { _, _ -> }
    ) {
        dest.parentFile?.mkdirs()
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            var total = 0L
            request(url, "application/octet-stream") { connection ->
                val declared = connection.contentLengthLong
                if (declared > maxBytes || expectedSize > maxBytes) throw IOException("File too large")
                val size = if (declared > 0) declared else expectedSize
                connection.inputStream.use { input ->
                    dest.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            if (cancelled.get()) throw UpdateCancelled()
                            val n = input.read(buffer)
                            if (n < 0) break
                            total += n
                            if (total > maxBytes) throw IOException("File too large")
                            digest.update(buffer, 0, n)
                            output.write(buffer, 0, n)
                            onProgress(total, size)
                        }
                    }
                }
            }
            if (expectedSize > 0 && total != expectedSize) throw IOException("The file has ${total} bytes, the release says $expectedSize")
            val actual = digest.digest().joinToString("") { "%02x".format(it) }
            if (!actual.equals(expectedSha256, ignoreCase = true)) throw IOException("The file does not match its published SHA-256")
        } catch (e: Throwable) {
            dest.delete()
            throw e
        }
    }

    /** One GET, following up to [MAX_REDIRECTS] redirects, each to an allowed host over HTTPS. */
    private fun request(start: String, accept: String, onOk: (HttpURLConnection) -> Unit) {
        var url = URL(start)
        repeat(MAX_REDIRECTS + 1) {
            if (!hostAllowed(url)) throw IOException("Not an allowed address")
            val connection = open(url)
            try {
                connection.instanceFollowRedirects = false
                connection.connectTimeout = CONNECT_TIMEOUT_MILLIS
                connection.readTimeout = READ_TIMEOUT_MILLIS
                connection.useCaches = false
                connection.setRequestProperty("User-Agent", USER_AGENT) // generic: nothing about the app, the phone or the user
                connection.setRequestProperty("Accept", accept)
                when (val code = connection.responseCode) {
                    200 -> {
                        onOk(connection)
                        return
                    }
                    301, 302, 303, 307, 308 -> {
                        val location = connection.getHeaderField("Location") ?: throw IOException("Redirect without a place")
                        url = URL(url, location)
                    }
                    403, 429 -> throw IOException("GitHub refused the request ($code): too many checks, try later")
                    else -> throw IOException("HTTP $code")
                }
            } finally {
                connection.disconnect()
            }
        }
        throw IOException("Too many redirects")
    }

    companion object {
        const val USER_AGENT = "nimWifi-update-check"
        private const val MAX_REDIRECTS = 5
        private const val CONNECT_TIMEOUT_MILLIS = 10_000
        private const val READ_TIMEOUT_MILLIS = 20_000
    }
}

/** Asks GitHub for the latest release and decides what to offer for this build. */
class UpdateChecker(
    private val http: UpdateHttp = UpdateHttp(),
    private val latestUrl: String = LATEST_RELEASE_URL
) {
    /** [installedPackage] tells the build: `…debug` takes the `-debug` APK, anything else the plain one. */
    fun check(installedPackage: String, installedCode: Int): UpdateOffer {
        val release = try {
            UpdateParser.parseLatest(http.getText(latestUrl, MAX_RELEASE_JSON))
        } catch (e: IOException) {
            return UpdateOffer.Failed(e.message ?: "No answer")
        } ?: return UpdateOffer.Failed("Unexpected answer from GitHub")
        if (release.versionCode <= installedCode) return UpdateOffer.UpToDate
        val apk = release.assets.firstOrNull { it.name == apkName(release, installedPackage) }
            ?: return UpdateOffer.NoApkForThisBuild(release)
        val sums = release.assets.firstOrNull { it.name == CHECKSUMS_NAME }
            ?: return UpdateOffer.Failed("The release has no $CHECKSUMS_NAME: nothing is installed without a checksum")
        val sha256 = try {
            UpdateParser.parseChecksums(http.getText(sums.url, MAX_CHECKSUMS, accept = "text/plain"))[apk.name]
        } catch (e: IOException) {
            return UpdateOffer.Failed(e.message ?: "No answer")
        } ?: return UpdateOffer.Failed("$CHECKSUMS_NAME has no entry for ${apk.name}")
        return UpdateOffer.Available(release, apk, sha256)
    }

    companion object {
        const val LATEST_RELEASE_URL = "https://api.github.com/repos/mpedreira/nimwifi/releases/latest"
        const val CHECKSUMS_NAME = "SHA256SUMS"
        const val MAX_APK_BYTES = 150L * 1024 * 1024
        private const val MAX_RELEASE_JSON = 1_000_000
        private const val MAX_CHECKSUMS = 64 * 1024

        fun apkName(release: LatestRelease, installedPackage: String): String =
            "nimWifi-${release.versionName}${if (installedPackage.endsWith(".debug")) "-debug" else ""}.apk"
    }
}

/** When an automatic check runs: only if the user turned it on, on a network without data limits, at most daily. */
object UpdatePolicy {
    const val INTERVAL_MILLIS = 24L * 60 * 60 * 1000

    fun shouldAutoCheck(enabled: Boolean, lastCheckAt: Long, now: Long, unmetered: Boolean): Boolean =
        enabled && unmetered && (lastCheckAt <= 0L || now < lastCheckAt || now - lastCheckAt >= INTERVAL_MILLIS)

    /** An automatic check does not ask again about a version the user said "not now" to; a manual one always shows it. */
    fun shouldOffer(versionCode: Int, skippedVersionCode: Int, manual: Boolean): Boolean = manual || versionCode != skippedVersionCode
}
