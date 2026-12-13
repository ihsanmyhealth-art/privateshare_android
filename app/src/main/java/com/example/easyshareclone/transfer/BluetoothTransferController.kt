package com.example.easyshareclone.transfer

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import com.example.easyshareclone.model.DiscoveredPeer
import com.example.easyshareclone.model.PickedFileItem
import com.example.easyshareclone.model.TransferMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.UUID

class BluetoothTransferController(
    private val context: Context,
    private val onBluetoothPeersChanged: (List<DiscoveredPeer>) -> Unit,
    private val onStatusMessage: (String) -> Unit
) {
    companion object {
        val APP_BT_UUID: UUID = UUID.fromString("8ce255c0-200a-11e0-ac64-0800200c9a66")
        const val SERVICE_NAME = "EasyShareBluetooth"
    }

    private val adapter: BluetoothAdapter? by lazy {
        val mgr = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        mgr?.adapter
    }

    @Volatile
    private var serverSocket: BluetoothServerSocket? = null
    private var discoveryReceiver: BroadcastReceiver? = null
    private val foundDevices = LinkedHashMap<String, DiscoveredPeer>()

    @SuppressLint("MissingPermission")
    fun getLocalBluetoothMacOrName(): String {
        val bt = adapter ?: return "Unavailable"
        return try {
            val addr = bt.address
            if (!addr.isNullOrBlank() && addr != "02:00:00:00:00:00") addr else (bt.name ?: "Bluetooth Device")
        } catch (_: Exception) {
            "Bluetooth Device"
        }
    }

    @SuppressLint("MissingPermission")
    fun loadBondedAndScan() {
        val bt = adapter ?: run {
            onStatusMessage("Bluetooth not supported on this device")
            return
        }
        if (!bt.isEnabled) {
            onStatusMessage("Turn on Bluetooth in system settings first")
            return
        }

        foundDevices.clear()
        try {
            bt.bondedDevices?.forEach { dev ->
                foundDevices[dev.address] = DiscoveredPeer(
                    id = "bt_${dev.address}",
                    deviceName = dev.name ?: "Paired Device",
                    address = dev.address,
                    statusText = "Paired (${dev.address})",
                    mode = TransferMode.BLUETOOTH
                )
            }
            onBluetoothPeersChanged(foundDevices.values.toList())
        } catch (_: SecurityException) {
            onStatusMessage("Bluetooth permission required")
            return
        }

        registerDiscoveryReceiver()
        if (bt.isDiscovering) bt.cancelDiscovery()
        bt.startDiscovery()
        onStatusMessage("Scanning nearby Bluetooth devices...")
    }

    @SuppressLint("MissingPermission")
    private fun registerDiscoveryReceiver() {
        unregisterDiscoveryReceiver()
        val filter = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_FOUND)
            addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
        }
        val br = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                when (intent.action) {
                    BluetoothDevice.ACTION_FOUND -> {
                        val device: BluetoothDevice? =
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                            } else {
                                @Suppress("DEPRECATION")
                                intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                            }
                        if (device != null && !device.address.isNullOrBlank()) {
                            val name = try {
                                device.name
                            } catch (_: SecurityException) {
                                null
                            } ?: "Bluetooth Device"
                            foundDevices[device.address] = DiscoveredPeer(
                                id = "bt_${device.address}",
                                deviceName = name,
                                address = device.address,
                                statusText = "Nearby (${device.address})",
                                mode = TransferMode.BLUETOOTH
                            )
                            onBluetoothPeersChanged(foundDevices.values.toList())
                        }
                    }

                    BluetoothAdapter.ACTION_DISCOVERY_FINISHED -> {
                        onStatusMessage("Bluetooth scan finished (${foundDevices.size} devices)")
                    }
                }
            }
        }
        discoveryReceiver = br
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(br, filter, Context.RECEIVER_EXPORTED)
        } else {
            context.registerReceiver(br, filter)
        }
    }

    fun unregisterDiscoveryReceiver() {
        discoveryReceiver?.let {
            try {
                context.unregisterReceiver(it)
            } catch (_: Exception) {
            }
        }
        discoveryReceiver = null
    }

    fun stopServer() {
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        } finally {
            serverSocket = null
        }
    }

    @SuppressLint("MissingPermission")
    suspend fun sendBatchOverBluetooth(
        context: Context,
        deviceAddress: String,
        files: List<PickedFileItem>,
        onFileProgress: (index: Int, file: PickedFileItem, fraction: Float) -> Unit,
        onFileCompleted: (index: Int, file: PickedFileItem) -> Unit
    ) = withContext(Dispatchers.IO) {
        val bt = adapter ?: throw IOException("Bluetooth unavailable")
        if (!bt.isEnabled) throw IOException("Bluetooth is turned off")
        if (bt.isDiscovering) bt.cancelDiscovery()

        val remoteDevice = bt.getRemoteDevice(deviceAddress)
        val socket = remoteDevice.createRfcommSocketToServiceRecord(APP_BT_UUID)
        socket.use { btSocket ->
            btSocket.connect()
            LocalSocketTransferEngine.writeBatchToStream(
                context = context,
                outputStream = btSocket.outputStream,
                inputStream = btSocket.inputStream,
                files = files,
                onFileProgress = onFileProgress,
                onFileCompleted = onFileCompleted
            )
        }
    }

    @SuppressLint("MissingPermission")
    suspend fun listenContinuouslyBluetooth(
        context: Context,
        onServerReady: () -> Unit,
        onIncomingFileStart: (batchIndex: Int, batchTotal: Int, fileName: String, fileSize: Long, remoteLabel: String) -> String,
        onIncomingFileProgress: (recordId: String, fraction: Float) -> Unit,
        onIncomingFileCompleted: (recordId: String, savedPath: String) -> Unit,
        onIncomingFileFailed: (recordId: String, error: String) -> Unit
    ) = withContext(Dispatchers.IO) {
        stopServer()
        val bt = adapter ?: throw IOException("Bluetooth unavailable")
        if (!bt.isEnabled) throw IOException("Enable Bluetooth first")

        val server = bt.listenUsingRfcommWithServiceRecord(SERVICE_NAME, APP_BT_UUID)
        serverSocket = server
        onServerReady()

        try {
            while (currentCoroutineContext().isActive) {
                val client = try {
                    server.accept()
                } catch (e: IOException) {
                    if (!currentCoroutineContext().isActive) break
                    throw e
                }

                client.use { socket ->
                    val peerName = try {
                        socket.remoteDevice?.name ?: socket.remoteDevice?.address ?: "Bluetooth Peer"
                    } catch (_: Exception) {
                        "Bluetooth Peer"
                    }
                    LocalSocketTransferEngine.receiveBatchFromStream(
                        context = context,
                        inputStream = socket.inputStream,
                        outputStream = socket.outputStream,
                        remotePeerLabel = peerName,
                        onIncomingFileStart = onIncomingFileStart,
                        onIncomingFileProgress = onIncomingFileProgress,
                        onIncomingFileCompleted = onIncomingFileCompleted,
                        onIncomingFileFailed = onIncomingFileFailed
                    )
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } finally {
            stopServer()
        }
    }
}
