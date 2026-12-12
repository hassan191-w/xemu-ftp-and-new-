package com.izzy2lost.x1box

import java.io.File
import java.io.IOException
import java.nio.charset.StandardCharsets

/**
 * Installs an already encoded Cerbios XMV on the E: FATX volume.
 * The flash/BIOS ROM is never changed. Existing files and cerbios.ini are backed up.
 */
internal object CerbiosBootAnimationInstaller {
  private const val PLAYER_DIR = "/Cerbios/BootAnims/XMV Player"
  private const val PLAYER_PATH = "$PLAYER_DIR/bootanim.xbe"
  private const val XMV_PATH = "$PLAYER_DIR/bootanim.xmv"
  private const val INI_PATH = "/Cerbios/cerbios.ini"
  private const val PLAYER_CONFIG = "E:\\Cerbios\\BootAnims\\XMV Player\\bootanim.xbe"

  fun validateXmv(file: File) {
    if (!file.isFile || file.length() < 36L) throw IOException("ملف XMV غير مكتمل.")
    val header = ByteArray(36)
    file.inputStream().use { input ->
      var offset = 0
      while (offset < header.size) {
        val count = input.read(header, offset, header.size - offset)
        if (count < 0) throw IOException("ترويسة XMV غير مكتملة.")
        offset += count
      }
    }
    if (String(header, 12, 4, StandardCharsets.ISO_8859_1) != "xobX") {
      throw IOException("توقيع XMV غير صحيح؛ لم يتم تعديل القرص.")
    }
    fun u32(i: Int): Long =
      (header[i].toLong() and 255) or
        ((header[i + 1].toLong() and 255) shl 8) or
        ((header[i + 2].toLong() and 255) shl 16) or
        ((header[i + 3].toLong() and 255) shl 24)
    if (u32(20) !in 192L..640L || u32(24) !in 144L..480L) {
      throw IOException("أبعاد XMV غير مدعومة لجهاز Xbox.")
    }
  }

  fun install(hdd: File, xmv: File, backupRoot: File): String {
    validateXmv(xmv)
    val playerPresent = XboxSaveManager.listDirectory(hdd, PLAYER_DIR)
      .any { it.name.equals("bootanim.xbe", true) && !it.isDirectory }
    if (!playerPresent) {
      throw IOException("مشغّل Cerbios XMV Player غير موجود على E:. لم يتم تغيير أي ملف.")
    }
    val ini = XboxSaveManager.readPath(hdd, INI_PATH)
    if (!backupRoot.exists() && !backupRoot.mkdirs()) throw IOException("تعذر إنشاء مجلد النسخ الاحتياطية.")
    val oldXmvTemp = File(backupRoot, "old-bootanim.xmv")
    oldXmvTemp.delete()
    val oldXmv = runCatching { XboxSaveManager.exportPath(hdd, XMV_PATH, oldXmvTemp) }
      .isSuccess
    val stamp = System.currentTimeMillis()
    val iniBackup = File(backupRoot, "cerbios-$stamp.ini")
    iniBackup.writeBytes(ini)
    val oldXmvBackup = File(backupRoot, "bootanim-$stamp.xmv")
    if (oldXmv) {
      val tempOld = File(backupRoot, "old-bootanim.xmv")
      if (tempOld.isFile) tempOld.copyTo(oldXmvBackup, overwrite = true)
      tempOld.delete()
    }

    val oldText = String(ini, StandardCharsets.UTF_8)
    val key = Regex("(?im)^\\s*;?\\s*BootAnimPath\\s*=.*$")
    val replacement = "BootAnimPath = $PLAYER_CONFIG"
    val newText = if (key.containsMatchIn(oldText)) oldText.replace(key, replacement)
      else oldText.trimEnd() + "\r\n\r\n; X1-BOX boot animation\r\n" + replacement + "\r\n"

    val stage = File(backupRoot, "stage-$stamp").apply { mkdirs() }
    val stageIni = File(stage, "cerbios.ini").apply { writeText(newText, StandardCharsets.UTF_8) }
    val xmvDir = File(stage, "BootAnims/XMV Player").apply { mkdirs() }
    xmv.copyTo(File(xmvDir, "bootanim.xmv"), overwrite = true)
    try {
      XboxSaveManager.importDirectory(hdd, stage, "/Cerbios")
      val installed = XboxSaveManager.listDirectory(hdd, PLAYER_DIR)
        .any { it.name.equals("bootanim.xmv", true) && !it.isDirectory }
      val iniNow = String(XboxSaveManager.readPath(hdd, INI_PATH), StandardCharsets.UTF_8)
      if (!installed || !iniNow.contains(PLAYER_CONFIG, ignoreCase = true)) {
        throw IOException("لم يكتمل التحقق بعد التثبيت.")
      }
      return "تم تثبيت XMV وتحديث BootAnimPath على قرص E:. النسخة الأصلية من cerbios.ini محفوظة في نسخ التطبيق الاحتياطية. لم يتم تعديل BIOS ROM."
    } catch (error: Exception) {
      val rollback = File(backupRoot, "rollback-$stamp").apply { mkdirs() }
      File(rollback, "cerbios.ini").writeBytes(ini)
      if (oldXmv && oldXmvBackup.isFile) {
        val rollbackXmvDir = File(rollback, "BootAnims/XMV Player").apply { mkdirs() }
        oldXmvBackup.copyTo(File(rollbackXmvDir, "bootanim.xmv"), overwrite = true)
      }
      runCatching { XboxSaveManager.removePath(hdd, XMV_PATH) }
      runCatching { XboxSaveManager.importDirectory(hdd, rollback, "/Cerbios") }
      throw IOException("فشل التثبيت؛ تمت محاولة استعادة الملفات السابقة: ${error.message}", error)
    } finally {
      stage.deleteRecursively()
    }
  }
}
