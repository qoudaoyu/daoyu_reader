package com.daoyu.tingshu.tts

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Watches what happens to listening in the background: screen on/off, whether the system has blocked
 * this app's network (Android reports it per app), and synthesis failures. Some phones (ColorOS among
 * them) cut a background app's network a little after the screen goes off even while it plays audio;
 * from inside the app that looks like "Unable to resolve host". When that is what happened, [cutOff]
 * is raised so the reader can explain it and point to the setting, and [log] keeps the evidence.
 */
object BackgroundWatch {
    @Volatile var screenOn = true; private set
    @Volatile var netBlocked = false; private set
    @Volatile private var screenOffAt = 0L

    private val _cutOff = MutableStateFlow(false)
    /** The system cut the network while the screen was off and listening stopped because of it. */
    val cutOff: StateFlow<Boolean> = _cutOff.asStateFlow()
    fun clearCutOff() { _cutOff.value = false }

    private val lines = ArrayDeque<String>()
    private val fmt = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US)
    fun log(msg: String) = synchronized(lines) {
        lines.addLast("${fmt.format(Date())}  $msg")
        while (lines.size > 80) lines.removeFirst()
    }
    fun recent(): List<String> = synchronized(lines) { lines.toList().asReversed() }

    private var registered = false
    private var receiver: BroadcastReceiver? = null
    private var callback: ConnectivityManager.NetworkCallback? = null

    fun start(context: Context) {
        if (registered) return
        registered = true
        val pm = context.getSystemService(android.os.PowerManager::class.java)
        screenOn = pm?.isInteractive != false
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                when (i.action) {
                    Intent.ACTION_SCREEN_OFF -> { screenOn = false; screenOffAt = System.currentTimeMillis(); log("息屏") }
                    Intent.ACTION_SCREEN_ON -> { screenOn = true; log("亮屏") }
                }
            }
        }
        receiver = r
        ContextCompat.registerReceiver(context, r, IntentFilter().apply { addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_SCREEN_ON) }, ContextCompat.RECEIVER_NOT_EXPORTED)
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onBlockedStatusChanged(network: Network, blocked: Boolean) {
                if (blocked == netBlocked) return
                netBlocked = blocked
                log(if (blocked) "系统断开了本 App 的网络" else "系统恢复了本 App 的网络")
            }
            override fun onAvailable(network: Network) = log("网络可用")
            override fun onLost(network: Network) = log("网络断开")
        }
        callback = cb
        runCatching { cm.registerDefaultNetworkCallback(cb) }
    }

    fun stop(context: Context) {
        if (!registered) return
        registered = false
        receiver?.let { runCatching { context.unregisterReceiver(it) } }
        callback?.let { cb -> runCatching { context.getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(cb) } }
        receiver = null; callback = null
    }

    /** A synthesis failed on the network. Returns true when it looks like the system's background cut, not the signal. */
    fun networkFailed(why: String): Boolean {
        val bg = netBlocked || (!screenOn && System.currentTimeMillis() - screenOffAt > 20_000)
        log("合成失败${if (bg) "（息屏中${if (netBlocked) "，系统已断网" else ""}）" else ""}：${why.take(80)}")
        return bg
    }

    /** Listening is held up by a network failure in the background. */
    fun pausedInBackground() {
        log("后台断网，等待恢复后自动继续")
        _cutOff.value = true
    }

    internal fun screenForTest(on: Boolean) { screenOn = on; if (!on) screenOffAt = System.currentTimeMillis() - 60_000 }

    val supported get() = Build.VERSION.SDK_INT >= 24
}
