package `in`.co.omnix.workspace

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class AppUpdatesDialog(private val activity: MainActivity) {
    private val versions = TextView(activity)
    private val status = TextView(activity).apply {
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private val notes = TextView(activity).apply {
        setTextIsSelectable(true)
    }
    private lateinit var dialog: AlertDialog
    private var verifying = false
    private var message: String? = null

    fun show(): AlertDialog {
        val automatic = MaterialSwitch(activity).apply {
            text = "Automatically download updates"
            isChecked = AndroidAppUpdates.automatic(activity)
            setOnCheckedChangeListener { _, checked ->
                message = null
                AndroidAppUpdates.setAutomatic(activity, checked)
                render()
            }
        }
        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(12), dp(24), dp(8))
            addView(versions)
            addView(automatic, LinearLayout.LayoutParams(-1, dp(48)))
            addView(TextView(activity).apply {
                text = "Download new versions when connected, even while Omnix is closed. You’ll still approve installation."
            })
            addView(status, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(18) })
            addView(notes, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        }
        dialog = MaterialAlertDialogBuilder(activity)
            .setTitle("App updates")
            .setView(ScrollView(activity).apply { addView(content) })
            .setNegativeButton("Done", null)
            .setNeutralButton("Check for updates", null)
            .setPositiveButton("Download update", null)
            .show()
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
            message = null
            AndroidAppUpdates.check(activity, force = true)
        }
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val update = AndroidAppUpdates.release(activity) ?: return@setOnClickListener
            message = null
            if (AndroidAppUpdates.download(activity).status == AndroidAppUpdates.Status.DOWNLOADED) {
                install(update)
            } else {
                runCatching { AndroidAppUpdates.startDownload(activity) }
                    .onFailure { message = it.message ?: "Couldn’t start the download." }
            }
            render()
        }
        AndroidAppUpdates.check(activity)
        val ticker = activity.lifecycleScope.launch {
            while (dialog.isShowing) {
                render()
                delay(750)
            }
        }
        dialog.setOnDismissListener { ticker.cancel() }
        return dialog
    }

    private fun render() {
        val update = AndroidAppUpdates.release(activity)
        val download = AndroidAppUpdates.download(activity)
        val failed = AndroidAppUpdates.checkFailed(activity)
        val latest = AndroidAppUpdates.latestVersion(activity) ?: update?.version
        val heading = if (failed && latest != null) "Last known release" else "Latest stable release"
        val summary = "Installed: ${BuildConfig.VERSION_NAME}\n$heading: ${latest ?: "Unknown"}"
        if (versions.text.toString() != summary) versions.text = summary
        val label = when {
            message != null -> message
            verifying -> "Verifying the download…"
            update == null && failed -> "Couldn’t check for updates. Try again."
            update == null && latest == null -> "Waiting for an update check…"
            update == null && AppUpdateRelease.isNewer(latest.orEmpty(), BuildConfig.VERSION_NAME) ->
                "No compatible Android download available."
            update == null -> "No update available."
            download.status == AndroidAppUpdates.Status.DOWNLOADING ->
                "Downloading Omnix ${update.version}${download.percent?.let { " · $it%" }.orEmpty()}"
            download.status == AndroidAppUpdates.Status.DOWNLOADED -> "Omnix ${update.version} is ready to install."
            download.status == AndroidAppUpdates.Status.FAILED -> "The download failed. Try again."
            else -> "Omnix ${update.version} is available."
        }
        if (status.text.toString() != label) status.text = label
        val releaseNotes = update?.notes.orEmpty()
        if (notes.text.toString() != releaseNotes) notes.text = releaseNotes
        notes.visibility = if (releaseNotes.isEmpty()) View.GONE else View.VISIBLE
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).apply {
            visibility = if (update == null) View.GONE else View.VISIBLE
            isEnabled = !verifying && download.status != AndroidAppUpdates.Status.DOWNLOADING
            val action = when (download.status) {
                AndroidAppUpdates.Status.DOWNLOADED -> "Install update"
                AndroidAppUpdates.Status.FAILED -> "Retry download"
                AndroidAppUpdates.Status.DOWNLOADING -> "Downloading…"
                AndroidAppUpdates.Status.AVAILABLE -> "Download update"
            }
            if (text.toString() != action) text = action
        }
    }

    private fun install(update: AppUpdateRelease) {
        if (!activity.packageManager.canRequestPackageInstalls()) {
            message = "Allow Omnix to install updates in Android Settings, then tap Install update again."
            runCatching {
                activity.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.fromParts("package", activity.packageName, null)))
            }.onFailure { message = "Enable installs from Omnix in Android Settings, then try again." }
            return
        }
        verifying = true
        activity.lifecycleScope.launch {
            val verified = withContext(Dispatchers.IO) {
                runCatching {
                    AndroidAppUpdates.apkFile(activity, update).also { verifyUpdatePackage(activity, update, it) }
                }.onFailure { AndroidAppUpdates.discard(activity, update) }
            }
            verifying = false
            if (!dialog.isShowing || !update.sameAsset(AndroidAppUpdates.release(activity))) return@launch
            verified.onSuccess { file ->
                runCatching {
                    val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", file)
                    activity.startActivity(Intent(Intent.ACTION_VIEW)
                        .setDataAndType(uri, "application/vnd.android.package-archive")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                }.onFailure { message = "Couldn’t open the Android installer. Try again." }
            }.onFailure { message = it.message ?: "Couldn’t verify the update. Download it again." }
            render()
        }
    }

    private fun dp(value: Int) = (value * activity.resources.displayMetrics.density).toInt()
}
