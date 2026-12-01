package j5i.spatial8d.feature.transfer

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import androidx.core.content.ContextCompat
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatWriter
import com.journeyapps.barcodescanner.ScanOptions
import j5i.spatial8d.ui.AppLanguage
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.PushbackInputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

private const val SERVICE_TYPE = "_8dtransfer._tcp"
private const val PORT = 17831
private const val TRANSFER_TAG = "8DTransfer"
private const val COPY_BUFFER = 64 * 1024
private val SPP_UUID = UUID.fromString("8ce255c0-8a55-4ac0-bb13-8a1234cd9ef1")

internal data class TransferTarget(val name: String, val address: String, val bluetooth: Boolean = false)

internal enum class TransferDirection { SEND, RECEIVE }

internal data class TransferProgress(
    val direction: TransferDirection,
    val fileName: String,
    val fileIndex: Int,
    val fileCount: Int,
    val bytes: Long,
    val totalBytes: Long,
    val overallBytes: Long = bytes,
    val overallTotal: Long = totalBytes
) {
    val fraction: Float?
        get() = if (overallTotal > 0L) (overallBytes.toFloat() / overallTotal).coerceIn(0f, 1f) else null
}

internal data class TransferRecord(
    val direction: TransferDirection,
    val fileName: String,
    val bytes: Long,
    val durationMs: Long,
    val bytesPerSecond: Long,
    val at: Long = System.currentTimeMillis()
)

internal class TransferEngine(private val context: Context) {
    private val main = android.os.Handler(context.mainLooper)
    private val nsdManager = context.getSystemService(Context.NSD_SERVICE) as NsdManager
    private var registration: NsdManager.RegistrationListener? = null
    private var discovery: NsdManager.DiscoveryListener? = null
    private var server: ServerSocket? = null
    private var bluetoothServer: BluetoothServerSocket? = null
    private var shareServer: ServerSocket? = null
    private var httpRunning = false
    private var bluetoothRunning = false
    private var shareRunning = false
    private var receiverGeneration = 0
    private var shareGeneration = 0
    private val clients = java.util.Collections.synchronizedSet(mutableSetOf<Socket>())
    private val discovered = linkedMapOf<String, TransferTarget>()
    @Volatile private var shareParts: List<OutgoingPart> = emptyList()
    private val shareSent = AtomicLong(0)
    private val progressLock = Any()
    private var lastProgressAt = 0L
    var onStatus: ((String) -> Unit)? = null
    var onDiscovered: ((List<TransferTarget>) -> Unit)? = null
    var onProgress: ((TransferProgress?) -> Unit)? = null
    var onRecord: ((TransferRecord) -> Unit)? = null
    var onLibraryChanged: (() -> Unit)? = null
    var onPullFinished: ((Boolean) -> Unit)? = null

    fun localAddress(): String = Network.localIp()?.hostAddress ?: "127.0.0.1"
    fun receiveUrl(): String = "http://${localAddress()}:$PORT/upload"
    fun shareUrl(): String = "http://${localAddress()}:$PORT/share"

    fun hasWifiConnection(): Boolean {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val network = manager.activeNetwork ?: return false
        return manager.getNetworkCapabilities(network)
            ?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
    }

    @SuppressLint("MissingPermission")
    fun bluetoothEnabled(): Boolean =
        runCatching {
            (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)
                ?.adapter?.isEnabled == true
        }.getOrDefault(false)

