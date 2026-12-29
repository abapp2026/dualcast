package com.abapp.dualcast

import android.content.Context
import android.hardware.display.DisplayManager
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.Display
import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * Automatic discovery over the local network (mDNS / NSD).
 * Every phone registers itself while the app is open, and every phone looks for the others.
 */
object Discovery {

    const val SERVICE_TYPE = "_dualcast._tcp."
    private const val NAME_PREFIX = "DualCast-"

    /** [size] = real screen size of that phone (as advertised), null if unknown (older version / added by IP). */
    data class Device(
        val name: String, val host: String, val port: Int,
        val size: ScreenSize? = null,
        val report: ScreenReport? = null // real screen as advertised: pixels + dpi
    )

    /** Size of this phone's real screen right now (width / height swap when it is rotated). */
    fun displayReport(context: Context): ScreenReport? = try {
        val dmgr = context.getSystemService(DisplayManager::class.java)
        val dm = DisplayMetrics()
        @Suppress("DEPRECATION")
        dmgr.getDisplay(Display.DEFAULT_DISPLAY).getRealMetrics(dm)
        ScreenReport(dm.widthPixels, dm.heightPixels, dm.xdpi, dm.ydpi)
    } catch (_: Exception) {
        null
    }

    /** The name the user gave this phone (Settings > About phone > Device name, e.g. "Danny's phone"); the model if it has none. */
    fun deviceName(context: Context): String {
        val cr = context.contentResolver
        fun read(secure: Boolean, key: String): String? = try {
            if (secure) Settings.Secure.getString(cr, key) else Settings.Global.getString(cr, key)
        } catch (_: Exception) {
            null
        }
        return listOf(read(false, "device_name"), read(true, "bluetooth_name"))
            .firstOrNull { !it.isNullOrBlank() }?.trim() ?: Build.MODEL
    }

    /** Name shown to the user. */
    fun displayName(serviceName: String): String =
        serviceName.removePrefix(NAME_PREFIX).ifBlank { serviceName }

    /** IPv4 addresses of this phone (used to hide ourselves from the list). */
    fun localIps(): List<String> = try {
        NetworkInterface.getNetworkInterfaces().toList()
            .flatMap { it.inetAddresses.toList() }
            .filter { !it.isLoopbackAddress && it is Inet4Address }
            .mapNotNull { it.hostAddress }
    } catch (_: Exception) {
        emptyList()
    }

    /**
     * True when this phone is on a local network the other phones can reach: Wi-Fi, its own hotspot, Wi-Fi Direct, Ethernet or
     * USB tethering. Mobile data does not count (localIps() lists it too, so it cannot tell).
     */
    fun hasLocalNetwork(): Boolean = try {
        NetworkInterface.getNetworkInterfaces().toList().any { ni ->
            val n = ni.name.lowercase()
            val lan = n.startsWith("wlan") || n.startsWith("swlan") || n.startsWith("ap") || n.startsWith("p2p") ||
                    n.startsWith("eth") || n.startsWith("rndis") || n.startsWith("ncm") || n.startsWith("usb")
            lan && ni.isUp && ni.inetAddresses.toList().any { it is Inet4Address && !it.isLoopbackAddress && !it.isLinkLocalAddress }
        }
    } catch (_: Exception) {
        false
    }

    // ---- Advertise this phone ----------------------------------------------------------------

    class Registration(
        private val nsd: NsdManager,
        private val listener: NsdManager.RegistrationListener
    ) {
        fun stop() {
            try { nsd.unregisterService(listener) } catch (_: Exception) {}
        }
    }

    fun register(context: Context, portNumber: Int): Registration? {
        return try {
            val nsd = context.applicationContext.getSystemService(Context.NSD_SERVICE) as NsdManager
            val info = NsdServiceInfo()
            info.serviceName = NAME_PREFIX + deviceName(context).take(30) // a network service name must stay short
            info.serviceType = SERVICE_TYPE
            info.port = portNumber
            displayReport(context)?.let { info.setAttribute("sz", "${it.w},${it.h},${it.xdpi},${it.ydpi}") }
            val listener = object : NsdManager.RegistrationListener {
                override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {}
                override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
                override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) {}
                override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
            }
            nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
            Registration(nsd, listener)
        } catch (_: Exception) {
            null
        }
    }

    // ---- Find other phones -------------------------------------------------------------------

    /** [onChange] is always invoked on the main thread. */
    class Finder(context: Context, private val onChange: (List<Device>) -> Unit) {

        private val nsd = context.applicationContext.getSystemService(Context.NSD_SERVICE) as NsdManager
        private val main = Handler(Looper.getMainLooper())
        private val found = LinkedHashMap<String, Device>()
        private val queue = ArrayDeque<NsdServiceInfo>()
        private var resolving = false
        private var listener: NsdManager.DiscoveryListener? = null

        fun start() {
            if (listener != null) return
            val l = object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(serviceType: String) {}
                override fun onDiscoveryStopped(serviceType: String) {}
                override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {}
                override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}

                override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                    main.post {
                        queue.addLast(serviceInfo)
                        resolveNext()
                    }
                }

                override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                    main.post {
                        if (found.remove(serviceInfo.serviceName) != null) notifyChange()
                    }
                }
            }
            listener = l
            try {
                nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, l)
            } catch (_: Exception) {
                listener = null
            }
        }

        fun stop() {
            listener?.let {
                try { nsd.stopServiceDiscovery(it) } catch (_: Exception) {}
            }
            listener = null
            queue.clear()
            resolving = false
            found.clear()
        }

        // Android resolves one service at a time, so resolve them one after another.
        @Suppress("DEPRECATION")
        private fun resolveNext() {
            if (resolving) return
            val next = queue.removeFirstOrNull() ?: return
            resolving = true
            try {
                nsd.resolveService(next, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                        main.post {
                            resolving = false
                            resolveNext()
                        }
                    }

                    override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                        main.post {
                            val ip = (serviceInfo.host as? Inet4Address)?.hostAddress
                            if (ip != null && listener != null) {
                                val report = try {
                                    serviceInfo.attributes["sz"]?.let { String(it) }?.split(",")?.let { q ->
                                        if (q.size == 4) {
                                            ScreenReport(q[0].toInt(), q[1].toInt(), q[2].toFloat(), q[3].toFloat())
                                        } else null
                                    }
                                } catch (_: Exception) {
                                    null
                                }
                                found[serviceInfo.serviceName] =
                                    Device(
                                        displayName(serviceInfo.serviceName), ip, serviceInfo.port,
                                        report?.sizeOrNull, report
                                    )
                                notifyChange()
                            }
                            resolving = false
                            resolveNext()
                        }
                    }
                })
            } catch (_: Exception) {
                resolving = false
            }
        }

        private fun notifyChange() {
            onChange(found.values.toList())
        }
    }
}