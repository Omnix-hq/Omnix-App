package `in`.co.omnix.workspace

import android.Manifest
import android.app.DownloadManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.annotation.Keep
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit

internal object AndroidAppUpdates {
    const val RELEASE = "release"
    private const val AUTOMATIC = "automatic"
    private const val LEGACY_DOWNLOAD_ID = "downloadId"
    private const val DOWNLOAD_ID = "downloadWork"
    private const val DOWNLOAD_STATUS = "downloadStatus"
    private const val DOWNLOAD_PROGRESS = "downloadProgress"
    private const val DOWNLOAD_CHANNEL = "omnix-app-updates"
    private const val DOWNLOAD_RETRY_AT = "downloadRetryAt"
    private const val AUTOMATIC_DOWNLOAD = "automaticDownload"
    private const val LATEST_VERSION = "latestStableVersion"
    private const val LAST_CHECK = "lastCheck"
    private const val RETRY_AT = "retryAt"
    private const val CHECK_FAILED = "checkFailed"
    private const val CHECK_WORK = "omnix-update-check"
    private const val PERIODIC_WORK = "omnix-automatic-update-check"
    private const val CHECK_INTERVAL = 15 * 60_000L
    private val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
    private val checkLock = Any()

    enum class Status { AVAILABLE, DOWNLOADING, DOWNLOADED, FAILED }
    data class Download(val status: Status, val percent: Int? = null)

    fun preferences(context: Context): SharedPreferences =
        context.getSharedPreferences("omnix_app_updates", Context.MODE_PRIVATE)

    fun release(context: Context): AppUpdateRelease? =
        AppUpdateRelease.stored(preferences(context).getString(RELEASE, null))

    fun automatic(context: Context) = preferences(context).getBoolean(AUTOMATIC, false)
    fun latestVersion(context: Context) = preferences(context).getString(LATEST_VERSION, null)
    fun checkFailed(context: Context) = preferences(context).getBoolean(CHECK_FAILED, false)

    fun check(context: Context, force: Boolean = false) {
        val prefs = preferences(context)
        val now = System.currentTimeMillis()
        if (now < prefs.getLong(RETRY_AT, 0)) return
        val elapsed = now - prefs.getLong(LAST_CHECK, 0)
        if (!force && elapsed in 0 until CHECK_INTERVAL) return
        val request = OneTimeWorkRequestBuilder<AndroidUpdateWorker>()
            .setConstraints(online).setInputData(workDataOf("force" to force)).build()
        WorkManager.getInstance(context).enqueueUniqueWork(CHECK_WORK, ExistingWorkPolicy.KEEP, request)
    }

    @Synchronized
    fun setAutomatic(context: Context, enabled: Boolean) {
        val prefs = preferences(context)
        prefs.edit().putBoolean(AUTOMATIC, enabled).apply()
        val work = WorkManager.getInstance(context)
        if (enabled) {
            val request = PeriodicWorkRequestBuilder<AndroidUpdateWorker>(4, TimeUnit.HOURS)
                .setConstraints(online).setInputData(workDataOf("periodic" to true)).build()
            work.enqueueUniquePeriodicWork(PERIODIC_WORK, ExistingPeriodicWorkPolicy.KEEP, request)
            check(context, force = true)
        } else {
            work.cancelUniqueWork(PERIODIC_WORK)
            if (prefs.getBoolean(AUTOMATIC_DOWNLOAD, false) && download(context).status == Status.DOWNLOADING) {
                discard(context)
            }
        }
    }

