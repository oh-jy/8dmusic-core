package j5i.spatial8d.feature.transfer

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.pm.PackageManager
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
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

private const val SERVICE_TYPE = "_8dtransfer._tcp"
private const val SERVICE_NAME = "8DTransfer"
private const val PORT = 17831
private const val TRANSFER_TAG = "8DTransfer"
private val SPP_UUID = UUID.fromString("8ce255c0-8a55-4ac0-bb13-8a1234cd9ef1")

internal data class TransferTarget(val name: String, val address: String, val bluetooth: Boolean = false)

internal class TransferEngine(private val context: Context) {
    private val main = android.os.Handler(context.mainLooper)
    private val nsdManager = context.getSystemService(Context.NSD_SERVICE) as NsdManager
    private var registration: NsdManager.RegistrationListener? = null
    private var discovery: NsdManager.DiscoveryListener? = null
    private var server: ServerSocket? = null
    private var bluetoothServer: BluetoothServerSocket? = null
    private var running = false
    private val discovered = linkedMapOf<String, TransferTarget>()
    var onStatus: ((String) -> Unit)? = null
    var onDiscovered: ((List<TransferTarget>) -> Unit)? = null

    fun localAddress(): String = Network.localIp()?.hostAddress ?: "127.0.0.1"
    fun receiveUrl(): String = "http://${localAddress()}:$PORT/upload"

