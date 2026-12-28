package `in`.co.omnix.workspace

import android.content.pm.Signature
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream

@RunWith(AndroidJUnit4::class)
class AppUpdateReleaseTest {
    private val version = "999999999.0.0"
    private val asset = if (BuildConfig.DEBUG) "omnix-android-debug.apk" else "omnix-android.apk"
    private val oldOwner = "bibek200620/Omnix-App"
    private val newOwner = "Omnix-hq/Omnix-App"
    private val digest = "a".repeat(64)
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun release(
        repository: String = oldOwner,
        assetName: String = asset,
        url: String = "https://github.com/$repository/releases/download/v$version/$assetName",
        hash: String = "sha256:$digest",
    ) = JSONObject().put("tag_name", "v$version").put("draft", false).put("prerelease", false)
        .put("id", 10).put("url", "https://api.github.com/repos/$repository/releases/10")
        .put("html_url", "https://github.com/$repository/releases/tag/v$version").put("body", "Release notes")
        .put("assets", JSONArray().put(JSONObject().put("id", 20).put("name", assetName).put("state", "uploaded")
            .put("url", "https://api.github.com/repos/$repository/releases/assets/20")
            .put("browser_download_url", url).put("digest", hash).put("size", 4096)))

    @Test
    fun stableVersionDoesNotRequireAnUpgrade() {
        val current = release().put("tag_name", "v0.0.0")
            .put("html_url", "https://github.com/$oldOwner/releases/tag/v0.0.0")
        assertEquals("0.0.0", AppUpdateRelease.stableVersion(current))
        assertNull(AppUpdateRelease.fromRelease(current))
        assertNull(AppUpdateRelease.stableVersion(release().put("prerelease", true)))
        assertNull(AppUpdateRelease.stableVersion(release().put("html_url", "https://example.org")))
    }

    @Test
    fun acceptsMetadataFromTheStableRepositoryRouteBeforeAndAfterTransfer() {
        for (repository in listOf(oldOwner, newOwner)) {
            val update = requireNotNull(AppUpdateRelease.fromRelease(release(repository)))
            assertEquals(version, update.version)
            assertEquals(asset, update.asset)
            assertEquals(20L, update.assetId)
            assertEquals("Release notes", update.notes)
            assertEquals(update, AppUpdateRelease.stored(update.encode()))
        }
    }

    @Test
    fun rejectsUntrustedOrMalformedReleaseMetadata() {
        val other = if (BuildConfig.DEBUG) "omnix-android.apk" else "omnix-android-debug.apk"
        for (response in listOf(
            JSONObject(), release(assetName = other), release(repository = "someone/Omnix-App"),
            release().put("prerelease", true), release().put("draft", "false"), release().put("draft", true),
            release().put("assets", "[]"), release().put("tag_name", "v0.0.1"),
            release(url = "https://github.com/$newOwner/releases/download/v$version/$asset"),
            release(url = "https://github.com/$oldOwner/releases/download/v$version/$asset?extra=1"),
            release(url = "https://github.com.example.com/$oldOwner/releases/download/v$version/$asset"),
            release(url = "https://example.com/$asset"), release(hash = ""), release(hash = "sha256:123"),
        )) {
            assertNull(response.toString(), AppUpdateRelease.fromRelease(response))
        }
    }

    @Test
    fun followsOnlyTheGitHubReleaseCdnPathForThisRepository() {
        val path = "/github-production-release-asset/1482620717/4ba49fca-e6ec-43ea-98cc-82ec5769719d"
        val host = "release-assets.githubusercontent.com"
        assertEquals(host, UpdateGitHub.assetRedirect("https://$host$path?sig=xyz")?.host)
        for (url in listOf(
            "http://$host$path", "https://$host:443$path", "https://$host.example.org$path",
            "https://user@$host$path", "https://$host$path#fragment", "https://$host/other$path",
            "https://$host${path.replace("1482620717", "5")}", "https://$host$path/extra",
            "/relative", "https://github.com/$newOwner/releases/download/v$version/$asset",
        )) assertNull(url, UpdateGitHub.assetRedirect(url))
    }

