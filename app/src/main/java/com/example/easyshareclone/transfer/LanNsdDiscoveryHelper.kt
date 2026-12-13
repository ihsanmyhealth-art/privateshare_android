package com.example.easyshareclone.transfer

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import com.example.easyshareclone.model.DiscoveredPeer
import com.example.easyshareclone.model.TransferMode

/**
 * Discovers EasyShare receivers on the same Wi-Fi router or Personal Hotspot using Android NSD (mDNS).
 */
class LanNsdDiscoveryHelper(
    private val context: Context,
    private val onLanPeersUpdated: (List<DiscoveredPeer>) -> Unit,
    private val onStatusMessage: (String) -> Unit
) {
    companion object {
        const val SERVICE_TYPE = "_easyshare._tcp."
        const val SERVICE_NAME_PREFIX = "EasyShare_"
    }

    private val nsdManager: NsdManager? by lazy {
        context.getSystemService(Context.NSD_SERVICE) as? NsdManager
    }

    private var registrationListener: NsdManager.RegistrationListener? = null
    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private val discoveredMap = LinkedHashMap<String, DiscoveredPeer>()

    fun registerService(port: Int = FileStorageHelper.TRANSFER_PORT) {
        unregisterService()
        val manager = nsdManager ?: return
        val serviceInfo = NsdServiceInfo().apply {
            serviceName = "$SERVICE_NAME_PREFIX${Build.MODEL.replace(" ", "_")}"
            serviceType = SERVICE_TYPE
            setPort(port)
        }

        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) {}
            override fun onRegistrationFailed(info: NsdServiceInfo, errorCode: Int) {}
            override fun onServiceUnregistered(info: NsdServiceInfo) {}
            override fun onUnregistrationFailed(info: NsdServiceInfo, errorCode: Int) {}
        }
        registrationListener = listener
        try {
            manager.registerService(serviceInfo, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (_: Exception) {
        }
    }

    fun unregisterService() {
        val manager = nsdManager ?: return
        registrationListener?.let {
            try {
                manager.unregisterService(it)
            } catch (_: Exception) {
            }
        }
        registrationListener = null
    }

    fun startDiscovery() {
        stopDiscovery()
        val manager = nsdManager ?: return
        discoveredMap.clear()
        onLanPeersUpdated(emptyList())

        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {
                onStatusMessage("Scanning Wi-Fi / Hotspot for receivers...")
            }

            override fun onServiceFound(service: NsdServiceInfo) {
                if (!service.serviceType.contains("_easyshare")) return
                @Suppress("DEPRECATION")
                manager.resolveService(service, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
                    override fun onServiceResolved(resolved: NsdServiceInfo) {
                        @Suppress("DEPRECATION")
                        val hostIp = resolved.host?.hostAddress ?: return
                        // Ignore self
                        val myIps = FileStorageHelper.getAllLocalIpAddresses().map { it.second }
                        if (hostIp in myIps) return

                        val cleanName = resolved.serviceName.removePrefix(SERVICE_NAME_PREFIX).replace("_", " ")
                        val peer = DiscoveredPeer(
                            id = "lan_$hostIp",
                            deviceName = cleanName.ifBlank { "Wi-Fi Receiver" },
                            address = hostIp,
                            statusText = "LAN Ready ($hostIp:${resolved.port})",
                            mode = TransferMode.WIFI_LAN
                        )
                        discoveredMap[hostIp] = peer
                        onLanPeersUpdated(discoveredMap.values.toList())
                    }
                })
            }

            override fun onServiceLost(service: NsdServiceInfo) {
                val toRemove = discoveredMap.keys.firstOrNull { key ->
                    service.serviceName.contains(key)
                }
                if (toRemove != null) {
                    discoveredMap.remove(toRemove)
                    onLanPeersUpdated(discoveredMap.values.toList())
                }
            }

            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                stopDiscovery()
            }
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                stopDiscovery()
            }
        }

        discoveryListener = listener
        try {
            manager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (_: Exception) {
        }
    }

    fun stopDiscovery() {
        val manager = nsdManager ?: return
        discoveryListener?.let {
            try {
                manager.stopServiceDiscovery(it)
            } catch (_: Exception) {
            }
        }
        discoveryListener = null
    }
}
