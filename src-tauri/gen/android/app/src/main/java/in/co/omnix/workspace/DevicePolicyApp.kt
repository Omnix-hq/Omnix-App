package `in`.co.omnix.workspace

import android.app.Activity
import android.app.Application
import android.content.Context
import android.database.ContentObserver
import android.os.*
import android.provider.Settings
import android.widget.Toast
import java.net.NetworkInterface

/** Defense in depth. The desktop always authorizes writes independently. */
class DevicePolicyApp : Application(), Application.ActivityLifecycleCallbacks {
    private val handler = Handler(Looper.getMainLooper())
    private var closing = false
    private var foreground = 0
    private var tethered = false
    private val poll = object : Runnable {
        override fun run() {
            checkPolicy()
            if (!closing && foreground > 0) handler.postDelayed(this, 2000)
        }
    }

    override fun onCreate() {
        super.onCreate()
        if (BuildConfig.DEBUG) return
        registerActivityLifecycleCallbacks(this)
        checkPolicy()
        val observer = object : ContentObserver(handler) {
            override fun onChange(selfChange: Boolean) = checkPolicy()
        }
        for (key in settings) runCatching {
            contentResolver.registerContentObserver(Settings.Global.getUriFor(key), false, observer)
        }
        if (Build.VERSION.SDK_INT >= 36) runCatching {
            UsbEvents.watch(this) { tethered = it; checkPolicy() }
        }
    }

    private val settings = listOf(Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, Settings.Global.ADB_ENABLED)

    private fun checkPolicy() {
        if (closing) return
        val debugging = Debug.isDebuggerConnected() || Debug.waitingForDebugger() ||
            settings.any { runCatching { Settings.Global.getInt(contentResolver, it, 0) != 0 }.getOrDefault(false) }
        // Older releases may only expose active tethering interfaces.
        val usb = tethered || runCatching {
            NetworkInterface.getNetworkInterfaces()?.toList()?.any {
                it.name.matches(Regex("(rndis|usb|ncm)[0-9]+")) && it.isUp &&
                    it.inetAddresses.toList().any { ip -> ip.isSiteLocalAddress }
            } == true
        }.getOrDefault(false)
        if (!debugging && !usb) return
        closing = true
        Toast.makeText(this, if (usb) "Disconnect USB tethering before opening Omnix."
            else "Turn off Developer options and debugging before opening Omnix.", Toast.LENGTH_LONG).show()
        getSystemService(android.app.ActivityManager::class.java).appTasks.forEach { it.finishAndRemoveTask() }
        handler.postDelayed({ Process.killProcess(Process.myPid()) }, 350)
    }

    override fun onActivityCreated(a: Activity, state: Bundle?) { if (closing) a.finishAndRemoveTask() }
    override fun onActivityResumed(a: Activity) {
        checkPolicy()
        if (closing) a.finishAndRemoveTask()
    }
    override fun onActivityStarted(a: Activity) { if (++foreground == 1) handler.post(poll) }
    override fun onActivityStopped(a: Activity) { if (--foreground == 0) handler.removeCallbacks(poll) }
    override fun onActivityPaused(a: Activity) {}
    override fun onActivityDestroyed(a: Activity) {}
    override fun onActivitySaveInstanceState(a: Activity, state: Bundle) {}
}

@androidx.annotation.RequiresApi(36)
private object UsbEvents {
    fun watch(context: Context, report: (Boolean) -> Unit) {
        context.getSystemService(android.net.TetheringManager::class.java)
            .registerTetheringEventCallback(context.mainExecutor, object : android.net.TetheringManager.TetheringEventCallback {
                override fun onTetheredInterfacesChanged(interfaces: Set<android.net.TetheringInterface>) {
                    // Framework TETHERING_USB (1) and TETHERING_NCM (5).
                    report(interfaces.any { it.type == 1 || it.type == 5 })
                }
            })
    }
}
