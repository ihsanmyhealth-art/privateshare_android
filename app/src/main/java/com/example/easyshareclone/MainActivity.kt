package com.example.easyshareclone

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.example.easyshareclone.model.DiscoveredPeer
import com.example.easyshareclone.model.InstalledAppInfo
import com.example.easyshareclone.model.PickedFileItem
import com.example.easyshareclone.model.QrConnectionPayload
import com.example.easyshareclone.model.TransferDirection
import com.example.easyshareclone.model.TransferMode
import com.example.easyshareclone.model.TransferRecord
import com.example.easyshareclone.model.TransferStatus
import com.example.easyshareclone.transfer.BluetoothTransferController
import com.example.easyshareclone.transfer.FileStorageHelper
import com.example.easyshareclone.transfer.LanNsdDiscoveryHelper
import com.example.easyshareclone.transfer.LocalSocketTransferEngine
import com.example.easyshareclone.transfer.WebBridgeServer
import com.example.easyshareclone.transfer.WifiDirectController
import com.example.easyshareclone.ui.EasyShareScreen
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.UUID

class MainActivity : ComponentActivity() {

    private var statusBanner by mutableStateOf("Ready — choose Send or Receive")
    private var selectedMode by mutableStateOf(TransferMode.WIFI_LAN)

    // Network / Connection states
    private var localIps by mutableStateOf<List<Pair<String, String>>>(emptyList())
    private var selectedLocalIp by mutableStateOf("")
    private var targetAddress by mutableStateOf("") // IP for TCP or MAC for Bluetooth
    private var isReceiverListening by mutableStateOf(false)
    private var isSending by mutableStateOf(false)

    // Multi-file & Installed Apps states
    private var selectedFiles by mutableStateOf<List<PickedFileItem>>(emptyList())
    private var installedApps by mutableStateOf<List<InstalledAppInfo>>(emptyList())
    private var isLoadingApps by mutableStateOf(false)
    private var showAppPickerDialog by mutableStateOf(false)

    // QR Code states
    private var showMyQrDialog by mutableStateOf(false)
    private var showQrScannerDialog by mutableStateOf(false)

    // Peers & History
    private var wifiDirectPeers by mutableStateOf<List<DiscoveredPeer>>(emptyList())
    private var lanPeers by mutableStateOf<List<DiscoveredPeer>>(emptyList())
    private var bluetoothPeers by mutableStateOf<List<DiscoveredPeer>>(emptyList())
    private var history by mutableStateOf<List<TransferRecord>>(emptyList())

    private lateinit var wifiDirectController: WifiDirectController
    private lateinit var lanNsdHelper: LanNsdDiscoveryHelper
    private lateinit var bluetoothController: BluetoothTransferController

