package com.izzy2lost.x1box

import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.Gravity
import android.widget.EditText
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
import java.util.Locale
import java.util.concurrent.Executors

/** Native FATX browser for the configured Xbox E: volume. */
class XboxFileManagerActivity : AppCompatActivity() {
  private val worker = Executors.newSingleThreadExecutor()
  private lateinit var status: TextView
  private lateinit var pathLabel: TextView
  private lateinit var rows: LinearLayout
  private lateinit var upButton: MaterialButton
  private lateinit var importButton: MaterialButton
  private var path = "/"
  private var busy = false
  private var exportPath: String? = null

  private val pickImport = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
    if (uri != null) importFile(uri)
  }
  private val createExport = registerForActivityResult(
    ActivityResultContracts.CreateDocument("application/octet-stream")
  ) { uri ->
    val source = exportPath
    exportPath = null
    if (uri != null && source != null) exportFile(uri, source)
  }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    path = savedInstanceState?.getString("fatx_path") ?: "/"
    val root = LinearLayout(this).apply {
      orientation = LinearLayout.VERTICAL
      setPadding(dp(16), dp(14), dp(16), dp(16))
      setBackgroundColor(0xFF101713.toInt())
    }
    root.addView(TextView(this).apply {
      text = "مدير ملفات Xbox"
      textSize = 23f
      setTextColor(0xFFEAF4EC.toInt())
      setPadding(0, 0, 0, dp(8))
    })
    root.addView(TextView(this).apply {
      text = "القرص E: • FATX"
      textSize = 13f
      setTextColor(0xFF9EB5A5.toInt())
    })
    val toolbar = LinearLayout(this).apply {
      orientation = LinearLayout.HORIZONTAL
      gravity = Gravity.CENTER_VERTICAL
    }
    upButton = button("⬆ رجوع")
    toolbar.addView(upButton, weight())
    upButton.setOnClickListener { goUp() }
    val refresh = button("تحديث")
    toolbar.addView(refresh, weight())
    refresh.setOnClickListener { refresh() }
    importButton = button("استيراد")
    toolbar.addView(importButton, weight())
    importButton.setOnClickListener { pickImport.launch(arrayOf("*/*")) }
    val newFolder = button("مجلد +")
    toolbar.addView(newFolder, weight())
    newFolder.setOnClickListener { promptCreateDirectory() }
    root.addView(toolbar)
    pathLabel = TextView(this).apply {
      textSize = 14f
      setTextColor(0xFFB6D4BF.toInt())
      setPadding(0, dp(12), 0, dp(8))
    }
    root.addView(pathLabel)
    status = TextView(this).apply {
      textSize = 12f
      setTextColor(0xFFFFD180.toInt())
      setPadding(0, 0, 0, dp(8))
    }
    root.addView(status)
    val scroll = ScrollView(this)
    rows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    scroll.addView(rows)
    root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
    setContentView(root)
    refresh()
  }

  override fun onSaveInstanceState(outState: Bundle) {
    outState.putString("fatx_path", path)
    super.onSaveInstanceState(outState)
  }

  override fun onDestroy() {
    worker.shutdownNow()
    super.onDestroy()
  }

  private fun goUp() {
    if (path == "/") return
    path = path.substringBeforeLast('/').ifEmpty { "/" }
    refresh()
  }

  private fun refresh() {
    runTask("جارٍ قراءة E:$path …", { drive -> XboxSaveManager.browse(drive, path) }) { result ->
      result.onSuccess { page ->
        pathLabel.text = "E:$path"
        status.text = "المساحة الحرة: ${formatBytes(page.freeBytes)} / ${formatBytes(page.totalBytes)}"
        rows.removeAllViews()
        if (page.entries.isEmpty()) rows.addView(TextView(this).apply {
          text = "هذا المجلد فارغ."
          setTextColor(0xFF9EB5A5.toInt())
          setPadding(dp(8), dp(20), dp(8), dp(20))
        })
        page.entries.forEach { entry -> addEntry(entry) }
      }.onFailure { showError(it) }
    }
  }

  private fun addEntry(entry: XboxSaveManager.BrowserEntry) {
    val row = LinearLayout(this).apply {
      orientation = LinearLayout.HORIZONTAL
      gravity = Gravity.CENTER_VERTICAL
      setPadding(dp(8), dp(7), dp(4), dp(7))
      setBackgroundColor(0xFF1A251E.toInt())
    }
    val details = TextView(this).apply {
      text = "${if (entry.isDirectory) "📁" else "📄"}  ${entry.name}\n${if (entry.isDirectory) "مجلد" else formatBytes(entry.sizeBytes)}"
      textSize = 14f
      setTextColor(0xFFEAF4EC.toInt())
      setPadding(0, 0, dp(6), 0)
    }
    row.addView(details, LinearLayout.LayoutParams(0, -2, 1f))
    if (!entry.isDirectory) {
      val export = button("تصدير")
      export.setOnClickListener {
        exportPath = if (path == "/") "/${entry.name}" else "$path/${entry.name}"
        createExport.launch(entry.name)
      }
      row.addView(export)
    }
    val delete = button("حذف")
    delete.setOnClickListener { confirmDelete(entry) }
    row.addView(delete)
    if (entry.isDirectory) {
      row.setOnClickListener {
        path = if (path == "/") "/${entry.name}" else "$path/${entry.name}"
        refresh()
      }
      details.setOnClickListener { row.performClick() }
    }
    val params = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(5) }
    rows.addView(row, params)
  }

  private fun promptCreateDirectory() {
    val input = EditText(this).apply {
      hint = "اسم المجلد (إنجليزي، حتى 42 حرفاً)"
      isSingleLine = true
    }
    MaterialAlertDialogBuilder(this)
      .setTitle("إنشاء مجلد على E:$path")
      .setView(input)
      .setNegativeButton("إلغاء", null)
      .setPositiveButton("إنشاء") { _, _ ->
        val name = input.text.toString().trim()
        runTask("جارٍ إنشاء المجلد…", { drive ->
          XboxSaveManager.createBrowserDirectory(
            drive, path, name, File(cacheDir, "fatx-mkdir-stage")
          )
        }) { result ->
          result.onSuccess {
            Toast.makeText(this, "تم إنشاء المجلد $name", Toast.LENGTH_SHORT).show()
            refresh()
          }.onFailure { showError(it) }
        }
      }
      .show()
  }

  private fun confirmDelete(entry: XboxSaveManager.BrowserEntry) {
    val target = if (path == "/") "/${entry.name}" else "$path/${entry.name}"
    MaterialAlertDialogBuilder(this)
      .setTitle("حذف ${entry.name}؟")
      .setMessage(if (entry.isDirectory) "سيتم حذف المجلد وكل ما بداخله من E:." else "سيتم حذف الملف نهائياً من E:.")
      .setNegativeButton("إلغاء", null)
      .setPositiveButton("حذف") { _, _ ->
        runTask("جارٍ الحذف…", { drive -> XboxSaveManager.deleteBrowserPath(drive, target) }) { result ->
          result.onSuccess {
            Toast.makeText(this, "تم الحذف", Toast.LENGTH_SHORT).show()
            refresh()
          }.onFailure { showError(it) }
        }
      }.show()
  }

  private fun importFile(uri: Uri) {
    val name = displayName(uri) ?: "import.bin"
    runTask("جارٍ استيراد $name إلى E:$path …", { drive ->
      require(name.isNotBlank() && name.length <= 42 && File(name).name == name &&
        name.all { ch -> ch.code in 0x20..0x7e && ch !in charArrayOf('"', '*', '/', ':', '<', '>', '?', '\\', '|') }) {
        "اسم الملف غير صالح لنظام FATX (حتى 42 حرفاً إنجليزياً)."
      }
      val stagingDir = File(cacheDir, "fatx-uri-${System.nanoTime()}").apply { mkdirs() }
      val staged = File(stagingDir, name)
      try {
        contentResolver.openInputStream(uri)?.use { input ->
          staged.outputStream().use { output -> input.copyTo(output) }
        } ?: throw IOException("تعذر فتح الملف المحدد.")
        XboxSaveManager.importBrowserFile(drive, path, staged, File(cacheDir, "fatx-import-stage"))
      } finally {
        stagingDir.deleteRecursively()
      }
    }) { result ->
      result.onSuccess {
        Toast.makeText(this, "اكتمل استيراد $name", Toast.LENGTH_SHORT).show()
        refresh()
      }.onFailure { showError(it) }
    }
  }

  private fun exportFile(uri: Uri, source: String) {
    runTask("جارٍ تصدير الملف…", { drive ->
      val output = contentResolver.openOutputStream(uri, "wt") ?: throw IOException("تعذر إنشاء ملف التصدير.")
      output.use {
        val temp = File(cacheDir, "fatx-export-${System.nanoTime()}")
        try {
          XboxSaveManager.exportBrowserPath(drive, source, temp)
          temp.inputStream().use { input -> input.copyTo(output) }
        } finally {
          temp.delete()
        }
      }
    }) { result ->
      result.onSuccess { Toast.makeText(this, "تم تصدير الملف", Toast.LENGTH_SHORT).show() }
        .onFailure { showError(it) }
    }
  }

  private fun displayName(uri: Uri): String? =
    contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
      if (cursor.moveToFirst()) cursor.getString(0) else null
    }

  private fun resolveDrive(): File {
    val prefs = getSharedPreferences("x1box_prefs", MODE_PRIVATE)
    return prefs.getString("hddPath", null)?.let(::File)?.takeIf { it.isFile }
      ?: HakuxHddSync.drive(this).takeIf { it.exists() }
      ?: throw IOException("لم يتم إعداد قرص Xbox. اختر HDD من الإعدادات أولاً.")
  }

  private fun <T> runTask(message: String, work: (File) -> T, done: (Result<T>) -> Unit) {
    if (busy) return
    busy = true
    status.text = message
    upButton.isEnabled = false
    importButton.isEnabled = false
    worker.execute {
      val result = runCatching { work(resolveDrive()) }
      runOnUiThread {
        if (isFinishing || isDestroyed) return@runOnUiThread
        busy = false
        upButton.isEnabled = true
        importButton.isEnabled = true
        done(result)
      }
    }
  }

  private fun showError(error: Throwable) {
    status.text = "فشلت العملية: ${error.message ?: error.javaClass.simpleName}"
    Toast.makeText(this, status.text, Toast.LENGTH_LONG).show()
  }

  private fun button(label: String) = MaterialButton(this).apply {
    text = label
    isAllCaps = false
    textSize = 12f
    minHeight = dp(42)
    minimumHeight = dp(42)
  }

  private fun weight() = LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(4) }
  private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

  private fun formatBytes(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val units = arrayOf("KB", "MB", "GB", "TB")
    var value = bytes.toDouble()
    var index = -1
    do {
      value /= 1024.0
      index++
    } while (value >= 1024 && index < units.lastIndex)
    return String.format(Locale.US, "%.1f %s", value, units[index])
  }
}
