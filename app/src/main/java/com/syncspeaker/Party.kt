package com.syncspeaker

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import com.syncspeaker.guest.GuestEngine
import com.syncspeaker.host.HostEngine
import com.syncspeaker.net.NetUtil
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class Role { NONE, HOST, GUEST }

/** App-wide entry point that the screens talk to. */
object Party {
    private val _role = MutableStateFlow(Role.NONE)
    val role: StateFlow<Role> = _role.asStateFlow()

    private val _state = MutableStateFlow(PartyState())
    val state: StateFlow<PartyState> = _state.asStateFlow()

    /** Connection problems etc. Empty when all is well. */
    private val _status = MutableStateFlow("")
    val status: StateFlow<String> = _status.asStateFlow()

    var host: HostEngine? = null
        private set
    private var guest: GuestEngine? = null

    fun hostNow(): Long = guest?.hostNow() ?: System.nanoTime()
    fun clockErrorMs(): Double? = if (host != null) 0.0 else guest?.clockErrorMs()
    fun syncErrorMs(): Double = (host?.player ?: guest?.player)?.lastErrorMs ?: 0.0

    private val main = Handler(Looper.getMainLooper())

    fun startHost(ctx: Context, partyName: String, autoplay: Boolean = Prefs.autoplay(ctx)) {
        leave(ctx)
        _state.value = PartyState(partyName = partyName)
        val engine = HostEngine(ctx.applicationContext, partyName, autoplay) { _state.value = it }
        engine.player.userDelayMs = Prefs.delayMs(ctx)
        engine.start()
        host = engine
        _role.value = Role.HOST
        PartyService.start(ctx, "Hosting \"$partyName\"")
    }

    fun join(ctx: Context, hostIp: String, myName: String) {
        leave(ctx)
        bindToWifi(ctx)
        _state.value = PartyState()
        val app = ctx.applicationContext
        val engine = GuestEngine(
            hostIp, myName,
            onState = { _state.value = it },
            onStatus = { _status.value = it },
            onHandover = { json -> main.post { becomeHost(app, json) } },
            onMove = { ip -> main.post { if (role.value == Role.GUEST) join(app, ip, myName) } },
        )
        engine.player.userDelayMs = Prefs.delayMs(ctx)
        engine.start()
        guest = engine
        _role.value = Role.GUEST
        PartyService.start(ctx, "Connected to the party")
    }

    /**
     * Hand the party to a connected guest. This phone stops hosting and joins the new host as a
     * guest, so it keeps playing (and keeps the hotspot running if it is the hotspot).
     */
    fun transferTo(ctx: Context, connId: String, name: String) {
        val h = host ?: return
        val app = ctx.applicationContext
        h.handover(connId) { ip ->
            main.post {
                if (host !== h) return@post
                if (ip == null) {
                    Toast.makeText(app, "$name is no longer connected", Toast.LENGTH_SHORT).show()
                    return@post
                }
                Toast.makeText(app, "$name is the host now", Toast.LENGTH_SHORT).show()
                // Give the handover messages time to go out before the sockets close.
                main.postDelayed({ if (host === h) join(app, ip, Prefs.name(app)) }, 700)
            }
        }
    }

    private fun becomeHost(ctx: Context, json: String) {
        if (role.value != Role.GUEST) return
        val h = try {
            Handover.fromJson(json)
        } catch (_: Exception) {
            return
        }
        startHost(ctx, h.partyName, h.autoplay)
        host?.restore(h)
        Toast.makeText(ctx, "You're the host now", Toast.LENGTH_LONG).show()
    }

    fun leave(ctx: Context) {
        host?.let { h -> Thread { h.stop() }.start() }
        guest?.let { g -> Thread { g.stop() }.start() }
        host = null
        guest = null
        _role.value = Role.NONE
        _status.value = ""
        _state.value = PartyState()
        unbindWifi(ctx)
        PartyService.stop(ctx)
    }

    fun setDelay(ctx: Context, ms: Int) {
        Prefs.setDelayMs(ctx, ms)
        host?.player?.userDelayMs = ms
        guest?.player?.userDelayMs = ms
    }

    fun setAutoplay(ctx: Context, on: Boolean) {
        Prefs.setAutoplay(ctx, on)
        host?.setAutoplay(on)
    }

    fun localIps(): List<String> = NetUtil.localIps()

    /**
     * On a hotspot without internet, Android may send traffic over mobile data instead of
     * Wi-Fi. Guests talk only to the host, so pin this app's traffic to the Wi-Fi network.
     */
    private fun bindToWifi(ctx: Context) {
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return
        @Suppress("DEPRECATION")
        val wifi = cm.allNetworks.firstOrNull {
            cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        } ?: return
        cm.bindProcessToNetwork(wifi)
    }

    private fun unbindWifi(ctx: Context) {
        ctx.getSystemService(ConnectivityManager::class.java)?.bindProcessToNetwork(null)
    }
}

object Prefs {
    private fun p(ctx: Context) = ctx.getSharedPreferences("syncspeaker", Context.MODE_PRIVATE)
    fun delayMs(ctx: Context) = p(ctx).getInt("delayMs", 0)
    fun setDelayMs(ctx: Context, v: Int) = p(ctx).edit().putInt("delayMs", v).apply()
    fun autoplay(ctx: Context) = p(ctx).getBoolean("autoplay", true)
    fun setAutoplay(ctx: Context, v: Boolean) = p(ctx).edit().putBoolean("autoplay", v).apply()
    fun name(ctx: Context): String = p(ctx).getString("name", null) ?: android.os.Build.MODEL
    fun setName(ctx: Context, v: String) = p(ctx).edit().putString("name", v).apply()
}
