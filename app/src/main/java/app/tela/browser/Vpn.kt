package app.tela.browser

import android.content.Context
import android.content.Intent
import android.net.VpnService
import com.wireguard.android.backend.GoBackend
import com.wireguard.android.backend.Tunnel
import com.wireguard.config.Config
import java.io.BufferedReader
import java.io.File
import java.io.StringReader

/**
 * VPN, honestly.
 *
 * There is no trustworthy free VPN server fleet that can be embedded in
 * an app without accounts or keys, and the "free VPN" SDKs that offer
 * one make their money selling user data — Tela bundles none of those.
 *
 * What Tela ships instead is a real WireGuard client (the official
 * wireguard-android tunnel library, Apache-2.0, GoBackend userspace
 * implementation): import a .conf from a provider that allows config
 * export, or from your own server, and Tela connects through Android's
 * VpnService. A system VPN app (Proton/Windscribe/…) also covers Tela,
 * because Android routes all traffic through the one active VPN.
 *
 * The imported config contains a private key; it is stored in an
 * app-private file, never logged, never backed up (allowBackup=false).
 */
object WgConfig {

    /** Parse + validate a WireGuard .conf; throws with a readable reason. */
    fun parse(text: String): Config {
        val trimmed = text.trim()
        require(trimmed.contains("[Interface]", ignoreCase = true)) {
            "Not a WireGuard config: no [Interface] section"
        }
        require(trimmed.contains("[Peer]", ignoreCase = true)) {
            "Not a WireGuard config: no [Peer] section"
        }
        return Config.parse(BufferedReader(StringReader(trimmed)))
    }

    /** Short human summary for the UI; never includes keys. */
    fun summary(config: Config): String {
        val peer = config.peers.firstOrNull()
        val endpoint = peer?.endpoint?.map { it.toString() }?.orElse(null)
        val dns = config.`interface`.dnsServers.joinToString(", ") { it.hostAddress ?: "" }
        return buildString {
            append("Endpoint: ${endpoint ?: "unknown"}")
            if (dns.isNotBlank()) append("\nDNS: $dns")
            append("\nPeers: ${config.peers.size}")
        }
    }

    /** Tunnel names must match [a-zA-Z0-9_=+.-]{1,15}. */
    fun tunnelName(raw: String?): String {
        val cleaned = (raw ?: "tela-vpn")
            .substringBeforeLast('.')
            .replace(Regex("[^a-zA-Z0-9_=+.-]"), "-")
            .trim('-')
            .take(Tunnel.NAME_MAX_LENGTH)
        return cleaned.ifBlank { "tela-vpn" }
    }
}

data class VpnProvider(
    val rank: Int,
    val name: String,
    val bestFor: String,
    val limits: String,
    val url: String
)

/**
 * Free providers, ranked for Sourabh's use (geo-content access).
 * Researched 30 Dec 2026; free tiers change — the limits are the point.
 */
object VpnProviders {
    val RANKED = listOf(
        VpnProvider(
            rank = 1,
            name = "Windscribe Free",
            bestFor = "Best free pick for geo/streaming: you choose the " +
                "country (US, UK, Canada, Germany, Netherlands, France, " +
                "Switzerland, Norway, Romania, Hong Kong), open-source apps.",
            limits = "10 GB/month with an email account (2 GB without). " +
                "If your plan allows WireGuard config export, import the " +
                ".conf into Tela; otherwise use their app — it covers " +
                "Tela too (Android allows one VPN at a time).",
            url = "https://windscribe.com/"
        ),
        VpnProvider(
            rank = 2,
            name = "Proton VPN Free",
            bestFor = "Unlimited data, open-source, audited no-logs. " +
                "Best if you just want privacy without a data cap.",
            limits = "Country is assigned at random from ~10 (you cannot " +
                "choose), 1 device, streaming/geo unblocking not " +
                "guaranteed on the free tier.",
            url = "https://protonvpn.com/free-vpn"
        ),
        VpnProvider(
            rank = 3,
            name = "RiseupVPN / Calyx VPN",
            bestFor = "Truly open-source, nonprofit, no account at all, " +
                "no data cap.",
            limits = "No country choice and not built for streaming; " +
                "servers are few and can be slow.",
            url = "https://riseup.net/en/vpn"
        )
    )

