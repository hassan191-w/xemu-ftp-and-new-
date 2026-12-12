package com.izzy2lost.x1box

import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import java.io.File
import java.util.concurrent.Executors

/**
 * FATX browser for the configured HDD volume. The current native FATX bridge
 * exposes the E: data volume; it does not pretend to browse C:/F:/G: partitions.
 */
class XboxFileManagerActivity : AppCompatActivity() {
  private val worker = Executors.newSingleThreadExecutor()
  private val prefs by lazy { getSharedPreferences("x1box_prefs", MODE_PRIVATE) }
  private lateinit var pathLabel: TextView
  private lateinit var list: ListView
  private var currentPath = "/"
  private var entries: List<XboxSaveManager.BrowserEntry> = emptyList()
  private var pendingExportPath: String? = null

  private val importFile =
    registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
      if (uri != null) importSelected(uri)
    }

  private val exportFile =
    registerForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
      val path = pendingExportPath
      pendingExportPath = null
      if (uri != null && path != null) exportSelected(path, uri)
    }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    val root = LinearLayout(this).apply {
      orientation = LinearLayout.VERTICAL
      setPadding(20, 24, 20, 20)
    }
    root.addView(TextView(this).apply {
      text = "مدير ملفات Xbox"
      textSize = 24f
    })
    pathLabel = TextView(this).apply {
      textSize = 14f
      setPadding(0, 10, 0, 10)
    }
    root.addView(pathLabel)
    val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
    actions.addView(MaterialButton(this).apply {
      text = "رجوع"
      setOnClickListener { goUp() }
    })
    actions.addView(MaterialButton(this).apply {
      text = "استيراد ملف"
      setOnClickListener { importFile.launch(arrayOf("*/*")) }
    })
    actions.addView(MaterialButton(this).apply {
      text = "تحديث"
      setOnClickListener { refresh() }
    })
    root.addView(actions)
    list = ListView(this)
    root.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
    list.setOnItemClickListener { _, _, position, _ ->
      val entry = entries.getOrNull(position) ?: return@setOnItemClickListener
      val path = childPath(entry.name)
      if (entry.isDirectory) {
        currentPath = path
        refresh()
      } else {
        showFileActions(entry, path)
      }
    }
    list.setOnItemLongClickListener { _, _, position, _ ->
      val entry = entries.getOrNull(position) ?: return@setOnItemLongClickListener true
      showEntryActions(entry, childPath(entry.name))
      true
    }
    setContentView(root)
    refresh()
  }

  private fun hddFile(): File =
    prefs.getString("hddPath", null)?.let(::File)?.takeIf { it.isFile }
      ?: HakuxHddSync.drive(this)

  private fun childPath(name: String): String =
    if (currentPath == "/") "/$name" else "$currentPath/$name"

  private fun goUp() {
    if (currentPath == "/") return
    currentPath = currentPath.substringBeforeLast('/').ifEmpty { "/" }
    refresh()
  }

  private fun refresh() {
    pathLabel.text = "E:$currentPath"
    val hdd = hddFile()
    if (hdd == null) {
      Toast.makeText(this, "لم يتم تحديد قرص Xbox الافتراضي.", Toast.LENGTH_LONG).show()
      return
    }
    worker.execute {
      val result = runCatching { XboxSaveManager.listDirectory(hdd, currentPath) }
      runOnUiThread {
        if (isFinishing || isDestroyed) return@runOnUiThread
        result.onSuccess { rows ->
          entries = rows
          list.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_list_item_1,
            rows.map { (if (it.isDirectory) "📁 " else "📄 ") + it.name },
          )
        }.onFailure {
          Toast.makeText(this, "تعذر قراءة المجلد: ${it.message}", Toast.LENGTH_LONG).show()
        }
      }
    }
  }

  private fun showFileActions(entry: XboxSaveManager.BrowserEntry, path: String) {
    val actions = arrayOf("تصدير إلى الهاتف", "حذف")
    AlertDialog.Builder(this)
      .setTitle(entry.name)
      .setItems(actions) { _, which ->
        when (which) {
          0 -> {
            pendingExportPath = path
            exportFile.launch(entry.name)
          }
          1 -> confirmDelete(path)
        }
      }
      .show()
  }

  private fun showEntryActions(entry: XboxSaveManager.BrowserEntry, path: String) {
    val actions = if (entry.isDirectory) arrayOf("فتح", "حذف المجلد") else arrayOf("تصدير", "حذف")
    AlertDialog.Builder(this)
      .setTitle(entry.name)
      .setItems(actions) { _, which ->
        if (entry.isDirectory && which == 0) {
          currentPath = path
          refresh()
        } else if (entry.isDirectory || which == 1) {
          confirmDelete(path)
        } else {
          pendingExportPath = path
          exportFile.launch(entry.name)
        }
      }
      .show()
  }

  private fun confirmDelete(path: String) {
    AlertDialog.Builder(this)
      .setTitle("حذف من قرص Xbox؟")
      .setMessage(path)
      .setNegativeButton("إلغاء", null)
      .setPositiveButton("حذف") { _, _ ->
        val hdd = hddFile()@setPositiveButton
        worker.execute {
          val result = runCatching { XboxSaveManager.removePath(hdd, path) }
          runOnUiThread {
            Toast.makeText(this, if (result.isSuccess) "تم الحذف" else "فشل الحذف: ${result.exceptionOrNull()?.message}", Toast.LENGTH_LONG).show()
            refresh()
          }
        }
      }
      .show()
  }

  private fun importSelected(uri: Uri) {
    val hdd = hddFile() ?: return
    worker.execute {
      val result = runCatching {
        val staging = File(cacheDir, "fatx-import-${System.currentTimeMillis()}").apply { mkdirs() }
        val name = File(queryDisplayName(uri) ?: "imported-file").name
        val target = File(staging, name)
        contentResolver.openInputStream(uri)?.use { input ->
          target.outputStream().use { output -> input.copyTo(output) }
        } ?: throw IllegalStateException("تعذر فتح الملف المختار")
        try {
          XboxSaveManager.importDirectory(hdd, staging, currentPath)
        } finally {
          staging.deleteRecursively()
        }
      }
      runOnUiThread {
        Toast.makeText(this, if (result.isSuccess) "اكتمل الاستيراد" else "فشل الاستيراد: ${result.exceptionOrNull()?.message}", Toast.LENGTH_LONG).show()
        refresh()
      }
    }
  }

  private fun queryDisplayName(uri: Uri): String? {
    contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
      ?.use { cursor ->
        if (cursor.moveToFirst()) {
          val index = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
          if (index >= 0) return cursor.getString(index)
        }
      }
    return null
  }

  private fun exportSelected(path: String, uri: Uri) {
    val hdd = hddFile() ?: return
    worker.execute {
      val result = runCatching {
        val temp = File(cacheDir, "fatx-export-${System.currentTimeMillis()}")
        XboxSaveManager.exportPath(hdd, path, temp)
        contentResolver.openOutputStream(uri)?.use { output ->
          temp.inputStream().use { input -> input.copyTo(output) }
        } ?: throw IllegalStateException("تعذر إنشاء ملف التصدير")
        temp.deleteRecursively()
      }
      runOnUiThread {
        Toast.makeText(this, if (result.isSuccess) "اكتمل التصدير" else "فشل التصدير: ${result.exceptionOrNull()?.message}", Toast.LENGTH_LONG).show()
      }
    }
  }

  override fun onDestroy() {
    worker.shutdownNow()
    super.onDestroy()
  }
}