    fun hasBluetoothPermission(): Boolean {
        if (Build.VERSION.SDK_INT < 31) return true
        return ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) ==
            PackageManager.PERMISSION_GRANTED
    }

    fun startReceiver() {
        if (running) return
        running = true
        thread(name = "8d-transfer-http") {
            try {
                val socket = ServerSocket(PORT)
                server = socket
                status(AppLanguage.text(context, "transfer.receive.start").format(receiveUrl()))
                while (running) {
                    val client = try { socket.accept() } catch (error: IOException) { if (running) continue else break }
                    thread(name = "8d-transfer-upload") { handleUpload(client) }
                }
            } catch (error: Exception) {
                transferError(error)
            } finally {
                server = null
            }
        }
        registerNsd()
    }

    fun stopReceiver() {
        running = false
        runCatching { server?.close() }
        server = null
        unregisterNsd()
        stopDiscovery()
        stopBluetoothReceiver()
    }

    fun addManualAddress(address: String): TransferTarget? {
        val normalized = address.trim().trimEnd('/')
        if (normalized.isBlank()) return null
        val target = TransferTarget("手动输入", normalized)
        discovered[normalized] = target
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
                        discovered[address] = TransferTarget(resolved.serviceName, address)
                        main.post { onDiscovered?.invoke(listOf(discovered.getValue(address))) }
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

    fun bluetoothDevices(): List<TransferTarget> {
        if (!hasBluetoothPermission()) return emptyList()
        val manager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager ?: return emptyList()
        val adapter = manager.adapter ?: return emptyList()
        return adapter.bondedDevices.map { TransferTarget(deviceName(it), it.address, true) }
    }

    fun sendHttp(target: TransferTarget, uris: List<Uri>) {
        val client = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .writeTimeout(5, TimeUnit.MINUTES)
            .build()
        val parts = uris.mapNotNull { multipartPart(context, uri = it) }
        if (parts.isEmpty()) throw IOException(AppLanguage.text(context, "transfer.no_files"))
        val body = MultipartBody.Builder().setType(MultipartBody.FORM).apply {
            parts.forEach { addFormDataPart("files", it.first, it.second) }
        }.build()
        val url = if (target.address.startsWith("http")) target.address.trimEnd('/') + "/upload"
            else "http://${target.address}:$PORT/upload"
        val response = client.newCall(Request.Builder().url(url).post(body).build()).execute()
        response.use { if (!it.isSuccessful) throw IOException("HTTP ${it.code}") }
    }

    fun sendBluetooth(target: TransferTarget, uris: List<Uri>) {
        if (!hasBluetoothPermission()) throw SecurityException(AppLanguage.text(context, "transfer.permission.needed"))
        val adapter = (context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
        val device = adapter?.getRemoteDevice(target.address) ?: throw IOException("Bluetooth unavailable")
        val socket = device.createRfcommSocketToServiceRecord(SPP_UUID)
        adapter.cancelDiscovery()
        socket.connect()
        try {
            DataOutputStream(BufferedOutputStream(socket.outputStream)).use { output ->
                output.writeInt(uris.size)
                for (uri in uris) {
                    val name = displayName(context, uri)
                    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: throw IOException(name)
                    output.writeUTF(name)
                    output.writeLong(bytes.size.toLong())
                    output.write(bytes)
                    output.flush()
                }
            }
        } finally {
            socket.close()
        }
    }

    @SuppressLint("MissingPermission")
    fun startBluetoothReceiver() {
        if (!hasBluetoothPermission()) {
            status(AppLanguage.text(context, "transfer.permission.needed"))
            return
        }
        val adapter = (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter ?: return
        thread(name = "8d-transfer-spp") {
            try {
                val server = adapter.listenUsingRfcommWithServiceRecord(SERVICE_NAME, SPP_UUID)
                bluetoothServer = server
                status(AppLanguage.text(context, "transfer.receive.start").format(deviceName(adapter)))
                while (running) {
                    val socket = server.accept() ?: break
                    thread(name = "8d-transfer-spp-client") { receiveBluetooth(socket) }
                }
            } catch (error: Exception) {
                transferError(error)
            } finally {
                bluetoothServer = null
            }
        }
    }

    fun stopBluetoothReceiver() = runCatching { bluetoothServer?.close() }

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
            client.soTimeout = 300_000
            val input = BufferedInputStream(client.getInputStream())
            val boundary = requestBoundary(input) ?: throw IOException("missing boundary")
            while (true) {
                val part = readPart(input, boundary) ?: break
                val file = saveDownload(part.first, part.second)
                status(AppLanguage.text(context, "transfer.received").format(file.name, part.second.size.toLong()))
            }
            val output = DataOutputStream(client.getOutputStream())
            output.writeBytes("HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\nOK")
            output.flush()
        } catch (error: Exception) {
            transferError(error)
            runCatching {
                val output = DataOutputStream(client.getOutputStream())
                output.writeBytes("HTTP/1.1 500 Internal Server Error\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
                output.flush()
            }
        } finally {
            runCatching { client.close() }
        }
    }

    private fun receiveBluetooth(socket: BluetoothSocket) {
        try {
            DataInputStream(BufferedInputStream(socket.inputStream)).use { input ->
                val count = input.readInt()
                repeat(count) {
                    val name = input.readUTF()
                    val size = input.readLong()
                    if (size < 0 || size > 2L * 1024 * 1024 * 1024) throw IOException("invalid size")
                    val bytes = ByteArray(size.toInt())
                    input.readFully(bytes)
                    val file = saveDownload(name, bytes)
                    status(AppLanguage.text(context, "transfer.received").format(file.name, size))
                }
            }
        } catch (error: Exception) {
            transferError(error)
        } finally {
            runCatching { socket.close() }
        }
    }

    private fun registerNsd() {
        val info = NsdServiceInfo().apply {
            serviceName = SERVICE_NAME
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

    private fun unregisterNsd() = registration?.let { runCatching { nsdManager.unregisterService(it) } }
        .also { registration = null }

    private fun stopDiscovery() = discovery?.let { runCatching { nsdManager.stopServiceDiscovery(it) } }
        .also { discovery = null }

    private fun status(message: String) = main.post { onStatus?.invoke(message) }

    private fun transferError(error: Any?) {
        val message = error as? Throwable
        val detail = message?.message ?: error.toString()
        Log.e(TRANSFER_TAG, detail, message)
        status(AppLanguage.text(context, "transfer.error").format(detail))
    }

    @SuppressLint("MissingPermission")
    private fun deviceName(device: BluetoothDevice): String =
        if (hasBluetoothPermission()) device.name ?: device.address else device.address

    @SuppressLint("MissingPermission")
    private fun deviceName(adapter: BluetoothAdapter): String =
        if (hasBluetoothPermission()) adapter.name ?: localAddress() else localAddress()
}

private object Network {
    fun localIp(): InetAddress? = java.net.NetworkInterface.getNetworkInterfaces().toList().asSequence()
        .flatMap { it.inetAddresses.asSequence() }
        .firstOrNull { !it.isLoopbackAddress && it is java.net.Inet4Address && !it.isLinkLocalAddress }
}

private fun multipartPart(context: Context, uri: Uri): Pair<String, okhttp3.RequestBody>? {
    val name = displayName(context, uri)
    val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
    return name to bytes.toRequestBody(mime.toMediaType())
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

private fun requestBoundary(input: BufferedInputStream): String? {
    val header = StringBuilder()
    while (header.length < 8192) {
        val value = input.read()
        if (value < 0) return null
        header.append(value.toChar())
        if (header.endsWith("\r\n\r\n")) break
    }
    val match = Regex("boundary=([^;\\r\\n]+)", setOf(RegexOption.IGNORE_CASE)).find(header.toString())
        ?: return null
    return match.groupValues.getOrNull(1)?.trim('"')
}

private fun readPart(input: BufferedInputStream, boundary: String): Pair<String, ByteArray>? {
    val marker = "--$boundary".toByteArray()
    var matched = 0
    while (matched < marker.size) {
        val value = input.read()
        if (value < 0) return null
        if (value.toByte() == marker[matched]) matched++ else matched = if (value.toByte() == marker[0]) 1 else 0
    }
    val trailing = input.read(); input.read()
    if (trailing == '-'.code) return null
    val header = StringBuilder()
    while (!header.endsWith("\r\n\r\n")) {
        val value = input.read()
        if (value < 0) return null
        header.append(value.toChar())
    }
    val name = Regex("filename=\"([^\"]+)\"").find(header.toString())?.groupValues?.get(1)
        ?: "transfer-${System.currentTimeMillis()}"
    val end = ("\r\n--$boundary").toByteArray()
    val buffer = java.io.ByteArrayOutputStream()
    val window = ByteArray(end.size)
    var filled = 0
    while (true) {
        val value = input.read()
        if (value < 0) break
        if (filled < end.size) {
            window[filled++] = value.toByte()
            if (filled == end.size && window.contentEquals(end)) break
        } else {
            buffer.write(window[0].toInt())
            System.arraycopy(window, 1, window, 0, end.size - 1)
            window[end.size - 1] = value.toByte()
            if (window.contentEquals(end)) break
        }
    }
    if (filled < end.size) buffer.write(window, 0, filled)
    return sanitizeName(name) to buffer.toByteArray()
}

private fun saveDownload(name: String, bytes: ByteArray): File {
    val directory = File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS), "8DTransfer")
    if (!directory.exists()) directory.mkdirs()
    var target = File(directory, sanitizeName(name))
    var suffix = 1
    while (target.exists()) {
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        target = File(directory, "$base ($suffix)$ext")
        suffix++
    }
    FileOutputStream(target).use { it.write(bytes) }
    return target
}

private fun sanitizeName(name: String) = name.substringAfterLast('/').substringAfter('\\')
    .replace(Regex("[^A-Za-z0-9._() -]"), "_").take(160).ifBlank { "transfer.bin" }
