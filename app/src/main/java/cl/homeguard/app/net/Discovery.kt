package cl.homeguard.app.net

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.util.Log
import java.net.Inet4Address
import java.net.NetworkInterface

data class FoundCentral(val name: String, val host: String, val port: Int)

/**
 * Descubrimiento en la red Wi-Fi local con NSD (mDNS/DNS-SD): la central se anuncia como _homeguard._tcp y los
 * controles la encuentran sin escribir la IP. Si la red bloquea mDNS, se puede escribir la IP a mano.
 */
class Discovery(context: Context) {
    private val nsd = context.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
    private var registration: NsdManager.RegistrationListener? = null
    private var discovery: NsdManager.DiscoveryListener? = null
    private var multicastLock: WifiManager.MulticastLock? = null

    fun advertise(name: String, port: Int) {
        stopAdvertise()
        val info = NsdServiceInfo().apply { serviceName = name; serviceType = Protocol.SERVICE_TYPE; setPort(port) }
        val l = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) { Log.i(TAG, "anunciada ${info.serviceName}") }
            override fun onRegistrationFailed(info: NsdServiceInfo, code: Int) { Log.w(TAG, "registro falló $code") }
            override fun onServiceUnregistered(info: NsdServiceInfo) {}
            override fun onUnregistrationFailed(info: NsdServiceInfo, code: Int) {}
        }
        registration = l
        runCatching { nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, l) }
    }

    fun stopAdvertise() {
        registration?.let { runCatching { nsd.unregisterService(it) } }
        registration = null
    }

    @Suppress("DEPRECATION")
    fun search(onFound: (FoundCentral) -> Unit) {
        stopSearch()
        multicastLock = wifi.createMulticastLock("homeguard").apply { setReferenceCounted(false); acquire() }
        val l = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(type: String) {}
            override fun onDiscoveryStopped(type: String) {}
            override fun onStartDiscoveryFailed(type: String, code: Int) { Log.w(TAG, "búsqueda falló $code") }
            override fun onStopDiscoveryFailed(type: String, code: Int) {}
            override fun onServiceLost(info: NsdServiceInfo) {}
            override fun onServiceFound(info: NsdServiceInfo) {
                runCatching {
                    nsd.resolveService(info, object : NsdManager.ResolveListener {
                        override fun onResolveFailed(info: NsdServiceInfo, code: Int) {}
                        override fun onServiceResolved(info: NsdServiceInfo) {
                            val host = info.host?.hostAddress ?: return
                            onFound(FoundCentral(info.serviceName, host, info.port))
                        }
                    })
                }
            }
        }
        discovery = l
        runCatching { nsd.discoverServices(Protocol.SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, l) }
    }

    fun stopSearch() {
        discovery?.let { runCatching { nsd.stopServiceDiscovery(it) } }
        discovery = null
        multicastLock?.let { runCatching { it.release() } }
        multicastLock = null
    }

    companion object {
        private const val TAG = "Discovery"

        /** IPs IPv4 del teléfono (Wi-Fi o punto de acceso), para mostrarlas en la central. */
        fun localIps(): List<String> = runCatching {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback }
                .flatMap { it.inetAddresses.toList() }
                .filterIsInstance<Inet4Address>()
                .mapNotNull { it.hostAddress }
        }.getOrDefault(emptyList())
    }
}
