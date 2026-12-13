@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
package com.example.easyshareclone.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.QrCode
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.WifiTethering
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.easyshareclone.model.DiscoveredPeer
import com.example.easyshareclone.model.InstalledAppInfo
import com.example.easyshareclone.model.PickedFileItem
import com.example.easyshareclone.model.TransferDirection
import com.example.easyshareclone.model.TransferMode
import com.example.easyshareclone.model.TransferRecord
import com.example.easyshareclone.model.TransferStatus
import com.example.easyshareclone.transfer.FileStorageHelper
import com.example.easyshareclone.transfer.QrCodeHelper

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EasyShareScreen(
    statusBanner: String,
    selectedMode: TransferMode,
    onSelectMode: (TransferMode) -> Unit,
    localIps: List<Pair<String, String>>,
    selectedLocalIp: String,
    onSelectLocalIp: (String) -> Unit,
    onRefreshIps: () -> Unit,
    targetAddress: String,
    onTargetAddressChange: (String) -> Unit,
    isReceiverListening: Boolean,
    isSending: Boolean,
    selectedFiles: List<PickedFileItem>,
    peers: List<DiscoveredPeer>,
    history: List<TransferRecord>,
    qrPayloadString: String,
    showMyQrDialog: Boolean,
    onToggleMyQrDialog: (Boolean) -> Unit,
    showQrScannerDialog: Boolean,
    onRequestOpenQrScanner: () -> Unit,
    onDismissQrScanner: () -> Unit,
    onQrCodeScanned: (String) -> Unit,
    showAppPickerDialog: Boolean,
    installedApps: List<InstalledAppInfo>,
    isLoadingApps: Boolean,
    onOpenAppPicker: () -> Unit,
    onDismissAppPicker: () -> Unit,
    onConfirmSelectedApps: (List<InstalledAppInfo>) -> Unit,
    onScanPeers: () -> Unit,
    onStartReceiver: () -> Unit,
    onStopReceiver: () -> Unit,
    onPickMultipleFiles: () -> Unit,
    onZipSelectedFiles: () -> Unit,
    onRemoveSelectedFile: (String) -> Unit,
    onClearSelectedFiles: () -> Unit,
    onConnectPeer: (DiscoveredPeer) -> Unit,
    onSendFiles: () -> Unit
) {
    var selectedTab by remember { mutableIntStateOf(0) }

    if (showMyQrDialog) {
        MyQrCodeDialog(
            qrPayload = qrPayloadString,
            mode = selectedMode,
            localIps = localIps,
            selectedIp = selectedLocalIp,
            onSelectIp = onSelectLocalIp,
            onDismiss = { onToggleMyQrDialog(false) }
        )
    }

    if (showQrScannerDialog) {
        QrScannerDialog(
            onDismiss = onDismissQrScanner,
            onQrScanned = onQrCodeScanned
        )
    }

    if (showAppPickerDialog) {
        InstalledAppsDialog(
            apps = installedApps,
            isLoading = isLoadingApps,
            onDismiss = onDismissAppPicker,
            onConfirm = onConfirmSelectedApps
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("EasyShare Local", fontWeight = FontWeight.Bold)
                        Text(
                            text = statusBanner,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                },
                actions = {
                    IconButton(onClick = { onToggleMyQrDialog(true) }) {
                        Icon(Icons.Default.QrCode, contentDescription = "Show My QR")
                    }
                    IconButton(onClick = onRequestOpenQrScanner) {
                        Icon(Icons.Default.QrCodeScanner, contentDescription = "Scan Peer QR")
                    }
                }
            )
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Icon(Icons.Default.Send, contentDescription = "Transfer") },
                    label = { Text("Transfer") }
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = { Icon(Icons.Default.History, contentDescription = "History") },
                    label = { Text("History (${history.size})") }
                )
            }
        }
    ) { innerPadding ->
        when (selectedTab) {
            0 -> TransferTab(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                selectedMode = selectedMode,
                onSelectMode = onSelectMode,
                localIps = localIps,
                selectedLocalIp = selectedLocalIp,
                onSelectLocalIp = onSelectLocalIp,
                onRefreshIps = onRefreshIps,
                targetAddress = targetAddress,
                onTargetAddressChange = onTargetAddressChange,
                isReceiverListening = isReceiverListening,
                isSending = isSending,
                selectedFiles = selectedFiles,
                peers = peers,
                history = history,
                onShowMyQr = { onToggleMyQrDialog(true) },
                onScanQr = onRequestOpenQrScanner,
                onScanPeers = onScanPeers,
                onStartReceiver = onStartReceiver,
                onStopReceiver = onStopReceiver,
                onPickMultipleFiles = onPickMultipleFiles,
                onOpenAppPicker = onOpenAppPicker,
                onZipSelectedFiles = onZipSelectedFiles,
                onRemoveSelectedFile = onRemoveSelectedFile,
                onClearSelectedFiles = onClearSelectedFiles,
                onConnectPeer = onConnectPeer,
                onSendFiles = onSendFiles
            )

            else -> HistoryTab(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                history = history
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TransferTab(
    modifier: Modifier,
    selectedMode: TransferMode,
    onSelectMode: (TransferMode) -> Unit,
    localIps: List<Pair<String, String>>,
    selectedLocalIp: String,
    onSelectLocalIp: (String) -> Unit,
    onRefreshIps: () -> Unit,
    targetAddress: String,
    onTargetAddressChange: (String) -> Unit,
    isReceiverListening: Boolean,
    isSending: Boolean,
    selectedFiles: List<PickedFileItem>,
    peers: List<DiscoveredPeer>,
    history: List<TransferRecord>,
    onShowMyQr: () -> Unit,
    onScanQr: () -> Unit,
    onScanPeers: () -> Unit,
    onStartReceiver: () -> Unit,
    onStopReceiver: () -> Unit,
    onPickMultipleFiles: () -> Unit,
    onOpenAppPicker: () -> Unit,
    onZipSelectedFiles: () -> Unit,
    onRemoveSelectedFile: (String) -> Unit,
    onClearSelectedFiles: () -> Unit,
    onConnectPeer: (DiscoveredPeer) -> Unit,
    onSendFiles: () -> Unit
) {
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. Transport Mode Selector (Wi-Fi / Hotspot, Wi-Fi Direct, Bluetooth)
        item {
            Card(colors = CardDefaults.cardColors()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        "1. Connection Channel",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.height(8.dp))

                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        TransferMode.entries.forEachIndexed { index, mode ->
                            SegmentedButton(
                                selected = selectedMode == mode,
                                onClick = { onSelectMode(mode) },
                                shape = SegmentedButtonDefaults.itemShape(
                                    index = index,
                                    count = TransferMode.entries.size
                                ),
                                icon = {
                                    Icon(
                                        imageVector = when (mode) {
                                            TransferMode.WIFI_LAN -> Icons.Default.Wifi
                                            TransferMode.WIFI_DIRECT -> Icons.Default.WifiTethering
                                            TransferMode.BLUETOOTH -> Icons.Default.Bluetooth
                                        },
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            ) {
                                Text(
                                    text = mode.label,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.labelMedium
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(10.dp))

                    // Role actions: Receive Mode (with Stop toggle for instant role change) & Scan Peers
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (isReceiverListening) {
                            Button(
                                onClick = onStopReceiver,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.error
                                ),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Stop Receive")
                            }
                        } else {
                            OutlinedButton(
                                onClick = onStartReceiver,
                                enabled = !isSending,
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.ArrowDownward, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Receive Mode")
                            }
                        }

                        Button(
                            onClick = onScanPeers,
                            enabled = !isSending,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.Radar, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Scan Peers")
                        }
                    }

                    Spacer(Modifier.height(8.dp))

                    // QR Code Connect Buttons
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = onShowMyQr,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.QrCode, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("My QR Code")
                        }
                        OutlinedButton(
                            onClick = onScanQr,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.QrCodeScanner, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Scan QR")
                        }
                    }

                    // Show Local IP Chips when on Wi-Fi / Hotspot / Wi-Fi Direct
                    if (selectedMode != TransferMode.BLUETOOTH) {
                        Spacer(Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "This Device IP:",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Medium
                            )
                            Spacer(Modifier.width(4.dp))
                            IconButton(
                                onClick = onRefreshIps,
                                modifier = Modifier.size(24.dp)
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = "Refresh IPs", modifier = Modifier.size(16.dp))
                            }
                        }
                        if (localIps.isEmpty()) {
                            Text(
                                "Connect to Wi-Fi, turn on Hotspot, or start Receive Mode",
                                style = MaterialTheme.typography.bodySmall
                            )
                        } else {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                localIps.forEach { (label, ip) ->
                                    FilterChip(
                                        selected = selectedLocalIp == ip,
                                        onClick = { onSelectLocalIp(ip) },
                                        label = { Text("$label: $ip", style = MaterialTheme.typography.labelSmall) }
                                    )
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = targetAddress,
                        onValueChange = onTargetAddressChange,
                        label = {
                            Text(
                                if (selectedMode == TransferMode.BLUETOOTH)
                                    "Target Bluetooth MAC Address"
                                else
                                    "Receiver IP Address (scan QR, tap peer, or type IP)"
                            )
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }

        // Discovered Peers List
        if (peers.isNotEmpty()) {
            item {
                Text(
                    "Discovered Devices (${peers.size})",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
            }
            items(peers, key = { it.id }) { peer ->
                Card {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.Devices, contentDescription = null)
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(peer.deviceName, fontWeight = FontWeight.Medium)
                            Text(peer.statusText, style = MaterialTheme.typography.bodySmall)
                        }
                        FilterChip(
                            selected = targetAddress == peer.address,
                            onClick = { onConnectPeer(peer) },
                            label = {
                                Text(
                                    if (peer.mode == TransferMode.WIFI_DIRECT) "Connect"
                                    else if (targetAddress == peer.address) "Selected"
                                    else "Select"
                                )
                            }
                        )
                    }
                }
            }
        }

        // 2. Multi-File & Installed Apps Selection Card
        item {
            Card {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "2. Files & Installed Apps (${selectedFiles.size})",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f)
                        )
                        if (selectedFiles.isNotEmpty()) {
                            TextButton(onClick = onClearSelectedFiles, enabled = !isSending) {
                                Text("Clear All")
                            }
                        }
                    }

                    Spacer(Modifier.height(6.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = onPickMultipleFiles,
                            enabled = !isSending,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.AttachFile, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Add Files")
                        }

                        OutlinedButton(
                            onClick = onOpenAppPicker,
                            enabled = !isSending,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.Android, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Add Apps (APK)")
                        }
                    }

                    if (selectedFiles.isNotEmpty()) {
                        Spacer(Modifier.height(10.dp))
                        selectedFiles.forEach { file ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = if (file.isAppApk) Icons.Default.Android else Icons.Default.AttachFile,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = file.displayName,
                                        style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = FileStorageHelper.formatBytes(file.sizeBytes),
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                                IconButton(
                                    onClick = { onRemoveSelectedFile(file.id) },
                                    enabled = !isSending,
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Icon(Icons.Default.Close, contentDescription = "Remove", modifier = Modifier.size(16.dp))
                                }
                            }
                            HorizontalDivider()
                        }

                        val totalSize = selectedFiles.sumOf { it.sizeBytes }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "Total Queue: ${selectedFiles.size} file(s) • ${FileStorageHelper.formatBytes(totalSize)}",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium
                        )

                        if (selectedFiles.size >= 2) {
                            Spacer(Modifier.height(6.dp))
                            OutlinedButton(
                                onClick = onZipSelectedFiles,
                                enabled = !isSending,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Default.FolderZip, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Bundle into Single .ZIP File")
                            }
                        }

                        Spacer(Modifier.height(8.dp))
                        Button(
                            onClick = onSendFiles,
                            enabled = !isSending && targetAddress.isNotBlank(),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.ArrowUpward, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text(
                                if (isSending) "Sending..."
                                else "Send ${selectedFiles.size} File(s) Now"
                            )
                        }
                    }
                }
            }
        }

        val activeTransfers = history.filter { it.status == TransferStatus.TRANSFERRING }
        if (activeTransfers.isNotEmpty()) {
            item {
                Text(
                    "Active Transfers",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
            }
            items(activeTransfers, key = { it.id }) { record ->
                TransferRecordCard(record)
            }
        }
    }
}

