package com.izzy2lost.x1box

import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

class BootAnimationActivity : AppCompatActivity() {
  private val worker = Executors.newSingleThreadExecutor()
  private val prefs by lazy { getSharedPreferences("x1box_prefs", MODE_PRIVATE) }
  private lateinit var query: EditText
  private lateinit var results: LinearLayout
  private lateinit var status: TextView

  private val pickXmv = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
    if (uri != null) importLocalXmv(uri)
  }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    val root = LinearLayout(this).apply {
      orientation = LinearLayout.VERTICAL
      setPadding(18, 22, 18, 18)
    }
    root.addView(TextView(this).apply { text = "Xbox Boot Animation"; textSize = 24f })
    root.addView(TextView(this).apply {
      text = "ابحث عن ملفات MP4 وXMV مباشرة. لا نعرض روابط YouTube أو صفحات تشغيل الفيديو."
      textSize = 14f
      setPadding(0, 8, 0, 12)
    })
    query = EditText(this).apply {
      setSingleLine(true)
      setText("Cerbios Xbox XMV boot animation")
      hint = "اسم الملف أو رابط مباشر"
    }
    root.addView(query)
    val actions = LinearLayout(this).apply { gravity = Gravity.CENTER }
    actions.addView(MaterialButton(this).apply {
      text = "بحث"
      setOnClickListener { search() }
    })
    actions.addView(MaterialButton(this).apply {
      text = "استيراد XMV من الهاتف"
      setOnClickListener { pickXmv.launch(arrayOf("*/*")) }
    })
    root.addView(actions)
    status = TextView(this).apply { textSize = 13f; setPadding(0, 10, 0, 10) }
    root.addView(status)
    results = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    root.addView(results, LinearLayout.LayoutParams(-1, 0, 1f))
    setContentView(root)
    search()
  }

  private fun search() {
    val term = query.text.toString().trim()
    status.text = "جارٍ البحث عن ملفات مباشرة..."
    results.removeAllViews()
    worker.execute {
      val found = runCatching { BootAnimationSearch.search(term) }
      runOnUiThread {
        if (isFinishing || isDestroyed) return@runOnUiThread
        found.onSuccess { items ->
          status.text = if (items.isEmpty()) "لم يتم العثور على ملفات MP4 أو XMV مباشرة." else "النتائج: ${items.size}"
          items.forEach { item ->
            val card = LinearLayout(this).apply {
              orientation = LinearLayout.VERTICAL
              setPadding(8, 10, 8, 10)
            }
            card.addView(TextView(this).apply {
              text = "${item.title}\n${item.source} • ${item.extension.uppercase()}"
              textSize = 14f
            })
            card.addView(MaterialButton(this).apply {
              text = if (item.extension == "xmv") "تنزيل وتثبيت XMV على Xbox" else "تنزيل MP4 للهاتف"
              setOnClickListener { download(item.url, item.extension) }
            })
            results.addView(card)
          }
        }.onFailure { status.text = "فشل البحث: ${it.message}" }
      }
    }
  }

  private fun download(url: String, extension: String) {
    status.text = "جارٍ تنزيل الملف والتحقق منه..."
    worker.execute {
      val result = runCatching {
        val file = downloadDirect(url, extension)
        if (extension == "xmv") {
          val hdd = prefs.getString("hddPath", null)?.let(::File)?.takeIf { it.isFile }
            ?: throw IllegalStateException("حدد قرص HDD الافتراضي أولًا.")
          CerbiosBootAnimationInstaller.install(hdd, file, File(filesDir, "boot-animation/backups"))
        } else {
          val folder = File(getExternalFilesDir(null), "X1-BOX/BootAnimations").apply { mkdirs() }
          val saved = File(folder, "animation-${System.currentTimeMillis()}.mp4")
          file.copyTo(saved, overwrite = true)
          "تم تنزيل MP4 إلى ${saved.absolutePath}. هذا الإصدار لا يحوّل MP4 إلى XMV؛ لم يتم تثبيت MP4 على BIOS."
        }.also { file.delete() }
      }
      runOnUiThread {
        if (!isFinishing && !isDestroyed) status.text = result.fold({ it }, { "فشل: ${it.message}" })
      }
    }
  }

  private fun downloadDirect(rawUrl: String, extension: String): File {
    require(rawUrl.startsWith("https://", true)) { "روابط HTTPS فقط." }
    val outDir = File(cacheDir, "boot-animation").apply { mkdirs() }
    val out = File(outDir, "download-${System.currentTimeMillis()}.$extension")
    val connection = (URL(rawUrl).openConnection() as HttpURLConnection).apply {
      connectTimeout = 15000
      readTimeout = 30000
      instanceFollowRedirects = true
      setRequestProperty("User-Agent", "X1-BOX Android")
    }
    try {
      connection.connect()
      if (connection.responseCode !in 200..299) throw java.io.IOException("HTTP ${connection.responseCode}")
      val mime = connection.contentType?.substringBefore(';')?.lowercase().orEmpty()
      if (mime.contains("text/html") || mime.contains("json")) throw java.io.IOException("المصدر أعاد صفحة ويب وليس ملفًا.")
      val size = connection.contentLengthLong
      if (size > 128L * 1024 * 1024) throw java.io.IOException("الملف أكبر من 128MB.")
      connection.inputStream.use { input ->
        out.outputStream().use { output ->
          val buffer = ByteArray(64 * 1024)
          var total = 0L
          while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            total += n
            if (total > 128L * 1024 * 1024) throw java.io.IOException("تجاوز الحجم المسموح.")
            output.write(buffer, 0, n)
          }
          if (total == 0L) throw java.io.IOException("الملف فارغ.")
        }
      }
      if (extension == "xmv") CerbiosBootAnimationInstaller.validateXmv(out)
      return out
    } catch (error: Exception) {
      out.delete()
      throw error
    } finally {
      connection.disconnect()
    }
  }

  private fun importLocalXmv(uri: Uri) {
    val hdd = prefs.getString("hddPath", null)?.let(::File)?.takeIf { it.isFile }
    if (hdd == null) {
      status.text = "حدد قرص HDD الافتراضي أولًا."
      return
    }
    worker.execute {
      val result = runCatching {
        val temp = File(cacheDir, "picked-${System.currentTimeMillis()}.xmv")
        contentResolver.openInputStream(uri)?.use { input -> temp.outputStream().use { input.copyTo(it) } }
          ?: throw IllegalStateException("تعذر قراءة الملف.")
        try {
          CerbiosBootAnimationInstaller.install(hdd, temp, File(filesDir, "boot-animation/backups"))
        } finally { temp.delete() }
      }
      runOnUiThread { if (!isFinishing && !isDestroyed) status.text = result.fold({ it }, { "فشل التثبيت: ${it.message}" }) }
    }
  }

  override fun onDestroy() {
    worker.shutdownNow()
    super.onDestroy()
  }
}
