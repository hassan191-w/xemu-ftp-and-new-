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
import java.nio.ByteBuffer
import java.nio.ByteOrder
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
  private var selectedXmvInfo: XmvInfo? = null
  private var selectedIsDat = false
  private var busy = false

  private data class XmvInfo(val width: Int, val height: Int, val channels: Int, val sampleRate: Long)

  private val pickXmv = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
    if (uri != null) {
      val name = displayName(uri) ?: uri.lastPathSegment?.substringAfterLast('/') ?: "bootanim"
      when {
        name.endsWith(".xmv", ignoreCase = true) -> {
          val inspected = runCatching {
            contentResolver.openInputStream(uri)?.use { readXmvHeader(it) }
              ?: throw IOException("تعذر قراءة ملف الفيديو.")
          }
          inspected.onSuccess { info ->
            selectedUri = uri
            selectedIsDat = false
            selectedXmvInfo = info
            selectedLabel.text = "XMV: " + name + " • " + info.width + "×" + info.height
            installButton.isEnabled = true
            status.text = "ملف XMV صالح مبدئياً. يمكن تثبيته لمشغل Cerbios."
          }.onFailure { error ->
            selectedUri = null
            selectedXmvInfo = null
            selectedIsDat = false
            installButton.isEnabled = false
            status.text = "ملف XMV غير صالح: " + (error.message ?: "ترويسة غير معروفة")
          }
        }
        name.endsWith(".dat", ignoreCase = true) -> {
          val inspected = runCatching {
            contentResolver.openInputStream(uri)?.use { readBootDatHeader(it) }
              ?: throw IOException("تعذر قراءة ملف DAT.")
          }
          inspected.onSuccess {
            selectedUri = uri
            selectedIsDat = true
            selectedXmvInfo = null
            selectedLabel.text = "DAT: " + name + " • " + it
            installButton.isEnabled = true
            status.text = "تم التعرف على ترويسة Boot Animation DAT. سيتم حفظه كملف مستورد على C: فقط؛ لن يتم حقنه في BIOS."
          }.onFailure { error ->
            selectedUri = null
            selectedXmvInfo = null
            selectedIsDat = false
            installButton.isEnabled = false
            status.text = "ملف DAT غير معروف أو غير مكتمل: " + (error.message ?: "خطأ")
          }
        }
        else -> {
          selectedUri = null
          selectedXmvInfo = null
          selectedIsDat = false
          installButton.isEnabled = false
          status.text = "اختر ملف XMV أو DAT فقط."
        }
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
      text = "يدعم ملفات XMV لمشغل Cerbios، وملفات DAT للاستيراد والحفظ على قرص Xbox. ملف DAT الأصلي خاص بنظام الإقلاع وعتاد الجهاز؛ حفظه لا يعني تفعيله أو حقنه في BIOS."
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
    val choose = button("اختيار ملف XMV أو DAT")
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
      text = "اختر ملف XMV أو DAT. ملفات DAT تحفظ كنسخة مستوردة فقط ولا تعدّل BIOS."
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
      .setTitle(if (selectedIsDat) "استيراد ملف DAT؟" else "تثبيت أنيميشن XMV؟")
      .setMessage(if (selectedIsDat)
        "سيتم حفظ نسخة احتياطية ثم وضع الملف باسم bootanim.dat داخل مجلد XMV Player على C:. هذا حفظ للملف فقط؛ لا يحقن DAT في BIOS ولا يضمن استخدامه أثناء الإقلاع."
        else "سيتم حفظ نسخة احتياطية، ثم تثبيت XMV وتحديث إعداد Cerbios. يجب أن يكون BIOS المستخدم هو Cerbios.")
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
        if (selectedIsDat) {
          val playerDir = XboxSaveManager.browsePartition(drive, PLAYER_DIR, 'C')
          require(playerDir.entries.any { !it.isDirectory && it.name.equals("bootanim.xbe", true) }) {
            "مجلد XMV Player غير موجود على C:. لم يتم حفظ الملف."
          }
          val stage = File(cacheDir, "bootdat-" + System.nanoTime()).apply {
            if (!mkdirs()) throw IOException("تعذر إنشاء مجلد مؤقت.")
          }
          try {
            val datFile = File(stage, "bootanim.dat")
            contentResolver.openInputStream(uri)?.use { input ->
              datFile.outputStream().use { output -> input.copyTo(output) }
            } ?: throw IOException("تعذر قراءة ملف DAT.")
            require(datFile.length() in 12..(256L * 1024 * 1024)) { "حجم DAT غير صالح أو أكبر من 256 MB." }
            val oldDat = runCatching {
              XboxSaveManager.readPartitionFile(drive, PLAYER_DIR + "/bootanim.dat", 'C')
            }.getOrNull()
            val backupDir = File(filesDir, "boot-animation-backups/" + System.currentTimeMillis())
            if (!backupDir.mkdirs()) throw IOException("تعذر إنشاء مجلد النسخ الاحتياطية.")
            oldDat?.let { File(backupDir, "bootanim.dat").writeBytes(it) }
            XboxSaveManager.importBrowserFileToPartition(drive, PLAYER_DIR, datFile, File(stage, "stage-c"), 'C')
            val written = XboxSaveManager.readPartitionFile(drive, PLAYER_DIR + "/bootanim.dat", 'C')
            check(written.contentEquals(datFile.readBytes())) { "فشل التحقق من ملف DAT بعد حفظه." }
            "تم حفظ bootanim.dat والتحقق منه على C:/BootAnims/XMV Player. هذا استيراد فقط وليس تفعيل DAT في BIOS. النسخة الاحتياطية: " + backupDir.name
          } finally {
            stage.deleteRecursively()
          }
        } else {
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
          val bootPath = "\\Device\\Harddisk0\\Partition2\\BootAnims\\XMV Player\\BootAnim.xbe"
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

  /** Recognizes the section header used by Xbox bootanim.dat variants. */
  private fun readBootDatHeader(input: java.io.InputStream): String {
    val header = ByteArray(12)
    var offset = 0
    while (offset < header.size) {
      val count = input.read(header, offset, header.size - offset)
      if (count <= 0) break
      offset += count
    }
    require(offset == header.size) { "ملف DAT أقصر من ترويسة الأقسام." }
    val magic = String(header, 0, 4, Charsets.US_ASCII)
    require(magic == "FS01" || magic == "FSEG") { "ترويسة DAT ليست من نوع Boot Animation المعروف." }
    val sectionSize = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN).getInt(8).toLong() and 0xffffffffL
    require(sectionSize <= 256L * 1024 * 1024) { "حجم قسم DAT غير منطقي." }
    return "$magic • section $sectionSize bytes"
  }

  /** Validates the Xbox XMV container marker and reads basic stream metadata. */
  private fun readXmvHeader(input: java.io.InputStream): XmvInfo {
    val header = ByteArray(44)
    var offset = 0
    while (offset < header.size) {
      val count = input.read(header, offset, header.size - offset)
      if (count <= 0) break
      offset += count
    }
    require(offset == header.size) { "الملف أقصر من ترويسة XMV." }
    val marker = String(header, 12, 4, Charsets.US_ASCII)
    require(marker == "xobX") { "علامة Xbox XMV غير موجودة." }
    val data = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
    val width = data.getInt(20)
    val height = data.getInt(24)
    val channels = data.getShort(38).toInt() and 0xffff
    val sampleRate = data.getInt(40).toLong() and 0xffffffffL
    require(width in 1..1920 && height in 1..1080) { "أبعاد الفيديو غير منطقية." }
    require(channels <= 6 && sampleRate <= 192000L) { "بيانات الصوت غير صالحة." }
    return XmvInfo(width, height, channels, sampleRate)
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
