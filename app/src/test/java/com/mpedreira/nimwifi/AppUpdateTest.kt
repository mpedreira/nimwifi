package com.mpedreira.nimwifi

import java.io.File
import java.io.IOException
import java.net.URL
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** The self-update: versions, the release, what is offered per build, and a download that is checked. Local servers only. */
class AppUpdateTest {
    private fun sha256(text: String) = MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
    private val local = UpdateHttp(hostAllowed = { it.host == "127.0.0.1" })

    // ---- versions, release and checksums -----------------------------------------------------

    @Test
    fun aTagGivesTheVersionCodeOfTheReleaseScheme() {
        assertEquals(4030099, AppVersions.codeOfTag("v4.3.0"))
        assertEquals(4010199, AppVersions.codeOfTag("4.1.1"))
        assertEquals(4000005, AppVersions.codeOfTag("v4.0.0-rc.5"))
        // Every RC sorts below its release, which sorts below the next version's RCs.
        assertTrue(AppVersions.codeOfTag("v4.0.0-rc.5")!! < AppVersions.codeOfTag("v4.0.0")!!)
        assertTrue(AppVersions.codeOfTag("v4.0.0")!! < AppVersions.codeOfTag("v4.0.1-rc.1")!!)
        listOf("v4.3", "latest", "", "v4.3.0-beta", "v4.0.0-rc.0", "v4.0.0-rc.100", "v99999.0.0").forEach { assertNull(it, AppVersions.codeOfTag(it)) }
        assertEquals("4.3.0", AppVersions.nameOfTag("v4.3.0"))
    }

    private fun releaseJson(base: String, tag: String = "v4.4.0", assets: List<String> = listOf("nimWifi-4.4.0.apk", "nimWifi-4.4.0-debug.apk", "SHA256SUMS"),
                            extra: String = "") =
        """{"tag_name":"$tag","name":"nimWifi 4.4.0","body":"Notes here","html_url":"https://github.com/example/example/releases/tag/$tag"$extra,
           "assets":[${assets.joinToString(",") { """{"name":"$it","size":1234,"browser_download_url":"$base/dl/$it"}""" }}]}"""

    @Test
    fun aReleaseIsReadAndDraftsPreReleasesAndNonsenseAreNot() {
        val release = UpdateParser.parseLatest(releaseJson("http://h"))!!
        assertEquals(4040099, release.versionCode)
        assertEquals("4.4.0", release.versionName)
        assertEquals(listOf("nimWifi-4.4.0.apk", "nimWifi-4.4.0-debug.apk", "SHA256SUMS"), release.assets.map { it.name })
        assertEquals(1234L, release.assets.first().size)
        assertNull(UpdateParser.parseLatest(releaseJson("http://h", extra = ""","draft":true""")))
        assertNull(UpdateParser.parseLatest(releaseJson("http://h", extra = ""","prerelease":true""")))
        assertNull(UpdateParser.parseLatest(releaseJson("http://h", tag = "nightly")))
        assertNull(UpdateParser.parseLatest("not json"))
        assertNull(UpdateParser.parseLatest("[]"))
        // A long description is cut to what a dialog can show.
        val long = UpdateParser.parseLatest("""{"tag_name":"v4.4.0","body":"${"x".repeat(5_000)}","assets":[]}""")!!
        assertEquals(1_500, long.notes.length)
    }

    @Test
    fun theChecksumFileIsReadInShaSumFormatAndIgnoresWhatIsNotAHash() {
        val a = "a".repeat(64)
        val b = "B".repeat(64)
        val map = UpdateParser.parseChecksums("$a  nimWifi-4.4.0.apk\n$b *nimWifi-4.4.0-debug.apk\nnot a line\n${"c".repeat(63)}  short.apk\n")
        assertEquals(mapOf("nimWifi-4.4.0.apk" to a, "nimWifi-4.4.0-debug.apk" to "b".repeat(64)), map)
    }

    // ---- where from, and when -----------------------------------------------------------------

    @Test
    fun onlyGitHubOverHttpsIsAllowed() {
        listOf("https://api.github.com/x", "https://github.com/a/b", "https://objects.githubusercontent.com/x", "https://release-assets.githubusercontent.com/x")
            .forEach { assertTrue(it, UpdateHosts.allowed(URL(it))) }
        listOf("http://github.com/x", "https://evil.example/x", "https://github.com.evil.example/x", "https://notgithubusercontent.com/x", "https://127.0.0.1/x")
            .forEach { assertFalse(it, UpdateHosts.allowed(URL(it))) }
    }

