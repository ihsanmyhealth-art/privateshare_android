package com.example.easyshareclone.transfer

import android.content.ContentValues
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import com.example.easyshareclone.model.InstalledAppInfo
import com.example.easyshareclone.model.PickedFileItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

object FileStorageHelper {

    const val TRANSFER_PORT = 8988

    fun queryPickedFile(context: Context, uri: Uri): PickedFileItem {
        var name = "shared_file_${System.currentTimeMillis()}"
        var size = -1L

        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
            if (cursor.moveToFirst()) {
                if (nameIndex >= 0 && !cursor.isNull(nameIndex)) {
                    name = cursor.getString(nameIndex)
                }
                if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) {
                    size = cursor.getLong(sizeIndex)
                }
            }
        }

        if (size < 0L) {
            size = try {
                context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: 0L
            } catch (_: Exception) {
                0L
            }
        }

        val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
        return PickedFileItem(
            id = UUID.randomUUID().toString(),
            displayName = sanitizeFileName(name),
            sizeBytes = size.coerceAtLeast(0L),
            mimeType = mime,
            uri = uri
        )
    }

    fun openInputStream(context: Context, item: PickedFileItem): InputStream? {
        if (item.localFile != null && item.localFile.exists()) {
            return FileInputStream(item.localFile)
        }
        if (item.uri != null) {
            return context.contentResolver.openInputStream(item.uri)
        }
        return null
    }

    suspend fun getInstalledApps(context: Context, includeSystem: Boolean = false): List<InstalledAppInfo> =
        withContext(Dispatchers.IO) {
            val pm = context.packageManager
            val packages = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getInstalledPackages(PackageManager.PackageInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.getInstalledPackages(0)
            }

            packages.mapNotNull { pkgInfo ->
                val appInfo = pkgInfo.applicationInfo ?: return@mapNotNull null
                val isSystem = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                if (!includeSystem && isSystem) return@mapNotNull null

                val sourceDir = appInfo.publicSourceDir ?: appInfo.sourceDir ?: return@mapNotNull null
                val apkFile = File(sourceDir)
                if (!apkFile.exists() || !apkFile.canRead()) return@mapNotNull null

                val label = pm.getApplicationLabel(appInfo)?.toString()?.trim()
                    .takeUnless { it.isNullOrEmpty() } ?: pkgInfo.packageName

                InstalledAppInfo(
                    appName = label,
                    packageName = pkgInfo.packageName,
                    versionName = pkgInfo.versionName ?: "1.0",
                    apkFile = apkFile,
                    sizeBytes = apkFile.length(),
                    isSystemApp = isSystem
                )
            }.sortedBy { it.appName.lowercase() }
        }

    fun appToPickedItem(app: InstalledAppInfo): PickedFileItem {
        val cleanAppName = sanitizeFileName("${app.appName}_v${app.versionName}.apk")
        return PickedFileItem(
            id = "apk_${app.packageName}",
            displayName = cleanAppName,
            sizeBytes = app.sizeBytes,
            mimeType = "application/vnd.android.package-archive",
            localFile = app.apkFile,
            isAppApk = true
        )
    }

    /**
     * Packages multiple selected files into a single temporary ZIP archive when requested.
     */
    suspend fun createZipFromItems(
        context: Context,
        items: List<PickedFileItem>
    ): PickedFileItem = withContext(Dispatchers.IO) {
        val zipName = "EasyShare_Bundle_${items.size}_files_${System.currentTimeMillis() % 10000}.zip"
        val outFile = File(context.cacheDir, zipName)
        val usedNames = mutableSetOf<String>()

        ZipOutputStream(BufferedOutputStream(FileOutputStream(outFile))).use { zos ->
            val buffer = ByteArray(64 * 1024)
            for (item in items) {
                var entryName = item.displayName
                var counter = 1
                while (!usedNames.add(entryName)) {
                    val dot = item.displayName.lastIndexOf('.')
                    entryName = if (dot > 0) {
                        "${item.displayName.substring(0, dot)}($counter)${item.displayName.substring(dot)}"
                    } else {
                        "${item.displayName}($counter)"
                    }
                    counter++
                }

                openInputStream(context, item)?.use { rawIn ->
                    BufferedInputStream(rawIn).use { bis ->
                        zos.putNextEntry(ZipEntry(entryName))
                        while (true) {
                            val read = bis.read(buffer)
                            if (read <= 0) break
                            zos.write(buffer, 0, read)
                        }
                        zos.closeEntry()
                    }
                }
            }
        }

        PickedFileItem(
            id = UUID.randomUUID().toString(),
            displayName = zipName,
            sizeBytes = outFile.length(),
            mimeType = "application/zip",
            localFile = outFile
        )
    }

    fun sanitizeFileName(raw: String): String {
        val cleaned = raw.replace(Regex("""[\\/:*?"<>|]"""), "_").trim()
        return cleaned.ifEmpty { "received_file_${System.currentTimeMillis()}" }
    }

    /**
     * Enumerates active local IPv4 addresses (Shared Wi-Fi router, Android Hotspot 192.168.43.1/192.168.x.x, or Wi-Fi Direct 192.168.49.1).
     */
    fun getAllLocalIpAddresses(): List<Pair<String, String>> {
        val result = mutableListOf<Pair<String, String>>()
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return emptyList()
            for (intf in interfaces) {
                if (!intf.isUp || intf.isLoopback) continue
                val addrs = intf.inetAddresses
                for (addr in addrs) {
                    if (!addr.isLoopbackAddress && addr is Inet4Address) {
                        val ip = addr.hostAddress ?: continue
                        val label = when {
                            intf.name.startsWith("p2p") || ip.startsWith("192.168.49.") -> "Wi-Fi Direct (${intf.name})"
                            intf.name.startsWith("ap") || intf.name.startsWith("swlan") || ip.startsWith("192.168.43.") -> "Hotspot (${intf.name})"
                            intf.name.startsWith("wlan") -> "Wi-Fi (${intf.name})"
                            else -> intf.name
                        }
                        result.add(label to ip)
                    }
                }
            }
        } catch (_: Exception) {
        }
        return result.sortedByDescending {
            when {
                it.second.startsWith("192.168.49.") -> 3
                it.second.startsWith("192.168.") -> 2
                else -> 1
            }
        }
    }

    fun getBestLocalIpAddress(): String? {
        return getAllLocalIpAddresses().firstOrNull()?.second
    }

    /**
     * Saves exact [expectedSize] bytes from [inputStream] into public Downloads/EasyShare
     * without closing or over-reading the underlying socket stream so multi-file batches work cleanly.
     */
    fun saveIncomingExactStream(
        context: Context,
        fileName: String,
        expectedSize: Long,
        inputStream: InputStream,
        onProgress: (Float) -> Unit
    ): String {
        val safeName = sanitizeFileName(fileName)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, safeName)
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/EasyShare")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }

            val resolver = context.contentResolver
            val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
            val itemUri = resolver.insert(collection, values)

            if (itemUri != null) {
                try {
                    resolver.openOutputStream(itemUri)?.use { out ->
                        copyExactBytesWithProgress(inputStream, out, expectedSize, onProgress)
                    }
                    values.clear()
                    values.put(MediaStore.Downloads.IS_PENDING, 0)
                    resolver.update(itemUri, values, null, null)
                    return "Downloads/EasyShare/$safeName"
                } catch (e: Exception) {
                    resolver.delete(itemUri, null, null)
                    throw e
                }
            }
        }

        val fallbackDir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            "EasyShare"
        ).apply { mkdirs() }

        var targetFile = File(fallbackDir, safeName)
        var counter = 1
        while (targetFile.exists()) {
            val dot = safeName.lastIndexOf('.')
            val candidate = if (dot > 0) {
                "${safeName.substring(0, dot)}($counter)${safeName.substring(dot)}"
            } else {
                "$safeName($counter)"
            }
            targetFile = File(fallbackDir, candidate)
            counter++
        }

        FileOutputStream(targetFile).use { out ->
            copyExactBytesWithProgress(inputStream, out, expectedSize, onProgress)
        }
        return targetFile.absolutePath
    }

    private fun copyExactBytesWithProgress(
        input: InputStream,
        output: OutputStream,
        expectedSize: Long,
        onProgress: (Float) -> Unit
    ) {
        val buffer = ByteArray(64 * 1024)
        var remaining = expectedSize
        var totalRead = 0L
        var lastReported = -1f

        while (remaining > 0L) {
            val toRead = minOf(buffer.size.toLong(), remaining).toInt()
            val read = input.read(buffer, 0, toRead)
            if (read == -1) {
                throw java.io.EOFException("Stream ended prematurely ($totalRead / $expectedSize bytes)")
            }
            output.write(buffer, 0, read)
            remaining -= read
            totalRead += read

            if (expectedSize > 0L) {
                val fraction = (totalRead.toFloat() / expectedSize.toFloat()).coerceIn(0f, 1f)
                if (kotlin.math.abs(fraction - lastReported) >= 0.01f || fraction >= 1f) {
                    lastReported = fraction
                    onProgress(fraction)
                }
            }
        }
        output.flush()
        onProgress(1f)
    }

    fun formatBytes(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024) return String.format("%.1f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024) return String.format("%.1f MB", mb)
        val gb = mb / 1024.0
        return String.format("%.2f GB", gb)
    }
}