    private var receiverJob: Job? = null
    private var webBridgeJob: Job? = null
    private var senderJob: Job? = null

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        performDiscoveryForCurrentMode()
    }

    private val cameraPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            showQrScannerDialog = true
        } else {
            statusBanner = "Camera permission denied — cannot scan QR code"
        }
    }

    private val btDiscoverableLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { _ -> }

    // Multi-file picker (OpenMultipleDocuments allows selecting any number of files across folders)
    private val multiFilePickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            val newItems = uris.map { uri ->
                try {
                    contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                } catch (_: SecurityException) {
                }
                FileStorageHelper.queryPickedFile(this, uri)
            }
            // Append to existing queue without duplicates
            val existingNames = selectedFiles.map { it.displayName }.toSet()
            val merged = selectedFiles + newItems.filter { it.displayName !in existingNames }
            selectedFiles = merged
            statusBanner = "${selectedFiles.size} file(s) ready to send"
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        refreshLocalNetworkInterfaces()

        wifiDirectController = WifiDirectController(
            context = this,
            onPeersChanged = { updatedPeers -> wifiDirectPeers = updatedPeers },
            onConnectionInfo = { info ->
                if (info != null && info.groupFormed) {
                    val ownerIp = info.groupOwnerAddress?.hostAddress
                    refreshLocalNetworkInterfaces()
                    if (!info.isGroupOwner && !ownerIp.isNullOrBlank()) {
                        targetAddress = ownerIp
                        statusBanner = "Connected to Receiver ($ownerIp)"
                    } else if (info.isGroupOwner) {
                        val myP2pIp = ownerIp ?: "192.168.49.1"
                        selectedLocalIp = myP2pIp
                        statusBanner = "Receiver Group Ready ($myP2pIp)"
                    }
                }
            },
            onStatusMessage = { msg -> statusBanner = msg }
        )
        wifiDirectController.register()

        lanNsdHelper = LanNsdDiscoveryHelper(
            context = this,
            onLanPeersUpdated = { peers -> lanPeers = peers },
            onStatusMessage = { msg -> statusBanner = msg }
        )

        bluetoothController = BluetoothTransferController(
            context = this,
            onBluetoothPeersChanged = { peers -> bluetoothPeers = peers },
            onStatusMessage = { msg -> statusBanner = msg }
        )

        setContent {
            val activePeers = when (selectedMode) {
                TransferMode.WIFI_LAN -> lanPeers
                TransferMode.WIFI_DIRECT -> wifiDirectPeers
                TransferMode.BLUETOOTH -> bluetoothPeers
            }

            val qrPayloadString = rememberQrPayload()

            EasyShareScreen(
                statusBanner = statusBanner,
                selectedMode = selectedMode,
                onSelectMode = { newMode -> switchTransferMode(newMode) },
                localIps = localIps,
                selectedLocalIp = selectedLocalIp,
                onSelectLocalIp = { selectedLocalIp = it },
                onRefreshIps = { refreshLocalNetworkInterfaces() },
                targetAddress = targetAddress,
                onTargetAddressChange = { targetAddress = it },
                isReceiverListening = isReceiverListening,
                isSending = isSending,
                selectedFiles = selectedFiles.also { WebBridgeServer.stagedOutgoingFiles = it },
                peers = activePeers,
                history = history,
                qrPayloadString = qrPayloadString,
                showMyQrDialog = showMyQrDialog,
                onToggleMyQrDialog = { show ->
                    refreshLocalNetworkInterfaces()
                    showMyQrDialog = show
                },
                showQrScannerDialog = showQrScannerDialog,
                onRequestOpenQrScanner = { openQrScannerWithPermission() },
                onDismissQrScanner = { showQrScannerDialog = false },
                onQrCodeScanned = { rawCode -> handleScannedQr(rawCode) },
                showAppPickerDialog = showAppPickerDialog,
                installedApps = installedApps,
                isLoadingApps = isLoadingApps,
                onOpenAppPicker = { openInstalledAppsPicker() },
                onDismissAppPicker = { showAppPickerDialog = false },
                onConfirmSelectedApps = { apps ->
                    val apkItems = apps.map { FileStorageHelper.appToPickedItem(it) }
                    val existingIds = selectedFiles.map { it.id }.toSet()
                    selectedFiles = selectedFiles + apkItems.filter { it.id !in existingIds }
                    showAppPickerDialog = false
                    statusBanner = "Added ${apkItems.size} app APK(s) (${selectedFiles.size} total)"
                },
                onScanPeers = { ensurePermissionsAndDiscover() },
                onStartReceiver = { startReceiverRole() },
                onStopReceiver = { stopAllActiveSessions("Receiver stopped — ready to send or receive") },
                onPickMultipleFiles = { multiFilePickerLauncher.launch(arrayOf("*/*")) },
                onZipSelectedFiles = { zipCurrentSelection() },
                onRemoveSelectedFile = { id ->
                    selectedFiles = selectedFiles.filterNot { it.id == id }
                },
                onClearSelectedFiles = { selectedFiles = emptyList() },
                onConnectPeer = { peer -> handlePeerSelected(peer) },
                onSendFiles = { sendQueuedFiles() }
            )
        }
    }

    override fun onDestroy() {
        stopAllActiveSessions("Closed")
        wifiDirectController.unregister()
        lanNsdHelper.stopDiscovery()
        lanNsdHelper.unregisterService()
        bluetoothController.unregisterDiscoveryReceiver()
        super.onDestroy()
    }

    private fun refreshLocalNetworkInterfaces() {
        val ips = FileStorageHelper.getAllLocalIpAddresses()
        localIps = ips
        if (ips.isNotEmpty() && (selectedLocalIp.isBlank() || ips.none { it.second == selectedLocalIp })) {
            selectedLocalIp = ips.first().second
        }
    }

    private fun rememberQrPayload(): String {
        return if (selectedMode == TransferMode.BLUETOOTH) {
            QrConnectionPayload(
                mode = "BT",
                host = bluetoothController.getLocalBluetoothMacOrName(),
                port = 0,
                name = Build.MODEL
            ).encode()
        } else {
            val ip = selectedLocalIp.ifBlank { FileStorageHelper.getBestLocalIpAddress() ?: "" }
            QrConnectionPayload(
                mode = "TCP",
                host = ip,
                port = FileStorageHelper.TRANSFER_PORT,
                name = Build.MODEL
            ).encode()
        }
    }

    /**
     * Cleanly tears down all sockets/listeners/groups when switching between
     * Wi-Fi/Hotspot, Wi-Fi Direct, and Bluetooth, or switching between Sender and Receiver roles.
     */
    private fun switchTransferMode(newMode: TransferMode) {
        if (selectedMode == newMode) return
        stopAllActiveSessions("Switched to ${newMode.label}")
        selectedMode = newMode
        targetAddress = ""
        refreshLocalNetworkInterfaces()
    }

    private fun stopAllActiveSessions(reason: String) {
        receiverJob?.cancel()
        receiverJob = null
        webBridgeJob?.cancel()
        webBridgeJob = null
        WebBridgeServer.stop()
        senderJob?.cancel()
        senderJob = null

        LocalSocketTransferEngine.stopListening()
        bluetoothController.stopServer()
        lanNsdHelper.unregisterService()
        lanNsdHelper.stopDiscovery()
        wifiDirectController.resetConnection()

        isReceiverListening = false
        isSending = false
        statusBanner = reason
    }

    private fun ensurePermissionsAndDiscover() {
        val needed = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.NEARBY_WIFI_DEVICES)
            } else {
                add(Manifest.permission.ACCESS_FINE_LOCATION)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(Manifest.permission.BLUETOOTH_SCAN)
                add(Manifest.permission.BLUETOOTH_CONNECT)
                add(Manifest.permission.BLUETOOTH_ADVERTISE)
            }
        }.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }

        if (needed.isEmpty()) {
            performDiscoveryForCurrentMode()
        } else {
            permissionLauncher.launch(needed.toTypedArray())
        }
    }

    private fun performDiscoveryForCurrentMode() {
        // If we were previously acting as Receiver, cleanly release Receiver role so we can discover & send
        if (isReceiverListening) {
            stopAllActiveSessions("Switched to Sender scan")
        }
        refreshLocalNetworkInterfaces()

        when (selectedMode) {
            TransferMode.WIFI_LAN -> {
                lanNsdHelper.startDiscovery()
            }
            TransferMode.WIFI_DIRECT -> {
                wifiDirectController.discoverPeers()
            }
            TransferMode.BLUETOOTH -> {
                bluetoothController.loadBondedAndScan()
            }
        }
    }

    private fun handlePeerSelected(peer: DiscoveredPeer) {
        when (peer.mode) {
            TransferMode.WIFI_LAN -> {
                targetAddress = peer.address
                statusBanner = "Selected receiver ${peer.deviceName} (${peer.address})"
            }
            TransferMode.WIFI_DIRECT -> {
                wifiDirectController.connectToPeer(peer.address)
            }
            TransferMode.BLUETOOTH -> {
                targetAddress = peer.address
                statusBanner = "Selected Bluetooth peer ${peer.deviceName} (${peer.address})"
            }
        }
    }

    /**
     * Starts Receiver Mode cleanly regardless of previous Send/Receive sessions.
     */
    private fun startReceiverRole() {
        // Cancel any previous send or receive state first (fixes bug #4 role change)
        stopAllActiveSessions("Starting Receiver Mode...")
        refreshLocalNetworkInterfaces()

        isReceiverListening = true

        when (selectedMode) {
            TransferMode.WIFI_LAN -> {
                lanNsdHelper.registerService(FileStorageHelper.TRANSFER_PORT)
                startTcpListener(modeLabel = "Wi-Fi / Hotspot")
            }

            TransferMode.WIFI_DIRECT -> {
                wifiDirectController.createGroup {
                    lifecycleScope.launch {
                        delay(600)
                        refreshLocalNetworkInterfaces()
                    }
                }
                startTcpListener(modeLabel = "Wi-Fi Direct")
            }

            TransferMode.BLUETOOTH -> {
                // Make device discoverable over Bluetooth
                try {
                    val discoverableIntent = Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE).apply {
                        putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 300)
                    }
                    btDiscoverableLauncher.launch(discoverableIntent)
                } catch (_: Exception) {
                }
                startBluetoothListener()
            }
        }
    }

    private fun startTcpListener(modeLabel: String) {
        webBridgeJob?.cancel()
        webBridgeJob = lifecycleScope.launch {
            try {
                WebBridgeServer.startListening(
                    context = this@MainActivity,
                    port = WebBridgeServer.WEB_PORT,
                    onReady = {},
                    onIncomingFileStart = { idx, total, fileName, fileSize, remoteIp ->
                        val recId = java.util.UUID.randomUUID().toString()
                        val record = TransferRecord(
                            id = recId,
                            fileName = fileName,
                            sizeBytes = fileSize,
                            direction = TransferDirection.RECEIVED,
                            status = TransferStatus.TRANSFERRING,
                            progressFraction = 0f,
                            peerName = remoteIp
                        )
                        history = listOf(record) + history
                        statusBanner = "Web Receiving (${idx + 1}/$total): $fileName"
                        recId
                    },
                    onIncomingFileProgress = { recId, fraction ->
                        updateRecord(recId) { it.copy(progressFraction = fraction) }
                    },
                    onIncomingFileCompleted = { recId, savedPath ->
                        updateRecord(recId) {
                            it.copy(
                                status = TransferStatus.COMPLETED,
                                progressFraction = 1f,
                                savedLocation = savedPath
                            )
                        }
                        statusBanner = "Web saved to $savedPath — ready for more"
                    },
                    onIncomingFileFailed = { recId, err ->
                        updateRecord(recId) {
                            it.copy(status = TransferStatus.FAILED, errorMessage = err)
                        }
                        statusBanner = "Web receive error: $err"
                    }
                )
            } catch (_: Exception) {
            }
        }
        receiverJob = lifecycleScope.launch {
            try {
                LocalSocketTransferEngine.listenContinuouslyTcp(
                    context = this@MainActivity,
                    port = FileStorageHelper.TRANSFER_PORT,
                    onServerReady = {
                        val ipHint = selectedLocalIp.ifBlank { "local IP" }
                        statusBanner = "Listening ($modeLabel) App :${FileStorageHelper.TRANSFER_PORT} | Web http://$ipHint:${WebBridgeServer.WEB_PORT}"
                    },
                    onIncomingFileStart = { idx, total, fileName, fileSize, remoteIp ->
                        val recId = UUID.randomUUID().toString()
                        val record = TransferRecord(
                            id = recId,
                            fileName = fileName,
                            sizeBytes = fileSize,
                            direction = TransferDirection.RECEIVED,
                            status = TransferStatus.TRANSFERRING,
                            progressFraction = 0f,
                            peerName = remoteIp
                        )
                        history = listOf(record) + history
                        statusBanner = "Receiving (${idx + 1}/$total): $fileName"
                        recId
                    },
                    onIncomingFileProgress = { recId, fraction ->
                        updateRecord(recId) { it.copy(progressFraction = fraction) }
                    },
                    onIncomingFileCompleted = { recId, savedPath ->
                        updateRecord(recId) {
                            it.copy(
                                status = TransferStatus.COMPLETED,
                                progressFraction = 1f,
                                savedLocation = savedPath
                            )
                        }
                        statusBanner = "Saved to $savedPath — ready for more files"
                    },
                    onIncomingFileFailed = { recId, err ->
                        updateRecord(recId) {
                            it.copy(status = TransferStatus.FAILED, errorMessage = err)
                        }
                        statusBanner = "Receive error: $err"
                    }
                )
            } catch (e: Exception) {
                if (isReceiverListening) {
                    statusBanner = "Listener stopped: ${e.message ?: "closed"}"
                }
            } finally {
                isReceiverListening = false
            }
        }
    }

    private fun startBluetoothListener() {
        receiverJob = lifecycleScope.launch {
            try {
                bluetoothController.listenContinuouslyBluetooth(
                    context = this@MainActivity,
                    onServerReady = {
                        statusBanner = "Bluetooth Receiver listening — ready for files"
                    },
                    onIncomingFileStart = { idx, total, fileName, fileSize, remoteName ->
                        val recId = UUID.randomUUID().toString()
                        val record = TransferRecord(
                            id = recId,
                            fileName = fileName,
                            sizeBytes = fileSize,
                            direction = TransferDirection.RECEIVED,
                            status = TransferStatus.TRANSFERRING,
                            progressFraction = 0f,
                            peerName = remoteName
                        )
                        history = listOf(record) + history
                        statusBanner = "BT Receiving (${idx + 1}/$total): $fileName"
                        recId
                    },
                    onIncomingFileProgress = { recId, fraction ->
                        updateRecord(recId) { it.copy(progressFraction = fraction) }
                    },
                    onIncomingFileCompleted = { recId, savedPath ->
                        updateRecord(recId) {
                            it.copy(
                                status = TransferStatus.COMPLETED,
                                progressFraction = 1f,
                                savedLocation = savedPath
                            )
                        }
                        statusBanner = "BT Saved to $savedPath — ready for more"
                    },
                    onIncomingFileFailed = { recId, err ->
                        updateRecord(recId) {
                            it.copy(status = TransferStatus.FAILED, errorMessage = err)
                        }
                        statusBanner = "BT Receive error: $err"
                    }
                )
            } catch (e: Exception) {
                if (isReceiverListening) {
                    statusBanner = "Bluetooth listener error: ${e.message}"
                }
            } finally {
                isReceiverListening = false
            }
        }
    }

    /**
     * Sends all queued files in a single batch connection, then resets [isSending]
     * so subsequent batches can be sent immediately (fixes bug #3).
     */
    private fun sendQueuedFiles() {
        val filesToSend = selectedFiles
        val dest = targetAddress.trim()
        if (filesToSend.isEmpty() || dest.isEmpty() || isSending) return

        // If device was in Receive Mode, stop receiver first so role cleanly switches to Sender (fixes bug #4)
        if (isReceiverListening) {
            receiverJob?.cancel()
            receiverJob = null
            LocalSocketTransferEngine.stopListening()
            bluetoothController.stopServer()
            lanNsdHelper.unregisterService()
            isReceiverListening = false
        }

        isSending = true
        val recordIds = filesToSend.map { file ->
            val id = UUID.randomUUID().toString()
            val rec = TransferRecord(
                id = id,
                fileName = file.displayName,
                sizeBytes = file.sizeBytes,
                direction = TransferDirection.SENT,
                status = TransferStatus.TRANSFERRING,
                progressFraction = 0f,
                peerName = dest
            )
            history = listOf(rec) + history
            id
        }

        statusBanner = "Sending ${filesToSend.size} file(s) to $dest..."

        senderJob = lifecycleScope.launch {
            try {
                if (selectedMode == TransferMode.BLUETOOTH) {
                    bluetoothController.sendBatchOverBluetooth(
                        context = this@MainActivity,
                        deviceAddress = dest,
                        files = filesToSend,
                        onFileProgress = { idx, file, fraction ->
                            statusBanner = "BT Sending (${idx + 1}/${filesToSend.size}): ${file.displayName}"
                            updateRecord(recordIds[idx]) { it.copy(progressFraction = fraction) }
                        },
                        onFileCompleted = { idx, _ ->
                            updateRecord(recordIds[idx]) {
                                it.copy(status = TransferStatus.COMPLETED, progressFraction = 1f)
                            }
                        }
                    )
                } else {
                    LocalSocketTransferEngine.sendBatchOverTcp(
                        context = this@MainActivity,
                        hostIp = dest,
                        port = FileStorageHelper.TRANSFER_PORT,
                        files = filesToSend,
                        onFileProgress = { idx, file, fraction ->
                            statusBanner = "Sending (${idx + 1}/${filesToSend.size}): ${file.displayName}"
                            updateRecord(recordIds[idx]) { it.copy(progressFraction = fraction) }
                        },
                        onFileCompleted = { idx, _ ->
                            updateRecord(recordIds[idx]) {
                                it.copy(status = TransferStatus.COMPLETED, progressFraction = 1f)
                            }
                        }
                    )
                }
                statusBanner = "Sent ${filesToSend.size} file(s) successfully! Ready to send more."
            } catch (e: Exception) {
                recordIds.forEach { id ->
                    updateRecord(id) {
                        if (it.status == TransferStatus.TRANSFERRING) {
                            it.copy(
                                status = TransferStatus.FAILED,
                                errorMessage = e.message ?: "Send failed"
                            )
                        } else it
                    }
                }
                statusBanner = "Send failed: ${e.message ?: "connection error"}"
            } finally {
                isSending = false
            }
        }
    }

    private fun zipCurrentSelection() {
        if (selectedFiles.size < 2 || isSending) return
        isSending = true
        statusBanner = "Zipping ${selectedFiles.size} files..."
        lifecycleScope.launch {
            try {
                val zipped = FileStorageHelper.createZipFromItems(this@MainActivity, selectedFiles)
                selectedFiles = listOf(zipped)
                statusBanner = "Created ${zipped.displayName} (${FileStorageHelper.formatBytes(zipped.sizeBytes)})"
            } catch (e: Exception) {
                statusBanner = "ZIP failed: ${e.message}"
            } finally {
                isSending = false
            }
        }
    }

    private fun openInstalledAppsPicker() {
        showAppPickerDialog = true
        if (installedApps.isEmpty() && !isLoadingApps) {
            isLoadingApps = true
            lifecycleScope.launch {
                try {
                    installedApps = FileStorageHelper.getInstalledApps(this@MainActivity, includeSystem = false)
                } finally {
                    isLoadingApps = false
                }
            }
        }
    }

    private fun openQrScannerWithPermission() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            showQrScannerDialog = true
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    private fun handleScannedQr(rawCode: String) {
        val payload = QrConnectionPayload.decode(rawCode) ?: return
        showQrScannerDialog = false

        if (payload.mode == "BT") {
            switchTransferMode(TransferMode.BLUETOOTH)
            targetAddress = payload.host
            statusBanner = "QR paired with Bluetooth ${payload.name} (${payload.host})"
        } else {
            if (selectedMode == TransferMode.BLUETOOTH) {
                switchTransferMode(TransferMode.WIFI_LAN)
            }
            targetAddress = payload.host
            statusBanner = "QR paired with ${payload.name} (${payload.host})"
        }
    }

    private fun updateRecord(id: String, transform: (TransferRecord) -> TransferRecord) {
        history = history.map { if (it.id == id) transform(it) else it }
    }
}
