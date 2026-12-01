package com.pindou.app.data

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.SigningInfo
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext

/**
 * 应用内更新的「下载 + 校验 + 拉起安装器」。
 *
 * 刻意不做静默安装——普通应用也做不到。流程固定为：
 * 下载到 cache/update → 校验 SHA-256 → 校验 APK 签名与已安装应用一致 → 交给系统安装界面。
 *
 * 签名比对是最强的一道闸：别人就算换了下载内容，没有同一把私钥也签不出能覆盖安装的包。
 */
object AppUpdater {

    data class Progress(val downloaded: Long, val total: Long) {
        val hasTotal: Boolean get() = total > 0
        val fraction: Float
            get() = if (hasTotal) (downloaded.toFloat() / total).coerceIn(0f, 1f) else 0f
    }

    sealed interface Failure {
        /** 缺「安装未知应用」授权，需要引导用户去设置。 */
        data object Permission : Failure
        data class Network(val detail: String) : Failure
        data class HashMismatch(val expected: String, val actual: String) : Failure
        data class SignatureMismatch(val detail: String) : Failure
        data class NoInstaller(val detail: String) : Failure
        data class Unknown(val detail: String) : Failure
    }

    sealed interface DownloadResult {
        data class Ready(val apk: File, val sha256: String) : DownloadResult
        data class Failed(val failure: Failure) : DownloadResult
    }

    /**
     * 下载到 cache/update。`expectedSha256` 为空时跳过哈希比对（Gitee 老版本没有），
     * 但签名校验永远不会跳过。
     */
    suspend fun download(
        context: Context,
        url: String,
        versionName: String,
        expectedSha256: String?,
        onProgress: suspend (Progress) -> Unit,
    ): DownloadResult = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "update").apply { mkdirs() }
        // 每次下载前清掉上一次的残留，避免 cache 越积越多
        dir.listFiles()?.forEach { runCatching { it.delete() } }
        val dest = File(dir, "Douge-$versionName.apk")
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 30_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "Douge-Updater")
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                return@withContext DownloadResult.Failed(Failure.Network("下载失败：HTTP $code"))
            }
            val total = conn.contentLengthLong
            val digest = MessageDigest.getInstance("SHA-256")
            var downloaded = 0L
            conn.inputStream.use { input ->
                dest.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        coroutineContext.ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        digest.update(buffer, 0, read)
                        downloaded += read
                        onProgress(Progress(downloaded, total))
                    }
                }
            }
            val actual = digest.digest().toHex()
            if (expectedSha256 != null && !actual.equals(expectedSha256, ignoreCase = true)) {
                dest.delete()
                return@withContext DownloadResult.Failed(Failure.HashMismatch(expectedSha256, actual))
            }
            DownloadResult.Ready(dest, actual)
        } catch (e: CancellationException) {
            dest.delete()
            throw e
        } catch (e: SocketTimeoutException) {
            dest.delete()
            DownloadResult.Failed(Failure.Network("下载超时，稍后再试"))
        } catch (e: IOException) {
            dest.delete()
            DownloadResult.Failed(Failure.Network(e.message ?: "网络中断"))
        } catch (e: Exception) {
            dest.delete()
            DownloadResult.Failed(Failure.Unknown(e.message ?: "下载失败"))
        } finally {
            conn?.disconnect()
        }
    }

    /** 返回 null 表示签名一致；否则给出不一致的原因。 */
    fun verifySignature(context: Context, apk: File): Failure? {
        val pm = context.packageManager
        val flags = PackageManager.GET_SIGNING_CERTIFICATES
        val installed = runCatching { pm.getPackageInfo(context.packageName, flags) }.getOrNull()
            ?: return Failure.SignatureMismatch("读不到当前应用的签名")
        val archive = runCatching { pm.getPackageArchiveInfo(apk.absolutePath, flags) }.getOrNull()
            ?: return Failure.SignatureMismatch("安装包无法解析")
        val current = signerHashes(installed.signingInfo)
        val incoming = signerHashes(archive.signingInfo)
        if (current.isEmpty() || incoming.isEmpty()) {
            return Failure.SignatureMismatch("安装包缺少签名信息")
        }
        return if (current.any { it in incoming }) {
            null
        } else {
            Failure.SignatureMismatch("签名与当前应用不一致")
        }
    }

    fun canInstallPackages(context: Context): Boolean =
        runCatching { context.packageManager.canRequestPackageInstalls() }.getOrDefault(false)

    /** 跳到「安装未知应用」的授权页。 */
    fun openInstallPermissionSettings(context: Context) {
        runCatching {
            context.startActivity(
                Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${context.packageName}"),
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    /** 拉起系统安装界面；返回 null 表示已经交出去，否则是失败原因。 */
    fun install(context: Context, apk: File): Failure? {
        if (!canInstallPackages(context)) return Failure.Permission
        val uri = runCatching {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apk)
        }.getOrNull() ?: return Failure.Unknown("无法提供安装包")
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            null
        } catch (e: ActivityNotFoundException) {
            Failure.NoInstaller("系统没有可用的安装器")
        } catch (e: Exception) {
            Failure.Unknown(e.message ?: "无法打开安装界面")
        }
    }

    private fun signerHashes(info: SigningInfo?): Set<String> {
        if (info == null) return emptySet()
        val signers = if (info.hasMultipleSigners()) {
            info.apkContentsSigners
        } else {
            info.signingCertificateHistory
        }
        return signers.map { it.toByteArray().sha256Hex() }.toSet()
    }

    private fun ByteArray.sha256Hex(): String =
        MessageDigest.getInstance("SHA-256").digest(this).toHex()

    private fun ByteArray.toHex(): String =
        joinToString("") { "%02x".format(it.toInt() and 0xFF) }
}
