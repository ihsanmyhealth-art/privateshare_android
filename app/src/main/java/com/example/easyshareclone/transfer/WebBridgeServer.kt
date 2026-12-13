package com.example.easyshareclone.transfer

import android.content.Context
import android.util.Base64
import com.example.easyshareclone.model.PickedFileItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest

/**
 * Lightweight HTTP + RFC-6455 Binary WebSocket server on port 8989.
 * - Serves an embedded mobile/desktop Web UI at http://<phone-ip>:8989/
 * - Accepts binary ESH2 WebSocket uploads at ws://<phone-ip>:8989/ws
 * - Lets browsers download files staged on Android via /api/files and /download?i=<idx>
 */
object WebBridgeServer {

    const val WEB_PORT = 8989
    private const val WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"

    @Volatile
    private var serverSocket: ServerSocket? = null

    @Volatile
    var stagedOutgoingFiles: List<PickedFileItem> = emptyList()

    fun stop() {
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        } finally {
            serverSocket = null
        }
    }

    suspend fun startListening(
        context: Context,
        port: Int = WEB_PORT,
        onReady: () -> Unit,
        onIncomingFileStart: (batchIndex: Int, batchTotal: Int, fileName: String, fileSize: Long, remoteIp: String) -> String,
        onIncomingFileProgress: (recordId: String, fraction: Float) -> Unit,
        onIncomingFileCompleted: (recordId: String, savedPath: String) -> Unit,
        onIncomingFileFailed: (recordId: String, error: String) -> Unit
    ) = withContext(Dispatchers.IO) {
        stop()
        val server = ServerSocket().apply {
            reuseAddress = true
            bind(InetSocketAddress(port))
        }
        serverSocket = server
        onReady()

        val scope = CoroutineScope(Dispatchers.IO + Job())

        try {
            while (currentCoroutineContext().isActive && !server.isClosed) {
                val client = try {
                    server.accept()
                } catch (e: SocketException) {
                    if (server.isClosed || !currentCoroutineContext().isActive) break
                    throw e
                }
                scope.launch {
                    handleClient(
                        context = context,
                        socket = client,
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
            stop()
        }
    }

    private suspend fun handleClient(
        context: Context,
        socket: Socket,
        onIncomingFileStart: (Int, Int, String, Long, String) -> String,
        onIncomingFileProgress: (String, Float) -> Unit,
        onIncomingFileCompleted: (String, String) -> Unit,
        onIncomingFileFailed: (String, String) -> Unit
    ) {
        socket.use { s ->
            s.soTimeout = 120_000
            val remoteIp = s.inetAddress?.hostAddress ?: "Web Browser"
            val input = BufferedInputStream(s.getInputStream(), 64 * 1024)
            val output = BufferedOutputStream(s.getOutputStream(), 64 * 1024)

            val requestLine = readAsciiLine(input) ?: return
            val parts = requestLine.split(" ")
            if (parts.size < 2) return
            val path = parts[1]

            val headers = mutableMapOf<String, String>()
            while (true) {
                val line = readAsciiLine(input) ?: break
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon > 0) {
                    headers[line.substring(0, colon).trim().lowercase()] =
                        line.substring(colon + 1).trim()
                }
            }

            val upgrade = headers["upgrade"]?.lowercase()
            val wsKey = headers["sec-websocket-key"]

            if (upgrade == "websocket" && !wsKey.isNullOrBlank()) {
                val accept = computeWebSocketAccept(wsKey)
                val handshake = buildString {
                    append("HTTP/1.1 101 Switching Protocols\r\n")
                    append("Upgrade: websocket\r\n")
                    append("Connection: Upgrade\r\n")
                    append("Sec-WebSocket-Accept: $accept\r\n\r\n")
                }
                output.write(handshake.toByteArray(Charsets.US_ASCII))
                output.flush()
                handleWebSocketEsh2(
                    context = context,
                    rawIn = input,
                    rawOut = output,
                    remoteIp = remoteIp,
                    onIncomingFileStart = onIncomingFileStart,
                    onIncomingFileProgress = onIncomingFileProgress,
                    onIncomingFileCompleted = onIncomingFileCompleted,
                    onIncomingFileFailed = onIncomingFileFailed
                )
            } else if (path.startsWith("/api/files")) {
                val jsonItems = stagedOutgoingFiles.mapIndexed { idx, item ->
                    val safeName = item.displayName.replace("\\", "\\\\").replace("\"", "\\\"")
                    """{"index":$idx,"name":"$safeName","size":${item.sizeBytes}}"""
                }.joinToString(",")
                val body = "[$jsonItems]".toByteArray(Charsets.UTF_8)
                writeHttpResponse(output, "200 OK", "application/json; charset=utf-8", body)
            } else if (path.startsWith("/download")) {
                val idx = path.substringAfter("i=", "-1").substringBefore("&").toIntOrNull() ?: -1
                val item = stagedOutgoingFiles.getOrNull(idx)
                if (item == null) {
                    writeHttpResponse(output, "404 Not Found", "text/plain", "File not found".toByteArray())
                    return
                }
                val stream = FileStorageHelper.openInputStream(context, item)
                if (stream == null) {
                    writeHttpResponse(output, "404 Not Found", "text/plain", "Cannot open file".toByteArray())
                    return
                }
                val encodedName = URLEncoder.encode(item.displayName, "UTF-8").replace("+", "%20")
                val header = buildString {
                    append("HTTP/1.1 200 OK\r\n")
                    append("Content-Type: application/octet-stream\r\n")
                    if (item.sizeBytes > 0) append("Content-Length: ${item.sizeBytes}\r\n")
                    append("Content-Disposition: attachment; filename*=UTF-8''$encodedName\r\n")
                    append("Connection: close\r\n\r\n")
                }
                output.write(header.toByteArray(Charsets.US_ASCII))
                stream.use { src ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val r = src.read(buf)
                        if (r <= 0) break
                        output.write(buf, 0, r)
                    }
                }
                output.flush()
            } else {
                val htmlBytes = EMBEDDED_WEB_APP_HTML.toByteArray(Charsets.UTF_8)
                writeHttpResponse(output, "200 OK", "text/html; charset=utf-8", htmlBytes)
            }
        }
    }

    private suspend fun handleWebSocketEsh2(
        context: Context,
        rawIn: InputStream,
        rawOut: OutputStream,
        remoteIp: String,
        onIncomingFileStart: (Int, Int, String, Long, String) -> String,
        onIncomingFileProgress: (String, Float) -> Unit,
        onIncomingFileCompleted: (String, String) -> Unit,
        onIncomingFileFailed: (String, String) -> Unit
    ) = withContext(Dispatchers.IO) {
        val pipedIn = PipedInputStream(256 * 1024)
        val pipedOut = PipedOutputStream(pipedIn)
        val wsAckOut = ByteArrayOutputStream()

        val receiverJob = launch {
            try {
                LocalSocketTransferEngine.receiveBatchFromStream(
                    context = context,
                    inputStream = pipedIn,
                    outputStream = wsAckOut,
                    remotePeerLabel = "Web ($remoteIp)",
                    onIncomingFileStart = onIncomingFileStart,
                    onIncomingFileProgress = onIncomingFileProgress,
                    onIncomingFileCompleted = onIncomingFileCompleted,
                    onIncomingFileFailed = onIncomingFileFailed
                )
                // Send 1-byte binary ACK frame (0x06) back over WebSocket
                synchronized(rawOut) {
                    rawOut.write(byteArrayOf(0x82.toByte(), 0x01, 0x06))
                    rawOut.flush()
                }
            } catch (_: Exception) {
            } finally {
                try { pipedIn.close() } catch (_: Exception) {}
            }
        }

        val dis = DataInputStream(rawIn)
        try {
            while (isActive) {
                val b0 = try { dis.readUnsignedByte() } catch (_: EOFException) { break }
                val b1 = dis.readUnsignedByte()
                val opcode = b0 and 0x0F
                val masked = (b1 and 0x80) != 0
                var payloadLen = (b1 and 0x7F).toLong()
                if (payloadLen == 126L) {
                    payloadLen = dis.readUnsignedShort().toLong()
                } else if (payloadLen == 127L) {
                    payloadLen = dis.readLong()
                }
                val maskKey = if (masked) ByteArray(4).also { dis.readFully(it) } else null

                if (opcode == 0x8) { // Close frame
                    break
                } else if (opcode == 0x9) { // Ping -> Pong
                    val pingData = ByteArray(payloadLen.toInt())
                    dis.readFully(pingData)
                    if (maskKey != null) {
                        for (i in pingData.indices) pingData[i] = (pingData[i].toInt() xor maskKey[i % 4].toInt()).toByte()
                    }
                    synchronized(rawOut) {
                        rawOut.write(0x8A)
                        rawOut.write(pingData.size)
                        rawOut.write(pingData)
                        rawOut.flush()
                    }
                    continue
                }

                var remaining = payloadLen
                var maskIdx = 0
                val buf = ByteArray(64 * 1024)
                while (remaining > 0L) {
                    val toRead = minOf(buf.size.toLong(), remaining).toInt()
                    dis.readFully(buf, 0, toRead)
                    if (maskKey != null) {
                        for (i in 0 until toRead) {
                            buf[i] = (buf[i].toInt() xor maskKey[maskIdx and 3].toInt()).toByte()
                            maskIdx++
                        }
                    }
                    if (opcode == 0x2 || opcode == 0x0) {
                        pipedOut.write(buf, 0, toRead)
                    }
                    remaining -= toRead
                }
                pipedOut.flush()
            }
        } catch (_: Exception) {
        } finally {
            try { pipedOut.close() } catch (_: Exception) {}
            receiverJob.join()
        }
    }

    private fun readAsciiLine(input: InputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val c = input.read()
            if (c == -1) return if (sb.isEmpty()) null else sb.toString()
            if (c == '\n'.code) break
            if (c != '\r'.code) sb.append(c.toChar())
        }
        return sb.toString()
    }

    private fun computeWebSocketAccept(key: String): String {
        val sha1 = MessageDigest.getInstance("SHA-1")
        val hash = sha1.digest((key.trim() + WS_GUID).toByteArray(Charsets.US_ASCII))
        return Base64.encodeToString(hash, Base64.NO_WRAP)
    }

    private fun writeHttpResponse(out: OutputStream, status: String, contentType: String, body: ByteArray) {
        val header = buildString {
            append("HTTP/1.1 $status\r\n")
            append("Content-Type: $contentType\r\n")
            append("Content-Length: ${body.size}\r\n")
            append("Cache-Control: no-store\r\n")
            append("Connection: close\r\n\r\n")
        }
        out.write(header.toByteArray(Charsets.US_ASCII))
        out.write(body)
        out.flush()
    }

    private val EMBEDDED_WEB_APP_HTML = """
<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="UTF-8" />
<meta name="viewport" content="width=device-width, initial-scale=1.0" />
<title>PrivateShare Web Bridge</title>
<style>
  :root { color-scheme: dark; }
  body { font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif; background: #0f172a; color: #f8fafc; margin: 0; padding: 16px; }
  .wrap { max-width: 560px; margin: 0 auto; }
  .card { background: #1e293b; border: 1px solid #334155; border-radius: 16px; padding: 18px; margin-bottom: 16px; }
  h1 { font-size: 1.25rem; margin: 0 0 6px; }
  p { color: #94a3b8; font-size: 0.9rem; margin: 0 0 14px; }
  .btn { display: block; width: 100%; background: #3b82f6; color: #fff; border: none; border-radius: 12px; padding: 14px; font-size: 1rem; font-weight: 600; cursor: pointer; text-align: center; box-sizing: border-box; text-decoration: none; }
  .btn:disabled { opacity: 0.5; cursor: not-allowed; }
  .btn-sec { background: #334155; margin-top: 8px; }
  input[type=file] { display: none; }
  .prog-bg { width: 100%; height: 10px; background: #0f172a; border-radius: 999px; overflow: hidden; margin-top: 12px; }
  .prog-bar { height: 100%; width: 0%; background: #22c55e; transition: width 0.1s; }
  .status { font-size: 0.85rem; color: #cbd5e1; margin-top: 10px; word-break: break-word; }
  .item { display: flex; justify-content: space-between; align-items: center; padding: 10px 0; border-bottom: 1px solid #334155; gap: 8px; }
  .item:last-child { border-bottom: none; }
  .dl { background: #10b981; color: #052e16; padding: 6px 12px; border-radius: 8px; font-weight: 600; font-size: 0.85rem; text-decoration: none; white-space: nowrap; }
</style>
</head>
<body>
<div class="wrap">
  <div class="card">
    <h1>PrivateShare Direct Transfer</h1>
    <p>Connected directly to Android over local Wi-Fi (ESH2 Binary WebSocket).</p>
    <label class="btn" for="picker">Select Files to Send to Android</label>
    <input id="picker" type="file" multiple />
    <div id="fileList" class="status">No files selected.</div>
    <button id="sendBtn" class="btn btn-sec" disabled>Send Selected Files</button>
    <div class="prog-bg"><div id="bar" class="prog-bar"></div></div>
    <div id="status" class="status">Ready.</div>
  </div>

  <div class="card">
    <h1>Available from Android</h1>
    <p>Files selected on the Android phone appear here for instant download.</p>
    <div id="androidFiles" class="status">Checking...</div>
    <button class="btn btn-sec" onclick="refreshAndroidFiles()">Refresh List</button>
  </div>
</div>

<script>
const picker = document.getElementById('picker');
const sendBtn = document.getElementById('sendBtn');
const fileList = document.getElementById('fileList');
const statusEl = document.getElementById('status');
const bar = document.getElementById('bar');
let chosen = [];

picker.addEventListener('change', () => {
  chosen = Array.from(picker.files || []);
  if (!chosen.length) {
    fileList.textContent = 'No files selected.';
    sendBtn.disabled = true;
    return;
  }
  const totalMb = (chosen.reduce((a, f) => a + f.size, 0) / (1024 * 1024)).toFixed(2);
  fileList.textContent = chosen.length + ' file(s) selected (' + totalMb + ' MB)';
  sendBtn.disabled = false;
});

function encodeUtfHeader(name, size) {
  const nameBytes = new TextEncoder().encode(name);
  const buf = new ArrayBuffer(2 + nameBytes.length + 8);
  const view = new DataView(buf);
  view.setUint16(0, nameBytes.length, false);
  new Uint8Array(buf, 2, nameBytes.length).set(nameBytes);
  view.setBigUint64(2 + nameBytes.length, BigInt(size), false);
  return new Uint8Array(buf);
}

sendBtn.addEventListener('click', async () => {
  if (!chosen.length) return;
  sendBtn.disabled = true;
  bar.style.width = '0%';
  statusEl.textContent = 'Connecting WebSocket...';
  const proto = location.protocol === 'https:' ? 'wss://' : 'ws://';
  const ws = new WebSocket(proto + location.host + '/ws');
  ws.binaryType = 'arraybuffer';

  ws.onerror = () => {
    statusEl.textContent = 'WebSocket error. Make sure Android is still in Receive Mode.';
    sendBtn.disabled = false;
  };

  ws.onopen = async () => {
    try {
      const totalBytes = chosen.reduce((a, f) => a + f.size, 0) || 1;
      let sentBytes = 0;

      // ESH2 magic (0x45534832) + file count
      const magicHdr = new ArrayBuffer(8);
      const mv = new DataView(magicHdr);
      mv.setUint32(0, 0x45534832, false);
      mv.setInt32(4, chosen.length, false);
      ws.send(magicHdr);

      const CHUNK = 64 * 1024;
      for (let i = 0; i < chosen.length; i++) {
        const f = chosen[i];
        statusEl.textContent = 'Sending (' + (i + 1) + '/' + chosen.length + '): ' + f.name;
        ws.send(encodeUtfHeader(f.name, f.size));

        let offset = 0;
        while (offset < f.size) {
          while (ws.bufferedAmount > 2 * 1024 * 1024) {
            await new Promise(r => setTimeout(r, 10));
          }
          const slice = await f.slice(offset, offset + CHUNK).arrayBuffer();
          ws.send(slice);
          offset += slice.byteLength;
          sentBytes += slice.byteLength;
          bar.style.width = Math.min(100, Math.round((sentBytes / totalBytes) * 100)) + '%';
        }
      }
      statusEl.textContent = 'Waiting for Android to save...';
    } catch (err) {
      statusEl.textContent = 'Send failed: ' + err;
      sendBtn.disabled = false;
    }
  };

  ws.onmessage = () => {
    bar.style.width = '100%';
    statusEl.textContent = 'Sent ' + chosen.length + ' file(s) to Android Downloads/EasyShare!';
    sendBtn.disabled = false;
    ws.close();
  };
});

async function refreshAndroidFiles() {
  const box = document.getElementById('androidFiles');
  try {
    const res = await fetch('/api/files');
    const list = await res.json();
    if (!list.length) {
      box.textContent = 'No files staged on Android. Select files on Android to download them here.';
      return;
    }
    box.innerHTML = list.map(f =>
      '<div class="item"><span>' + f.name + ' (' + (f.size / 1048576).toFixed(2) + ' MB)</span>' +
      '<a class="dl" href="/download?i=' + f.index + '">Download</a></div>'
    ).join('');
  } catch (e) {
    box.textContent = 'Unable to load file list.';
  }
}
refreshAndroidFiles();
</script>
</body>
</html>
""".trimIndent()
}
