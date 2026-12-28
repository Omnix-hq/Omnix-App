package `in`.co.omnix.workspace

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest

internal class UpdateCheckDeferred(val retryAt: Long) : IOException()

internal data class AppUpdateRelease(val version: String, val notes: String, val digest: String, val size: Long, val assetId: Long) {
    val asset: String get() = if (BuildConfig.DEBUG) "omnix-android-debug.apk" else "omnix-android.apk"
    val filename: String get() = "omnix-$version-$digest.apk"

    fun sameAsset(other: AppUpdateRelease?) =
        other != null && version == other.version && digest == other.digest && assetId == other.assetId && size == other.size

    fun encode() = JSONObject().put("version", version).put("notes", notes)
        .put("digest", digest).put("size", size).put("assetId", assetId).toString()

    companion object {
        private val versionPattern = Regex("(0|[1-9][0-9]{0,8})\\.(0|[1-9][0-9]{0,8})\\.(0|[1-9][0-9]{0,8})")
        private val digestPattern = Regex("[0-9a-f]{64}")
        private const val MAX_APK_BYTES = 512L * 1024 * 1024

        internal fun isNewer(candidate: String, installed: String): Boolean {
            if (!versionPattern.matches(candidate)) return false
            val installedCore = installed.substringBefore('+').substringBefore('-')
            if (!versionPattern.matches(installedCore)) return false
            val first = candidate.split('.')
            val second = installedCore.split('.')
            for (index in first.indices) {
                val order = first[index].toInt().compareTo(second[index].toInt())
                if (order != 0) return order > 0
            }
            return '-' in installed.substringBefore('+')
        }

        internal fun stored(value: String?): AppUpdateRelease? {
            if (value == null) return null
            val json = runCatching { JSONObject(value) }.getOrNull() ?: return null
            return fromMetadata(json.optString("version"), json.optString("notes"),
                json.optString("digest"), json.optLong("size"), json.optLong("assetId"))
        }

        private fun fromMetadata(version: String, notes: String, digest: String, size: Long, assetId: Long): AppUpdateRelease? {
            if (!isNewer(version, BuildConfig.VERSION_NAME) || !digestPattern.matches(digest) ||
                size !in 1..MAX_APK_BYTES || assetId <= 0) return null
            return AppUpdateRelease(version, notes.trim().take(5000), digest, size, assetId)
        }

        internal fun stableVersion(release: JSONObject): String? {
            if (release.opt("draft") != false || release.opt("prerelease") != false) return null
            val tag = release.optString("tag_name")
            if (!tag.startsWith('v') || !versionPattern.matches(tag.drop(1))) return null
            UpdateGitHub.repository(release, tag) ?: return null
            return tag.drop(1)
        }

        internal fun fromRelease(release: JSONObject): AppUpdateRelease? {
            val version = stableVersion(release) ?: return null
            if (!isNewer(version, BuildConfig.VERSION_NAME)) return null
            val tag = "v$version"
            val repository = UpdateGitHub.repository(release, tag) ?: return null
            val assets = release.optJSONArray("assets") ?: return null
            for (index in 0 until assets.length()) {
                val item = assets.optJSONObject(index) ?: continue
                val digest = item.optString("digest")
                if (!digest.startsWith("sha256:")) continue
                val update = fromMetadata(tag.drop(1), release.optString("body"), digest.drop(7), item.optLong("size"), item.optLong("id"))
                    ?: continue
                if (item.optString("name") == update.asset && item.optString("state") == "uploaded" &&
                    UpdateGitHub.matchesAsset(item, repository, tag, update.asset, update.assetId)) return update
            }
            return null
        }

        fun latest(): Pair<String, AppUpdateRelease?> {
            val release = UpdateGitHub.latest()
            val version = stableVersion(release) ?: throw IOException("Invalid release metadata.")
            return version to fromRelease(release)
        }
    }
}

@Suppress("DEPRECATION")
internal fun verifyUpdatePackage(context: Context, update: AppUpdateRelease, file: File) {
    if (!file.isFile || file.length() != update.size) throw IOException("The download is incomplete.")
    val hash = MessageDigest.getInstance("SHA-256")
    file.inputStream().buffered().use { input ->
        val buffer = ByteArray(65_536)
        while (true) {
            val count = input.read(buffer)
            if (count == -1) break
            hash.update(buffer, 0, count)
        }
    }
    val actual = hash.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
    if (actual != update.digest) throw IOException("The update checksum didn’t match.")

    val manager = context.packageManager
    val modern = Build.VERSION.SDK_INT >= 28
    val flags = if (modern) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
    val installed = manager.getPackageInfo(context.packageName, flags)
    val candidate = manager.getPackageArchiveInfo(file.absolutePath, flags)
    if (candidate == null) throw IOException("This file isn’t an Android APK.")
    fun identity(info: PackageInfo) = UpdatePackageIdentity(
        info.packageName, info.versionName.orEmpty(), PackageInfoCompat.getLongVersionCode(info),
        (if (modern) info.signingInfo?.apkContentsSigners else info.signatures).orEmpty().toSet(),
    )
    verifyUpdateIdentity(identity(installed), identity(candidate), update.version)
}

internal data class UpdatePackageIdentity(
    val name: String, val version: String, val code: Long, val signers: Set<Signature>,
)

internal fun verifyUpdateIdentity(installed: UpdatePackageIdentity, candidate: UpdatePackageIdentity, version: String) {
    if (candidate.name != installed.name || candidate.version != version || candidate.code <= installed.code) {
        throw IOException("This APK isn’t a newer Omnix build for your app.")
    }
    if (installed.signers.isEmpty() || candidate.signers != installed.signers) {
        throw IOException("This APK uses a different signing key from your installed app.")
    }
}
