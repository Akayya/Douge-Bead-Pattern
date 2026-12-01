package com.pindou.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException

/**
 * 检查更新（第一步：只查版本，不下载、不安装）。
 *
 * 顺序：先 Gitee（国内可直连），失败再 GitHub。两边接口字段不一样，解析器分开写，
 * 都只认名字以 `.apk` 结尾的资产——Gitee 会自动附带源码 zip/tar.gz，不能当安装包。
 *
 * 约束：这里只做一次 HTTP GET + 纯解析，不落盘、不碰 Android 类、不申请安装权限，
 * 所以 [compareVersion] / [parseGitee] / [parseGitHub] 都能在 JVM 单测里直接跑。
 */
object UpdateChecker {

    private const val GITEE_LATEST =
        "https://gitee.com/api/v5/repos/Akayya/Douge-Bead-Pattern/releases/latest"
    private const val GITHUB_LATEST =
        "https://api.github.com/repos/Akayya/Douge-Bead-Pattern/releases/latest"

    /** 连不上就早点失败，不给用户转圈等到烦。 */
    private const val TIMEOUT_MS = 8_000

    data class ReleaseInfo(
        val versionName: String,
        val title: String,
        val notes: String,
        val downloadUrl: String,
        /** GitHub 有、Gitee 没有（接口返回 null），缺失时界面显示「大小未知」。 */
        val sizeBytes: Long?,
        /** GitHub 的 `digest` 字段；Gitee 没有，后续下载完再算。 */
        val sha256: String?,
        val source: Source,
    ) {
        enum class Source { Gitee, GitHub }
    }

    enum class ErrorKind { Network, Timeout, Blocked, RateLimited, AssetMissing, Parse, Unknown }

    sealed interface Outcome {
        data class Done(val info: ReleaseInfo, val isNewer: Boolean) : Outcome
        data class Failed(val kind: ErrorKind, val detail: String) : Outcome
    }

    /** 先 Gitee 后 GitHub；两个都失败时返回最后一次的错误。 */
    suspend fun check(currentVersionName: String): Outcome = withContext(Dispatchers.IO) {
        var lastError: Outcome.Failed? = null
        for (source in ReleaseInfo.Source.entries) {
            val url = when (source) {
                ReleaseInfo.Source.Gitee -> GITEE_LATEST
                ReleaseInfo.Source.GitHub -> GITHUB_LATEST
            }
            when (val result = fetch(url) { text ->
                when (source) {
                    ReleaseInfo.Source.Gitee -> parseGitee(text)
                    ReleaseInfo.Source.GitHub -> parseGitHub(text)
                }
            }) {
                is Fetch.Ok -> return@withContext Outcome.Done(
                    info = result.info,
                    isNewer = compareVersion(result.info.versionName, currentVersionName) > 0,
                )
                is Fetch.Err -> lastError = result.outcome
            }
        }
        lastError ?: Outcome.Failed(ErrorKind.Unknown, "没有可用的更新源")
    }

    // ---- 纯函数，单测直接覆盖 ----

    /** 语义版本比较，忽略 `v` 前缀；缺的段按 0 算，所以 `1.0` 与 `1.0.0` 相等。 */
    internal fun compareVersion(a: String, b: String): Int {
        val pa = versionParts(a)
        val pb = versionParts(b)
        val size = maxOf(pa.size, pb.size)
        for (i in 0 until size) {
            val x = pa.getOrElse(i) { 0 }
            val y = pb.getOrElse(i) { 0 }
            if (x != y) return x.compareTo(y)
        }
        return 0
    }

    internal fun parseGitee(json: String): ReleaseInfo? = runCatching {
        val root = JSONObject(json)
        val tag = root.optString("tag_name").trim()
        if (tag.isEmpty()) return null
        val apk = findApk(root.optJSONArray("assets")) ?: return null
        val body = root.optString("body").trim()
        ReleaseInfo(
            versionName = normalizeVersion(tag),
            title = root.optString("name").ifBlank { tag },
            notes = body,
            downloadUrl = apk.optString("browser_download_url").trim(),
            sizeBytes = apk.optLong("size", 0L).takeIf { it > 0 },
            sha256 = extractSha256(body),
            source = ReleaseInfo.Source.Gitee,
        )
    }.getOrNull()