    fun hasBluetoothPermission(): Boolean {
        if (Build.VERSION.SDK_INT < 31) return true
        return ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) ==
            PackageManager.PERMISSION_GRANTED
    }

    fun startReceiver() {
        if (httpRunning) return
        httpRunning = true
        val generation = ++receiverGeneration
        thread(name = "8d-transfer-http") {
            val socket = try {
                ServerSocket(PORT).also { server = it }
            } catch (error: Exception) {
                if (generation == receiverGeneration) httpRunning = false
                transferError(error)
                return@thread
            }
            status(AppLanguage.text(context, "transfer.receive.start").format(receiveUrl()))
            try {
                while (httpRunning && generation == receiverGeneration) {
                    val client = try {
                        socket.accept()
                    } catch (error: IOException) {
                        if (httpRunning && generation == receiverGeneration) continue else break
                    }
                    clients += client
                    thread(name = "8d-transfer-upload") { handleUpload(client) }
                }
            } finally {
                runCatching { socket.close() }
                if (generation == receiverGeneration) {
                    server = null
                    httpRunning = false
                }
            }
        }
        registerNsd()
    }

    fun stopReceiver() {
        httpRunning = false
        bluetoothRunning = false
        receiverGeneration++
        runCatching { server?.close() }
        server = null
        runCatching { bluetoothServer?.close() }
        bluetoothServer = null
        val open = synchronized(clients) { clients.toList() }
        open.forEach { runCatching { it.close() } }
        clients.clear()
        unregisterNsd()
        emitProgress(null, force = true)
    }

    fun startShare(uris: List<Uri>) {
        stopShare()
        shareRunning = true
        val generation = ++shareGeneration
        shareSent.set(0)
        thread(name = "8d-transfer-share") {
            val parts = try {
                prepareOutgoing(uris)
            } catch (error: Exception) {
                transferError(error)
                emptyList()
            }
            if (parts.isEmpty()) {
                if (generation == shareGeneration) shareRunning = false
                transferError(AppLanguage.text(context, "transfer.no_files"))
                return@thread
            }
            if (!shareRunning || generation != shareGeneration) {
                parts.forEach { it.cleanup() }
                return@thread
            }
            shareParts = parts
            val total = parts.sumOf { it.length }
            val socket = try {
                ServerSocket(PORT).also { shareServer = it }
            } catch (error: Exception) {
                if (generation == shareGeneration) shareRunning = false
                parts.forEach { it.cleanup() }
                shareParts = emptyList()
                transferError(error)
                return@thread
            }
            status(AppLanguage.text(context, "transfer.share.waiting").format(shareUrl()))
            emitProgress(
                TransferProgress(TransferDirection.SEND, parts.first().name, 0, parts.size, 0, total),
                force = true
            )
            try {
                while (shareRunning && generation == shareGeneration) {
                    val client = try {
                        socket.accept()
                    } catch (error: IOException) {
                        if (shareRunning && generation == shareGeneration) continue else break
                    }
                    clients += client
                    thread(name = "8d-transfer-share-client") { handleShare(client, parts, total) }
                }
            } finally {
                runCatching { socket.close() }
                if (generation == shareGeneration) {
                    shareServer = null
                    shareRunning = false
                    shareParts = emptyList()
                    parts.forEach { it.cleanup() }
                }
            }
        }
    }

    fun stopShare() {
        if (!shareRunning && shareParts.isEmpty() && shareServer == null) return
        shareRunning = false
        shareGeneration++
        runCatching { shareServer?.close() }
        shareServer = null
        shareParts.forEach { it.cleanup() }
        shareParts = emptyList()
        emitProgress(null, force = true)
    }

    fun receiveFromShare(address: String) {
        val base = normalizeShareUrl(address) ?: throw IOException(
            AppLanguage.text(context, "transfer.share.invalid")
        )
        thread(name = "8d-transfer-pull") {
            var success = false
            try {
                val client = OkHttpClient.Builder()
                    .connectTimeout(10, TimeUnit.SECONDS)
                    .readTimeout(10, TimeUnit.MINUTES)
                    .callTimeout(30, TimeUnit.MINUTES)
                    .build()
                val manifest = client.newCall(Request.Builder().url(base).get().build()).execute().use { response ->
                    if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                    val body = response.body?.string() ?: throw IOException("missing manifest")
                    JSONObject(body)
                }
                val files = manifest.optJSONArray("files") ?: JSONArray()
                if (files.length() == 0) throw IOException(AppLanguage.text(context, "transfer.no_files"))
                val total = (0 until files.length()).sumOf { index ->
                    files.optJSONObject(index)?.optLong("size", 0L) ?: 0L
                }
                var overall = 0L
                repeat(files.length()) { index ->
                    val file = files.optJSONObject(index) ?: return@repeat
                    val name = file.optString("name").ifBlank { "transfer-${index + 1}" }
                    val mime = file.optString("mime").ifBlank { mimeForName(name) }
                    val expected = file.optLong("size", -1L)
                    val incoming = createIncoming(name, mime)
                    var copied = 0L
                    val startedAt = System.nanoTime()
                    try {
                        client.newCall(Request.Builder().url("$base/file/$index").get().build())
                            .execute().use { response ->
                                if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                                val body = response.body ?: throw IOException("missing file body")
                                incoming.open().use { output ->
                                    body.byteStream().use { input ->
                                        val buffer = ByteArray(COPY_BUFFER)
                                        while (true) {
                                            val read = input.read(buffer)
                                            if (read < 0) break
                                            output.write(buffer, 0, read)
                                            copied += read
                                            emitProgress(TransferProgress(
                                                TransferDirection.RECEIVE,
                                                incoming.name,
                                                index + 1,
                                                files.length(),
                                                copied,
                                                if (expected >= 0) expected else body.contentLength(),
                                                overall + copied,
                                                total
                                            ))
                                        }
                                    }
                                }
                        }
                        if (expected >= 0 && copied != expected) {
                            throw IOException("incomplete file ${incoming.name}")
                        }
                        incoming.commit()
                    } catch (error: Exception) {
                        incoming.abort()
                        throw error
                    }
                    overall += copied
                    emitProgress(
                        TransferProgress(
                            TransferDirection.RECEIVE,
                            incoming.name,
                            index + 1,
                            files.length(),
                            copied,
                            if (expected >= 0) expected else copied,
                            overall,
                            total
                        ),
                        force = true
                    )
                    received(incoming, copied, startedAt)
                }
                status(AppLanguage.text(context, "transfer.received.count").format(files.length()))
                success = true
            } catch (error: Exception) {
                transferError(error)
            } finally {
                emitProgress(null, force = true)
                main.post { onPullFinished?.invoke(success) }
            }
        }
    }

    fun addManualAddress(address: String): TransferTarget? {
        val url = normalizeUploadUrl(address) ?: return null
        val host = runCatching { Uri.parse(url).host }.getOrNull().orEmpty()
        val target = TransferTarget(if (host.isBlank()) "手动输入" else "手动 · $host", url)
        discovered[url] = target
        main.post { onDiscovered?.invoke(listOf(target)) }
        return target
    }

    fun discoverWifi() {
        stopDiscovery()
        discovered.values.filterNot { it.bluetooth }.forEach { main.post { onDiscovered?.invoke(listOf(it)) } }
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String?) = Unit
            override fun onServiceFound(service: NsdServiceInfo?) {
                service ?: return
                nsdManager.resolveService(service, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(service: NsdServiceInfo?, errorCode: Int) = Unit
                    override fun onServiceResolved(resolved: NsdServiceInfo?) {
                        val host = resolved?.host ?: return
                        val address = host.hostAddress ?: return
                        if (Network.isLocalAddress(address)) return
                        val target = TransferTarget(resolved.serviceName, uploadUrl(address))
                        discovered[target.address] = target
                        main.post { onDiscovered?.invoke(listOf(target)) }
                    }
                })
            }
            override fun onServiceLost(service: NsdServiceInfo?) = Unit
            override fun onDiscoveryStopped(serviceType: String?) = Unit
            override fun onStartDiscoveryFailed(serviceType: String?, errorCode: Int) = transferError("NSD $errorCode")
            override fun onStopDiscoveryFailed(serviceType: String?, errorCode: Int) = Unit
        }
        discovery = listener
        runCatching { nsdManager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener) }
    }

    fun stopDiscovery() = discovery?.let { runCatching { nsdManager.stopServiceDiscovery(it) } }
        .also { discovery = null }

    fun bluetoothDevices(): List<TransferTarget> {
        if (!hasBluetoothPermission()) return emptyList()
        val manager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager ?: return emptyList()
        val adapter = manager.adapter ?: return emptyList()
        return adapter.bondedDevices.map { TransferTarget(deviceName(it), it.address, true) }
    }

    fun sendHttp(target: TransferTarget, uris: List<Uri>) {
        val parts = prepareOutgoing(uris)
        if (parts.isEmpty()) throw IOException(AppLanguage.text(context, "transfer.no_files"))
        val total = parts.sumOf { it.length }
        val sent = AtomicLong(0)
        try {
            val body = MultipartBody.Builder().setType(MultipartBody.FORM).apply {
                parts.forEachIndexed { index, part ->
                    val requestBody = object : RequestBody() {
                        override fun contentType() = part.mime.toMediaTypeOrNull()
                        override fun contentLength(): Long = part.length
                        override fun writeTo(sink: BufferedSink) {
                            val startedAt = System.nanoTime()
                            part.open().use { input ->
                                val buffer = ByteArray(COPY_BUFFER)
                                while (true) {
                                    val read = input.read(buffer)
                                    if (read < 0) break
                                    sink.write(buffer, 0, read)
                                    emitProgress(TransferProgress(
                                        TransferDirection.SEND, part.name, index + 1, parts.size,
                                        sent.addAndGet(read.toLong()), total
                                    ))
                                }
                            }
                            record(TransferDirection.SEND, part.name, part.length, startedAt)
                        }
                    }
                    addFormDataPart("files", part.name, requestBody)
                }
            }.build()
            val client = OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)
                .writeTimeout(10, TimeUnit.MINUTES)
                .callTimeout(30, TimeUnit.MINUTES)
                .build()
            emitProgress(
                TransferProgress(TransferDirection.SEND, parts.first().name, 1, parts.size, 0, total),
                force = true
            )
            val response = client.newCall(
                Request.Builder().url(uploadUrl(target)).post(body).build()
            ).execute()
            response.use { if (!it.isSuccessful) throw IOException("HTTP ${it.code}") }
        } finally {
            parts.forEach { it.cleanup() }
            emitProgress(null, force = true)
        }
    }

    fun sendBluetooth(target: TransferTarget, uris: List<Uri>) {
        if (!hasBluetoothPermission()) throw SecurityException(AppLanguage.text(context, "transfer.permission.needed"))
        val parts = prepareOutgoing(uris)
        if (parts.isEmpty()) throw IOException(AppLanguage.text(context, "transfer.no_files"))
        val adapter = (context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
        val device = adapter?.getRemoteDevice(target.address) ?: throw IOException("Bluetooth unavailable")
        val total = parts.sumOf { it.length }
        val sent = AtomicLong(0)
        val socket = device.createRfcommSocketToServiceRecord(SPP_UUID)
        adapter.cancelDiscovery()
        try {
            socket.connect()
            DataOutputStream(BufferedOutputStream(socket.outputStream)).use { output ->
                output.writeInt(parts.size)
                parts.forEachIndexed { index, part ->
                    output.writeUTF(part.name)
                    output.writeLong(part.length)
                    val startedAt = System.nanoTime()
                    part.open().use { input ->
                        val buffer = ByteArray(COPY_BUFFER)
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                            emitProgress(TransferProgress(
                                TransferDirection.SEND, part.name, index + 1, parts.size,
                                sent.addAndGet(read.toLong()), total
                            ))
                        }
                    }
                    output.flush()
                    record(TransferDirection.SEND, part.name, part.length, startedAt)
                }
            }
        } finally {
            runCatching { socket.close() }
            parts.forEach { it.cleanup() }
            emitProgress(null, force = true)
        }
    }

    @SuppressLint("MissingPermission")
    fun startBluetoothReceiver() {
        if (!hasBluetoothPermission()) {
            status(AppLanguage.text(context, "transfer.permission.needed"))
            return
        }
        if (bluetoothRunning) return
        val adapter = (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter ?: return
        bluetoothRunning = true
        thread(name = "8d-transfer-spp") {
            try {
                val server = adapter.listenUsingRfcommWithServiceRecord(
                    AppLanguage.text(context, "transfer.service.name"),
                    SPP_UUID
                )
                bluetoothServer = server
                status(AppLanguage.text(context, "transfer.receive.start").format(deviceName(adapter)))
                while (bluetoothRunning) {
                    val socket = server.accept() ?: break
                    thread(name = "8d-transfer-spp-client") { receiveBluetooth(socket) }
                }
            } catch (error: Exception) {
                if (bluetoothRunning) transferError(error)
            } finally {
                bluetoothServer = null
                bluetoothRunning = false
            }
        }
    }

    fun stopBluetoothReceiver() {
        bluetoothRunning = false
        runCatching { bluetoothServer?.close() }
        bluetoothServer = null
    }

    fun qrBitmap(text: String, size: Int): android.graphics.Bitmap {
        val hints = mapOf(EncodeHintType.CHARACTER_SET to "UTF-8", EncodeHintType.MARGIN to 1)
        val matrix = MultiFormatWriter().encode(text, BarcodeFormat.QR_CODE, size, size, hints)
        val pixels = IntArray(size * size)
        for (y in 0 until size) for (x in 0 until size) {
            pixels[y * size + x] = if (matrix[x, y]) 0xff000000.toInt() else 0xffffffff.toInt()
        }
        return android.graphics.Bitmap.createBitmap(pixels, size, size, android.graphics.Bitmap.Config.ARGB_8888)
    }

    fun scanLauncher(): ScanOptions = ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE)
        .setPrompt(AppLanguage.text(context, "transfer.qr.scan"))
        .setBeepEnabled(false)

    private fun handleUpload(client: Socket) {
        try {
            client.soTimeout = 120_000
            val input = PushbackInputStream(BufferedInputStream(client.getInputStream()), 256 * 1024)
            val request = readRequestHead(input)
            if (!request.method.equals("POST", ignoreCase = true)) throw IOException("POST required")
            val headers = request.headers
            val boundary = boundaryOf(headers["content-type"])
                ?: throw IOException("missing multipart boundary")
            val length = headers["content-length"]?.toLongOrNull()
                ?: throw IOException("missing content-length")
            if (headers["transfer-encoding"]?.contains("chunked", ignoreCase = true) == true) {
                throw IOException("chunked upload is not supported")
            }
            val reader = MultipartUploadReader(input, length, boundary)
            var count = 0
            var index = 0
            while (true) {
                val part = reader.nextPart() ?: break
                index++
                val incoming = createIncoming(part.fileName, part.contentType ?: mimeForName(part.fileName))
                var bytes = 0L
                val startedAt = System.nanoTime()
                try {
                    incoming.open().use { output ->
                        bytes = part.writeTo(output) {
                            emitProgress(TransferProgress(
                                TransferDirection.RECEIVE, part.fileName, index, 0,
                                it, 0, reader.consumedBytes, length
                            ))
                        }
                    }
                } catch (error: Exception) {
                    incoming.abort()
                    throw error
                }
                incoming.commit()
                count++
                emitProgress(
                    TransferProgress(
                        TransferDirection.RECEIVE, incoming.name, index, 0,
                        bytes, 0, reader.consumedBytes, length
                    ),
                    force = true
                )
                received(incoming, bytes, startedAt)
            }
            emitProgress(null, force = true)
            respond(client, 200, "OK $count")
        } catch (error: Exception) {
            transferError(error)
            runCatching { respond(client, 500, "ERROR") }
        } finally {
            clients.remove(client)
            runCatching { client.close() }
        }
    }

    private fun handleShare(client: Socket, parts: List<OutgoingPart>, total: Long) {
        try {
            client.soTimeout = 120_000
            val input = BufferedInputStream(client.getInputStream())
            val request = readRequestHead(input)
            if (!request.method.equals("GET", ignoreCase = true)) {
                respond(client, 405, "Method Not Allowed")
                return
            }
            val path = request.path.substringBefore('?').trimEnd('/').ifBlank { "/" }
            when {
                path == "/share" -> {
                    val body = JSONObject().apply {
                        put("name", localDeviceName())
                        put("files", JSONArray().apply {
                            parts.forEach { part ->
                                put(JSONObject().apply {
                                    put("name", part.name)
                                    put("size", part.length)
                                    put("mime", part.mime)
                                })
                            }
                        })
                    }.toString()
                    respond(client, 200, body, "application/json; charset=utf-8")
                }
                path.startsWith("/share/file/") -> {
                    val index = path.substringAfterLast('/').toIntOrNull()
                    val part = index?.let { parts.getOrNull(it) }
                    if (part == null) {
                        respond(client, 404, "File Not Found")
                        return
                    }
                    val head = buildString {
                        append("HTTP/1.1 200 OK\r\n")
                        append("Content-Type: ${part.mime}\r\n")
                        append("Content-Length: ${part.length}\r\n")
                        append("Connection: close\r\n\r\n")
                    }
                    BufferedOutputStream(client.getOutputStream()).use { output ->
                        output.write(head.toByteArray(Charsets.ISO_8859_1))
                        var sent = 0L
                        val startedAt = System.nanoTime()
                        part.open().use { fileInput ->
                            val buffer = ByteArray(COPY_BUFFER)
                            while (true) {
                                val read = fileInput.read(buffer)
                                if (read < 0) break
                                output.write(buffer, 0, read)
                                sent += read
                                emitProgress(TransferProgress(
                                    TransferDirection.SEND,
                                    part.name,
                                    (index ?: 0) + 1,
                                    parts.size,
                                    shareSent.addAndGet(read.toLong()),
                                    total
                                ))
                            }
                        }
                        output.flush()
                        record(TransferDirection.SEND, part.name, sent, startedAt)
                    }
                }
                else -> respond(client, 404, "Not Found")
            }
        } catch (error: Exception) {
            transferError(error)
        } finally {
            clients.remove(client)
            runCatching { client.close() }
        }
    }

    private fun receiveBluetooth(socket: BluetoothSocket) {
        try {
            DataInputStream(BufferedInputStream(socket.inputStream)).use { input ->
                val count = input.readInt()
                if (count < 0 || count > 1000) throw IOException("invalid file count")
                repeat(count) { index ->
                    val name = input.readUTF()
                    val size = input.readLong()
                    if (size < 0 || size > 2L * 1024 * 1024 * 1024) throw IOException("invalid size")
                    val incoming = createIncoming(name, mimeForName(name))
                    var copied = 0L
                    val startedAt = System.nanoTime()
                    try {
                        incoming.open().use { output ->
                            val buffer = ByteArray(COPY_BUFFER)
                            while (copied < size) {
                                val read = input.read(buffer, 0, minOf(buffer.size.toLong(), size - copied).toInt())
                                if (read < 0) throw IOException("unexpected end of bluetooth stream")
                                output.write(buffer, 0, read)
                                copied += read
                                emitProgress(TransferProgress(
                                    TransferDirection.RECEIVE, name, index + 1, count, copied, size
                                ))
                            }
                        }
                    } catch (error: Exception) {
                        incoming.abort()
                        throw error
                    }
                    incoming.commit()
                    received(incoming, copied, startedAt)
                }
            }
        } catch (error: Exception) {
            transferError(error)
        } finally {
            runCatching { socket.close() }
            emitProgress(null, force = true)
        }
    }

    private fun registerNsd() {
        if (registration != null) return
        val info = NsdServiceInfo().apply {
            serviceName = localDeviceName()
            serviceType = SERVICE_TYPE
            port = PORT
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(service: NsdServiceInfo?) = Unit
            override fun onRegistrationFailed(service: NsdServiceInfo?, errorCode: Int) = transferError("NSD $errorCode")
            override fun onServiceUnregistered(service: NsdServiceInfo?) = Unit
            override fun onUnregistrationFailed(service: NsdServiceInfo?, errorCode: Int) = Unit
        }
        registration = listener
        runCatching { nsdManager.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener) }
    }

    private fun localDeviceName(): String {
        val brand = Build.MANUFACTURER?.trim().orEmpty()
        val model = Build.MODEL?.trim().orEmpty().ifBlank { "8D" }
        return listOf(brand, model).filter { it.isNotBlank() }.distinct()
            .joinToString(" ").ifBlank { "8D Device" }.take(50)
    }

    private fun unregisterNsd() = registration?.let { runCatching { nsdManager.unregisterService(it) } }
        .also { registration = null }

    private fun prepareOutgoing(uris: List<Uri>): List<OutgoingPart> = uris.mapNotNull { uri ->
        val name = displayName(context, uri)
        val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
        val length = runCatching {
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
        }.getOrDefault(-1L)
        if (length >= 0) {
            OutgoingPart(name, mime, length) {
                context.contentResolver.openInputStream(uri) ?: throw IOException(name)
            }
        } else {
            val temp = File.createTempFile("8d-send-", ".tmp", context.cacheDir)
            try {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(temp).use { output -> input.copyTo(output, COPY_BUFFER) }
                } ?: throw IOException(name)
                OutgoingPart(name, mime, temp.length(), temp) { temp.inputStream() }
            } catch (error: Exception) {
                temp.delete()
                null
            }
        }
    }

    private fun createIncoming(name: String, mime: String): IncomingTransfer {
        val safe = sanitizeTransferName(name)
        if (Build.VERSION.SDK_INT >= 29) {
            val audio = mime.startsWith("audio/", ignoreCase = true) || isAudioExtension(safe)
            val collection = if (audio) {
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
            } else {
                MediaStore.Downloads.EXTERNAL_CONTENT_URI
            }
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, safe)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(
                    MediaStore.MediaColumns.RELATIVE_PATH,
                    if (audio) "Music/8DTransfer/" else "Download/8DTransfer/"
                )
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = runCatching { context.contentResolver.insert(collection, values) }.getOrNull()
            if (uri != null) {
                return IncomingTransfer(
                    name = safe,
                    mime = mime,
                    openOutput = {
                        context.contentResolver.openOutputStream(uri)
                            ?: throw IOException("cannot open $safe")
                    },
                    complete = {
                        context.contentResolver.update(
                            uri,
                            ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) },
                            null,
                            null
                        )
                    },
                    discard = { runCatching { context.contentResolver.delete(uri, null, null) } },
                    mediaUri = uri
                )
            }
        }
        val (temp, target) = createLegacyDownload(safe)
        return IncomingTransfer(
            name = target.name,
            mime = mime,
            openOutput = { FileOutputStream(temp) },
            complete = { finishDownload(temp, target) },
            discard = { runCatching { temp.delete() } },
            file = target
        )
    }

    private fun createLegacyDownload(name: String): Pair<File, File> {
        val directory = File(
            android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS),
            "8DTransfer"
        )
        if (!directory.exists()) directory.mkdirs()
        val safe = sanitizeTransferName(name)
        var target = File(directory, safe)
        var suffix = 1
        while (target.exists()) {
            val dot = safe.lastIndexOf('.')
            val base = if (dot > 0) safe.substring(0, dot) else safe
            val ext = if (dot > 0) safe.substring(dot) else ""
            target = File(directory, "$base ($suffix)$ext")
            suffix++
        }
        return File.createTempFile("8d-incoming-", ".part", directory) to target
    }

    private fun finishDownload(temp: File, target: File) {
        if (temp.renameTo(target)) return
        temp.copyTo(target, overwrite = true)
        temp.delete()
    }

    private fun received(incoming: IncomingTransfer, bytes: Long, startedAt: Long) {
        record(TransferDirection.RECEIVE, incoming.name, bytes, startedAt)
        status(AppLanguage.text(context, "transfer.received").format(incoming.name, bytes.toString()))
        val notify = { main.post { onLibraryChanged?.invoke() } }
        val file = incoming.file
        if (file != null) {
            MediaScannerConnection.scanFile(
                context,
                arrayOf(file.absolutePath),
                arrayOf(incoming.mime)
            ) { _, _ -> notify() }
        } else {
            notify()
        }
    }

    private fun record(direction: TransferDirection, name: String, bytes: Long, startedAt: Long) {
        val durationMs = ((System.nanoTime() - startedAt) / 1_000_000L).coerceAtLeast(1L)
        val speed = (bytes * 1000L / durationMs).coerceAtLeast(0L)
        val record = TransferRecord(direction, name, bytes, durationMs, speed)
        main.post { onRecord?.invoke(record) }
    }

    private fun status(message: String) = main.post { onStatus?.invoke(message) }

    private fun emitProgress(value: TransferProgress?, force: Boolean = false) {
        val now = System.nanoTime()
        synchronized(progressLock) {
            if (!force && now - lastProgressAt < 80_000_000L) return
            lastProgressAt = now
        }
        main.post { onProgress?.invoke(value) }
    }

    private fun transferError(error: Any?) {
        val throwable = error as? Throwable
        val detail = throwable?.message ?: error.toString()
        Log.e(TRANSFER_TAG, detail, throwable)
        status(AppLanguage.text(context, "transfer.error").format(detail))
    }

    @SuppressLint("MissingPermission")
    private fun deviceName(device: BluetoothDevice): String =
        if (hasBluetoothPermission()) device.name ?: device.address else device.address

    @SuppressLint("MissingPermission")
    private fun deviceName(adapter: BluetoothAdapter): String =
        if (hasBluetoothPermission()) adapter.name ?: localAddress() else localAddress()
}