    const val SELF_HOSTED_NOTE =
        "Most reliable geo option: your own WireGuard server on a cheap " +
            "or free-tier VPS in the country you want, then import its " +
            ".conf into Tela. No caps, no random country, nobody else's " +
            "logs. A system VPN app also covers Tela — Android allows " +
            "only one VPN at a time, so disconnect one before starting " +
            "the other."
}

/**
 * Owns the WireGuard backend + imported config. All backend calls are
 * blocking (they talk to the Go userspace tunnel), so callers run them
 * off the UI thread.
 */
class TelaVpn(private val context: Context) {

    private val configFile = File(context.filesDir, "vpn/wireguard.conf")
    private var backend: GoBackend? = null
    private var tunnel: TelaTunnel? = null

    @Volatile
    var state: Tunnel.State = Tunnel.State.DOWN
        private set

    @Volatile
    var lastError: String? = null
        private set

    private inner class TelaTunnel(private val tunnelName: String) : Tunnel {
        override fun getName(): String = tunnelName
        override fun onStateChange(newState: Tunnel.State) {
            state = newState
        }
    }

    fun hasConfig(): Boolean = configFile.exists() && configFile.length() > 0

    fun importConfig(text: String, displayName: String?, store: Store): String {
        val config = WgConfig.parse(text) // validate before saving anything
        configFile.parentFile?.mkdirs()
        configFile.writeText(text.trim())
        val name = WgConfig.tunnelName(displayName)
        store.vpnConfigName = name
        return WgConfig.summary(config)
    }

    fun removeConfig(store: Store) {
        disconnect()
        configFile.delete()
        store.vpnConfigName = null
    }

    fun configSummary(): String? = try {
        if (!hasConfig()) null
        else WgConfig.summary(WgConfig.parse(configFile.readText()))
    } catch (e: Throwable) {
        "Saved config no longer parses: ${e.message}"
    }

    /** Non-null intent = user must grant VPN permission first. */
    fun prepareIntent(): Intent? = VpnService.prepare(context)

    /** Blocking; call off the UI thread. Returns true when tunnel is up. */
    fun connect(store: Store): Boolean {
        return try {
            lastError = null
            val config = WgConfig.parse(configFile.readText())
            val name = WgConfig.tunnelName(store.vpnConfigName)
            val activeTunnel = tunnel?.takeIf { it.name == name }
                ?: TelaTunnel(name).also { tunnel = it }
            val activeBackend = backend ?: GoBackend(context).also { backend = it }
            state = activeBackend.setState(activeTunnel, Tunnel.State.UP, config)
            state == Tunnel.State.UP
        } catch (e: Throwable) {
            lastError = e.message ?: e.javaClass.simpleName
            state = Tunnel.State.DOWN
            false
        }
    }

    /** Blocking; call off the UI thread. */
    fun disconnect() {
        try {
            val activeTunnel = tunnel
            val activeBackend = backend
            if (activeTunnel != null && activeBackend != null) {
                state = activeBackend.setState(
                    activeTunnel, Tunnel.State.DOWN, null
                )
            } else {
                state = Tunnel.State.DOWN
            }
        } catch (e: Throwable) {
            lastError = e.message ?: e.javaClass.simpleName
            state = Tunnel.State.DOWN
        }
    }

    fun refreshState() {
        try {
            val activeTunnel = tunnel
            val activeBackend = backend
            if (activeTunnel != null && activeBackend != null) {
                state = activeBackend.getState(activeTunnel)
            }
        } catch (e: Throwable) {
            // State stays as last known; UI shows it as such.
        }
    }

    val isUp: Boolean get() = state == Tunnel.State.UP
}