    internal fun parseGitHub(json: String): ReleaseInfo? = runCatching {
        val root = JSONObject(json)
        val tag = root.optString("tag_name").trim()
        if (tag.isEmpty()) return null
        val apk = findApk(root.optJSONArray("assets")) ?: return null
        val body = root.optString("body").trim()
        val digest = apk.optString("digest").trim()
            .removePrefix("sha256:")
            .lowercase()
            .takeIf { it.length == 64 }
        ReleaseInfo(
            versionName = normalizeVersion(tag),
            title = root.optString("name").ifBlank { tag },
            notes = body,
            downloadUrl = apk.optString("browser_download_url").trim(),
            sizeBytes = apk.optLong("size", 0L).takeIf { it > 0 },
            sha256 = digest ?: extractSha256(body),
            source = ReleaseInfo.Source.GitHub,
        )
    }.getOrNull()

    /**
     * Gitee 接口没有 digest 字段，从 release notes 里找 `SHA-256 <64 位>`。
     * 老版本 notes 可能没写，返回 null，下载时就只靠签名校验。
     */
    internal fun extractSha256(notes: String): String? {
        val match = SHA256_PATTERN.find(notes) ?: return null
        return match.groupValues[1].lowercase()
    }

    private val SHA256_PATTERN = Regex("SHA-?256[^0-9a-fA-F]{0,24}([0-9a-fA-F]{64})")

    // ---- 内部实现 ----

    private sealed interface Fetch {
        data class Ok(val info: ReleaseInfo) : Fetch
        data class Err(val outcome: Outcome.Failed) : Fetch
    }

    private fun fetch(url: String, parser: (String) -> ReleaseInfo?): Fetch {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
                requestMethod = "GET"
                // GitHub 对没有 User-Agent 的请求直接 403
                setRequestProperty("User-Agent", "Douge-UpdateChecker")
                setRequestProperty("Accept", "application/json")
            }
            val code = conn.responseCode
            if (code == 403 || code == 429) {
                return Fetch.Err(Outcome.Failed(ErrorKind.RateLimited, "请求过于频繁（HTTP $code）"))
            }
            if (code !in 200..299) {
                return Fetch.Err(Outcome.Failed(ErrorKind.Network, "服务返回 HTTP $code"))
            }
            val text = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val info = parser(text)
                ?: return Fetch.Err(Outcome.Failed(ErrorKind.AssetMissing, "发布里没找到 APK"))
            Fetch.Ok(info)
        } catch (e: SocketTimeoutException) {
            Fetch.Err(Outcome.Failed(ErrorKind.Timeout, "连接超时"))
        } catch (e: UnknownHostException) {
            Fetch.Err(Outcome.Failed(ErrorKind.Network, "域名解析失败"))
        } catch (e: IOException) {
            val message = e.message.orEmpty()
            val blocked = message.contains("reset", true) ||
                message.contains("refused", true) ||
                message.contains("unreachable", true)
            Fetch.Err(
                Outcome.Failed(
                    kind = if (blocked) ErrorKind.Blocked else ErrorKind.Network,
                    detail = message.ifBlank { "网络错误" },
                ),
            )
        } catch (e: Exception) {
            Fetch.Err(Outcome.Failed(ErrorKind.Unknown, e.message ?: "未知错误"))
        } finally {
            conn?.disconnect()
        }
    }

    private fun findApk(assets: JSONArray?): JSONObject? {
        if (assets == null) return null
        for (i in 0 until assets.length()) {
            val asset = assets.optJSONObject(i) ?: continue
            if (asset.optString("name").endsWith(".apk", ignoreCase = true)) return asset
        }
        return null
    }

    private fun normalizeVersion(raw: String): String =
        raw.trim().removePrefix("v").removePrefix("V")

    private fun versionParts(raw: String): List<Int> =
        normalizeVersion(raw)
            .split('.', '-', '+', '_')
            .map { part -> part.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
}