private class OutgoingPart(
    val name: String,
    val mime: String,
    val length: Long,
    private val temp: File? = null,
    private val opener: () -> InputStream
) {
    fun open(): InputStream = opener()
    fun cleanup() {
        temp?.delete()
    }
}

private class IncomingTransfer(
    val name: String,
    val mime: String,
    private val openOutput: () -> OutputStream,
    private val complete: () -> Unit,
    private val discard: () -> Unit,
    val file: File? = null,
    val mediaUri: Uri? = null
) {
    fun open(): OutputStream = openOutput()
    fun commit() = complete()
    fun abort() = discard()
}

private fun normalizeUploadUrl(address: String): String? {
    var value = address.trim()
    if (value.isBlank()) return null
    if (!value.startsWith("http://", ignoreCase = true) && !value.startsWith("https://", ignoreCase = true)) {
        value = "http://$value"
    }
    val uri = runCatching { Uri.parse(value) }.getOrNull() ?: return null
    if (uri.host.isNullOrBlank()) return null
    val withPort = if (uri.port == -1) "$value:$PORT" else value
    return if (withPort.endsWith("/upload")) withPort.trimEnd('/') else withPort.trimEnd('/') + "/upload"
}

private fun uploadUrl(address: String): String =
    normalizeUploadUrl(address) ?: throw IOException("invalid address")