@Composable
private fun MyQrCodeDialog(
    qrPayload: String,
    mode: TransferMode,
    localIps: List<Pair<String, String>>,
    selectedIp: String,
    onSelectIp: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var webQrMode by remember { mutableStateOf(false) }
    val effectivePayload = if (webQrMode && selectedIp.isNotBlank()) {
        "http://$selectedIp:8989"
    } else {
        qrPayload
    }
    val qrBitmap = remember(effectivePayload) {
        QrCodeHelper.generateQrBitmap(effectivePayload, 560)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("My Connection QR Code") },
        text = {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = !webQrMode,
                        onClick = { webQrMode = false },
                        label = { Text("App QR (Mac/Android)") }
                    )
                    FilterChip(
                        selected = webQrMode,
                        onClick = { webQrMode = true },
                        label = { Text("Web Browser QR") }
                    )
                }
                Text(
                    if (webQrMode) {
                        "1. Tap 'Receive Mode' on this Android.\n2. Scan with iPhone/iPad/PC camera to open http://$selectedIp:8989"
                    } else {
                        "1. Tap 'Receive Mode' on this device.\n2. Have the sender tap 'Scan QR' to connect instantly."
                    },
                    style = MaterialTheme.typography.bodySmall
                )

                if (mode != TransferMode.BLUETOOTH && localIps.size > 1) {
                    localIps.forEach { (label, ip) ->
                        FilterChip(
                            selected = selectedIp == ip,
                            onClick = { onSelectIp(ip) },
                            label = { Text("$label: $ip") }
                        )
                    }
                }

                if (qrBitmap != null) {
                    Image(
                        bitmap = qrBitmap.asImageBitmap(),
                        contentDescription = "QR Code",
                        modifier = Modifier.size(220.dp)
                    )
                }
                Text(
                    text = effectivePayload,
                    style = MaterialTheme.typography.labelSmall
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Done")
            }
        }
    )
}

