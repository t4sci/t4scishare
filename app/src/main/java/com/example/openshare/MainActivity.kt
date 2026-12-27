package com.example.openshare

import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import kotlin.concurrent.thread

class MainActivity : AppCompatActivity() {

    private val port = 8282
    private var serverSocket: ServerSocket? = null
    private var isRunning = false
    private val pool = Executors.newCachedThreadPool()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val statusText = TextView(this).apply {
            textSize = 18f
            setPadding(48, 96, 48, 48)
            text = "Durum: Kapalı\nIP: ${getLocalIp()}\nPort: $port"
        }

        val toggleBtn = Button(this).apply {
            text = "Proxy Başlat"
            setOnClickListener {
                if (!isRunning) {
                    startProxy(statusText, this)
                } else {
                    stopProxy(statusText, this)
                }
            }
        }

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 48, 48, 48)
            addView(statusText)
            addView(toggleBtn)
        }

        setContentView(layout)
    }

    private fun startProxy(statusText: TextView, btn: Button) {
        isRunning = true
        btn.text = "Proxy Durdur"
        statusText.text = "Durum: Çalışıyor\nIP: ${getLocalIp()}\nPort: $port"

        thread(start = true) {
            try {
                serverSocket = ServerSocket(port)
                while (isRunning) {
                    val client = serverSocket?.accept() ?: break
                    pool.execute { handleClient(client) }
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun stopProxy(statusText: TextView, btn: Button) {
        isRunning = false
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
        serverSocket = null
        runOnUiThread {
            btn.text = "Proxy Başlat"
            statusText.text = "Durum: Kapalı\nIP: ${getLocalIp()}\nPort: $port"
        }
    }

    private fun handleClient(client: Socket) {
        client.use { inSocket ->
            val input = BufferedInputStream(inSocket.getInputStream())
            val out = BufferedOutputStream(inSocket.getOutputStream())

            val requestLine = readLine(input) ?: return
            val parts = requestLine.split(" ")
            if (parts.size < 2) return

            val method = parts[0]
            val target = parts[1]

            while (true) {
                val line = readLine(input) ?: return
                if (line.isEmpty()) break
            }

            if (method == "CONNECT") {
                val (host, targetPort) = parseHostPort(target, 443)
                Socket(host, targetPort).use { remote ->
                    out.write("HTTP/1.1 200 Connection Established\r\n\r\n".toByteArray())
                    out.flush()

                    val t1 = thread(start = true) { pipe(input, remote.getOutputStream()) }
                    val t2 = thread(start = true) { pipe(remote.getInputStream(), out) }
                    t1.join()
                    t2.join()
                }
            }
        }
    }

    private fun pipe(src: InputStream, dst: OutputStream) {
        val buffer = ByteArray(8192)
        try {
            while (true) {
                val n = src.read(buffer)
                if (n <= 0) break
                dst.write(buffer, 0, n)
                dst.flush()
            }
        } catch (_: Exception) {
        }
    }

    private fun readLine(input: InputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val b = input.read()
            if (b == -1) return if (sb.isEmpty()) null else sb.toString()
            if (b == '\n'.code) break
            if (b != '\r'.code) sb.append(b.toChar())
        }
        return sb.toString()
    }

    private fun parseHostPort(target: String, defaultPort: Int): Pair<String, Int> {
        val idx = target.lastIndexOf(':')
        return if (idx > 0) {
            val h = target.substring(0, idx)
            val p = target.substring(idx + 1).toIntOrNull() ?: defaultPort
            h to p
        } else {
            target to defaultPort
        }
    }

    private fun getLocalIp(): String {
        return try {
            NetworkInterface.getNetworkInterfaces().toList()
                .flatMap { it.inetAddresses.toList() }
                .firstOrNull { !it.isLoopbackAddress && it is InetAddress && it.hostAddress?.contains(':') == false }
                ?.hostAddress ?: "Bilinmiyor"
        } catch (_: Exception) {
            "Bilinmiyor"
        }
    }

    override fun onDestroy() {
        stopProxy(TextView(this), Button(this))
        pool.shutdownNow()
        super.onDestroy()
    }
}
