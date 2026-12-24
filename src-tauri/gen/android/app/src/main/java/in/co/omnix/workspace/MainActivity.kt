package `in`.co.omnix.workspace

import android.os.Bundle
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.Color
import android.graphics.drawable.Icon
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.view.View
import android.widget.FrameLayout
import android.widget.Toast
import android.webkit.WebView
import android.os.Build
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AlertDialog
import androidx.browser.auth.AuthTabIntent
import androidx.browser.customtabs.CustomTabsClient
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import app.tauri.plugin.Invoke
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONObject

class MainActivity : TauriActivity() {
    private var workspaceWebView: WebView? = null
    private var pendingShortcut: String? = null
    private var deliveringShortcut = false
    private val workspaceUrl = "https://www.omni-x.co.in/dashboard"
    private var updateDialog: AlertDialog? = null
    private val updateListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == AndroidAppUpdates.RELEASE) publishAppUpdate()
    }

    override fun onWebViewCreate(webView: WebView) {
        workspaceWebView = webView
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            WebViewCompat.addWebMessageListener(
                webView, "omnixAndroidBars", setOf("https://www.omni-x.co.in")
            ) { _, message, _, isMainFrame, _ ->
                if (isMainFrame) {
                    when (message.data) {
                        "light" -> tintSystemBars(dark = false)
                        "dark" -> tintSystemBars(dark = true)
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        AndroidAppUpdates.check(applicationContext)
        publishAppUpdate()
    }

    fun publishAppUpdate() {
        val webView = workspaceWebView ?: return
        if (!isWorkspace(webView.url)) return
        val version = JSONObject.quote(AndroidAppUpdates.release(this)?.version.orEmpty())
        webView.evaluateJavascript(
            "if (location.origin === 'https://www.omni-x.co.in') {" +
                "window.omnixAvailableUpdate = $version;" +
                "window.dispatchEvent(new Event('omnix-app-update'));}",
            null,
        )
    }

    fun openAppUpdates() {
        if (isFinishing || isDestroyed || !isWorkspace(workspaceWebView?.url) || updateDialog?.isShowing == true) return
        updateDialog = AppUpdatesDialog(this).show()
    }

    private fun tintSystemBars(dark: Boolean) {
        val background = if (dark) Color.rgb(25, 25, 27) else Color.WHITE
        findViewById<View>(android.R.id.content).setBackgroundColor(background)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
    }

    fun showOfflineWorkspace() {
        val webView = workspaceWebView ?: return
        val connectivity = getSystemService(ConnectivityManager::class.java)
        val network = connectivity.getNetworkCapabilities(connectivity.activeNetwork)
        if (network?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true) return
        webView.evaluateJavascript("location.origin === 'https://www.omni-x.co.in'") { hasWorkspaceOrigin ->
            if (hasWorkspaceOrigin != "false" || !isWorkspace(webView.url) || isFinishing || isDestroyed) return@evaluateJavascript
            webView.loadDataWithBaseURL(
                workspaceUrl,
                """<!doctype html><html lang="en"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>Omnix</title><body style="font:16px system-ui;padding:16px;color:#172333"><h1>Omnix</h1><p>You’re offline. <a href="$workspaceUrl">Try again</a></p></body></html>""",
                "text/html", "UTF-8", workspaceUrl,
            )
        }
    }

    private fun isWorkspace(url: String?): Boolean = Uri.parse(url.orEmpty()).let {
        it.scheme == "https" && it.host == "www.omni-x.co.in" && it.port == -1
    }

    fun currentControlIdentity(script: String, receive: (String?) -> Unit) {
        val webView = workspaceWebView
        if (webView == null || !isWorkspace(webView.url)) {
            receive(null)
            return
        }
        webView.evaluateJavascript(script, receive)
    }

    private fun registerShortcuts() {
        val manager = getSystemService(ShortcutManager::class.java)
        fun shortcut(id: String, label: String, icon: Int) = ShortcutInfo.Builder(this, id)
            .setShortLabel(label)
            .setIcon(Icon.createWithResource(this, icon))
            .setIntent(Intent(this, MainActivity::class.java).setAction("$packageName.shortcut.$id"))
            .build()
        manager.setDynamicShortcuts(listOf(
            shortcut("chat", "New chat", android.R.drawable.ic_menu_edit),
            shortcut("search", "Search workspace", android.R.drawable.ic_menu_search),
            shortcut("control", "Open Omux", R.drawable.ic_desktop),
        ))
    }

    private fun takeShortcut(intent: Intent?) {
        val action = intent?.action ?: return
        pendingShortcut = when (action) {
            "$packageName.shortcut.chat" -> "chat"
            "$packageName.shortcut.search" -> "search"
            "$packageName.shortcut.control" -> "control"
            else -> return
        }
        intent.action = Intent.ACTION_MAIN
        deliverShortcut()
    }

    private fun deliverShortcut(retries: Int = 20) {
        val shortcut = pendingShortcut ?: return
        val webView = workspaceWebView ?: return
        if (deliveringShortcut || isDestroyed || isFinishing) return
        if (!isWorkspace(webView.url)) {
            if (retries > 0) webView.postDelayed({ deliverShortcut(retries - 1) }, 250)
            return
        }
        deliveringShortcut = true
        webView.evaluateJavascript("window.omnixOpenShortcut?.('$shortcut') === true") { result ->
            deliveringShortcut = false
            if (result == "true" && pendingShortcut == shortcut) pendingShortcut = null
            if (pendingShortcut != null && retries > 0) webView.postDelayed({ deliverShortcut(retries - 1) }, 250)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        takeShortcut(intent)
    }

    override fun onWebViewHistoryChanged(webView: WebView) {
        super.onWebViewHistoryChanged(webView)
        deliverShortcut()
    }

    private var pendingSignIn: Invoke? = null
    private val chromeSignIn = AuthTabIntent.registerActivityResultLauncher(this) { result ->
        val request = pendingSignIn ?: return@registerActivityResultLauncher
        pendingSignIn = null
        val callback = result.resultUri
        when {
            result.resultCode == AuthTabIntent.RESULT_OK &&
                callback != null && callback.getQueryParameter("error") == null ->
                request.resolveObject(callback.toString())
            result.resultCode == AuthTabIntent.RESULT_CANCELED -> request.resolve()
            else -> failSignIn(request, "Chrome sign-in could not finish. Try again.")
        }
    }

    fun signInWithChrome(url: Uri, callbackScheme: String, request: Invoke) {
        val chrome = "com.android.chrome"
        if (pendingSignIn != null) {
            request.reject("Chrome sign-in is already open.")
            return
        }
        if (!CustomTabsClient.isAuthTabSupported(this, chrome)) {
            failSignIn(request, "Update Chrome to sign in with Google in Omnix.")
            return
        }

        val tab = AuthTabIntent.Builder().build()
        tab.intent.setPackage(chrome)
        pendingSignIn = request
        try {
            tab.launch(chromeSignIn, url, callbackScheme)
        } catch (_: ActivityNotFoundException) {
            pendingSignIn = null
            failSignIn(request, "Enable Chrome to sign in with Google in Omnix.")
        }
    }

    private fun failSignIn(request: Invoke, message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        request.reject(message)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        app.omux.android.EmbeddedNetwork.install(application)
        AndroidAppUpdates.preferences(this).registerOnSharedPreferenceChangeListener(updateListener)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }
        tintSystemBars(dark = false)
        lifecycleScope.launch(Dispatchers.IO) { registerShortcuts() }
        takeShortcut(intent)

        val content = findViewById<FrameLayout>(android.R.id.content)
        ViewCompat.setOnApplyWindowInsetsListener(content) { view, insets ->
            val occupied = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or
                    WindowInsetsCompat.Type.displayCutout() or
                    WindowInsetsCompat.Type.ime()
            )
            view.setPadding(occupied.left, occupied.top, occupied.right, occupied.bottom)
            // The activity has already kept the WebView clear of these areas.
            WindowInsetsCompat.CONSUMED
        }
        ViewCompat.requestApplyInsets(content)
    }

    override fun onDestroy() {
        AndroidAppUpdates.preferences(this).unregisterOnSharedPreferenceChangeListener(updateListener)
        updateDialog?.dismiss()
        super.onDestroy()
    }
}