private fun uploadUrl(target: TransferTarget): String = uploadUrl(target.address)

internal fun normalizeShareUrl(address: String): String? {
    var value = address.trim()
    if (value.isBlank()) return null
    if (!value.startsWith("http://", ignoreCase = true) && !value.startsWith("https://", ignoreCase = true)) {
        value = "http://$value"
    }
    val uri = runCatching { java.net.URI(value) }.getOrNull() ?: return null
    val host = uri.host?.takeIf { it.isNotBlank() } ?: return null
    val scheme = uri.scheme?.takeIf { it == "https" || it == "http" } ?: "http"
    val port = if (uri.port == -1) PORT else uri.port
    return "$scheme://$host:$port/share"
}

private fun mimeForName(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
    "mp3" -> "audio/mpeg"
    "m4a", "aac", "mp4" -> "audio/mp4"
    "wav" -> "audio/wav"
    "flac" -> "audio/flac"
    "ogg", "opus" -> "audio/ogg"
    "amr" -> "audio/amr"
    "jpg", "jpeg" -> "image/jpeg"
    "png" -> "image/png"
    "gif" -> "image/gif"
    "pdf" -> "application/pdf"
    "txt" -> "text/plain"
    else -> "application/octet-stream"
}

private fun isAudioExtension(name: String): Boolean =
    name.substringAfterLast('.', "").lowercase() in
        setOf("mp3", "m4a", "aac", "wav", "flac", "ogg", "opus", "amr", "3gp", "mp2")

