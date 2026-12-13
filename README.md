# EasyShare Local v2.0 (Kotlin + Jetpack Compose)

Full local peer-to-peer file & APK transfer app for Android with automated GitHub Actions APK builds.

## What's Fixed & Added in v2.0
1. **Multi-File Selection & Optional ZIP Bundling**: Pick multiple files across folders (`OpenMultipleDocuments`), manage a transfer queue, or tap **Bundle into Single .ZIP File** with one click.
2. **Installed Apps (.APK) Extractor & Sender**: Built-in **Add Apps (APK)** dialog lists installed apps with search and multi-select, extracting and sending base `.apk` files directly.
3. **Consecutive Multi-Batch Transfers**: Framed batch protocol (`ESH2`) with exact byte-length reading and receiver ACK allows sending/receiving unlimited batches in a row without reconnecting.
4. **Clean Role Switching (Send <-> Receive)**: Dedicated **Stop Receive** control, `ServerSocket` cleanup, and `WifiP2pManager.removeGroup` teardown allow switching from Receiver to Sender (or vice versa) seamlessly.
5. **3 Connection Channels**:
   - **Wi-Fi / Hotspot**: Auto-discovers peers via NSD (`_easyshare._tcp`) on shared routers or personal hotspots, plus displays all local IPv4 addresses (`wlan0`, `ap0`, `swlan0`).
   - **Wi-Fi Direct**: Peer-to-peer discovery and Group Owner creation.
   - **Bluetooth**: RFCOMM server/client transfer with paired & nearby Bluetooth device discovery.
6. **QR Code Connect**: Generate a connection QR code on the receiver (**My QR Code**) and scan it on the sender (**Scan QR** via CameraX + ML Kit) to auto-configure IP/Bluetooth address and channel.

## Build via GitHub Actions
Push this repository to GitHub (`main` or `master`) or trigger **Actions -> Build Android APK -> Run workflow**, then download `easyshare-debug-apk` from **Artifacts**.
