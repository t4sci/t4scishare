package com.example.openshare

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private val port = ProxyService.PORT
    private val handler = Handler(Looper.getMainLooper())

    private lateinit var statusDot: View
    private lateinit var statusText: TextView
    private lateinit var statusSubText: TextView
    private lateinit var ipValueText: TextView
    private lateinit var totalTrafficText: TextView
    private lateinit var clientsContainer: LinearLayout
    private lateinit var clientsFooterText: TextView
    private lateinit var toggleButton: Button

    private val refreshRunnable = object : Runnable {
        override fun run() {
            renderStats()
            handler.postDelayed(this, 1000L)
        }
    }

    private val notifPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {
            startProxyService()
        }

    private val onStatsChanged: () -> Unit = {
        runOnUiThread { renderStats() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        renderStats()
    }

    override fun onStart() {
        super.onStart()
        ProxyStats.listeners.add(onStatsChanged)
        handler.post(refreshRunnable)
    }

    override fun onStop() {
        ProxyStats.listeners.remove(onStatsChanged)
        handler.removeCallbacks(refreshRunnable)
        super.onStop()
    }

    private fun buildUi() {
        val bg = Color.parseColor("#0D1117")
        val cardBg = Color.parseColor("#161B22")
        val borderColor = Color.parseColor("#30363D")
        val textPrimary = Color.parseColor("#E6EDF3")
        val textSecondary = Color.parseColor("#8B949E")
        val accentBlue = Color.parseColor("#2F81F7")
        val dangerRed = Color.parseColor("#DA3633")

        val root = ScrollView(this).apply {
            setBackgroundColor(bg)
            isFillViewport = true
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(20), dp(16), dp(24))
        }

        val title = TextView(this).apply {
            text = "t4scishare"
            setTextColor(textPrimary)
            textSize = 24f
            setTypeface(typeface, Typeface.BOLD)
        }
        container.addView(title)

        val subtitle = TextView(this).apply {
            text = "HTTP / HTTPS Proxy Sunucusu"
            setTextColor(textSecondary)
            textSize = 13f
            setPadding(0, dp(2), 0, dp(16))
        }
        container.addView(subtitle)

        // Durum kartı
        val statusCard = createCard(cardBg, borderColor, 14)
        val statusRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        statusDot = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(12), dp(12)).apply {
                rightMargin = dp(10)
            }
            background = roundDrawable(Color.parseColor("#8B949E"), 999f)
        }
        statusText = TextView(this).apply {
            text = "Durduruldu"
            setTextColor(textPrimary)
            textSize = 16f
            setTypeface(typeface, Typeface.BOLD)
        }
        statusRow.addView(statusDot)
        statusRow.addView(statusText)
        statusCard.addView(statusRow)

        statusSubText = TextView(this).apply {
            text = "Port: $port"
            setTextColor(textSecondary)
            textSize = 12f
            setPadding(dp(22), dp(4), 0, 0)
        }
        statusCard.addView(statusSubText)
        container.addView(addMargin(statusCard, bottom = 12))

        // IP ve kopyalama kartı
        val ipCard = createCard(cardBg, borderColor, 14)
        val ipLabel = TextView(this).apply {
            text = "Yerel IP & Proxy Adresi"
            setTextColor(textSecondary)
            textSize = 12f
        }
        ipValueText = TextView(this).apply {
            text = detectLocalIp()
            setTextColor(textPrimary)
            textSize = 15f
            setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
            setPadding(0, dp(4), 0, dp(10))
        }
        val copyButton = Button(this).apply {
            text = "IP:Port Kopyala"
            setTextColor(textPrimary)
            background = roundDrawable(Color.parseColor("#21262D"), 10f, borderColor)
            setOnClickListener { copyProxyAddress() }
        }
        ipCard.addView(ipLabel)
        ipCard.addView(ipValueText)
        ipCard.addView(copyButton)
        container.addView(addMargin(ipCard, bottom = 12))

        // Toplam trafik kartı
        val trafficCard = createCard(cardBg, borderColor, 14)
        val trafficHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val trafficLabel = TextView(this).apply {
            text = "Toplam Trafik"
            setTextColor(textSecondary)
            textSize = 12f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val resetButton = Button(this).apply {
            text = "Sıfırla"
            textSize = 12f
            setTextColor(textPrimary)
            background = roundDrawable(Color.parseColor("#21262D"), 8f, borderColor)
            setPadding(dp(12), dp(4), dp(12), dp(4))
            setOnClickListener {
                ProxyStats.reset()
                renderStats()
            }
        }
        trafficHeader.addView(trafficLabel)
        trafficHeader.addView(resetButton)
        trafficCard.addView(trafficHeader)

        totalTrafficText = TextView(this).apply {
            text = "0 B"
            setTextColor(textPrimary)
            textSize = 22f
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, dp(6), 0, 0)
        }
        trafficCard.addView(totalTrafficText)
        container.addView(addMargin(trafficCard, bottom = 12))

        // Bağlı istemciler kartı
        val clientsCard = createCard(cardBg, borderColor, 14)
        val clientsTitle = TextView(this).apply {
            text = "Bağlı İstemciler"
            setTextColor(textPrimary)
            textSize = 15f
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, 0, 0, dp(8))
        }
        clientsCard.addView(clientsTitle)

        clientsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        clientsCard.addView(clientsContainer)

        clientsFooterText = TextView(this).apply {
            text = "Henüz aktif istemci yok"
            setTextColor(textSecondary)
            textSize = 12f
            setPadding(0, dp(4), 0, 0)
        }
        clientsCard.addView(clientsFooterText)
        container.addView(addMargin(clientsCard, bottom = 16))

        // Başlat / Durdur butonu
        toggleButton = Button(this).apply {
            text = "Proxy Başlat"
            setTextColor(Color.WHITE)
            textSize = 15f
            setTypeface(typeface, Typeface.BOLD)
            background = roundDrawable(accentBlue, 12f)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            setOnClickListener {
                if (ProxyStats.isRunning.get()) {
                    stopProxyService()
                } else {
                    requestNotificationAndStart()
                }
            }
        }
        container.addView(toggleButton)

        // Hızlı not
        val hint = TextView(this).apply {
            text = "İpucu: Arka planda kesilmemesi için pil kısıtlamasını 'Kısıtlama yok' yap."
            setTextColor(textSecondary)
            textSize = 11f
            setPadding(0, dp(12), 0, 0)
        }
        container.addView(hint)

        root.addView(container)
        setContentView(root)
    }

    private fun requestNotificationAndStart() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                return
            }
        }
        startProxyService()
    }

    private fun startProxyService() {
        val intent = Intent(this, ProxyService::class.java).apply {
            action = ProxyService.ACTION_START
        }
        ContextCompat.startForegroundService(this, intent)
        handler.postDelayed({ renderStats() }, 300L)
    }

    private fun stopProxyService() {
        val intent = Intent(this, ProxyService::class.java).apply {
            action = ProxyService.ACTION_STOP
        }
        startService(intent)
        handler.postDelayed({ renderStats() }, 300L)
    }

    private fun renderStats() {
        val running = ProxyStats.isRunning.get()
        val ip = detectLocalIp()

        ipValueText.text = "$ip:$port"
        totalTrafficText.text = formatBytes(ProxyStats.totalBytes.get())

        if (running) {
            statusText.text = "Çalışıyor"
            statusSubText.text = "0.0.0.0:$port dinleniyor"
            (statusDot.background as? GradientDrawable)?.setColor(Color.parseColor("#2EA043"))
            toggleButton.text = "Proxy Durdur"
            toggleButton.background = roundDrawable(Color.parseColor("#DA3633"), 12f)
        } else {
            statusText.text = "Durduruldu"
            statusSubText.text = "Port: $port"
            (statusDot.background as? GradientDrawable)?.setColor(Color.parseColor("#8B949E"))
            toggleButton.text = "Proxy Başlat"
            toggleButton.background = roundDrawable(Color.parseColor("#2F81F7"), 12f)
        }

        clientsContainer.removeAllViews()
        val entries = ProxyStats.clients.values.sortedByDescending { it.bytes.get() }
        if (entries.isEmpty()) {
            clientsFooterText.visibility = View.VISIBLE
            clientsFooterText.text = "Henüz aktif istemci yok"
        } else {
            clientsFooterText.visibility = View.GONE
            for (stat in entries) {
                val row = TextView(this).apply {
                    text = "${stat.ip}  •  ${formatBytes(stat.bytes.get())}"
                    setTextColor(Color.parseColor("#E6EDF3"))
                    textSize = 13f
                    setTypeface(Typeface.MONOSPACE, Typeface.NORMAL)
                    setPadding(0, dp(4), 0, dp(4))
                }
                clientsContainer.addView(row)
            }
        }
    }

    private fun copyProxyAddress() {
        val addr = "${detectLocalIp()}:$port"
        val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("Proxy Adresi", addr))
        Toast.makeText(this, "Kopyalandı: $addr", Toast.LENGTH_SHORT).show()
    }

    private fun detectLocalIp(): String {
        return try {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return "127.0.0.1"
            for (intf in interfaces) {
                if (!intf.isUp || intf.isLoopback) continue
                val addrs = intf.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        return addr.hostAddress ?: "127.0.0.1"
                    }
                }
            }
            "127.0.0.1"
        } catch (_: Exception) {
            "127.0.0.1"
        }
    }

    private fun formatBytes(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024.0) return String.format(Locale.US, "%.2f MB", mb)
        val gb = mb / 1024.0
        return String.format(Locale.US, "%.2f GB", gb)
    }

    private fun createCard(bgColor: Int, strokeColor: Int, paddingDp: Int): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(paddingDp), dp(paddingDp), dp(paddingDp), dp(paddingDp))
            background = roundDrawable(bgColor, 14f, strokeColor)
        }
    }

    private fun addMargin(view: View, bottom: Int = 0): View {
        view.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            bottomMargin = dp(bottom)
        }
        return view
    }

    private fun roundDrawable(
        fillColor: Int,
        radiusDp: Float,
        strokeColor: Int? = null
    ): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusDp * resources.displayMetrics.density
            setColor(fillColor)
            if (strokeColor != null) {
                setStroke(dp(1), strokeColor)
            }
        }
    }

    private fun dp(value: Int): Int {
        return (value * resources.displayMetrics.density).toInt()
    }
}