    fun refresh(context: Context, force: Boolean, periodic: Boolean) = synchronized(checkLock) {
        if (periodic && !automatic(context)) return@synchronized
        val prefs = preferences(context)
        val now = System.currentTimeMillis()
        val elapsed = now - prefs.getLong(LAST_CHECK, 0)
        if (now >= prefs.getLong(RETRY_AT, 0) && (force || elapsed !in 0 until CHECK_INTERVAL)) {
            val result = runCatching { AppUpdateRelease.latest() }
            val retryAt = (result.exceptionOrNull() as? UpdateCheckDeferred)?.retryAt ?: 0
            prefs.edit().putBoolean(CHECK_FAILED, result.isFailure)
                .putLong(RETRY_AT, retryAt)
                .putLong(LAST_CHECK, System.currentTimeMillis()).apply()
            result.onSuccess { (version, update) ->
                storeRelease(context, update)
                prefs.edit().putString(LATEST_VERSION, version).apply()
            }
        }
        if (automatic(context)) runCatching { startDownload(context, automatic = true) }
        Unit
    }

    @Synchronized
    private fun storeRelease(context: Context, update: AppUpdateRelease?) {
        val prefs = preferences(context)
        val previous = release(context)
        if (update == null || !update.sameAsset(previous)) discard(context)
        prefs.edit().putString(RELEASE, update?.encode()).apply()
    }

    @Synchronized
    fun download(context: Context): Download {
        val prefs = preferences(context)
        val update = release(context) ?: return Download(Status.AVAILABLE)
        return when (prefs.getString(DOWNLOAD_STATUS, null)) {
            Status.DOWNLOADED.name -> Download(if (apkFile(context, update).isFile) Status.DOWNLOADED else Status.FAILED)
            Status.DOWNLOADING.name -> {
                val percent = prefs.getInt(DOWNLOAD_PROGRESS, -1)
                Download(Status.DOWNLOADING, percent.takeIf { it >= 0 })
            }
            Status.FAILED.name -> Download(Status.FAILED)
            else -> Download(Status.AVAILABLE)
        }
    }

    @Synchronized
    fun startDownload(context: Context, automatic: Boolean = false) {
        if (automatic && !automatic(context)) return
        val update = release(context) ?: return
        val prefs = preferences(context)
        if (System.currentTimeMillis() < prefs.getLong(DOWNLOAD_RETRY_AT, 0)) {
            throw IOException("GitHub has limited update downloads. Try again later.")
        }
        when (download(context).status) {
            Status.DOWNLOADING, Status.DOWNLOADED -> return
            Status.FAILED -> discard(context)
            Status.AVAILABLE -> Unit
        }
        val request = OneTimeWorkRequestBuilder<AndroidUpdateDownloadWorker>().setConstraints(online).build()
        val result = WorkManager.getInstance(context).enqueue(request).result
        if (!prefs.edit().putString(DOWNLOAD_ID, request.id.toString())
                .putString(DOWNLOAD_STATUS, Status.DOWNLOADING.name)
                .putBoolean(AUTOMATIC_DOWNLOAD, automatic).commit()) {
            WorkManager.getInstance(context).cancelWorkById(request.id)
            throw IOException("Couldn’t save the download.")
        }
        result.addListener({
            if (runCatching { result.get() }.isFailure) failDownload(context, request.id)
        }, { it.run() })
    }

    @Synchronized
    fun discard(context: Context, expected: AppUpdateRelease? = null) {
        val update = release(context)
        if (expected != null && !expected.sameAsset(update)) return
        val prefs = preferences(context)
        val id = prefs.getString(DOWNLOAD_ID, null)
        val legacyId = prefs.getLong(LEGACY_DOWNLOAD_ID, -1)
        prefs.edit().remove(DOWNLOAD_ID).remove(DOWNLOAD_STATUS).remove(DOWNLOAD_PROGRESS)
            .remove(LEGACY_DOWNLOAD_ID).remove(AUTOMATIC_DOWNLOAD).apply()
        if (id != null) {
            WorkManager.getInstance(context).cancelWorkById(UUID.fromString(id))
            context.getSystemService(NotificationManager::class.java)?.cancel(id, 0)
        }
        if (legacyId >= 0) context.getSystemService(DownloadManager::class.java)?.remove(legacyId)
        // After installing an update its stored release is no longer newer, but its files still need removal.
        File(context.filesDir, "updates").listFiles()?.forEach { it.delete() }
    }

