package `in`.co.omnix.workspace

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import app.omux.android.ControlActivity
import android.net.Uri
import android.widget.Toast
import androidx.annotation.Keep
import androidx.browser.customtabs.CustomTabsIntent
import app.tauri.annotation.Command
import app.tauri.annotation.TauriPlugin
import app.tauri.plugin.Invoke
import app.tauri.plugin.Plugin

@Keep
@TauriPlugin
class BrowserWorkspacePlugin(private val activity: Activity) : Plugin(activity) {
    private var openingControl = false

    @Keep
    @Command
    fun showOfflineWorkspace(invoke: Invoke) {
        activity.runOnUiThread {
            (activity as MainActivity).showOfflineWorkspace()
            invoke.resolve()
        }
    }
    @Keep
    @Command
    fun signIn(invoke: Invoke) {
        val main = activity as MainActivity
        val args = invoke.getArgs()
        val url = Uri.parse(args.getString("url"))
        val callbackScheme = Uri.parse(args.getString("callback")).scheme
        if (callbackScheme == null) {
            invoke.reject("Omnix callback scheme is missing.")
            return
        }
        main.runOnUiThread { main.signInWithChrome(url, callbackScheme, invoke) }
    }

    @Keep
    @Command
    fun openControl(invoke: Invoke) {
        val args = invoke.getArgs()
        val identityScript = args.getString("identityScript")
        val script = "(() => { const includeOmuxWorkspaceSession = true; return $identityScript; })()"
        val showInbox = args.optBoolean("showInbox")
        val workspace = java.lang.ref.WeakReference(activity as MainActivity)
        activity.runOnUiThread {
            if (openingControl) {
                invoke.resolve()
                return@runOnUiThread
            }
            openingControl = true
            (activity as MainActivity).currentControlIdentity(script) { identity ->
                openingControl = false
                if (activity.isFinishing || activity.isDestroyed) {
                    invoke.reject("The workspace closed.")
                } else {
                    ControlActivity.open(activity, identity, showInbox, { refresh ->
                        val current = workspace.get()
                        if (current == null || current.isFinishing || current.isDestroyed) refresh.accept(null)
                        else current.currentControlIdentity(script) { refresh.accept(it) }
                    })
                    invoke.resolve()
                }
            }
        }
    }

    @Keep
    @Command
    fun openWebsite(invoke: Invoke) {
        val url = Uri.parse(invoke.getArgs().getString("url"))
        activity.runOnUiThread {
            try {
                activity.startActivity(Intent(Intent.ACTION_VIEW, url))
                invoke.resolve()
            } catch (_: ActivityNotFoundException) {
                Toast.makeText(activity, "No browser is available.", Toast.LENGTH_LONG).show()
                invoke.reject("No browser is available.")
            }
        }
    }

    @Keep
    @Command
    fun openWorkspace(invoke: Invoke) {
        val url = Uri.parse(invoke.getArgs().getString("url"))
        activity.runOnUiThread {
            val tab = CustomTabsIntent.Builder().build()
            tab.intent.setPackage("com.android.chrome")
            try {
                tab.launchUrl(activity, url)
                invoke.resolve()
            } catch (_: ActivityNotFoundException) {
                tab.intent.setPackage(null)
                try {
                    tab.launchUrl(activity, url)
                    invoke.resolve()
                } catch (_: ActivityNotFoundException) {
                    val message = "Install or enable a browser to sign in to Omnix."
                    Toast.makeText(activity, message, Toast.LENGTH_LONG).show()
                    invoke.reject(message)
                }
            }
        }
    }

    @Keep
    @Command
    fun showAppUpdates(invoke: Invoke) {
        activity.runOnUiThread {
            (activity as MainActivity).openAppUpdates()
            invoke.resolve()
        }
    }

    @Keep
    @Command
    fun syncAppUpdates(invoke: Invoke) {
        activity.runOnUiThread {
            (activity as MainActivity).publishAppUpdate()
            invoke.resolve()
        }
    }
}
