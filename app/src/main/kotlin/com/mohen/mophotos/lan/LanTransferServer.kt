package com.mohen.mophotos.lan

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.wifi.WifiManager
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.mohen.mophotos.data.VaultRepository
import com.mohen.mophotos.domain.VaultBackupEngine
import com.mohen.mophotos.domain.VaultImportExportEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlin.random.Random

data class LanServerStatus(
    val isRunning: Boolean = false,
    val baseUrl: String = "",
    val pinCode: String = "",
    val qrUrlWithPin: String = "",
    val uploadedCount: Int = 0,
    val skippedCount: Int = 0,
    val downloadedCount: Int = 0,
    val lastActiveMessage: String = ""
)

@Serializable
private data class LanFolderDto(
    val id: Long,
    val path: String
)

@Serializable
private data class LanMediaDto(
    val id: Long,
    val name: String,
    val isVideo: Boolean,
    val sizeBytes: Long,
    val durationMs: Long,
    val folderId: Long? = null,
    val folderPath: String = ""
)

@Serializable
private data class LanListResponse(
    val folders: List<LanFolderDto>,
    val items: List<LanMediaDto>
)

@Serializable
private data class LanUploadResponse(
    val ok: Boolean,
    val status: String
)

class LanTransferServer(
    context: Context,
    private val repository: VaultRepository,
    private val importEngine: VaultImportExportEngine,
    private val backupEngine: VaultBackupEngine
) {
    private val appContext = context.applicationContext
    private val json = Json { encodeDefaults = true }

    private val _status = MutableStateFlow(LanServerStatus())
    val status: StateFlow<LanServerStatus> = _status.asStateFlow()

    private var serverSocket: ServerSocket? = null
    private var serverScope: CoroutineScope? = null
    private var acceptJob: Job? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var sessionToken: String = ""
    private var currentPin: String = ""

    @Synchronized
    fun start(): Result<LanServerStatus> {
        if (_status.value.isRunning) return Result.success(_status.value)

        val ip = detectLocalLanIp()
            ?: return Result.failure(IllegalStateException("请先连接局域网 Wi-Fi 或开启手机热点"))

        var boundSocket: ServerSocket? = null
        var chosenPort = 8686
        for (p in 8686..8699) {
            val attempt = runCatching { ServerSocket(p) }.getOrNull()
            if (attempt != null) {
                boundSocket = attempt
                chosenPort = p
                break
            }
        }
        if (boundSocket == null) {
            boundSocket = ServerSocket(0)
            chosenPort = boundSocket.localPort
        }

        currentPin = String.format(Locale.US, "%04d", Random.nextInt(1000, 10000))
        sessionToken = UUID.randomUUID().toString().replace("-", "")
        serverSocket = boundSocket

        acquireWifiLock()

        val baseUrl = "http://$ip:$chosenPort"
        val qrUrl = "$baseUrl/?pin=$currentPin"
        val newStatus = LanServerStatus(
            isRunning = true,
            baseUrl = baseUrl,
            pinCode = currentPin,
            qrUrlWithPin = qrUrl,
            uploadedCount = 0,
            skippedCount = 0,
            downloadedCount = 0,
            lastActiveMessage = "等待连接"
        )
        _status.value = newStatus

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        serverScope = scope
        acceptJob = scope.launch {
            while (isActive) {
                val client = runCatching { boundSocket.accept() }.getOrNull() ?: break
                launch {
                    handleClientSocket(client)
                }
            }
        }

        return Result.success(newStatus)
    }

    @Synchronized
    fun stop() {
        acceptJob?.cancel()
        acceptJob = null
        runCatching { serverSocket?.close() }
        serverSocket = null
        serverScope?.cancel()
        serverScope = null
        releaseWifiLock()
        _status.value = LanServerStatus(isRunning = false)
    }

    @Suppress("DEPRECATION")
    private fun acquireWifiLock() {
        runCatching {
            val wm = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return
            val lock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "MoPhotos:LanTransfer")
            lock.setReferenceCounted(false)
            lock.acquire()
            wifiLock = lock
        }
    }

    private fun releaseWifiLock() {
        runCatching {
            if (wifiLock?.isHeld == true) wifiLock?.release()
        }
        wifiLock = null
    }

    private suspend fun handleClientSocket(socket: Socket) {
        socket.use { client ->
            client.soTimeout = 120_000
            val rawIn = client.getInputStream()
            val rawOut = BufferedOutputStream(client.getOutputStream(), 64 * 1024)

            val headerLines = readHttpHeaderLines(rawIn) ?: return
            if (headerLines.isEmpty()) return

            val reqParts = headerLines[0].split(' ')
            if (reqParts.size < 2) return
            val method = reqParts[0].uppercase(Locale.US)
            val fullTarget = reqParts[1]
            val path = fullTarget.substringBefore('?')
            val queryMap = parseQueryParams(fullTarget.substringAfter('?', ""))

            val headers = HashMap<String, String>()
            for (i in 1 until headerLines.size) {
                val line = headerLines[i]
                val colon = line.indexOf(':')
                if (colon > 0) {
                    val key = line.substring(0, colon).trim().lowercase(Locale.US)
                    val value = line.substring(colon + 1).trim()
                    headers[key] = value
                }
            }

            // 首页 HTML 无需鉴权，方便用户输入 4 位访问码
            if (method == "GET" && (path == "/" || path == "/index.html")) {
                val htmlBytes = buildWebPortalHtml().toByteArray(Charsets.UTF_8)
                sendBytes(rawOut, 200, "OK", "text/html; charset=utf-8", htmlBytes)
                return
            }

            // 访问码校验接口
            if (method == "POST" && path == "/api/auth") {
                val contentLen = headers["content-length"]?.toIntOrNull()?.coerceIn(0, 4096) ?: 0
                val body = readExactBytes(rawIn, contentLen).toString(Charsets.UTF_8).trim()
                val pinAttempt = queryMap["pin"] ?: body
                if (pinAttempt == currentPin) {
                    _status.update { it.copy(lastActiveMessage = "电脑端已连接") }
                    val resp = """{"ok":true,"token":"$sessionToken"}""".toByteArray(Charsets.UTF_8)
                    val extra = listOf(
                        "Set-Cookie: mophotos_token=$sessionToken; Path=/; HttpOnly; SameSite=Strict"
                    )
                    sendBytes(rawOut, 200, "OK", "application/json; charset=utf-8", resp, extra)
                } else {
                    val resp = """{"ok":false,"error":"访问码不正确"}""".toByteArray(Charsets.UTF_8)
                    sendBytes(rawOut, 401, "Unauthorized", "application/json; charset=utf-8", resp)
                }
                return
            }

            // 其余 API 全部校验会话令牌或访问码
            if (!isAuthorized(headers, queryMap)) {
                val resp = """{"ok":false,"error":"未授权"}""".toByteArray(Charsets.UTF_8)
                sendBytes(rawOut, 401, "Unauthorized", "application/json; charset=utf-8", resp)
                return
            }

            when {
                method == "GET" && path == "/api/list" -> {
                    val allFolders = repository.dao.getAllFoldersOnce()
                    val folderMap = allFolders.associateBy { it.id }
                    val folderDtos = allFolders.map { f ->
                        LanFolderDto(
                            id = f.id,
                            path = repository.buildRelativeFolderPath(f.id, folderMap)
                        )
                    }.sortedBy { it.path }

                    val mediaList = repository.dao.getAllActiveMediaWithTagsOnce().map { entry ->
                        LanMediaDto(
                            id = entry.item.id,
                            name = entry.item.displayName,
                            isVideo = entry.item.isVideo,
                            sizeBytes = entry.item.sizeBytes,
                            durationMs = entry.item.durationMs,
                            folderId = entry.item.folderId,
                            folderPath = repository.buildRelativeFolderPath(entry.item.folderId, folderMap)
                        )
                    }.asReversed()

                    val payload = json.encodeToString(LanListResponse(folderDtos, mediaList))
                        .toByteArray(Charsets.UTF_8)
                    sendBytes(rawOut, 200, "OK", "application/json; charset=utf-8", payload)
                }

                method == "POST" && path == "/api/folder" -> {
                    val folderPath = queryMap["path"].orEmpty().trim()
                    val createdId = if (folderPath.isNotEmpty()) {
                        repository.ensureFolderPath(null, folderPath)
                    } else null
                    val resp = """{"ok":true,"folderId":${createdId ?: "null"}}""".toByteArray(Charsets.UTF_8)
                    sendBytes(rawOut, 200, "OK", "application/json; charset=utf-8", resp)
                }

                method == "POST" && path == "/api/upload" -> {
                    val contentLength = headers["content-length"]?.toLongOrNull()
                    if (contentLength == null || contentLength <= 0L) {
                        val resp = """{"ok":false,"status":"empty"}""".toByteArray(Charsets.UTF_8)
                        sendBytes(rawOut, 400, "Bad Request", "application/json; charset=utf-8", resp)
                        return
                    }
                    val fileName = queryMap["name"].orEmpty().ifBlank { "upload_${System.currentTimeMillis()}" }
                    val relFolder = queryMap["relDir"]?.takeIf { it.isNotBlank() }
                    val baseFolderId = queryMap["folderId"]?.toLongOrNull()
                    val lastMod = queryMap["lastMod"]?.toLongOrNull()

                    _status.update { it.copy(lastActiveMessage = "正在接收：$fileName") }

                    val outcome = importEngine.importStreamFromLan(
                        input = rawIn,
                        contentLength = contentLength,
                        fileName = fileName,
                        relativeFolderPath = relFolder,
                        baseFolderId = baseFolderId,
                        lastModifiedMs = lastMod
                    )

                    val statusStr = when (outcome) {
                        is VaultImportExportEngine.SingleImportOutcome.Imported -> {
                            _status.update {
                                it.copy(
                                    uploadedCount = it.uploadedCount + 1,
                                    lastActiveMessage = "已导入：$fileName"
                                )
                            }
                            "imported"
                        }

                        is VaultImportExportEngine.SingleImportOutcome.Duplicate -> {
                            _status.update {
                                it.copy(
                                    skippedCount = it.skippedCount + 1,
                                    lastActiveMessage = "已跳过重复：$fileName"
                                )
                            }
                            "duplicate"
                        }

                        VaultImportExportEngine.SingleImportOutcome.Failed -> "failed"
                    }

                    val ok = statusStr != "failed"
                    val resp = json.encodeToString(LanUploadResponse(ok, statusStr))
                        .toByteArray(Charsets.UTF_8)
                    sendBytes(rawOut, 200, "OK", "application/json; charset=utf-8", resp)
                }

                method == "GET" && path == "/api/thumb" -> {
                    val id = queryMap["id"]?.toLongOrNull()
                    val entity = id?.let { repository.dao.getMediaById(it) }
                    val thumbFile = entity?.let {
                        repository.storage.resolveThumbFile(it.thumbRelativePath)?.takeIf { f -> f.exists() }
                            ?: if (!it.isVideo) repository.storage.resolveMediaFile(it.vaultRelativePath) else null
                    }
                    if (thumbFile == null || !thumbFile.exists()) {
                        sendBytes(rawOut, 404, "Not Found", "text/plain", ByteArray(0))
                    } else {
                        val mime = if (thumbFile.name.endsWith(".webp")) "image/webp" else entity.mimeType
                        streamFileWithRange(rawOut, thumbFile, mime, null, headers["range"])
                    }
                }

                method == "GET" && path == "/api/file" -> {
                    val id = queryMap["id"]?.toLongOrNull()
                    val entity = id?.let { repository.dao.getMediaById(it) }
                    val file = entity?.let { repository.storage.resolveMediaFile(it.vaultRelativePath) }
                    if (entity == null || file == null || !file.exists()) {
                        sendBytes(rawOut, 404, "Not Found", "text/plain", ByteArray(0))
                    } else {
                        val forceDownload = queryMap["download"] == "1"
                        if (forceDownload) {
                            _status.update {
                                it.copy(
                                    downloadedCount = it.downloadedCount + 1,
                                    lastActiveMessage = "正在下载：${entity.displayName}"
                                )
                            }
                        }
                        streamFileWithRange(
                            out = rawOut,
                            file = file,
                            mimeType = entity.mimeType,
                            downloadFileName = if (forceDownload) entity.displayName else null,
                            rangeHeader = headers["range"]
                        )
                    }
                }

                method == "GET" && path == "/api/backup.zip" -> {
                    val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
                    val zipName = "MoPhotos_Backup_$stamp.zip"
                    _status.update { it.copy(lastActiveMessage = "正在传输完整备份包") }
                    val header = buildString {
                        append("HTTP/1.1 200 OK\r\n")
                        append("Content-Type: application/zip\r\n")
                        append("Content-Disposition: attachment; filename=\"$zipName\"\r\n")
                        append("Connection: close\r\n\r\n")
                    }
                    rawOut.write(header.toByteArray(Charsets.UTF_8))
                    rawOut.flush()
                    backupEngine.writeFullBackupToStream(rawOut, reportUiProgress = false)
                    rawOut.flush()
                    _status.update {
                        it.copy(
                            downloadedCount = it.downloadedCount + 1,
                            lastActiveMessage = "完整备份包下载完成"
                        )
                    }
                }

                else -> {
                    sendBytes(rawOut, 404, "Not Found", "text/plain; charset=utf-8", "Not Found".toByteArray())
                }
            }
        }
    }

    private fun isAuthorized(headers: Map<String, String>, query: Map<String, String>): Boolean {
        if (sessionToken.isEmpty()) return false
        if (query["token"] == sessionToken || query["pin"] == currentPin) return true
        if (headers["x-auth-token"] == sessionToken || headers["x-auth-pin"] == currentPin) return true
        val cookie = headers["cookie"].orEmpty()
        return cookie.split(';').any { part ->
            val kv = part.trim().split('=', limit = 2)
            kv.size == 2 && kv[0] == "mophotos_token" && kv[1] == sessionToken
        }
    }

    private fun readHttpHeaderLines(input: InputStream): List<String>? {
        val buf = ByteArrayOutputStream()
        var state = 0
        while (buf.size() < 32 * 1024) {
            val b = input.read()
            if (b == -1) return null
            buf.write(b)
            state = when {
                state == 0 && b == '\r'.code -> 1
                state == 1 && b == '\n'.code -> 2
                state == 2 && b == '\r'.code -> 3
                state == 3 && b == '\n'.code -> 4
                b == '\r'.code -> 1
                else -> 0
            }
            if (state == 4) break
        }
        val raw = buf.toByteArray().toString(Charsets.UTF_8)
        return raw.split("\r\n").filter { it.isNotEmpty() }
    }

    private fun readExactBytes(input: InputStream, count: Int): ByteArray {
        if (count <= 0) return ByteArray(0)
        val out = ByteArray(count)
        var offset = 0
        while (offset < count) {
            val r = input.read(out, offset, count - offset)
            if (r <= 0) break
            offset += r
        }
        return if (offset == count) out else out.copyOf(offset)
    }

    private fun parseQueryParams(rawQuery: String): Map<String, String> {
        if (rawQuery.isBlank()) return emptyMap()
        val result = HashMap<String, String>()
        rawQuery.split('&').forEach { pair ->
            if (pair.isBlank()) return@forEach
            val idx = pair.indexOf('=')
            if (idx > 0) {
                val k = URLDecoder.decode(pair.substring(0, idx), "UTF-8")
                val v = URLDecoder.decode(pair.substring(idx + 1), "UTF-8")
                result[k] = v
            }
        }
        return result
    }

    private fun sendBytes(
        out: OutputStream,
        code: Int,
        statusText: String,
        contentType: String,
        body: ByteArray,
        extraHeaders: List<String> = emptyList()
    ) {
        val header = buildString {
            append("HTTP/1.1 $code $statusText\r\n")
            append("Content-Type: $contentType\r\n")
            append("Content-Length: ${body.size}\r\n")
            append("Cache-Control: no-store\r\n")
            extraHeaders.forEach { append("$it\r\n") }
            append("Connection: close\r\n\r\n")
        }
        out.write(header.toByteArray(Charsets.UTF_8))
        if (body.isNotEmpty()) out.write(body)
        out.flush()
    }

    private fun streamFileWithRange(
        out: OutputStream,
        file: File,
        mimeType: String,
        downloadFileName: String?,
        rangeHeader: String?
    ) {
        val totalLen = file.length()
        var start = 0L
        var end = (totalLen - 1L).coerceAtLeast(0L)
        var isPartial = false

        if (!rangeHeader.isNullOrBlank() && rangeHeader.startsWith("bytes=") && totalLen > 0L) {
            val spec = rangeHeader.removePrefix("bytes=").substringBefore(',')
            val sPart = spec.substringBefore('-')
            val ePart = spec.substringAfter('-', "")
            val parsedStart = sPart.toLongOrNull()
            val parsedEnd = ePart.toLongOrNull()
            if (parsedStart != null && parsedStart in 0 until totalLen) {
                start = parsedStart
                end = (parsedEnd ?: (totalLen - 1L)).coerceIn(start, totalLen - 1L)
                isPartial = true
            }
        }

        val contentLen = if (totalLen == 0L) 0L else (end - start + 1L)
        val header = buildString {
            if (isPartial) {
                append("HTTP/1.1 206 Partial Content\r\n")
                append("Content-Range: bytes $start-$end/$totalLen\r\n")
            } else {
                append("HTTP/1.1 200 OK\r\n")
            }
            append("Content-Type: $mimeType\r\n")
            append("Accept-Ranges: bytes\r\n")
            append("Content-Length: $contentLen\r\n")
            if (!downloadFileName.isNullOrBlank()) {
                val encoded = URLEncoder.encode(downloadFileName, "UTF-8").replace("+", "%20")
                append("Content-Disposition: attachment; filename*=UTF-8''$encoded\r\n")
            }
            append("Connection: close\r\n\r\n")
        }
        out.write(header.toByteArray(Charsets.UTF_8))

        if (contentLen > 0L) {
            RandomAccessFile(file, "r").use { raf ->
                raf.seek(start)
                val buf = ByteArray(128 * 1024)
                var rem = contentLen
                while (rem > 0L) {
                    val toRead = minOf(buf.size.toLong(), rem).toInt()
                    val r = raf.read(buf, 0, toRead)
                    if (r <= 0) break
                    out.write(buf, 0, r)
                    rem -= r
                }
            }
        }
        out.flush()
    }

    companion object {
        fun detectLocalLanIp(): String? {
            return runCatching {
                val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
                val candidates = ArrayList<Pair<Int, String>>()
                for (nif in interfaces) {
                    if (!nif.isUp || nif.isLoopback) continue
                    val name = nif.name.lowercase(Locale.US)
                    if (name.startsWith("rmnet") || name.startsWith("ccmni") || name.startsWith("tun")) continue
                    val priority = when {
                        name.startsWith("wlan") -> 1
                        name.startsWith("ap") || name.startsWith("swlan") -> 2
                        name.startsWith("en") || name.startsWith("eth") -> 3
                        else -> 4
                    }
                    for (addr in nif.inetAddresses) {
                        if (addr is Inet4Address && !addr.isLoopbackAddress && addr.isSiteLocalAddress) {
                            addr.hostAddress?.let { candidates.add(priority to it) }
                        }
                    }
                }
                candidates.minByOrNull { it.first }?.second
            }.getOrNull()
        }

        fun generateQrBitmap(content: String, sizePx: Int = 520): Bitmap? {
            if (content.isBlank()) return null
            return runCatching {
                val hints = mapOf(
                    EncodeHintType.CHARACTER_SET to "UTF-8",
                    EncodeHintType.MARGIN to 1
                )
                val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
                val pixels = IntArray(sizePx * sizePx)
                for (y in 0 until sizePx) {
                    for (x in 0 until sizePx) {
                        pixels[y * sizePx + x] = if (matrix[x, y]) Color.BLACK else Color.WHITE
                    }
                }
                Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888).apply {
                    setPixels(pixels, 0, sizePx, 0, 0, sizePx, sizePx)
                }
            }.getOrNull()
        }
    }

    private fun buildWebPortalHtml(): String = """
<!DOCTYPE html>
<html lang="zh-CN">
<head>
<meta charset="UTF-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>MoPhotos · 局域网传输</title>
<style>
  :root { color-scheme: light dark; --bg:#0f172a; --card:#1e293b; --text:#f8fafc; --muted:#94a3b8; --accent:#38bdf8; --border:#334155; }
  @media (prefers-color-scheme: light) {
    :root { --bg:#f1f5f9; --card:#ffffff; --text:#0f172a; --muted:#64748b; --accent:#0284c7; --border:#e2e8f0; }
  }
  * { box-sizing: border-box; margin: 0; padding: 0; }
  body { font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif; background: var(--bg); color: var(--text); padding: 24px 16px 64px; }
  .wrap { max-width: 1040px; margin: 0 auto; }
  .header { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 12px; margin-bottom: 20px; }
  .title { font-size: 22px; font-weight: 700; }
  .card { background: var(--card); border: 1px solid var(--border); border-radius: 16px; padding: 20px; margin-bottom: 20px; }
  .btn { background: var(--accent); color: #fff; border: none; border-radius: 10px; padding: 9px 16px; font-size: 14px; font-weight: 600; cursor: pointer; text-decoration: none; display: inline-flex; align-items: center; gap: 6px; }
  .btn.secondary { background: transparent; color: var(--text); border: 1px solid var(--border); }
  input, select { background: var(--bg); color: var(--text); border: 1px solid var(--border); border-radius: 10px; padding: 9px 12px; font-size: 14px; }
  .dropzone { border: 2px dashed var(--accent); border-radius: 14px; padding: 36px 20px; text-align: center; transition: 0.2s; margin-top: 14px; cursor: pointer; }
  .dropzone.over { background: rgba(56,189,248,0.12); }
  .bar-wrap { height: 8px; background: var(--border); border-radius: 4px; overflow: hidden; margin-top: 12px; }
  .bar { height: 100%; width: 0%; background: var(--accent); transition: width 0.15s; }
  .grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(150px, 1fr)); gap: 12px; margin-top: 16px; }
  .cell { border: 1px solid var(--border); border-radius: 12px; overflow: hidden; background: var(--bg); display: flex; flex-direction: column; }
  .thumb { width: 100%; aspect-ratio: 1/1; object-fit: cover; background: #000; display: block; }
  .meta { padding: 8px 10px; font-size: 12px; display: flex; flex-direction: column; gap: 4px; }
  .name { white-space: nowrap; overflow: hidden; text-overflow: ellipsis; font-weight: 500; }
  .sub { color: var(--muted); display: flex; justify-content: space-between; align-items: center; }
  .hidden { display: none !important; }
  #authBox { max-width: 380px; margin: 72px auto; text-align: center; }
</style>
</head>
<body>
<div class="wrap">
  <div id="authBox" class="card">
    <div class="title" style="margin-bottom:8px;">MoPhotos</div>
    <p style="color:var(--muted);font-size:14px;margin-bottom:18px;">请输入手机页面显示的 4 位访问码</p>
    <div style="display:flex;gap:8px;justify-content:center;">
      <input id="pinInput" type="text" maxlength="4" placeholder="4位访问码" style="width:140px;text-align:center;font-size:18px;letter-spacing:4px;">
      <button class="btn" onclick="doLogin()">连接</button>
    </div>
    <p id="authErr" style="color:#ef4444;font-size:13px;margin-top:10px;"></p>
  </div>

  <div id="mainApp" class="hidden">
    <div class="header">
      <div class="title">MoPhotos · 局域网传输</div>
      <div style="display:flex;gap:10px;">
        <button class="btn secondary" onclick="loadMedia()">刷新列表</button>
        <a id="backupLink" class="btn" href="/api/backup.zip">下载完整备份 (.zip)</a>
      </div>
    </div>

    <div class="card">
      <div style="display:flex;flex-wrap:wrap;gap:10px;align-items:center;">
        <span style="font-size:14px;font-weight:600;">导入目标目录：</span>
        <select id="folderSelect"><option value="">未分类根目录</option></select>
        <input id="newFolderInput" type="text" placeholder="或新建目录名 (如 旅行/第一天)" style="width:210px;">
        <button class="btn secondary" onclick="createFolder()">新建</button>
        <div style="flex:1;"></div>
        <button class="btn" onclick="document.getElementById('filePicker').click()">选择视频 / 图片</button>
        <button class="btn secondary" onclick="document.getElementById('dirPicker').click()">选择整个文件夹</button>
        <input id="filePicker" type="file" multiple accept="image/*,video/*" class="hidden">
        <input id="dirPicker" type="file" webkitdirectory directory multiple class="hidden">
      </div>

      <div id="dropzone" class="dropzone">
        <div style="font-size:16px;font-weight:600;margin-bottom:6px;">将图片、大视频或整个文件夹拖拽到此处</div>
        <div style="font-size:13px;color:var(--muted);">直传手机私有目录，自动保留子文件夹并跳过重复文件</div>
      </div>

      <div id="progArea" class="hidden" style="margin-top:14px;">
        <div style="display:flex;justify-content:space-between;font-size:13px;">
          <span id="progTitle">正在上传...</span>
          <span id="progStat">0%</span>
        </div>
        <div class="bar-wrap"><div id="progBar" class="bar"></div></div>
      </div>
    </div>

    <div class="card">
      <div style="display:flex;flex-wrap:wrap;gap:10px;align-items:center;justify-content:space-between;">
        <span style="font-size:16px;font-weight:600;">手机媒体库 (<span id="countSpan">0</span>)</span>
        <select id="filterFolder" onchange="renderGrid()"><option value="__ALL__">全部文件夹</option></select>
      </div>
      <div id="mediaGrid" class="grid"></div>
    </div>
  </div>
</div>

<script>
let authToken = sessionStorage.getItem('mophotos_token') || '';
let allItems = [];

const urlPin = new URLSearchParams(location.search).get('pin');
if (urlPin) {
  document.getElementById('pinInput').value = urlPin;
  doLogin(urlPin);
} else if (authToken) {
  enterApp();
}

async function doLogin(pinOverride) {
  const pin = (pinOverride || document.getElementById('pinInput').value || '').trim();
  if (!pin) return;
  const res = await fetch('/api/auth?pin=' + encodeURIComponent(pin), { method: 'POST', body: pin });
  const data = await res.json().catch(() => ({}));
  if (res.ok && data.ok) {
    authToken = data.token;
    sessionStorage.setItem('mophotos_token', authToken);
    if (urlPin) history.replaceState({}, '', '/');
    enterApp();
  } else {
    document.getElementById('authErr').textContent = data.error || '访问码错误';
  }
}

function enterApp() {
  document.getElementById('authBox').classList.add('hidden');
  document.getElementById('mainApp').classList.remove('hidden');
  document.getElementById('backupLink').href = '/api/backup.zip?token=' + encodeURIComponent(authToken);
  loadMedia();
}

async function createFolder() {
  const v = document.getElementById('newFolderInput').value.trim();
  if (!v) return;
  const res = await fetch('/api/folder?path=' + encodeURIComponent(v) + '&token=' + encodeURIComponent(authToken), { method: 'POST' });
  const data = await res.json();
  document.getElementById('newFolderInput').value = '';
  await loadMedia();
  if (data.folderId) document.getElementById('folderSelect').value = String(data.folderId);
}

async function loadMedia() {
  const res = await fetch('/api/list?token=' + encodeURIComponent(authToken));
  if (res.status === 401) {
    sessionStorage.removeItem('mophotos_token');
    location.reload();
    return;
  }
  const data = await res.json();
  allItems = data.items || [];
  const fSel = document.getElementById('folderSelect');
  const prevF = fSel.value;
  fSel.innerHTML = '<option value="">未分类根目录</option>';
  const filterSel = document.getElementById('filterFolder');
  const prevFilter = filterSel.value;
  filterSel.innerHTML = '<option value="__ALL__">全部文件夹</option><option value="__ROOT__">未分类根目录</option>';
  (data.folders || []).forEach(f => {
    fSel.innerHTML += '<option value="' + f.id + '">' + esc(f.path) + '</option>';
    filterSel.innerHTML += '<option value="' + f.id + '">' + esc(f.path) + '</option>';
  });
  if (prevF) fSel.value = prevF;
  if (prevFilter) filterSel.value = prevFilter;
  renderGrid();
}

function renderGrid() {
  const filterVal = document.getElementById('filterFolder').value;
  const list = allItems.filter(it => {
    if (filterVal === '__ALL__') return true;
    if (filterVal === '__ROOT__') return it.folderId == null;
    return String(it.folderId) === filterVal;
  });
  document.getElementById('countSpan').textContent = list.length;
  const grid = document.getElementById('mediaGrid');
  grid.innerHTML = list.map(it => {
    const thumbUrl = '/api/thumb?id=' + it.id + '&token=' + encodeURIComponent(authToken);
    const viewUrl = '/api/file?id=' + it.id + '&token=' + encodeURIComponent(authToken);
    const dlUrl = viewUrl + '&download=1';
    const sizeStr = fmtSize(it.sizeBytes);
    return '<div class="cell">' +
      '<a href="' + viewUrl + '" target="_blank"><img class="thumb" loading="lazy" src="' + thumbUrl + '" alt=""></a>' +
      '<div class="meta"><div class="name" title="' + esc(it.name) + '">' + esc(it.name) + '</div>' +
      '<div class="sub"><span>' + (it.isVideo ? '视频 · ' : '') + sizeStr + '</span>' +
      '<a href="' + dlUrl + '" style="color:var(--accent);text-decoration:none;font-weight:600;">下载</a></div></div></div>';
  }).join('');
}

document.getElementById('filePicker').addEventListener('change', e => uploadFileList(Array.from(e.target.files).map(f => ({ file: f, relDir: '' }))));
document.getElementById('dirPicker').addEventListener('change', e => {
  const tasks = Array.from(e.target.files).map(f => {
    const rel = (f.webkitRelativePath || '').split('/');
    rel.pop();
    return { file: f, relDir: rel.join('/') };
  });
  uploadFileList(tasks);
});

const dz = document.getElementById('dropzone');
dz.addEventListener('click', () => document.getElementById('filePicker').click());
dz.addEventListener('dragover', e => { e.preventDefault(); dz.classList.add('over'); });
dz.addEventListener('dragleave', () => dz.classList.remove('over'));
dz.addEventListener('drop', async e => {
  e.preventDefault();
  dz.classList.remove('over');
  const items = e.dataTransfer.items;
  const tasks = [];
  if (items && items.length && items[0].webkitGetAsEntry) {
    const entries = [];
    for (let i = 0; i < items.length; i++) {
      const en = items[i].webkitGetAsEntry();
      if (en) entries.push(en);
    }
    for (const en of entries) await traverseEntry(en, '', tasks);
  } else {
    Array.from(e.dataTransfer.files).forEach(f => tasks.push({ file: f, relDir: '' }));
  }
  uploadFileList(tasks);
});

function traverseEntry(entry, parentDir, out) {
  return new Promise(resolve => {
    if (entry.isFile) {
      entry.file(f => {
        if (!f.name.startsWith('.')) out.push({ file: f, relDir: parentDir });
        resolve();
      }, () => resolve());
    } else if (entry.isDirectory) {
      const dirPath = parentDir ? (parentDir + '/' + entry.name) : entry.name;
      const reader = entry.createReader();
      const readBatch = () => {
        reader.readEntries(async entries => {
          if (!entries.length) { resolve(); return; }
          for (const child of entries) await traverseEntry(child, dirPath, out);
          readBatch();
        }, () => resolve());
      };
      readBatch();
    } else resolve();
  });
}

async function uploadFileList(tasks) {
  const mediaTasks = tasks.filter(t => /\.(mp4|mkv|mov|webm|m4v|avi|flv|ts|3gp|jpg|jpeg|png|gif|webp|heic|heif|bmp|avif)$/i.test(t.file.name) || (t.file.type && (t.file.type.startsWith('image/') || t.file.type.startsWith('video/'))));
  if (!mediaTasks.length) return;

  const baseFolderId = document.getElementById('folderSelect').value;
  const progArea = document.getElementById('progArea');
  const progTitle = document.getElementById('progTitle');
  const progStat = document.getElementById('progStat');
  const progBar = document.getElementById('progBar');
  progArea.classList.remove('hidden');

  let imported = 0, skipped = 0;
  for (let i = 0; i < mediaTasks.length; i++) {
    const { file, relDir } = mediaTasks[i];
    const startTs = Date.now();
    await new Promise(resolve => {
      const xhr = new XMLHttpRequest();
      const qs = new URLSearchParams({
        name: file.name,
        relDir: relDir || '',
        folderId: baseFolderId || '',
        lastMod: String(file.lastModified || Date.now()),
        token: authToken
      });
      xhr.open('POST', '/api/upload?' + qs.toString(), true);
      xhr.upload.onprogress = ev => {
        if (ev.lengthComputable) {
          const pct = Math.round((ev.loaded / ev.total) * 100);
          const elapsed = Math.max(0.1, (Date.now() - startTs) / 1000);
          const mbps = (ev.loaded / (1024 * 1024) / elapsed).toFixed(1);
          progTitle.textContent = '(' + (i + 1) + '/' + mediaTasks.length + ') ' + file.name;
          progStat.textContent = pct + '% · ' + mbps + ' MB/s';
          progBar.style.width = pct + '%';
        }
      };
      xhr.onload = () => {
        try {
          const r = JSON.parse(xhr.responseText);
          if (r.status === 'imported') imported++;
          else if (r.status === 'duplicate') skipped++;
        } catch (_) {}
        resolve();
      };
      xhr.onerror = () => resolve();
      xhr.send(file);
    });
  }
  progTitle.textContent = '传输完成：已导入 ' + imported + ' 项' + (skipped ? ('，跳过 ' + skipped + ' 项重复') : '');
  progStat.textContent = '100%';
  progBar.style.width = '100%';
  loadMedia();
}

function fmtSize(b) {
  if (b >= 1073741824) return (b / 1073741824).toFixed(2) + ' GB';
  if (b >= 1048576) return (b / 1048576).toFixed(1) + ' MB';
  return Math.max(1, Math.round(b / 1024)) + ' KB';
}
function esc(s) {
  return String(s || '').replace(/[&<>"']/g, c => ({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));
}
</script>
</body>
</html>
""".trimIndent()
}
