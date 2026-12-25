package com.mohen.mophotos.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.core.content.FileProvider
import com.mohen.mophotos.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.security.MessageDigest
import java.util.Locale

data class SemanticVersion(
    val major: Int,
    val minor: Int,
    val patch: Int
) : Comparable<SemanticVersion> {

    override fun compareTo(other: SemanticVersion): Int {
        if (major != other.major) return major.compareTo(other.major)
        if (minor != other.minor) return minor.compareTo(other.minor)
        return patch.compareTo(other.patch)
    }

    override fun toString(): String = "v$major.$minor.$patch"

    companion object {
        private val STRICT_TAG_REGEX = Regex("^v([0-9]+)\\.([0-9]+)\\.([0-9]+)$")
        private val FLEX_VERSION_REGEX = Regex("^v?([0-9]+)\\.([0-9]+)\\.([0-9]+)$")

        fun parseStrictTag(tag: String): SemanticVersion? {
            val match = STRICT_TAG_REGEX.matchEntire(tag.trim()) ?: return null
            return SemanticVersion(
                major = match.groupValues[1].toIntOrNull() ?: return null,
                minor = match.groupValues[2].toIntOrNull() ?: return null,
                patch = match.groupValues[3].toIntOrNull() ?: return null
            )
        }

        fun parseVersion(raw: String): SemanticVersion? {
            val match = FLEX_VERSION_REGEX.matchEntire(raw.trim()) ?: return null
            return SemanticVersion(
                major = match.groupValues[1].toIntOrNull() ?: return null,
                minor = match.groupValues[2].toIntOrNull() ?: return null,
                patch = match.groupValues[3].toIntOrNull() ?: return null
            )
        }

        fun extractExpectedSha256(sha256SumsContent: String, targetFileName: String): String? {
            val lines = sha256SumsContent.lineSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .toList()
            for (line in lines) {
                val parts = line.split(Regex("\\s+"), limit = 2)
                if (parts.size == 2) {
                    val hash = parts[0].trim()
                    val file = parts[1].trim().removePrefix("*").removePrefix("./")
                    if (file.equals(targetFileName, ignoreCase = true) && hash.length == 64) {
                        return hash.lowercase(Locale.US)
                    }
                }
            }
            return null
        }
    }
}

data class ReleaseInfo(
    val tagName: String,
    val version: SemanticVersion,
    val releaseNotes: String,
    val apkName: String,
    val apkDownloadUrl: String,
    val apkSizeBytes: Long,
    val sha256SumsUrl: String?
)

sealed interface UpdateUiState {
    data object Idle : UpdateUiState
    data class Checking(val silent: Boolean) : UpdateUiState
    data class UpToDate(val currentTag: String) : UpdateUiState
    data class Available(val release: ReleaseInfo) : UpdateUiState
    data class Downloading(
        val release: ReleaseInfo,
        val downloadedBytes: Long,
        val totalBytes: Long,
        val speedBytesPerSec: Long
    ) : UpdateUiState
    data class Verifying(val release: ReleaseInfo) : UpdateUiState
    data class ReadyToInstall(
        val release: ReleaseInfo,
        val apkFile: File,
        val needsInstallPermission: Boolean
    ) : UpdateUiState
    data class Error(
        val release: ReleaseInfo?,
        val message: String
    ) : UpdateUiState
}

sealed interface UpdateInstallEvent {
    data class RequestUnknownSourcesPermission(val apkFile: File) : UpdateInstallEvent
    data class LaunchPackageInstaller(val apkFile: File) : UpdateInstallEvent
}

@Serializable
private data class GitHubReleaseDto(
    @SerialName("tag_name") val tagName: String = "",
    @SerialName("body") val body: String = "",
    @SerialName("draft") val draft: Boolean = false,
    @SerialName("prerelease") val prerelease: Boolean = false,
    @SerialName("assets") val assets: List<GitHubAssetDto> = emptyList()
)

@Serializable
private data class GitHubAssetDto(
    @SerialName("name") val name: String = "",
    @SerialName("size") val size: Long = 0L,
    @SerialName("browser_download_url") val browserDownloadUrl: String = ""
)