    fun apkFile(context: Context, update: AppUpdateRelease): File =
        File(context.filesDir, "updates/${update.filename}")

    @Synchronized
    private fun currentDownload(context: Context, id: UUID): AppUpdateRelease? {
        val prefs = preferences(context)
        if (prefs.getString(DOWNLOAD_ID, null) != id.toString() ||
            prefs.getString(DOWNLOAD_STATUS, null) != Status.DOWNLOADING.name) return null
        if (prefs.getBoolean(AUTOMATIC_DOWNLOAD, false) && !automatic(context)) return null
        return release(context)
    }

    @Synchronized
    private fun finishDownload(context: Context, id: UUID, update: AppUpdateRelease, partial: File) {
        if (!update.sameAsset(currentDownload(context, id))) return
        if (!partial.renameTo(apkFile(context, update))) throw IOException("Couldn’t save the verified update.")
        preferences(context).edit().putString(DOWNLOAD_STATUS, Status.DOWNLOADED.name).apply()
    }

    @Synchronized
    private fun failDownload(context: Context, id: UUID, retryAt: Long = 0) {
        if (currentDownload(context, id) == null) return
        preferences(context).edit().putString(DOWNLOAD_STATUS, Status.FAILED.name)
            .putLong(DOWNLOAD_RETRY_AT, retryAt).apply()
    }

    private fun notifyProgress(context: Context, id: UUID, version: String, percent: Int) {
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        runCatching {
            manager.createNotificationChannel(
                NotificationChannel(DOWNLOAD_CHANNEL, "App update downloads", NotificationManager.IMPORTANCE_LOW)
            )
            manager.notify(id.toString(), 0, NotificationCompat.Builder(context, DOWNLOAD_CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle("Downloading Omnix $version")
                .setProgress(100, percent, percent == 0)
                .setOnlyAlertOnce(true)
                .setOngoing(true)
                .build())
        }
    }

    fun transfer(context: Context, worker: Worker): Boolean {
        val update = currentDownload(context, worker.id) ?: return true
        val partial = File(context.filesDir, "updates/${worker.id}.part")
        val started = SystemClock.elapsedRealtime()
        try {
            val directory = requireNotNull(partial.parentFile)
            if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Couldn’t prepare the update folder.")
            var percent = -1
            var nextReport = started
            UpdateGitHub.download(update, partial) { received ->
                val now = SystemClock.elapsedRealtime()
                if (worker.isStopped || now - started > 8 * 60_000L) {
                    throw IOException("The update download was interrupted.")
                }
                val next = (received * 100 / update.size).toInt()
                if (next != percent && (now >= nextReport || next == 100)) {
                    synchronized(this) {
                        if (!update.sameAsset(currentDownload(context, worker.id))) throw IOException("Download cancelled.")
                        preferences(context).edit().putInt(DOWNLOAD_PROGRESS, next).apply()
                        notifyProgress(context, worker.id, update.version, next)
                    }
                    nextReport = now + 1000
                    percent = next
                }
            }
            try {
                verifyUpdatePackage(context, update, partial)
            } catch (_: IOException) {
                failDownload(context, worker.id)
                return true
            }
            finishDownload(context, worker.id, update, partial)
            return true
        } catch (deferred: UpdateCheckDeferred) {
            failDownload(context, worker.id, deferred.retryAt)
        } catch (_: IOException) {
            if (worker.isStopped || (worker.runAttemptCount < 2 &&
                    currentDownload(context, worker.id) != null)) return false
            failDownload(context, worker.id)
        } finally {
            partial.delete()
            context.getSystemService(NotificationManager::class.java)?.cancel(worker.id.toString(), 0)
        }
        return true
    }
}

@Keep
class AndroidUpdateWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        AndroidAppUpdates.refresh(applicationContext, inputData.getBoolean("force", false),
            inputData.getBoolean("periodic", false))
        return Result.success()
    }
}

@Keep
class AndroidUpdateDownloadWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result =
        if (AndroidAppUpdates.transfer(applicationContext, this)) Result.success() else Result.retry()
}