@Composable
private fun InstalledAppsDialog(
    apps: List<InstalledAppInfo>,
    isLoading: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (List<InstalledAppInfo>) -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }
    val selectedPackages = remember { mutableStateListOf<String>() }

    val filteredApps = remember(apps, searchQuery) {
        if (searchQuery.isBlank()) apps
        else apps.filter {
            it.appName.contains(searchQuery, ignoreCase = true) ||
                it.packageName.contains(searchQuery, ignoreCase = true)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Select Installed Apps (.APK)") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(380.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    label = { Text("Search installed apps...") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                if (isLoading) {
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        CircularProgressIndicator()
                        Spacer(Modifier.height(8.dp))
                        Text("Loading installed apps...")
                    }
                } else {
                    LazyColumn(modifier = Modifier.weight(1f)) {
                        items(filteredApps, key = { it.packageName }) { app ->
                            val isChecked = app.packageName in selectedPackages
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        if (isChecked) selectedPackages.remove(app.packageName)
                                        else selectedPackages.add(app.packageName)
                                    }
                                    .padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = isChecked,
                                    onCheckedChange = { checked ->
                                        if (checked) selectedPackages.add(app.packageName)
                                        else selectedPackages.remove(app.packageName)
                                    }
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = app.appName,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "v${app.versionName} • ${FileStorageHelper.formatBytes(app.sizeBytes)}",
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val chosen = apps.filter { it.packageName in selectedPackages }
                    onConfirm(chosen)
                },
                enabled = selectedPackages.isNotEmpty()
            ) {
                Text("Add (${selectedPackages.size})")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

@Composable
private fun HistoryTab(
    modifier: Modifier,
    history: List<TransferRecord>
) {
    if (history.isEmpty()) {
        Column(
            modifier = modifier.padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("No file transfers yet", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(4.dp))
            Text(
                "Sent and received files and APKs appear here.",
                style = MaterialTheme.typography.bodySmall
            )
        }
        return
    }

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        items(history, key = { it.id }) { record ->
            TransferRecordCard(record)
        }
    }
}

@Composable
private fun TransferRecordCard(record: TransferRecord) {
    Card {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = if (record.direction == TransferDirection.SENT) {
                        Icons.Default.ArrowUpward
                    } else {
                        Icons.Default.ArrowDownward
                    },
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = record.fileName,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = FileStorageHelper.formatBytes(record.sizeBytes),
                    style = MaterialTheme.typography.bodySmall
                )
            }

            Spacer(Modifier.height(6.dp))

            if (record.status == TransferStatus.TRANSFERRING) {
                LinearProgressIndicator(
                    progress = { record.progressFraction },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Transferring... ${(record.progressFraction * 100).toInt()}%",
                    style = MaterialTheme.typography.bodySmall
                )
            } else {
                val summary = when (record.status) {
                    TransferStatus.COMPLETED -> record.savedLocation?.let { "Saved to: $it" } ?: "Completed (${record.peerName})"
                    TransferStatus.FAILED -> "Failed: ${record.errorMessage ?: "Transfer error"}"
                    else -> record.status.name
                }
                Text(summary, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