class AppUpdateManager(
    context: Context,
    private val scope: CoroutineScope
) {
    companion object {
        private const val CONNECT_TIMEOUT_MS = 12_000
        private const val READ_STALL_TIMEOUT_MS = 20_000
        private const val MAX_REDIRECTS = 5

        fun buildInstallApkIntent(context: Context, apkFile: File): Intent {
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                apkFile
            )
            return Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }

        fun buildUnknownSourcesSettingsIntent(context: Context): Intent {
            return Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            )
        }
    }

    private val appContext = context.applicationContext
    private val json = Json { ignoreUnknownKeys = true }
    private val updatesDir: File = File(appContext.cacheDir, "updates")

    val currentVersion: SemanticVersion =
        SemanticVersion.parseVersion(BuildConfig.VERSION_NAME) ?: SemanticVersion(1, 0, 0)
    val currentTag: String = currentVersion.toString()

    private val _state = MutableStateFlow<UpdateUiState>(UpdateUiState.Idle)
    val state: StateFlow<UpdateUiState> = _state.asStateFlow()

    private val _installEventChannel = Channel<UpdateInstallEvent>(Channel.BUFFERED)
    val installEventFlow = _installEventChannel.receiveAsFlow()

    private var checkJob: Job? = null
    private var downloadJob: Job? = null
    private var hasRunSilentStartupCheck = false

    val hasAvailableUpdate: Boolean
        get() = when (_state.value) {
            is UpdateUiState.Available,
            is UpdateUiState.Downloading,
            is UpdateUiState.Verifying,
            is UpdateUiState.ReadyToInstall -> true
            is UpdateUiState.Error -> (_state.value as UpdateUiState.Error).release != null
            else -> false
        }

    fun cleanupStaleApks() {
        scope.launch(Dispatchers.IO) {
            val files = updatesDir.listFiles() ?: return@launch
            for (file in files) {
                if (file.name.endsWith(".part")) {
                    runCatching { file.delete() }
                    continue
                }
                val match = Regex("v([0-9]+\\.[0-9]+\\.[0-9]+)").find(file.name)
                val ver = match?.groupValues?.getOrNull(1)?.let { SemanticVersion.parseVersion(it) }
                if (ver == null || ver <= currentVersion) {
                    runCatching { file.delete() }
                }
            }
        }
    }

    fun runSilentStartupCheckOnce() {
        if (hasRunSilentStartupCheck) return
        hasRunSilentStartupCheck = true
        cleanupStaleApks()
        checkForUpdates(silent = true)
    }

    fun checkForUpdates(silent: Boolean) {
        val current = _state.value
        if (current is UpdateUiState.Downloading || current is UpdateUiState.Verifying) return
        if (checkJob?.isActive == true) {
            if (!silent && current is UpdateUiState.Checking && current.silent) {
                _state.value = UpdateUiState.Checking(silent = false)
            }
            return
        }

        val previousRelease = extractRelease(current)
        _state.value = UpdateUiState.Checking(silent = silent)

        checkJob = scope.launch {
            try {
                val latest = withContext(Dispatchers.IO) {
                    fetchLatestRelease()
                }
                if (latest == null || latest.version <= currentVersion) {
                    _state.value = if (silent) {
                        UpdateUiState.Idle
                    } else {
                        UpdateUiState.UpToDate(currentTag)
                    }
                } else {
                    _state.value = UpdateUiState.Available(latest)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Throwable) {
                if (silent) {
                    _state.value = if (previousRelease != null) {
                        UpdateUiState.Available(previousRelease)
                    } else {
                        UpdateUiState.Idle
                    }
                } else {
                    _state.value = UpdateUiState.Error(
                        release = previousRelease,
                        message = toFriendlyErrorMessage(err)
                    )
                }
            }
        }
    }

    fun startDownloadAndInstall() {
        val current = _state.value
        if (current is UpdateUiState.Downloading || current is UpdateUiState.Verifying) return

        if (current is UpdateUiState.ReadyToInstall && current.apkFile.isFile) {
            dispatchInstallForReadyApk(current.release, current.apkFile)
            return
        }

        val release = extractRelease(current) ?: return

        downloadJob?.cancel()
        downloadJob = scope.launch {
            try {
                _state.value = UpdateUiState.Downloading(
                    release = release,
                    downloadedBytes = 0L,
                    totalBytes = release.apkSizeBytes,
                    speedBytesPerSec = 0L
                )

                val verifiedApk = withContext(Dispatchers.IO) {
                    if (!updatesDir.exists()) updatesDir.mkdirs()
                    val finalFile = File(updatesDir, release.apkName)
                    val partFile = File(updatesDir, "${release.apkName}.part")
                    runCatching { partFile.delete() }

                    downloadFileWithProgress(
                        url = release.apkDownloadUrl,
                        destFile = partFile,
                        expectedSize = release.apkSizeBytes
                    ) { downloaded, total, speed ->
                        _state.value = UpdateUiState.Downloading(
                            release = release,
                            downloadedBytes = downloaded,
                            totalBytes = total,
                            speedBytesPerSec = speed
                        )
                    }

                    _state.value = UpdateUiState.Verifying(release)

                    if (release.sha256SumsUrl != null) {
                        val sumsText = downloadText(release.sha256SumsUrl)
                        val expectedHash = SemanticVersion.extractExpectedSha256(sumsText, release.apkName)
                            ?: throw VerificationException("未找到安装包的校验信息")
                        val actualHash = computeFileSha256(partFile)
                        if (!actualHash.equals(expectedHash, ignoreCase = true)) {
                            runCatching { partFile.delete() }
                            throw VerificationException("安装包校验未通过，请重试")
                        }
                    }

                    verifyApkArchiveMatchesSelf(partFile)

                    if (finalFile.exists()) {
                        runCatching { finalFile.delete() }
                    }
                    if (!partFile.renameTo(finalFile)) {
                        partFile.copyTo(finalFile, overwrite = true)
                        runCatching { partFile.delete() }
                    }
                    finalFile
                }

                dispatchInstallForReadyApk(release, verifiedApk)
            } catch (ce: CancellationException) {
                withContext(Dispatchers.IO) {
                    runCatching { File(updatesDir, "${release.apkName}.part").delete() }
                }
                if (_state.value is UpdateUiState.Downloading || _state.value is UpdateUiState.Verifying) {
                    _state.value = UpdateUiState.Available(release)
                }
                throw ce
            } catch (err: Throwable) {
                withContext(Dispatchers.IO) {
                    runCatching { File(updatesDir, "${release.apkName}.part").delete() }
                }
                _state.value = UpdateUiState.Error(
                    release = release,
                    message = toFriendlyErrorMessage(err)
                )
            }
        }
    }

    fun cancelDownload() {
        val release = extractRelease(_state.value)
        downloadJob?.cancel()
        downloadJob = null
        if (release != null) {
            _state.value = UpdateUiState.Available(release)
        }
    }

    fun onUnknownSourcesPermissionResult() {
        val current = _state.value as? UpdateUiState.ReadyToInstall ?: return
        if (!current.apkFile.isFile) return
        val canInstall = appContext.packageManager.canRequestPackageInstalls()
        _state.value = current.copy(needsInstallPermission = !canInstall)
        if (canInstall) {
            _installEventChannel.trySend(UpdateInstallEvent.LaunchPackageInstaller(current.apkFile))
        }
    }

    private fun dispatchInstallForReadyApk(release: ReleaseInfo, apkFile: File) {
        val canInstall = appContext.packageManager.canRequestPackageInstalls()
        _state.value = UpdateUiState.ReadyToInstall(
            release = release,
            apkFile = apkFile,
            needsInstallPermission = !canInstall
        )
        if (canInstall) {
            _installEventChannel.trySend(UpdateInstallEvent.LaunchPackageInstaller(apkFile))
        } else {
            _installEventChannel.trySend(UpdateInstallEvent.RequestUnknownSourcesPermission(apkFile))
        }
    }

    private fun extractRelease(state: UpdateUiState): ReleaseInfo? = when (state) {
        is UpdateUiState.Available -> state.release
        is UpdateUiState.Downloading -> state.release
        is UpdateUiState.Verifying -> state.release
        is UpdateUiState.ReadyToInstall -> state.release
        is UpdateUiState.Error -> state.release
        else -> null
    }

    private fun fetchLatestRelease(): ReleaseInfo? {
        val apiUrl = "https://api.github.com/repos/${BuildConfig.GITHUB_REPO}/releases/latest"
        val conn = openFollowingRedirects(
            urlString = apiUrl,
            accept = "application/vnd.github+json"
        )
        return try {
            val code = conn.responseCode
            if (code == HttpURLConnection.HTTP_NOT_FOUND) {
                return null
            }
            if (code == HttpURLConnection.HTTP_FORBIDDEN || code == 429) {
                throw RateLimitException()
            }
            if (code !in 200..299) {
                throw IOException("HTTP $code")
            }
            val bodyText = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val dto = json.decodeFromString<GitHubReleaseDto>(bodyText)
            if (dto.draft || dto.prerelease) return null

            val version = SemanticVersion.parseStrictTag(dto.tagName) ?: return null
            val apkAsset = dto.assets.firstOrNull {
                it.name.equals("MoPhotos-${dto.tagName}.apk", ignoreCase = true)
            } ?: dto.assets.firstOrNull {
                it.name.endsWith(".apk", ignoreCase = true)
            } ?: return null

            val sumsAsset = dto.assets.firstOrNull {
                it.name.equals("SHA256SUMS", ignoreCase = true)
            }

            ReleaseInfo(
                tagName = dto.tagName.trim(),
                version = version,
                releaseNotes = dto.body.trim(),
                apkName = apkAsset.name,
                apkDownloadUrl = apkAsset.browserDownloadUrl,
                apkSizeBytes = apkAsset.size,
                sha256SumsUrl = sumsAsset?.browserDownloadUrl
            )
        } finally {
            conn.disconnect()
        }
    }

    private fun downloadText(urlString: String): String {
        val conn = openFollowingRedirects(urlString = urlString, accept = "*/*")
        return try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IOException("HTTP $code")
            }
            conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private suspend fun downloadFileWithProgress(
        url: String,
        destFile: File,
        expectedSize: Long,
        onProgress: (downloadedBytes: Long, totalBytes: Long, speedBytesPerSec: Long) -> Unit
    ) = withContext(Dispatchers.IO) {
        val conn = openFollowingRedirects(urlString = url, accept = "application/octet-stream")
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IOException("HTTP $code")
            }
            val contentLength = conn.contentLengthLong.takeIf { it > 0L } ?: expectedSize
            val buffer = ByteArray(16 * 1024)
            var totalRead = 0L
            var windowStartMs = SystemClock.elapsedRealtime()
            var windowStartBytes = 0L
            var lastUiEmitMs = 0L
            var smoothedSpeed = 0L

            conn.inputStream.use { input ->
                FileOutputStream(destFile).use { output ->
                    while (isActive) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        totalRead += read

                        val nowMs = SystemClock.elapsedRealtime()
                        val windowElapsedMs = nowMs - windowStartMs
                        if (windowElapsedMs >= 450L) {
                            val instantSpeed = ((totalRead - windowStartBytes) * 1000L) / windowElapsedMs
                            smoothedSpeed = if (smoothedSpeed == 0L) {
                                instantSpeed
                            } else {
                                (smoothedSpeed * 6L + instantSpeed * 4L) / 10L
                            }
                            windowStartMs = nowMs
                            windowStartBytes = totalRead
                        }

                        if (nowMs - lastUiEmitMs >= 200L) {
                            lastUiEmitMs = nowMs
                            onProgress(totalRead, contentLength, smoothedSpeed)
                        }
                    }
                    output.flush()
                }
            }
            onProgress(totalRead, contentLength, smoothedSpeed)
        } finally {
            conn.disconnect()
        }
    }

    private fun openFollowingRedirects(
        urlString: String,
        accept: String
    ): HttpURLConnection {
        var currentUrl = urlString
        var redirects = 0
        while (true) {
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_STALL_TIMEOUT_MS
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", "MoPhotos/${BuildConfig.VERSION_NAME}")
                setRequestProperty("Accept", accept)
            }
            val code = conn.responseCode
            if (code in listOf(301, 302, 303, 307, 308)) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank() || redirects >= MAX_REDIRECTS) {
                    throw IOException("Redirect failed")
                }
                currentUrl = URL(URL(currentUrl), location).toString()
                redirects++
                continue
            }
            return conn
        }
    }

    private fun computeFileSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(32 * 1024)
        FileInputStream(file).use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read == -1) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun verifyApkArchiveMatchesSelf(apkFile: File) {
        val pm = appContext.packageManager
        val archiveInfo: PackageInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageArchiveInfo(
                apkFile.absolutePath,
                PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())
            )
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageArchiveInfo(apkFile.absolutePath, PackageManager.GET_SIGNING_CERTIFICATES)
        } ?: throw VerificationException("安装包已损坏，请重新下载")

        if (archiveInfo.packageName != appContext.packageName) {
            throw VerificationException("安装包应用标识不匹配")
        }

        val installedInfo: PackageInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(
                appContext.packageName,
                PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())
            )
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(appContext.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        }

        if (archiveInfo.longVersionCode < installedInfo.longVersionCode) {
            throw VerificationException("下载的安装包版本低于当前已安装版本")
        }

        val archiveCertDigests = extractSignerSha256Set(archiveInfo)
        val installedCertDigests = extractSignerSha256Set(installedInfo)
        if (archiveCertDigests.isNotEmpty() && installedCertDigests.isNotEmpty()) {
            if (archiveCertDigests.intersect(installedCertDigests).isEmpty()) {
                throw VerificationException("安装包签名不一致，无法覆盖安装")
            }
        }
    }

    private fun extractSignerSha256Set(info: PackageInfo): Set<String> {
        val signingInfo = info.signingInfo ?: return emptySet()
        val signers = if (signingInfo.hasMultipleSigners()) {
            signingInfo.apkContentsSigners
        } else {
            signingInfo.signingCertificateHistory
        } ?: return emptySet()

        return signers.map { sig ->
            val digest = MessageDigest.getInstance("SHA-256").digest(sig.toByteArray())
            digest.joinToString("") { "%02x".format(it) }
        }.toSet()
    }

    private fun toFriendlyErrorMessage(err: Throwable): String = when (err) {
        is VerificationException -> err.message ?: "安装包校验未通过，请重试"
        is RateLimitException -> "检查更新过于频繁，请稍后再试"
        is SocketTimeoutException -> "连接或下载超时，请检查网络后重试"
        is UnknownHostException -> "无法连接更新服务，请检查网络后重试"
        else -> "网络请求失败，请检查网络后重试"
    }

    private class VerificationException(message: String) : Exception(message)
    private class RateLimitException : Exception()
}
