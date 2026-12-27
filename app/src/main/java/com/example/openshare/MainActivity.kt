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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        supportActionBar?.title = "t4scishare"

        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#0F172A"))
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(20), dp(18), dp(28))
        }
        scroll.addView(root)

        val statusCard = cardView("#1E293B")
        val statusRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        statusDot = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(12), dp(12)).apply {
                rightMargin = dp(12)
            }
            background = circleDrawable("#64748B")
        }
        val statusTexts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        statusText = TextView(this).apply {
            text = "Durum: Bekleniyor"
            setTextColor(Color.parseColor("#F8FAFC"))
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
        }
        statusSubText = TextView(this).apply {
            text = "Servis Pasif"
            setTextColor(Color.parseColor("#94A3B8"))
            textSize = 13f
        }
        statusTexts.addView(statusText)
        statusTexts.addView(statusSubText)
        statusRow.addView(statusDot)
        statusRow.addView(statusTexts)
        statusCard.addView(statusRow)
        root.addView(statusCard)

        root.addView(spacer(12))

        val ip = getLocalIpv4() ?: "192.168.49.1"
        val infoCard = cardView("#1E293B").apply {
            setOnClickListener {
                val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("t4scishare Proxy", "$ip:$port"))
                Toast.makeText(this@MainActivity, "Kopyalandı: $ip:$port", Toast.LENGTH_SHORT).show()
            }
        }
        infoCard.addView(labelView("YEREL ADRES (KOPYALAMAK İÇİN DOKUN)"))
        ipValueText = TextView(this).apply {
            text = "IP: $ip  |  Port: $port"
            setTextColor(Color.parseColor("#38BDF8"))
            textSize = 18f
            typeface = Typeface.MONOSPACE
            setPadding(0, dp(6), 0, 0)
        }
        infoCard.addView(ipValueText)
        root.addView(infoCard)

        root.addView(spacer(12))

        val trafficCard = cardView("#1E293B")
        val trafficHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val trafficLabel = labelView("TOPLAM AKTARILAN VERİ").apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val resetBtn = TextView(this).apply {
            text = "Sıfırla"
            setTextColor(Color.parseColor("#38BDF8"))
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setOnClickListener {
                ProxyStats.reset()
                renderStats()
            }
        }
        trafficHeader.addView(trafficLabel)
        trafficHeader.addView(resetBtn)

        totalTrafficText = TextView(this).apply {
            text = "0.00 MB"
            setTextColor(Color.parseColor("#F8FAFC"))
            textSize = 26f
            typeface = Typeface.MONOSPACE
            setPadding(0, dp(6), 0, 0)
        }
        trafficCard.addView(trafficHeader)
        trafficCard.addView(totalTrafficText)
        root.addView(trafficCard)

        root.addView(spacer(12))

        val clientsCard = cardView("#1E293B")
        clientsCard.addView(labelView("BAĞLI CİHAZLAR (IP BAZLI KULLANIM)"))
        clientsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(8), 0, dp(4))
        }
        clientsFooterText = TextView(this).apply {
            text = "0 cihaz bağlı • Gerçek zamanlı trafik sayılıyor"
            setTextColor(Color.parseColor("#94A3B8"))
            textSize = 12f
            setPadding(0, dp(8), 0, 0)
        }
        clientsCard.addView(clientsContainer)
        clientsCard.addView(clientsFooterText)
        root.addView(clientsCard)

        root.addView(spacer(18))

        toggleButton = Button(this).apply {
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            isAllCaps = true
            minimumHeight = dp(52)
            setOnClickListener {
                if (ProxyStats.isRunning.get()) {
                    stopProxyService()
                } else {
                    ensureNotificationPermissionAndStart()
                }
            }
        }
        root.addView(toggleButton)

        setContentView(scroll)
        ensureNotificationPermissionAndStart()
        renderStats()
    }

    override fun onResume() {
        super.onResume()
        handler.post(refreshRunnable)
    }

    override fun onPause() {
        handler.removeCallbacks(refreshRunnable)
        super.onPause()
    }

    private fun ensureNotificationPermissionAndStart() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this, Manifest.permission.POST_NOTIFICATIONS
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
    }

    private fun stopProxyService() {
        val intent = Intent(this, ProxyService::class.java).apply {
            action = ProxyService.ACTION_STOP
        }
        startService(intent)
    }

    private fun renderStats() {
        val running = ProxyStats.isRunning.get()
        if (running) {
            statusDot.background = circleDrawable("#22C55E")
            statusText.text = "Durum: Çalışıyor (Foreground)"
            statusSubText.text = "Servis Aktif"
            toggleButton.text = "PROXY DURDUR"
            toggleButton.background = roundDrawable("#EF4444", 14f)
            toggleButton.setTextColor(Color.WHITE)
        } else {
            statusDot.background = circleDrawable("#64748B")
            statusText.text = "Durum: Durduruldu"
            statusSubText.text = "Servis Pasif"
            toggleButton.text = "PROXY BAŞLAT"
            toggleButton.background = roundDrawable("#2563EB", 14f)
            toggleButton.setTextColor(Color.WHITE)
        }

        totalTrafficText.text = formatBytes(ProxyStats.totalBytes.get())

        clientsContainer.removeAllViews()
        val list = ProxyStats.clients.values.sortedByDescending { it.bytes.get() }
        if (list.isEmpty()) {
            val empty = TextView(this).apply {
                text = "Henüz proxy üzerinden trafik geçen cihaz yok."
                setTextColor(Color.parseColor("#94A3B8"))
                textSize = 14f
            }
            clientsContainer.addView(empty)
            clientsFooterText.text = "0 cihaz bağlı • Gerçek zamanlı trafik sayılıyor"
        } else {
            val now = System.currentTimeMillis()
            list.forEach { stat ->
                val active = (now - stat.lastSeenMs) < 15_000L
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(6), 0, dp(6))
                }
                val ipView = TextView(this).apply {
                    text = stat.ip
                    setTextColor(Color.parseColor("#E2E8F0"))
                    textSize = 14f
                    typeface = Typeface.MONOSPACE
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }
                val sizeView = TextView(this).apply {
                    text = formatBytes(stat.bytes.get())
                    setTextColor(Color.parseColor("#38BDF8"))
                    textSize = 14f
                    typeface = Typeface.MONOSPACE
                }
                val dot = View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(8), dp(8)).apply {
                        leftMargin = dp(8)
                    }
                    background = circleDrawable(if (active) "#22C55E" else "#64748B")
                }
                row.addView(ipView)
                row.addView(sizeView)
                row.addView(dot)
                clientsContainer.addView(row)
            }
            clientsFooterText.text = "${list.size} cihaz bağlı • Gerçek zamanlı trafik sayılıyor"
        }
    }

    private fun formatBytes(bytes: Long): String {
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb >= 1024.0) {
            String.format(Locale.US, "%.2f GB", mb / 1024.0)
        } else {
            String.format(Locale.US, "%.2f MB", mb)
        }
    }

    private fun labelView(text: String): TextView = TextView(this).apply {
        this.text = text
        setTextColor(Color.parseColor("#94A3B8"))
        textSize = 11f
        letterSpacing = 0.08f
    }

    private fun cardView(bgHex: String): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = roundDrawable(bgHex, 16f)
        setPadding(dp(16), dp(14), dp(16), dp(14))
    }

    private fun roundDrawable(bgHex: String, radiusDp: Float): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(Color.parseColor(bgHex))
        }

    private fun circleDrawable(bgHex: String): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.parseColor(bgHex))
        }

    private fun spacer(heightDp: Int): View = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(heightDp))
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun getLocalIpv4(): String? = try {
        NetworkInterface.getNetworkInterfaces()?.toList()
            ?.flatMap { it.inetAddresses.toList() }
            ?.firstOrNull { !it.isLoopbackAddress && it is Inet4Address }
            ?.hostAddress
    } catch (_: Exception) {
        null
    }
}
