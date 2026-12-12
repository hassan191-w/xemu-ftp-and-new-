package com.izzy2lost.x1box

import android.net.Uri
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStream
import java.io.OutputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetSocketAddress
import java.net.Inet4Address
import java.net.Socket
import java.util.concurrent.Executors

/**
 * FTP client for the Xbox dashboard service exposed by Xemu's SLIRP host forwarding.
 * PASV's advertised guest address is deliberately ignored: the forwarded data port
 * is reached through the same host address used by the control connection.
 */
class XboxFtpActivity : AppCompatActivity() {
  private val executor = Executors.newSingleThreadExecutor()
  private lateinit var hostInput: EditText
  private lateinit var portInput: EditText
  private lateinit var userInput: EditText
  private lateinit var passwordInput: EditText
  private lateinit var pathInput: EditText
  private lateinit var nameInput: EditText
  private lateinit var status: TextView
  private lateinit var listing: LinearLayout
  private var selectedName: String? = null
  private var selectedIsDirectory = false
  private var pendingDownloadName: String? = null

  private val pickUpload = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
    if (uri != null) uploadDocument(uri)
  }
  private val saveDownload = registerForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
    val name = pendingDownloadName
    pendingDownloadName = null
    if (uri != null && name != null) downloadDocument(uri, name)
  }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    title = "Xbox FTP"
    val density = resources.displayMetrics.density
    fun dp(value: Int) = (value * density).toInt()
    val root = LinearLayout(this).apply {
      orientation = LinearLayout.VERTICAL
      setPadding(dp(16), dp(12), dp(16), dp(16))
    }
    val scroll = ScrollView(this)
    val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    scroll.addView(content)
    fun field(label: String, value: String, singleLine: Boolean = true): EditText {
      content.addView(TextView(this).apply { text = label; textSize = 12f })
      return EditText(this).also {
        it.setText(value)
        it.textSize = 14f
        it.isSingleLine = singleLine
        content.addView(it, LinearLayout.LayoutParams(-1, dp(48)))
      }
    }
    hostInput = field("عنوان الهاتف الذي يستضيف X1-BOX", "127.0.0.1")
    portInput = field("منفذ FTP المحوّل", "2121")
    userInput = field("اسم المستخدم", "xbox")
    passwordInput = field("كلمة المرور", "xbox").apply {
      inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
    }
    pathInput = field("المجلد البعيد على Xbox", "/")
    val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
    fun action(label: String, click: () -> Unit) {
      actions.addView(Button(this).apply {
        text = label
        isAllCaps = false
        setOnClickListener { click() }
      }, LinearLayout.LayoutParams(0, dp(48), 1f))
    }
    action("فحص / تحديث") { refreshListing() }
    action("رفع ملف") { pickUpload.launch(arrayOf("*/*")) }
    action("تنزيل المحدد") { beginDownload() }
    content.addView(actions)
    val navigation = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
    navigation.addView(Button(this).apply {
      text = "فتح المجلد المحدد"
      isAllCaps = false
      setOnClickListener {
        val name = selectedName
        if (name.isNullOrBlank() || !selectedIsDirectory) {
          status.text = "حدد مجلداً أولاً."
        } else {
          val current = pathInput.text.toString().trim().trimEnd('/')
          pathInput.setText(if (current.isBlank()) "/$name" else "$current/$name")
          selectedName = null
          refreshListing()
        }
      }
    }, LinearLayout.LayoutParams(0, dp(48), 1f))
    navigation.addView(Button(this).apply {
      text = "المجلد الأعلى"
      isAllCaps = false
      setOnClickListener {
        val current = pathInput.text.toString().trim().trimEnd('/')
        val parent = current.substringBeforeLast('/', "")
        pathInput.setText(if (parent.isBlank()) "/" else parent)
        selectedName = null
        refreshListing()
      }
    }, LinearLayout.LayoutParams(0, dp(48), 1f))
    content.addView(navigation)
    nameInput = field("اسم الملف أو المجلد للعمليات", "")
    val fileActions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
    fun fileAction(label: String, click: () -> Unit) {
      fileActions.addView(Button(this).apply {
        text = label
        isAllCaps = false
        setOnClickListener { click() }
      }, LinearLayout.LayoutParams(0, dp(48), 1f))
    }
    fileAction("إنشاء مجلد") { createRemoteDirectory() }
    fileAction("حذف المحدد") { deleteRemoteSelection() }
    content.addView(fileActions)
    status = TextView(this).apply {
      text = "اتصال X1-BOX الافتراضي: 127.0.0.1:2121. شغّل الشبكة من إعدادات المحاكي، ثم فعّل FTP في داشبورد Xbox."
      textSize = 13f
      setPadding(0, dp(12), 0, dp(12))
    }
    content.addView(status)
    val networkInfo = TextView(this).apply {
      textSize = 12f
      setPadding(0, dp(4), 0, dp(8))
      text = phoneNetworkSummary()
    }
    content.addView(networkInfo)
    content.addView(Button(this).apply {
      text = "تحديث حالة الشبكة"
      isAllCaps = false
      setOnClickListener { networkInfo.text = phoneNetworkSummary() }
    })
    content.addView(TextView(this).apply {
      text = "التحويل التلقائي: منفذ 2121 في الهاتف إلى 21 في Xbox، ومنافذ Passive من 50000 إلى 50010. اضبط نفس مجال Passive FTP في داشبورد Xbox. هذا الاتصال محلي داخل التطبيق."
      textSize = 12f
    })
    listing = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    content.addView(listing)
    root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
    setContentView(root)
  }

  /** Reports the phone LAN address separately from the emulated Xbox address. */
  private fun phoneNetworkSummary(): String {
    val cm = getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager
    val network = cm.activeNetwork
    val caps = network?.let(cm::getNetworkCapabilities)
    val internet = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true &&
      caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    val transport = when {
      caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true -> "Wi-Fi"
      caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true -> "بيانات الهاتف"
      caps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true -> "Ethernet"
      else -> "غير معروف / غير متصل"
    }
    // Read the address from Android's active network only. Enumerating every
    // interface can accidentally show a VPN, stale Wi-Fi, or virtual adapter.
    val addresses = runCatching {
      network?.let(cm::getLinkProperties)?.linkAddresses.orEmpty()
        .mapNotNull { it.address as? Inet4Address }
        .filter { !it.isLoopbackAddress && !it.isLinkLocalAddress }
        .mapNotNull { it.hostAddress }
        .distinct()
    }.getOrDefault(emptyList())
    val ip = addresses.firstOrNull() ?: "غير متاح على الاتصال الحالي"
    val internetLabel = if (internet) "متصل" else "غير مؤكد"
    return "شبكة الهاتف: $transport • الإنترنت: $internetLabel\\nIP الهاتف المحلي: $ip\\nوضع الشبكة: X1 Virtual Router (SLIRP)\\nIP Xbox الافتراضي: 192.168.50.2 (أول عنوان DHCP)\\nبوابة Xbox الافتراضية: 192.168.50.1 • DNS: 192.168.50.3\\nالهاتف يمرر اتصال Xbox إلى شبكته والإنترنت عبر NAT. هذا عنوان داخل الشبكة الافتراضية وليس IP من الراوتر.\\nBridge حقيقي إلى شبكة LAN غير مفعّل؛ هذه ميزة راوتر افتراضي مستقلة."
  }
  private fun credentials(): FtpCredentials? {
    val host = hostInput.text.toString().trim()
    val port = portInput.text.toString().trim().toIntOrNull()
    if (host.isBlank() || port == null || port !in 1..65535) {
      status.text = "تحقق من عنوان الهاتف والمنفذ."
      return null
    }
    return FtpCredentials(host, port, userInput.text.toString(), passwordInput.text.toString())
  }

  private fun remotePath(name: String): String {
    val base = pathInput.text.toString().trim().ifBlank { "/" }.trimEnd('/')
    val safeName = name.replace("\\", "/").substringAfterLast('/')
    return if (base.isEmpty()) "/$safeName" else "$base/$safeName"
  }

  private fun refreshListing() {
    val login = credentials() ?: return
    val path = pathInput.text.toString().trim().ifBlank { "/" }
    status.text = "جارٍ الاتصال بخادم FTP وعرض الملفات…"
    executor.execute {
      val result = runCatching { FtpSession(login).use { it.list(path) } }
      runOnUiThread {
        listing.removeAllViews()
        result.onSuccess { rows ->
          status.text = "تم الاتصال. العناصر: ${rows.size} • ${login.host}:${login.port}"
          if (rows.isEmpty()) {
            listing.addView(TextView(this).apply { text = "المجلد فارغ أو أن الخادم لم يُرجع قائمة." })
          }
          rows.forEach { row ->
            val parsed = parseListEntry(row)
            listing.addView(TextView(this).apply {
              text = row
              textSize = 13f
              setPadding(8, 10, 8, 10)
              setOnClickListener {
                selectedName = parsed.first
                selectedIsDirectory = parsed.second
                nameInput.setText(parsed.first)
                status.text = if (selectedIsDirectory) "مجلد محدد: ${parsed.first}" else "ملف محدد: ${parsed.first}"
              }
            })
          }
        }.onFailure { error ->
          status.text = "فشل اتصال FTP: ${error.message ?: error.javaClass.simpleName}"
        }
      }
    }
  }

  private fun parseListEntry(line: String): Pair<String, Boolean> {
    val unix = Regex("^([bcdlps-])[rwxStTs-]{9}\\s+\\d+\\s+\\S+\\s+\\S+\\s+\\d+\\s+\\w+\\s+\\d+\\s+[\\d:]+\\s+(.+)$")
      .find(line.trim())
    if (unix != null) {
      val name = unix.groupValues[2].substringBefore(" -> ").trim()
      return name to (unix.groupValues[1] == "d")
    }
    val dos = Regex("^\\d{2}-\\d{2}-\\d{2}\\s+\\d{2}:\\d{2}[AP]M\\s+(<DIR>|\\d+)\\s+(.+)$", RegexOption.IGNORE_CASE)
      .find(line.trim())
    if (dos != null) return dos.groupValues[2].trim() to dos.groupValues[1].equals("<DIR>", true)
    return line.trim() to false
  }

  private fun createRemoteDirectory() {
    val login = credentials() ?: return
    val name = nameInput.text.toString().trim()
    if (name.isBlank() || name.contains('/') || name.contains('\\')) {
      status.text = "اكتب اسم مجلد صالحاً."
      return
    }
    val target = remotePath(name)
    status.text = "جارٍ إنشاء المجلد…"
    executor.execute {
      val result = runCatching { FtpSession(login).use { it.makeDirectory(target) } }
      runOnUiThread {
        result.onSuccess { status.text = "تم إنشاء المجلد: $name"; refreshListing() }
          .onFailure { status.text = "فشل إنشاء المجلد: ${it.message}" }
      }
    }
  }

  private fun deleteRemoteSelection() {
    val login = credentials() ?: return
    val name = selectedName
    if (name.isNullOrBlank()) {
      status.text = "حدد ملفاً أو مجلداً أولاً."
      return
    }
    val target = remotePath(name)
    val directory = selectedIsDirectory
    androidx.appcompat.app.AlertDialog.Builder(this)
      .setTitle("تأكيد الحذف")
      .setMessage("هل تريد حذف $name من Xbox؟")
      .setNegativeButton("إلغاء", null)
      .setPositiveButton("حذف") { _, _ ->
        status.text = "جارٍ حذف العنصر…"
        executor.execute {
          val result = runCatching {
            FtpSession(login).use { if (directory) it.removeDirectory(target) else it.deleteFile(target) }
          }
          runOnUiThread {
            result.onSuccess {
              selectedName = null
              status.text = "تم حذف $name."
              refreshListing()
            }.onFailure { status.text = "فشل الحذف: ${it.message}" }
          }
        }
      }.show()
  }

  private fun uploadDocument(uri: Uri) {
    val login = credentials() ?: return
    val name = contentResolver.query(uri, null, null, null, null)?.use { cursor ->
      val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
      if (index >= 0 && cursor.moveToFirst()) cursor.getString(index) else null
    } ?: uri.lastPathSegment?.substringAfterLast('/') ?: "upload.bin"
    val targetPath = remotePath(name)
    status.text = "جارٍ رفع $name إلى Xbox…"
    executor.execute {
      val result = runCatching {
        contentResolver.openInputStream(uri)?.use { input ->
          FtpSession(login).use { it.upload(targetPath, input) }
        } ?: error("تعذر فتح الملف المختار.")
      }
      runOnUiThread {
        result.onSuccess {
          status.text = "اكتمل رفع $name."
          refreshListing()
        }.onFailure { status.text = "فشل الرفع: ${it.message}" }
      }
    }
  }

  private fun beginDownload() {
    val name = selectedName
    if (name.isNullOrBlank()) {
      status.text = "حدد ملفاً من القائمة أولاً."
      return
    }
    if (selectedIsDirectory) {
      status.text = "العنصر المحدد مجلد؛ افتحه أولاً ثم اختر ملفاً بداخله."
      return
    }
    pendingDownloadName = name.substringAfterLast('/')
    saveDownload.launch(pendingDownloadName)
  }

  private fun downloadDocument(uri: Uri, name: String) {
    val login = credentials() ?: return
    val targetPath = remotePath(name)
    status.text = "جارٍ تنزيل $name من Xbox…"
    executor.execute {
      val result = runCatching {
        contentResolver.openOutputStream(uri)?.use { output ->
          FtpSession(login).use { it.download(targetPath, output) }
        } ?: error("تعذر إنشاء ملف الوجهة.")
      }
      runOnUiThread {
        result.onSuccess { status.text = "اكتمل تنزيل $name." }
          .onFailure { status.text = "فشل التنزيل: ${it.message}" }
      }
    }
  }

  override fun onDestroy() {
    executor.shutdownNow()
    super.onDestroy()
  }

  private data class FtpCredentials(val host: String, val port: Int, val user: String, val password: String)

  private class FtpSession(private val credentials: FtpCredentials) : AutoCloseable {
    private val control = Socket()
    private lateinit var reader: BufferedReader
    private lateinit var writer: BufferedWriter

    init {
      control.connect(InetSocketAddress(credentials.host, credentials.port), 10000)
      control.soTimeout = 30000
      control.tcpNoDelay = true
      control.keepAlive = true
      reader = BufferedReader(InputStreamReader(control.getInputStream(), Charsets.ISO_8859_1))
      writer = BufferedWriter(OutputStreamWriter(control.getOutputStream(), Charsets.ISO_8859_1))
      expect(readReply(), 220)
      val userReply = command("USER ${safe(credentials.user)}")
      if (userReply.code == 331) expect(command("PASS ${safe(credentials.password)}"), 230)
      else expect(userReply, 230)
      expect(command("TYPE I"), 200)
    }

    fun list(path: String): List<String> {
      if (path.isNotBlank() && path != "/") {
        val changed = command("CWD ${safe(path)}")
        expect(changed, 250)
      }
      val data = openPassiveDataSocket()
      val reply = command("LIST")
      expectPreliminary(reply)
      val rows = data.use {
        it.getInputStream().bufferedReader(Charsets.ISO_8859_1).readLines()
      }
      expect(readReply(), 226, 250)
      return rows
    }

    fun download(path: String, output: OutputStream) {
      val data = openPassiveDataSocket()
      expectPreliminary(command("RETR ${safe(path)}"))
      data.use { input -> input.getInputStream().use { it.copyTo(output) } }
      expect(readReply(), 226, 250)
    }

    fun makeDirectory(path: String) { expect(command("MKD ${safe(path)}"), 257, 250) }

    fun deleteFile(path: String) { expect(command("DELE ${safe(path)}"), 250) }

    fun removeDirectory(path: String) { expect(command("RMD ${safe(path)}"), 250) }

    fun upload(path: String, input: InputStream) {
      val data = openPassiveDataSocket()
      expectPreliminary(command("STOR ${safe(path)}"))
      data.use { socket -> socket.getOutputStream().use { input.copyTo(it) } }
      expect(readReply(), 226, 250)
    }

    private data class Reply(val code: Int, val text: String)

    private fun command(value: String): Reply {
      require(!value.contains('\r') && !value.contains('\n')) { "Invalid FTP command." }
      writer.write(value)
      writer.write("\r\n")
      writer.flush()
      return readReply()
    }

    private fun readReply(): Reply {
      val first = reader.readLine() ?: error("انقطع اتصال FTP.")
      require(first.length >= 3 && first.take(3).all(Char::isDigit)) { "رد FTP غير مفهوم: $first" }
      val code = first.take(3).toInt()
      val lines = mutableListOf(first)
      if (first.length > 3 && first[3] == '-') {
        var lineCount = 1
        while (true) {
          if (++lineCount > 64) error("رد FTP متعدد الأسطر تجاوز الحد المتوقع.")
          val line = reader.readLine() ?: error("انقطع رد FTP متعدد الأسطر.")
          require(line.length <= 8192) { "رد FTP طويل بشكل غير متوقع." }
          lines += line
          if (line.startsWith("$code ")) break
        }
      }
      return Reply(code, lines.joinToString("\n"))
    }

    private fun openPassiveDataSocket(): Socket {
      // Prefer EPSV where supported; it avoids relying on the guest's advertised
      // address and works cleanly with SLIRP port forwarding. UnleashX versions
      // that do not implement EPSV fall back to classic PASV.
      val extended = command("EPSV")
      if (extended.code == 229) {
        val port = Regex("\\(\\|\\|\\|(\\d+)\\|\\)")
          .find(extended.text)?.groupValues?.getOrNull(1)?.toIntOrNull()
          ?: error("لم يُرجع خادم FTP منفذ EPSV صالحاً.")
        return connectPassiveSocket(port)
      }

      val reply = command("PASV")
      expect(reply, 227)
      val tuple = Regex("\\((\\d+),(\\d+),(\\d+),(\\d+),(\\d+),(\\d+)\\)")
        .find(reply.text)?.groupValues?.drop(1)?.map { it.toInt() }
        ?: error("لم يُرجع خادم FTP عنوان PASV صالحاً.")
      require(tuple.size == 6 && tuple.take(4).all { it in 0..255 }) {
        "عنوان PASV الذي أعاده خادم Xbox غير صالح."
      }
      val port = tuple[4] * 256 + tuple[5]
      return connectPassiveSocket(port)
    }

    private fun connectPassiveSocket(port: Int): Socket {
      require(port in 50000..50010) {
        "خادم Xbox اختار منفذ Passive $port خارج المجال المحوّل 50000–50010. اضبط Passive FTP في الداشبورد على هذا المجال."
      }
      return Socket().apply {
        connect(InetSocketAddress(credentials.host, port), 10000)
        soTimeout = 60000
        keepAlive = true
        tcpNoDelay = true
      }
    }

    private fun safe(value: String): String {
      require(!value.contains('\r') && !value.contains('\n')) { "مسار FTP غير صالح." }
      return value
    }

    private fun expect(reply: Reply, vararg accepted: Int) {
      check(reply.code in accepted) { "FTP ${reply.code}: ${reply.text}" }
    }

    private fun expectPreliminary(reply: Reply) {
      expect(reply, 125, 150)
    }

    override fun close() {
      runCatching {
        if (!control.isClosed) {
          command("QUIT")
        }
      }
      runCatching { control.close() }
    }
  }
}
