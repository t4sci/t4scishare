package com.example.openshare

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

data class ClientStat(
    val ip: String,
    val bytes: AtomicLong = AtomicLong(0L),
    @Volatile var lastSeenMs: Long = System.currentTimeMillis()
)

object ProxyStats {
    val isRunning = AtomicBoolean(false)
    val totalBytes = AtomicLong(0L)
    val clients = ConcurrentHashMap<String, ClientStat>()
    @Volatile var listeners: MutableSet<() -> Unit> = ConcurrentHashMap.newKeySet()

    fun recordBytes(ip: String, count: Long) {
        if (count <= 0L) return
        totalBytes.addAndGet(count)
        val stat = clients.computeIfAbsent(ip) { ClientStat(it) }
        stat.bytes.addAndGet(count)
        stat.lastSeenMs = System.currentTimeMillis()
        notifyListeners()
    }

    fun reset() {
        totalBytes.set(0L)
        clients.clear()
        notifyListeners()
    }

    fun notifyListeners() {
        listeners.forEach { runCatching { it() } }
    }
}

class ProxyService : Service() {

    companion object {
        const val ACTION_START = "com.example.openshare.START"
        const val ACTION_STOP = "com.example.openshare.STOP"
        const val PORT = 8282
        private const val CHANNEL_ID = "t4scishare_proxy_channel"
        private const val NOTIF_ID = 1082
    }

    private var serverSocket: ServerSocket? = null
    private val pool = Executors.newCachedThreadPool()
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopProxyServer()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            else -> {
                startForeground(NOTIF_ID, buildNotification("8282 portunda çalışıyor"))
                acquireWakeLock()
                startProxyServer()
                return START_STICKY
            }
        }
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "t4scishare::ProxyWakeLock").apply {
            setReferenceCounted(false)
            acquire()
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        wakeLock = null
    }

    private fun startProxyServer() {
        if (ProxyStats.isRunning.getAndSet(true)) return

        pool.execute {
            try {
                val server = ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress("0.0.0.0", PORT))
                }
                serverSocket = server
                ProxyStats.notifyListeners()

                while (ProxyStats.isRunning.get()) {
                    val client = try {
                        server.accept()
                    } catch (_: Exception) {
                        break
                    }
                    pool.execute { handleClient(client) }
                }
            } catch (_: Exception) {
            } finally {
                ProxyStats.isRunning.set(false)
                ProxyStats.notifyListeners()
            }
        }
    }

    private fun stopProxyServer() {
        ProxyStats.isRunning.set(false)
        runCatching { serverSocket?.close() }
        serverSocket = null
        releaseWakeLock()
        ProxyStats.notifyListeners()
    }

    private fun handleClient(client: Socket) {
        val clientIp = client.inetAddress?.hostAddress ?: "bilinmeyen"
        client.use {
            val clientIn = BufferedInputStream(client.getInputStream())
            val clientOut = BufferedOutputStream(client.getOutputStream())

            val headerBytes = readHttpHeader(clientIn)
            if (headerBytes.isEmpty()) return
            val headerText = String(headerBytes, Charsets.ISO_8859_1)
            val firstLine = headerText.lineSequence().firstOrNull() ?: return
            val parts = firstLine.split(" ")
            if (parts.size < 2) return

            val method = parts[0].uppercase()
            val target = parts[1]

            if (method == "CONNECT") {
                val (host, port) = parseHostPort(target, 443)
                Socket().use { remote ->
                    remote.connect(InetSocketAddress(host, port), 10_000)
                    val resp = "HTTP/1.1 200 Connection Established\r\n\r\n".toByteArray(Charsets.ISO_8859_1)
                    clientOut.write(resp)
                    clientOut.flush()

                    val remoteIn = BufferedInputStream(remote.getInputStream())
                    val remoteOut = BufferedOutputStream(remote.getOutputStream())

                    val t1 = pool.submit { pipe(clientIn, remoteOut, clientIp) }
                    val t2 = pool.submit { pipe(remoteIn, clientOut, clientIp) }
                    runCatching { t1.get() }
                    runCatching { t2.get() }
                }
            } else {
                val uri = target.removePrefix("http://").removePrefix("https://")
                val slashIdx = uri.indexOf('/')
                val hostPart = if (slashIdx >= 0) uri.substring(0, slashIdx) else uri
                val path = if (slashIdx >= 0) uri.substring(slashIdx) else "/"
                val (host, port) = parseHostPort(hostPart, 80)

                Socket().use { remote ->
                    remote.connect(InetSocketAddress(host, port), 10_000)
                    val remoteOut = BufferedOutputStream(remote.getOutputStream())
                    val remoteIn = BufferedInputStream(remote.getInputStream())

                    val rewrittenFirstLine = "$method $path ${parts.getOrElse(2) { "HTTP/1.1" }}"
                    val lines = headerText.split("\r\n").toMutableList()
                    if (lines.isNotEmpty()) lines[0] = rewrittenFirstLine
                    val forwardedHeader = (lines.joinToString("\r\n") + "\r\n\r\n")
                        .toByteArray(Charsets.ISO_8859_1)

                    remoteOut.write(forwardedHeader)
                    remoteOut.flush()
                    ProxyStats.recordBytes(clientIp, forwardedHeader.size.toLong())

                    val t1 = pool.submit { pipe(clientIn, remoteOut, clientIp) }
                    val t2 = pool.submit { pipe(remoteIn, clientOut, clientIp) }
                    runCatching { t1.get() }
                    runCatching { t2.get() }
                }
            }
        }
    }

    private fun pipe(input: InputStream, output: OutputStream, clientIp: String) {
        val buffer = ByteArray(16 * 1024)
        try {
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                output.write(buffer, 0, read)
                output.flush()
                ProxyStats.recordBytes(clientIp, read.toLong())
            }
        } catch (_: Exception) {
        }
    }

    private fun readHttpHeader(input: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        var matched = 0
        while (out.size() < 32 * 1024) {
            val b = try {
                input.read()
            } catch (_: Exception) {
                -1
            }
            if (b == -1) break
            out.write(b)
            matched = when {
                matched == 0 && b == '\r'.code -> 1
                matched == 1 && b == '\n'.code -> 2
                matched == 2 && b == '\r'.code -> 3
                matched == 3 && b == '\n'.code -> 4
                else -> if (b == '\r'.code) 1 else 0
            }
            if (matched == 4) break
        }
        return out.toByteArray()
    }

    private fun parseHostPort(value: String, defaultPort: Int): Pair<String, Int> {
        val clean = value.substringBefore("/")
        val colon = clean.lastIndexOf(':')
        return if (colon > 0) {
            val h = clean.substring(0, colon)
            val p = clean.substring(colon + 1).toIntOrNull() ?: defaultPort
            h to p
        } else {
            clean to defaultPort
        }
    }

    private fun buildNotification(text: String): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("t4scishare Proxy")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_sys_upload_done)
            .setOngoing(true)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "t4scishare Arka Plan Proxy",
                NotificationManager.IMPORTANCE_LOW
            )
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(channel)
        }
    }

    override fun onDestroy() {
        stopProxyServer()
        pool.shutdownNow()
        super.onDestroy()
    }
}