    @Test
    fun anAutomaticCheckNeedsTheOptionAUnmeteredNetworkAndADayOfWaiting() {
        val day = UpdatePolicy.INTERVAL_MILLIS
        assertFalse(UpdatePolicy.shouldAutoCheck(enabled = false, lastCheckAt = 0, now = 10 * day, unmetered = true))
        assertFalse(UpdatePolicy.shouldAutoCheck(true, 0, 10 * day, unmetered = false)) // never on mobile data
        assertTrue(UpdatePolicy.shouldAutoCheck(true, 0, 10 * day, true))
        assertFalse(UpdatePolicy.shouldAutoCheck(true, 10 * day, 10 * day + day - 1, true))
        assertTrue(UpdatePolicy.shouldAutoCheck(true, 10 * day, 10 * day + day, true))
        assertTrue(UpdatePolicy.shouldAutoCheck(true, 10 * day, 5 * day, true)) // the clock went back
        assertFalse(UpdatePolicy.shouldOffer(4040099, skippedVersionCode = 4040099, manual = false))
        assertTrue(UpdatePolicy.shouldOffer(4040099, 4040099, manual = true))
        assertTrue(UpdatePolicy.shouldOffer(4040199, 4040099, manual = false))
    }

    // ---- what is offered ----------------------------------------------------------------------

    private fun serverWith(sums: String? , assets: List<String> = listOf("nimWifi-4.4.0.apk", "nimWifi-4.4.0-debug.apk", "SHA256SUMS"), latestStatus: Int = 200): MiniHttpServer {
        var base = ""
        val server = MiniHttpServer { request ->
            when (request.path) {
                "/latest" -> if (latestStatus == 200) MiniHttpServer.Response(body = releaseJson(base, assets = assets)) else MiniHttpServer.Response(status = latestStatus)
                "/dl/SHA256SUMS" -> sums?.let { MiniHttpServer.Response(body = it) } ?: MiniHttpServer.Response(status = 404)
                else -> MiniHttpServer.Response(status = 404)
            }
        }
        base = server.base
        return server
    }

    private val sums = "${"a".repeat(64)}  nimWifi-4.4.0.apk\n${"b".repeat(64)}  nimWifi-4.4.0-debug.apk\n"

    @Test
    fun eachBuildGetsItsOwnApkAndItsOwnHash() {
        serverWith(sums).use { server ->
            val checker = UpdateChecker(local, "${server.base}/latest")
            val release = checker.check("com.mpedreira.nimwifi", installedCode = 4030099) as UpdateOffer.Available
            assertEquals("nimWifi-4.4.0.apk", release.apk.name)
            assertEquals("a".repeat(64), release.sha256)
            assertEquals(4040099, release.release.versionCode)
            val debug = checker.check("com.mpedreira.nimwifi.debug", 4030099) as UpdateOffer.Available
            assertEquals("nimWifi-4.4.0-debug.apk", debug.apk.name)
            assertEquals("b".repeat(64), debug.sha256)
        }
    }

    @Test
    fun nothingIsOfferedWhenTheInstalledVersionIsTheSameOrNewer() {
        serverWith(sums).use { server ->
            val checker = UpdateChecker(local, "${server.base}/latest")
            assertEquals(UpdateOffer.UpToDate, checker.check("com.mpedreira.nimwifi", 4040099))
            assertEquals(UpdateOffer.UpToDate, checker.check("com.mpedreira.nimwifi", 4050000))
            assertTrue(server.requests.none { it.path.contains("SHA256SUMS") }) // not even the checksum file is fetched
        }
    }

    @Test
    fun aReleaseWithoutTheApkOfThisBuildOrWithoutItsHashOffersNothingToInstall() {
        // A debug-only release: the release app sees a newer version it cannot take.
        serverWith(sums, assets = listOf("nimWifi-4.4.0-debug.apk", "SHA256SUMS")).use { server ->
            val offer = UpdateChecker(local, "${server.base}/latest").check("com.mpedreira.nimwifi", 4030099)
            assertTrue(offer is UpdateOffer.NoApkForThisBuild)
        }
        // No checksum file, or no entry for the apk: never offered (nothing is installed unchecked).
        serverWith(null, assets = listOf("nimWifi-4.4.0.apk")).use { server ->
            assertTrue(UpdateChecker(local, "${server.base}/latest").check("com.mpedreira.nimwifi", 4030099) is UpdateOffer.Failed)
        }
        serverWith("${"a".repeat(64)}  other.apk\n").use { server ->
            assertTrue(UpdateChecker(local, "${server.base}/latest").check("com.mpedreira.nimwifi", 4030099) is UpdateOffer.Failed)
        }
        serverWith(null).use { server ->
            assertTrue(UpdateChecker(local, "${server.base}/latest").check("com.mpedreira.nimwifi", 4030099) is UpdateOffer.Failed)
        }
    }

    @Test
    fun aRateLimitOrAnErrorIsAFailureWithAReasonNotACrash() {
        serverWith(sums, latestStatus = 403).use { server ->
            val failed = UpdateChecker(local, "${server.base}/latest").check("com.mpedreira.nimwifi", 4030099) as UpdateOffer.Failed
            assertTrue(failed.reason, "too many" in failed.reason)
        }
        serverWith(sums, latestStatus = 500).use { server ->
            assertTrue(UpdateChecker(local, "${server.base}/latest").check("com.mpedreira.nimwifi", 4030099) is UpdateOffer.Failed)
        }
        // The real policy refuses a local address altogether.
        assertTrue(UpdateChecker(UpdateHttp(), "http://127.0.0.1:9/latest").check("com.mpedreira.nimwifi", 1) is UpdateOffer.Failed)
    }