    @Test
    fun comparesVersionComponentsNumerically() {
        assertTrue(AppUpdateRelease.isNewer("0.1.10", "0.1.9"))
        assertTrue(AppUpdateRelease.isNewer("0.1.4", "0.1.4-beta.1"))
        assertFalse(AppUpdateRelease.isNewer("0.1.3", "0.1.4"))
        assertFalse(AppUpdateRelease.isNewer("0.1.4", "0.1.4+preview"))
        assertFalse(AppUpdateRelease.isNewer("0.2.0-beta.1", "0.1.4"))
    }

    @Test
    fun rejectsAnotherSignerPackageVersionOrNonIncreasingCode() {
        val installed = UpdatePackageIdentity(context.packageName, "0.1.6", 1006, setOf(Signature("aa")))
        val newer = installed.copy(version = version, code = 1007)
        verifyUpdateIdentity(installed, newer, version)
        for (candidate in listOf(
            newer.copy(signers = setOf(Signature("bb"))), newer.copy(signers = emptySet()),
            newer.copy(name = "another.app"), newer.copy(version = "0.1.6"),
            newer.copy(code = 1006), newer.copy(code = 1005),
        )) assertThrows(IOException::class.java) { verifyUpdateIdentity(installed, candidate, version) }
    }

    @Test
    fun rejectsIncompleteAndWrongChecksumBeforeInspectingTheApk() {
        val file = File.createTempFile("update-test", ".apk", context.cacheDir)
        try {
            file.writeText("wrong contents")
            val update = requireNotNull(AppUpdateRelease.fromRelease(release()))
            assertTrue(assertThrows(IOException::class.java) {
                verifyUpdatePackage(context, update, file)
            }.message.orEmpty().contains("incomplete"))
            assertTrue(assertThrows(IOException::class.java) {
                verifyUpdatePackage(context, update.copy(size = file.length()), file)
            }.message.orEmpty().contains("checksum"))
        } finally {
            file.delete()
        }
    }

    @Test
    fun boundsTheBodyAndPropagatesInterruptedReads() {
        assertThrows(IOException::class.java) {
            UpdateGitHub.copyBounded(byteArrayOf(1, 2, 3).inputStream(), ByteArrayOutputStream(), 2)
        }
        val disconnected = object : InputStream() {
            override fun read(): Int = throw IOException("Disconnected")
        }
        assertThrows(IOException::class.java) {
            UpdateGitHub.copyBounded(disconnected, ByteArrayOutputStream(), 2)
        }
        assertEquals(2L, UpdateGitHub.copyBounded(byteArrayOf(1, 2).inputStream(), ByteArrayOutputStream(), 2))
    }

    @Test
    fun rateLimitUsesTheLaterGitHubDeadlineAndIgnoresInvalidHeaders() {
        val now = 1_000_000L
        assertEquals(now + 15 * 60_000, UpdateGitHub.retryAt(now, "-1", "1", "9000"))
        assertEquals(now + 3600_000, UpdateGitHub.retryAt(now, "3600", "0", "3000"))
        assertEquals(7_000_000L, UpdateGitHub.retryAt(now, "30", "0", "7000"))
    }

    @Test
    fun keepsOptInFromAnExistingInstallAndRefreshesLegacyReleaseData() {
        val preferences = context.getSharedPreferences("omnix_app_updates", 0)
        val previous = preferences.getBoolean("automatic", false)
        try {
            preferences.edit().putBoolean("automatic", false).commit()
            assertFalse(AndroidAppUpdates.automatic(context))
            preferences.edit().putBoolean("automatic", true).commit()
            assertTrue(AndroidAppUpdates.automatic(context))
            val oldRecord = requireNotNull(AppUpdateRelease.fromRelease(release())).encode()
            assertNull(AppUpdateRelease.stored(JSONObject(oldRecord).apply { remove("assetId") }.toString()))
        } finally {
            preferences.edit().putBoolean("automatic", previous).commit()
        }
    }
}