private fun boundaryOf(contentType: String?): String? {
    val match = Regex("boundary=([^;\\r\\n]+)", setOf(RegexOption.IGNORE_CASE)).find(contentType ?: return null)
        ?: return null
    return match.groupValues.getOrNull(1)?.trim()?.trim('"')?.takeIf { it.isNotBlank() }
}

private data class RequestHead(
    val method: String,
    val path: String,
    val headers: Map<String, String>
)

private fun readRequestHead(input: InputStream): RequestHead {
    val requestLine = readHttpLine(input) ?: throw IOException("empty request")
    val parts = requestLine.split(' ', limit = 3)
    if (parts.size < 2) throw IOException("invalid request line")
    val method = parts[0]
    val path = parts[1]
    val headers = mutableMapOf<String, String>()
    repeat(128) {
        val line = readHttpLine(input) ?: throw IOException("unexpected end of headers")
        if (line.isEmpty()) return RequestHead(method, path, headers)
        val colon = line.indexOf(':')
        if (colon > 0) headers[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
    }
    throw IOException("too many headers")
}

private fun readHttpLine(input: InputStream): String? {
    val buffer = ByteArrayOutputStream()
    while (true) {
        val value = input.read()
        if (value < 0) return if (buffer.size() == 0) null else buffer.toString("UTF-8").trimEnd('\r')
        if (value == '\n'.code) return buffer.toString("UTF-8").trimEnd('\r')
        if (buffer.size() >= 16 * 1024) throw IOException("header line too long")
        buffer.write(value)
    }
}

internal class MultipartUploadReader(
    source: InputStream,
    private val limit: Long,
    boundary: String
) {
    private val startMarker = "--$boundary"
    private val delimiter = "\r\n--$boundary".toByteArray(Charsets.ISO_8859_1)
    private val delimiterFailure = IntArray(delimiter.size).also { failure ->
        var matched = 0
        for (index in 1 until delimiter.size) {
            while (matched > 0 && delimiter[index] != delimiter[matched]) matched = failure[matched - 1]
            if (delimiter[index] == delimiter[matched]) matched++
            failure[index] = matched
        }
    }
    private val input = if (source is PushbackInputStream) source
    else PushbackInputStream(source, COPY_BUFFER + delimiter.size)
    private var consumed = 0L
    private var started = false
    private var finished = false
    private var suffix = Suffix.NONE
    val consumedBytes: Long get() = consumed

    private enum class Suffix { NONE, CRLF, DASH }

    fun nextPart(): Part? {
        if (finished) return null
        if (!started) {
            while (true) {
                val line = readLine() ?: return null
                if (line == startMarker) break
                if (line == "$startMarker--") {
                    finished = true
                    return null
                }
            }
            started = true
        } else {
            when (suffix) {
                Suffix.DASH -> {
                    finished = true
                    return null
                }
                Suffix.CRLF -> Unit
                Suffix.NONE -> throw IOException("multipart state error")
            }
        }
        val headers = mutableMapOf<String, String>()
        while (true) {
            val line = readLine() ?: throw IOException("unexpected end of multipart headers")
            if (line.isEmpty()) break
            val colon = line.indexOf(':')
            if (colon > 0) headers[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
        }
        return Part(
            fileNameOf(headers["content-disposition"]),
            headers["content-type"]?.substringBefore(';')?.trim()
        )
    }

    inner class Part(val fileName: String, val contentType: String?) {
        fun writeTo(output: OutputStream, onProgress: (Long) -> Unit = {}): Long {
            var written = 0L
            var pending = ByteArray(0)
            val chunk = ByteArray(COPY_BUFFER)
            while (true) {
                val read = readBodyChunk(chunk)
                if (read < 0) throw IOException("unexpected end of multipart body")
                val data = if (pending.isEmpty()) chunk.copyOf(read)
                else ByteArray(pending.size + read).also {
                    System.arraycopy(pending, 0, it, 0, pending.size)
                    System.arraycopy(chunk, 0, it, pending.size, read)
                }
                val index = indexOfDelimiter(data)
                if (index >= 0) {
                    if (index > 0) {
                        output.write(data, 0, index)
                        written += index
                        onProgress(written)
                    }
                    val trailingStart = index + delimiter.size
                    val trailing = data.size - trailingStart
                    if (trailing > 0) {
                        input.unread(data, trailingStart, trailing)
                        consumed -= trailing
                    }
                    break
                }
                val keep = minOf(delimiter.size - 1, data.size)
                val writeLength = data.size - keep
                if (writeLength > 0) {
                    output.write(data, 0, writeLength)
                    written += writeLength
                    onProgress(written)
                }
                pending = data.copyOfRange(writeLength, data.size)
            }
            val first = readBodyByte()
            val second = readBodyByte()
            suffix = when {
                first == '-'.code && second == '-'.code -> Suffix.DASH
                first == '\r'.code && second == '\n'.code -> Suffix.CRLF
                else -> throw IOException("invalid multipart delimiter")
            }
            return written
        }
    }

    private fun indexOfDelimiter(data: ByteArray): Int {
        var matched = 0
        for (index in data.indices) {
            while (matched > 0 && data[index] != delimiter[matched]) {
                matched = delimiterFailure[matched - 1]
            }
            if (data[index] == delimiter[matched]) matched++
            if (matched == delimiter.size) return index - delimiter.size + 1
        }
        return -1
    }

    private fun readLine(): String? {
        val buffer = ByteArrayOutputStream()
        while (true) {
            val value = readBodyByte()
            if (value < 0) return if (buffer.size() == 0) null else buffer.toString("UTF-8").trimEnd('\r')
            if (value == '\n'.code) return buffer.toString("UTF-8").trimEnd('\r')
            if (buffer.size() >= 16 * 1024) throw IOException("multipart line too long")
            buffer.write(value)
        }
    }

    private fun readBodyByte(): Int {
        if (consumed >= limit) return -1
        val value = input.read()
        if (value >= 0) consumed++
        return value
    }

    private fun readBodyChunk(buffer: ByteArray): Int {
        val remaining = limit - consumed
        if (remaining <= 0) return -1
        val read = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
        if (read > 0) consumed += read
        return read
    }
}

private fun fileNameOf(disposition: String?): String {
    if (disposition.isNullOrBlank()) return "transfer-${System.currentTimeMillis()}"
    val extended = Regex("filename\\*=([^;]+)", RegexOption.IGNORE_CASE).find(disposition)?.groupValues?.get(1)
    if (extended != null) {
        val value = extended.trim().trim('"')
        val marker = value.indexOf("''")
        if (marker >= 0) {
            val charset = value.substring(0, marker).ifBlank { "UTF-8" }
            val encoded = value.substring(marker + 2)
            return runCatching {
                java.net.URLDecoder.decode(encoded, charset)
            }.getOrDefault(encoded)
        }
    }
    val quoted = Regex("filename=\"([^\"]*)\"", RegexOption.IGNORE_CASE).find(disposition)?.groupValues?.get(1)
    if (quoted != null) return quoted.replace("\\\"", "\"")
    val bare = Regex("filename=([^;\\s]+)", RegexOption.IGNORE_CASE).find(disposition)?.groupValues?.get(1)
    return bare?.trim()?.trim('"') ?: "transfer-${System.currentTimeMillis()}"
}

internal fun sanitizeTransferName(name: String): String =
    name.substringAfterLast('/').substringAfter('\\')
        .replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_")
        .trim()
        .take(160)
        .ifBlank { "transfer.bin" }

private fun respond(client: Socket, code: Int, body: String, contentType: String = "text/plain; charset=utf-8") {
    val payload = body.toByteArray(Charsets.UTF_8)
    val reason = when (code) {
        200 -> "OK"
        404 -> "Not Found"
        405 -> "Method Not Allowed"
        else -> "Internal Server Error"
    }
    val head = buildString {
        append("HTTP/1.1 $code $reason\r\n")
        append("Content-Type: $contentType\r\n")
        append("Content-Length: ${payload.size}\r\n")
        append("Connection: close\r\n\r\n")
    }
    BufferedOutputStream(client.getOutputStream()).use { output ->
        output.write(head.toByteArray(Charsets.ISO_8859_1))
        output.write(payload)
        output.flush()
    }
}

private fun displayName(context: Context, uri: Uri): String {
    val projection = arrayOf(MediaStore.MediaColumns.DISPLAY_NAME)
    return context.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) {
            val index = cursor.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
            if (index >= 0) cursor.getString(index) else null
        } else null
    }?.takeIf { it.isNotBlank() } ?: uri.lastPathSegment?.takeIf { it.isNotBlank() } ?: "file-${System.currentTimeMillis()}"
}