    @Test
    fun theRequestCarriesNothingAboutTheAppOrTheUser() {
        serverWith(sums).use { server ->
            UpdateChecker(local, "${server.base}/latest").check("com.mpedreira.nimwifi.debug", 4030099)
            val request = server.requests.first()
            assertEquals("nimWifi-update-check", request.headers["user-agent"])
            assertTrue(request.headers.keys.none { it in setOf("cookie", "authorization", "x-requested-with") })
            assertFalse(request.path.contains("4030099") || request.path.contains("debug"))
        }
    }

    // ---- the download -------------------------------------------------------------------------

    private fun tempFile(): File = Files.createTempDirectory("update").toFile().resolve("nimWifi.apk")
    private val payload = "pretend this is an apk ".repeat(200)

    private fun downloadServer(): MiniHttpServer = MiniHttpServer { request ->
        when (request.path) {
            "/dl/a.apk" -> MiniHttpServer.Response(body = payload)
            "/go" -> MiniHttpServer.Response(status = 302, headers = listOf("Location" to "/dl/a.apk"))
            "/evil" -> MiniHttpServer.Response(status = 302, headers = listOf("Location" to "http://evil.example/a.apk"))
            "/loop" -> MiniHttpServer.Response(status = 302, headers = listOf("Location" to "/loop"))
            else -> MiniHttpServer.Response(status = 404)
        }
    }

    @Test
    fun aDownloadThatMatchesItsHashIsKeptAndReportsProgress() {
        downloadServer().use { server ->
            val file = tempFile()
            var last = 0L
            local.downloadVerified("${server.base}/dl/a.apk", file, sha256(payload), payload.length.toLong(), 1_000_000) { done, _ -> last = done }
            assertEquals(payload, file.readText())
            assertEquals(payload.length.toLong(), last)
        }
    }

    @Test
    fun aWrongHashOrSizeDeletesTheFile() {
        downloadServer().use { server ->
            val file = tempFile()
            try {
                local.downloadVerified("${server.base}/dl/a.apk", file, "0".repeat(64), payload.length.toLong(), 1_000_000)
                fail("expected a hash mismatch")
            } catch (e: IOException) {
                assertTrue(e.message!!, "SHA-256" in e.message!!)
            }
            assertFalse(file.exists())
            try {
                local.downloadVerified("${server.base}/dl/a.apk", file, sha256(payload), payload.length + 5L, 1_000_000)
                fail("expected a size mismatch")
            } catch (e: IOException) {
                assertTrue(e.message!!, "bytes" in e.message!!)
            }
            assertFalse(file.exists())
        }
    }

    @Test
    fun aFileLargerThanTheLimitStopsAndIsDeleted() {
        downloadServer().use { server ->
            val file = tempFile()
            try {
                local.downloadVerified("${server.base}/dl/a.apk", file, sha256(payload), -1L, maxBytes = 100)
                fail("expected too large")
            } catch (e: IOException) {
                assertTrue(e.message!!, "large" in e.message!!)
            }
            assertFalse(file.exists())
        }
    }

    @Test
    fun cancellingStopsTheDownloadAndDeletesTheFile() {
        downloadServer().use { server ->
            val file = tempFile()
            try {
                local.downloadVerified("${server.base}/dl/a.apk", file, sha256(payload), -1L, 1_000_000, cancelled = AtomicBoolean(true))
                fail("expected cancel")
            } catch (e: UpdateCancelled) {
                // expected
            }
            assertFalse(file.exists())
        }
    }

    @Test
    fun redirectsAreFollowedOnlyToAllowedHostsAndOnlyAFewTimes() {
        downloadServer().use { server ->
            val file = tempFile()
            local.downloadVerified("${server.base}/go", file, sha256(payload), -1L, 1_000_000)
            assertEquals(payload, file.readText())
            try {
                local.downloadVerified("${server.base}/evil", tempFile(), sha256(payload), -1L, 1_000_000)
                fail("expected a refused host")
            } catch (e: IOException) {
                assertTrue(e.message!!, "allowed" in e.message!!)
            }
            try {
                local.downloadVerified("${server.base}/loop", tempFile(), sha256(payload), -1L, 1_000_000)
                fail("expected too many redirects")
            } catch (e: IOException) {
                assertTrue(e.message!!, "redirects" in e.message!!)
            }
        }
    }

    @Test
    fun aTextAnswerLargerThanItsLimitIsRefused() {
        MiniHttpServer { MiniHttpServer.Response(body = "y".repeat(5_000)) }.use { server ->
            try {
                local.getText("${server.base}/x", maxBytes = 1_000)
                fail("expected too large")
            } catch (e: IOException) {
                assertTrue(e.message!!, "large" in e.message!!)
            }
        }
    }
}
