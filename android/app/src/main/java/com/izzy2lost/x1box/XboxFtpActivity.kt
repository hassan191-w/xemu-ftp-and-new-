package com.izzy2lost.x1box

import android.os.Bundle
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.Executors

/**
 * Checks the forwarded FTP control socket exposed by xemu's Android SLIRP host.
 * The guest dashboard must be booted and its FTP server must be running.
 */
class XboxFtpActivity : AppCompatActivity() {
  private val worker = Executors.newSingleThreadExecutor()
  private lateinit var status: TextView
  private lateinit var phoneAddress: TextView

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)

    val root = LinearLayout(this).apply {
      orientation = LinearLayout.VERTICAL
      gravity = Gravity.CENTER_HORIZONTAL
      setPadding(28, 36, 28, 28)
    }
    root.addView(TextView(this).apply {
      text = "Xbox FTP"
      textSize = 26f
      setPadding(0, 0, 0, 20)
    })
    root.addView(TextView(this).apply {
      text = "عنوان اتصال FTP داخل التطبيق"
      textSize = 15f
    })
    root.addView(TextView(this).apply {
      text = "127.0.0.1 : 2121"
      textSize = 22f
      setPadding(0, 8, 0, 18)
    })
    phoneAddress = TextView(this).apply {
      textSize = 14f
      text = "عنوان الهاتف: جارٍ القراءة..."
    }
    root.addView(phoneAddress)
    root.addView(TextView(this).apply {
      text = "شغّل نظام Xbox أولًا، ثم تأكد أن خدمة FTP مفعّلة في الداشبورد."
      textSize = 14f
      setPadding(0, 18, 0, 18)
    })
    status = TextView(this).apply {
      text = "لم يتم فحص الاتصال بعد."
      textSize = 16f
      setPadding(0, 8, 0, 18)
    }
    root.addView(status)
    root.addView(MaterialButton(this).apply {
      text = "فحص اتصال FTP"
      setOnClickListener { checkFtp() }
    })
    setContentView(root)
    phoneAddress.text = "عنوان الهاتف عبر Wi-Fi: ${findWifiIpv4() ?: "غير متاح"}"
  }

  private fun checkFtp() {
    status.text = "جارٍ فحص خادم Xbox..."
    worker.execute {
      val result = runCatching {
        Socket().use { socket ->
          socket.soTimeout = 2500
          socket.connect(InetSocketAddress("127.0.0.1", 2121), 2500)
          socket.getInputStream().bufferedReader(Charsets.US_ASCII).readLine()
            ?: throw IllegalStateException("خادم FTP لم يرسل ترحيبًا")
        }
      }
      runOnUiThread {
        if (isFinishing || isDestroyed) return@runOnUiThread
        status.text = result.fold(
          onSuccess = { greeting ->
            if (greeting.startsWith("220")) "متصل: خادم FTP يعمل. $greeting"
            else "تم الوصول إلى المنفذ، لكن رد الخادم غير متوقع: $greeting"
          },
          onFailure = { "غير متصل: شغّل Xbox وتأكد من تشغيل خادم FTP. ${it.message ?: ""}" },
        )
      }
    }
  }

  private fun findWifiIpv4(): String? = runCatching {
    NetworkInterface.getNetworkInterfaces().toList()
      .filter { it.isUp && !it.isLoopback && it.name.startsWith("wlan", ignoreCase = true) }
      .flatMap { it.inetAddresses.toList() }
      .filterIsInstance<Inet4Address>()
      .firstOrNull { !it.isLoopbackAddress }
      ?.hostAddress
  }.getOrNull()

  override fun onDestroy() {
    worker.shutdownNow()
    super.onDestroy()
  }
}
