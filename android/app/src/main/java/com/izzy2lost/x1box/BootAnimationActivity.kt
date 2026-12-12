package com.izzy2lost.x1box

import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors

/** Installs an already-encoded XMV for Cerbios' external XMV player.
 * Writes only the emulated HDD's C: and E: FATX partitions, never the BIOS image. */
class BootAnimationActivity : AppCompatActivity() {
  private val worker = Executors.newSingleThreadExecutor()
  private lateinit var status: TextView
  private lateinit var selectedLabel: TextView
  private lateinit var installButton: MaterialButton
  private var selectedUri: Uri? = null
  private var busy = false

  private val pickXmv = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
    if (uri != null) {
      val name = displayName(uri) ?: uri.lastPathSegment?.substringAfterLast('/') ?: "bootanim.xmv"
      if (!name.endsWith(".xmv", ignoreCase = true)) {
        status.text = "اختر ملف XMV جاهزاً. تحويل MP4 إلى XMV غير متاح في هذا الإصدار."
      } else {
        selectedUri = uri
        selectedLabel.text = "الملف المحدد: " + name
        installButton.isEnabled = true
        status.text = "جاهز للتثبيت بعد فحص Cerbios وملفات المشغل."
      }
    }
  }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    title = "Boot Animation"
    val root = LinearLayout(this).apply {
      orientation = LinearLayout.VERTICAL
      gravity = Gravity.TOP
      setPadding(dp(18), dp(18), dp(18), dp(18))
      setBackgroundColor(0xFF101713.toInt())
    }
    root.addView(TextView(this).apply {
      text = "مدير Boot Animation"
      textSize = 23f
      setTextColor(0xFFEAF4EC.toInt())
    })
    root.addView(TextView(this).apply {
      text = "يثبّت ملف XMV جاهزاً لمشغل Cerbios الخارجي. يلزم وجود C:/BootAnims/XMV Player/bootanim.xbe و E:/Cerbios/cerbios.ini على قرص Xbox."
      textSize = 14f
      setTextColor(0xFFB6D4BF.toInt())
      setPadding(0, dp(10), 0, dp(14))
    })
    root.addView(TextView(this).apply {
      text = "تنبيه: لا يتم تعديل BIOS أو تفليشه. سيتم أخذ نسخة احتياطية من الفيديو وملف الإعدادات قبل التغيير."
      textSize = 12f
      setTextColor(0xFFFFD180.toInt())
      setPadding(0, 0, 0, dp(14))
    })
    val choose = button("اختيار ملف XMV")
    root.addView(choose, fullWidth())
    choose.setOnClickListener { pickXmv.launch(arrayOf("application/octet-stream", "video/*", "*/*")) }

    selectedLabel = TextView(this).apply {
      text = "لم يتم اختيار ملف."
      textSize = 13f
      setTextColor(0xFFEAF4EC.toInt())
      setPadding(0, dp(12), 0, dp(12))
    }
    root.addView(selectedLabel)

    installButton = button("تثبيت على قرص Xbox")
    installButton.isEnabled = false
    root.addView(installButton, fullWidth())
    installButton.setOnClickListener { confirmInstall() }

    status = TextView(this).apply {
      text = "اختر ملف XMV. لن يتم قبول MP4 أو ملفات غير XMV على أنها فيديو جاهز."
      textSize = 13f
      setTextColor(0xFFFFD180.toInt())
      setPadding(0, dp(14), 0, 0)
    }
    root.addView(status)
    setContentView(ScrollView(this).apply { addView(root) })
  }

  override fun onDestroy() {
    worker.shutdownNow()
    super.onDestroy()
  }

  private fun confirmInstall() {
    if (busy || selectedUri == null) return
    MaterialAlertDialogBuilder(this)
      .setTitle("تثبيت أنيميشن الإقلاع؟")
      .setMessage("سيتم حفظ نسخة احتياطية محلية، ثم استبدال C:/BootAnims/XMV Player/bootanim.xmv وتحديث BootAnimPath في E:/Cerbios/cerbios.ini. يجب أن يكون BIOS المستخدم هو Cerbios.")
      .setNegativeButton("إلغاء", null)
      .setPositiveButton("متابعة") { _, _ -> installSelectedXmv() }
      .show()
  }

  private fun installSelectedXmv() {
    val uri = selectedUri ?: return
    val drivePath = getSharedPreferences("x1box_prefs", MODE_PRIVATE).getString("hddPath", null)
    val drive = drivePath?.let(::File)?.takeIf { it.isFile }
    if (drive == null) {
      status.text = "لم يتم العثور على صورة HDD محلية. افتح الإعدادات وحدد قرص Xbox أولاً."
      return
    }

    busy = true
    installButton.isEnabled = false
    status.text = "جارٍ فحص قرص Xbox وتجهيز النسخة الاحتياطية…"
    worker.execute {
      val result = runCatching {
        val playerDir = XboxSaveManager.browsePartition(drive, PLAYER_DIR, 'C')
        require(playerDir.entries.any { !it.isDirectory && it.name.equals("bootanim.xbe", true) }) {
          "لم يتم العثور على bootanim.xbe في C:" + PLAYER_DIR + ". انسخ مجلد XMV Player الأصلي المتوافق مع Cerbios أولاً."
        }

        val cerbiosDir = XboxSaveManager.browsePartition(drive, CERBIOS_DIR, 'E')
        require(cerbiosDir.entries.any { !it.isDirectory && it.name.equals("cerbios.ini", true) }) {
          "لم يتم العثور على E:/Cerbios/cerbios.ini. لم يتم تعديل أي ملف."
        }
        val oldIni = XboxSaveManager.readPartitionFile(drive, CERBIOS_DIR + "/cerbios.ini", 'E')
        val oldVideo = runCatching {
          XboxSaveManager.readPartitionFile(drive, PLAYER_DIR + "/bootanim.xmv", 'C')
        }.getOrNull()

        val stage = File(cacheDir, "bootanim-" + System.nanoTime()).apply {
          if (!mkdirs()) throw IOException("تعذر إنشاء مجلد مؤقت.")
        }
        try {
          val video = File(stage, "bootanim.xmv")
          contentResolver.openInputStream(uri)?.use { input ->
            video.outputStream().use { output -> input.copyTo(output) }
          } ?: throw IOException("تعذر قراءة ملف XMV.")
          require(video.length() in 1..(256L * 1024 * 1024)) {
            "حجم ملف XMV غير صالح أو أكبر من الحد المسموح (256 MB)."
          }

          val backupDir = File(filesDir, "boot-animation-backups/" + System.currentTimeMillis())
          if (!backupDir.mkdirs()) throw IOException("تعذر إنشاء مجلد النسخ الاحتياطية.")
          File(backupDir, "cerbios.ini").writeBytes(oldIni)
          oldVideo?.let { File(backupDir, "bootanim.xmv").writeBytes(it) }

          val iniText = oldIni.toString(Charsets.ISO_8859_1)
          val bootPath = "C:\\BootAnims\\XMV Player\\bootanim.xbe"
          val key = Regex("(?im)^\\s*BootAnimPath\\s*=.*$")
          val updatedIni = if (key.containsMatchIn(iniText)) {
            key.replace(iniText) { "BootAnimPath = " + bootPath }
          } else {
            iniText.trimEnd() + "\r\nBootAnimPath = " + bootPath + "\r\n"
          }
          val iniFile = File(stage, "cerbios.ini").apply {
            writeText(updatedIni, Charsets.ISO_8859_1)
          }

          XboxSaveManager.importBrowserFileToPartition(drive, PLAYER_DIR, video, File(stage, "stage-c"), 'C')
          XboxSaveManager.importBrowserFileToPartition(drive, CERBIOS_DIR, iniFile, File(stage, "stage-e"), 'E')

          val writtenVideo = XboxSaveManager.readPartitionFile(drive, PLAYER_DIR + "/bootanim.xmv", 'C')
          val writtenIni = XboxSaveManager.readPartitionFile(drive, CERBIOS_DIR + "/cerbios.ini", 'E')
          check(writtenVideo.contentEquals(video.readBytes())) { "فشل التحقق من ملف XMV بعد كتابته." }
          check(writtenIni.contentEquals(iniFile.readBytes())) { "فشل التحقق من ملف Cerbios.ini بعد كتابته." }
          "تم تثبيت XMV والتحقق من الملفين. النسخة الاحتياطية: " + backupDir.name
        } finally {
          stage.deleteRecursively()
        }
      }
      runOnUiThread {
        busy = false
        installButton.isEnabled = selectedUri != null
        result.onSuccess {
          status.text = it
          Toast.makeText(this, "تم تثبيت Boot Animation", Toast.LENGTH_LONG).show()
        }.onFailure {
          status.text = "تعذر التثبيت: " + (it.message ?: it.javaClass.simpleName)
        }
      }
    }
  }

  private fun displayName(uri: Uri): String? =
    contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
      if (cursor.moveToFirst()) cursor.getString(0) else null
    }

  private fun button(label: String) = MaterialButton(this).apply {
    text = label
    isAllCaps = false
    minHeight = dp(48)
  }

  private fun fullWidth() = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) }
  private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

  companion object {
    private const val PLAYER_DIR = "/BootAnims/XMV Player"
    private const val CERBIOS_DIR = "/Cerbios"
  }
}
