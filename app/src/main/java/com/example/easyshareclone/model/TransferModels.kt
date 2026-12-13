package com.example.easyshareclone.model

import android.net.Uri
import java.io.File

enum class TransferMode(val label: String) {
    WIFI_LAN("Wi-Fi / Hotspot"),
    WIFI_DIRECT("Wi-Fi Direct"),
    BLUETOOTH("Bluetooth")
}

enum class TransferDirection {
    SENT,
    RECEIVED
}

enum class TransferStatus {
    PENDING,
    TRANSFERRING,
    COMPLETED,
    FAILED
}

data class PickedFileItem(
    val id: String,
    val displayName: String,
    val sizeBytes: Long,
    val mimeType: String,
    val uri: Uri? = null,
    val localFile: File? = null,
    val isAppApk: Boolean = false
)

data class InstalledAppInfo(
    val appName: String,
    val packageName: String,
    val versionName: String,
    val apkFile: File,
    val sizeBytes: Long,
    val isSystemApp: Boolean
)

data class TransferRecord(
    val id: String,
    val fileName: String,
    val sizeBytes: Long,
    val direction: TransferDirection,
    val status: TransferStatus,
    val progressFraction: Float = 0f,
    val peerName: String = "Nearby Device",
    val savedLocation: String? = null,
    val errorMessage: String? = null,
    val timestampMillis: Long = System.currentTimeMillis()
)

data class DiscoveredPeer(
    val id: String,
    val deviceName: String,
    val address: String,
    val statusText: String,
    val mode: TransferMode
)

data class QrConnectionPayload(
    val mode: String, // "TCP" or "BT"
    val host: String, // IP address or BT MAC address
    val port: Int = 8988,
    val name: String = "EasyShare Peer"
) {
    fun encode(): String = "EASYSHARE|$mode|$host|$port|$name"

    companion object {
        fun decode(raw: String): QrConnectionPayload? {
            val parts = raw.trim().split("|")
            if (parts.size < 4 || parts[0] != "EASYSHARE") return null
            val mode = parts[1]
            val host = parts[2]
            val port = parts[3].toIntOrNull() ?: 8988
            val name = parts.getOrNull(4) ?: "EasyShare Peer"
            if (host.isBlank()) return null
            return QrConnectionPayload(mode = mode, host = host, port = port, name = name)
        }
    }
}