private object Network {
    fun isLocalAddress(value: String): Boolean = localAddresses().contains(value)

    fun localAddresses(): Set<String> =
        java.net.NetworkInterface.getNetworkInterfaces().toList()
            .filter { runCatching { it.isUp && !it.isLoopback }.getOrDefault(false) }
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<java.net.Inet4Address>()
            .mapNotNull { it.hostAddress }
            .toSet()

    fun localIp(): InetAddress? {
        val candidates = java.net.NetworkInterface.getNetworkInterfaces().toList()
            .filter { runCatching { it.isUp && !it.isLoopback }.getOrDefault(false) }
            .flatMap { network ->
                network.inetAddresses.toList()
                    .filterIsInstance<java.net.Inet4Address>()
                    .filterNot { it.isLoopbackAddress || it.isLinkLocalAddress }
                    .map { address -> interfaceScore(network.name, address) to address }
            }
        return candidates.minByOrNull { it.first }?.second
    }

    private fun interfaceScore(name: String, address: InetAddress): Int {
        val kind = when {
            name.startsWith("wlan") -> 0
            name.startsWith("ap") || name.startsWith("softap") || name.startsWith("swlan") -> 1
            name.startsWith("eth") || name.startsWith("rndis") || name.startsWith("usb") -> 2
            name.startsWith("rmnet") || name.startsWith("ccmni") || name.startsWith("wwan") ||
                name.startsWith("pdp") -> 20
            else -> 8
        }
        return kind + if (address.isSiteLocalAddress) 0 else 10
    }
}
