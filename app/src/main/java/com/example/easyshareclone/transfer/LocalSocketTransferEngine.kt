package com.example.easyshareclone.transfer

import android.content.Context
import com.example.easyshareclone.model.PickedFileItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException

/**
 * Framing protocol v2 (supports multiple files per session and reusable connections):
 * - Magic header: Int = 0x45534832 ("ESH2")
 * - File count: Int (N)
 * - For each file i in 0 until N:
 *   - fileName: UTF String
 *   - fileSize: Long
 *   - raw bytes: [fileSize] bytes
 * - Ack byte: 0x06 (ACK) sent back by receiver once all N files are flushed to storage.
 */
object LocalSocketTransferEngine {

    private const val PROTOCOL_MAGIC = 0x45534832

    @Volatile
    private var activeServerSocket: ServerSocket? = null

    fun stopListening() {
        try {
            activeServerSocket?.close()
        } catch (_: Exception) {
        } finally {
            activeServerSocket = null
        }
    }

    suspend fun sendBatchOverTcp(
        context: Context,
        hostIp: String,
        port: Int = FileStorageHelper.TRANSFER_PORT,
        files: List<PickedFileItem>,
        onFileProgress: (index: Int, file: PickedFileItem, fraction: Float) -> Unit,
        onFileCompleted: (index: Int, file: PickedFileItem) -> Unit
    ) = withContext(Dispatchers.IO) {
        if (files.isEmpty()) return@withContext

        Socket().use { socket ->
            socket.tcpNoDelay = true
            socket.connect(InetSocketAddress(hostIp, port), 12_000)
            socket.soTimeout = 60_000

            writeBatchToStream(
                context = context,
                outputStream = socket.getOutputStream(),
                inputStream = socket.getInputStream(),
                files = files,
                onFileProgress = onFileProgress,
                onFileCompleted = onFileCompleted
            )
        }
    }

    suspend fun writeBatchToStream(
        context: Context,
        outputStream: OutputStream,
        inputStream: InputStream,
        files: List<PickedFileItem>,
        onFileProgress: (index: Int, file: PickedFileItem, fraction: Float) -> Unit,
        onFileCompleted: (index: Int, file: PickedFileItem) -> Unit
    ) = withContext(Dispatchers.IO) {
        val dos = DataOutputStream(BufferedOutputStream(outputStream, 64 * 1024))
        val dis = DataInputStream(inputStream)

        dos.writeInt(PROTOCOL_MAGIC)
        dos.writeInt(files.size)

        val buffer = ByteArray(64 * 1024)

        files.forEachIndexed { index, item ->
            val rawInput = FileStorageHelper.openInputStream(context, item)
                ?: throw IOException("Cannot open file: ${item.displayName}")

            // Compute exact byte length if sizeBytes was 0 or unknown
            val actualSize = if (item.localFile != null && item.localFile.exists()) {
                item.localFile.length()
            } else {
                item.sizeBytes
            }

            dos.writeUTF(item.displayName)
            dos.writeLong(actualSize)

            BufferedInputStream(rawInput, 64 * 1024).use { bis ->
                var sentBytes = 0L
                var lastFraction = -1f
                while (true) {
                    val read = bis.read(buffer)
                    if (read <= 0) break
                    dos.write(buffer, 0, read)
                    sentBytes += read

                    if (actualSize > 0L) {
                        val fraction = (sentBytes.toFloat() / actualSize.toFloat()).coerceIn(0f, 1f)
                        if (kotlin.math.abs(fraction - lastFraction) >= 0.01f || fraction >= 1f) {
                            lastFraction = fraction
                            onFileProgress(index, item, fraction)
                        }
                    }
                }
            }
            dos.flush()
            onFileProgress(index, item, 1f)
            onFileCompleted(index, item)
        }

        // Wait for receiver ACK so socket does not close before receiver finishes reading
        try {
            dis.readByte()
        } catch (_: Exception) {
        }
    }

    /**
     * Continuously accepts incoming batches on [port] until stopped or cancelled,
     * fixing the bug where receiving once broke subsequent receives or role switches.
     */
    suspend fun listenContinuouslyTcp(
        context: Context,
        port: Int = FileStorageHelper.TRANSFER_PORT,
        onServerReady: () -> Unit,
        onIncomingFileStart: (batchIndex: Int, batchTotal: Int, fileName: String, fileSize: Long, remoteIp: String) -> String,
        onIncomingFileProgress: (recordId: String, fraction: Float) -> Unit,
        onIncomingFileCompleted: (recordId: String, savedPath: String) -> Unit,
        onIncomingFileFailed: (recordId: String, error: String) -> Unit
    ) = withContext(Dispatchers.IO) {
        stopListening()
        val server = ServerSocket().apply {
            reuseAddress = true
            bind(InetSocketAddress(port))
        }
        activeServerSocket = server
        onServerReady()

        try {
            while (currentCoroutineContext().isActive && !server.isClosed) {
                val clientSocket = try {
                    server.accept()
                } catch (e: SocketException) {
                    if (server.isClosed || !currentCoroutineContext().isActive) break
                    throw e
                }

                clientSocket.use { socket ->
                    socket.soTimeout = 60_000
                    val remoteIp = socket.inetAddress?.hostAddress ?: "LAN Peer"
                    receiveBatchFromStream(
                        context = context,
                        inputStream = socket.getInputStream(),
                        outputStream = socket.getOutputStream(),
                        remotePeerLabel = remoteIp,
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
            stopListening()
        }
    }

    suspend fun receiveBatchFromStream(
        context: Context,
        inputStream: InputStream,
        outputStream: OutputStream,
        remotePeerLabel: String,
        onIncomingFileStart: (batchIndex: Int, batchTotal: Int, fileName: String, fileSize: Long, remoteLabel: String) -> String,
        onIncomingFileProgress: (recordId: String, fraction: Float) -> Unit,
        onIncomingFileCompleted: (recordId: String, savedPath: String) -> Unit,
        onIncomingFileFailed: (recordId: String, error: String) -> Unit
    ) = withContext(Dispatchers.IO) {
        val dis = DataInputStream(BufferedInputStream(inputStream, 64 * 1024))
        val dos = DataOutputStream(outputStream)

        val magic = dis.readInt()
        if (magic != PROTOCOL_MAGIC) {
            throw IOException("Invalid transfer protocol header")
        }

        val fileCount = dis.readInt()
        if (fileCount <= 0 || fileCount > 5000) {
            throw IOException("Invalid batch file count: $fileCount")
        }

        for (i in 0 until fileCount) {
            val fileName = dis.readUTF()
            val fileSize = dis.readLong()
            val recordId = onIncomingFileStart(i, fileCount, fileName, fileSize, remotePeerLabel)

            try {
                val savedPath = FileStorageHelper.saveIncomingExactStream(
                    context = context,
                    fileName = fileName,
                    expectedSize = fileSize,
                    inputStream = dis,
                    onProgress = { fraction ->
                        onIncomingFileProgress(recordId, fraction)
                    }
                )
                onIncomingFileCompleted(recordId, savedPath)
            } catch (e: Exception) {
                onIncomingFileFailed(recordId, e.message ?: "Write error")
                throw e
            }
        }

        // Send ACK back to sender
        try {
            dos.writeByte(0x06)
            dos.flush()
        } catch (_: Exception) {
        }
    }
}
