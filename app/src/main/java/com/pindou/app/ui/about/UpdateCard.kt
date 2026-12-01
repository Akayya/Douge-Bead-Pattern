package com.pindou.app.ui.about

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.pindou.app.data.AppUpdater
import com.pindou.app.data.UpdateChecker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * 「更新」卡片：检查 → 发现新版本 → 应用内下载 → 校验哈希与签名 → 交给系统安装器。
 *
 * 网络只在用户点按钮后发生；安装始终由系统界面让用户确认，App 不做也做不到静默安装。
 */
@Composable
internal fun UpdateCard(currentVersion: String) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<UiState>(UiState.Idle) }
    var job by remember { mutableStateOf<Job?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            job?.cancel()
            job = null
        }
    }

    fun startCheck() {
        if (state is UiState.Checking) return
        state = UiState.Checking
        scope.launch {
            state = when (val outcome = UpdateChecker.check(currentVersion)) {
                is UpdateChecker.Outcome.Done ->
                    if (outcome.isNewer) {
                        UiState.Available(outcome.info)
                    } else {
                        // 显示本机版本，而不是远端的旧版本号，免得「已是最新 0.6.37」和本机对不上
                        UiState.UpToDate(currentVersion)
                    }

                is UpdateChecker.Outcome.Failed ->
                    UiState.CheckFailed(describeCheckError(outcome.kind))
            }
        }
    }

    fun startDownload(info: UpdateChecker.ReleaseInfo) {
        if (!AppUpdater.canInstallPackages(context)) {
            state = UiState.NeedPermission(info)
            return
        }
        job?.cancel()
        job = scope.launch {
            state = UiState.Downloading(info, AppUpdater.Progress(0, 0))
            val result = AppUpdater.download(
                context = context,
                url = info.downloadUrl,
                versionName = info.versionName,
                expectedSha256 = info.sha256,
            ) { progress ->
                withContext(Dispatchers.Main.immediate) {
                    state = UiState.Downloading(info, progress)
                }
            }
            when (result) {
                is AppUpdater.DownloadResult.Failed ->
                    state = UiState.DownloadFailed(describeFailure(result.failure), info)

                is AppUpdater.DownloadResult.Ready -> {
                    state = UiState.Verifying(info)
                    val signatureFailure = AppUpdater.verifySignature(context, result.apk)
                    if (signatureFailure != null) {
                        state = UiState.DownloadFailed(describeFailure(signatureFailure), info)
                        return@launch
                    }
                    val installFailure = AppUpdater.install(context, result.apk)
                    state = if (installFailure == null) {
                        UiState.InstallLaunched(info.versionName)
                    } else {
                        UiState.DownloadFailed(describeFailure(installFailure), info)
                    }
                }
            }
        }
    }

    fun cancelDownload(backTo: UpdateChecker.ReleaseInfo?) {
        job?.cancel()
        job = null
        state = if (backTo != null) UiState.Available(backTo) else UiState.Idle
    }

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                "更新",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )

            when (val current = state) {
                is UiState.Idle -> Text(
                    "看看有没有新版本。只有点这个按钮时才会访问 Gitee / GitHub，不上传任何数据。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                is UiState.Checking -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 2.dp,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "正在检查…",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                is UiState.UpToDate -> Text(
                    "已是最新版本 ${current.version}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                is UiState.Available -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        "发现新版本 ${current.info.versionName}",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold,
                    )
                    val meta = listOfNotNull(
                        current.info.sizeBytes?.takeIf { it > 0 }?.let { formatSize(it) },
                        current.info.source.label,
                    ).joinToString(" · ")
                    if (meta.isNotEmpty()) {
                        Text(
                            meta,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    val brief = summarizeNotes(current.info.notes)
                    if (brief.isNotEmpty()) {
                        Text(
                            brief,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            onClick = { startDownload(current.info) },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("下载并安装", style = MaterialTheme.typography.labelLarge)
                        }
                        TextButton(onClick = { state = UiState.Idle }) {
                            Text("暂不")
                        }
                    }
                    Text(
                        "下载完会校验哈希和签名，再交给系统安装界面确认。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                is UiState.Downloading -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        "正在下载 ${current.info.versionName}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    if (current.progress.hasTotal) {
                        LinearProgressIndicator(
                            progress = { current.progress.fraction },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    Text(
                        if (current.progress.hasTotal) {
                            String.format(
                                Locale.US,
                                "%d%% · %s / %s",
                                (current.progress.fraction * 100).toInt(),
                                formatSize(current.progress.downloaded),
                                formatSize(current.progress.total),
                            )
                        } else {
                            "已下载 ${formatSize(current.progress.downloaded)}"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(onClick = { cancelDownload(current.info) }) {
                        Text("取消下载")
                    }
                }

                is UiState.Verifying -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 2.dp,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "正在校验安装包…",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                is UiState.NeedPermission -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        "还需要允许豆格「安装未知应用」，系统才能弹出安装界面。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { AppUpdater.openInstallPermissionSettings(context) }) {
                            Text("去设置授权", style = MaterialTheme.typography.labelLarge)
                        }
                        TextButton(onClick = { startDownload(current.info) }) {
                            Text("已授权，继续", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                    TextButton(onClick = { cancelDownload(current.info) }) {
                        Text("取消")
                    }
                }

                is UiState.InstallLaunched -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        "已交给系统安装 ${current.version}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        "请在系统弹出的界面里点「安装」。装好后重新打开豆格即可，图纸和进度都会保留。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                is UiState.CheckFailed -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        current.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    TextButton(onClick = { openReleasesPage(uriHandler) }) {
                        Text("在浏览器打开发布页", style = MaterialTheme.typography.labelLarge)
                    }
                }

                is UiState.DownloadFailed -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        current.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { startDownload(current.info) }) {
                            Text("重试", style = MaterialTheme.typography.labelLarge)
                        }
                        TextButton(onClick = { cancelDownload(current.info) }) {
                            Text("返回", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                    TextButton(onClick = { openReleasesPage(uriHandler) }) {
                        Text("装不上？在浏览器打开发布页", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }

            val showCheckButton = state is UiState.Idle ||
                state is UiState.UpToDate ||
                state is UiState.CheckFailed
            if (showCheckButton) {
                OutlinedButton(
                    onClick = { startCheck() },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        if (state is UiState.Idle) "检查更新" else "重新检查",
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
        }
    }
}

private sealed interface UiState {
    data object Idle : UiState
    data object Checking : UiState
    data class UpToDate(val version: String) : UiState
    data class Available(val info: UpdateChecker.ReleaseInfo) : UiState
    data class Downloading(
        val info: UpdateChecker.ReleaseInfo,
        val progress: AppUpdater.Progress,
    ) : UiState

    data class Verifying(val info: UpdateChecker.ReleaseInfo) : UiState
    data class NeedPermission(val info: UpdateChecker.ReleaseInfo) : UiState
    data class InstallLaunched(val version: String) : UiState
    data class CheckFailed(val message: String) : UiState
    data class DownloadFailed(
        val message: String,
        val info: UpdateChecker.ReleaseInfo,
    ) : UiState
}

private val UpdateChecker.ReleaseInfo.Source.label: String
    get() = when (this) {
        UpdateChecker.ReleaseInfo.Source.Gitee -> "来自 Gitee"
        UpdateChecker.ReleaseInfo.Source.GitHub -> "来自 GitHub"
    }

private fun formatSize(bytes: Long?): String = when {
    bytes == null || bytes <= 0L -> "0 KB"
    bytes >= 1_000_000L -> String.format(Locale.US, "%.1f MB", bytes / 1_000_000.0)
    else -> String.format(Locale.US, "%.0f KB", bytes / 1_000.0)
}

/**
 * 取更新说明的要点：优先用列表项，没有列表就取正文行。
 * 跳过 Markdown 标题行和纯符号行，行首的 emoji/符号（如国旗）也去掉——
 * Release notes 的第一行通常是标题，界面上已经有版本号了，不必重复。
 */
private fun summarizeNotes(notes: String): String {
    fun clean(raw: String): String =
        stripLeadingSymbols(raw.replace("**", "").replace("`", ""))

    val lines = notes.lines().map { it.trim() }
    val bullets = lines
        .filter { it.startsWith("- ") || it.startsWith("* ") }
        .map { clean(it.removePrefix("- ").removePrefix("* ")) }
        .filter { it.isNotEmpty() }
    val picked = bullets.ifEmpty {
        lines.filter { it.isNotEmpty() && !it.startsWith("#") }
            .map { clean(it.removePrefix("#").trim()) }
            .filter { it.isNotEmpty() }
            .drop(1) // 第一行是「豆格 x.y.z —— …」标题，和版本号重复
    }.take(2)
    if (picked.isEmpty()) return ""
    var text = picked.joinToString("\n")
    if (text.length > 140) text = text.take(140) + "…"
    return text
}

/** 去掉行首的非文字字符（emoji、国旗、项目符号等）。 */
private fun stripLeadingSymbols(raw: String): String =
    raw.dropWhile { !it.isLetterOrDigit() }.trim()

private fun describeCheckError(kind: UpdateChecker.ErrorKind): String = when (kind) {
    UpdateChecker.ErrorKind.Network -> "连不上服务器，检查一下网络再试。"
    UpdateChecker.ErrorKind.Timeout -> "连接超时，可能是网络不稳，稍后再试。"
    UpdateChecker.ErrorKind.Blocked -> "连接被中断，可能是当前网络访问不了 Gitee / GitHub。"
    UpdateChecker.ErrorKind.RateLimited -> "请求太频繁了，过一会儿再试。"
    UpdateChecker.ErrorKind.AssetMissing -> "发布页里没找到安装包，请到发布页手动下载。"
    UpdateChecker.ErrorKind.Parse -> "返回内容看不懂，可能接口变了。"
    UpdateChecker.ErrorKind.Unknown -> "检查失败，请稍后再试。"
}

private fun describeFailure(failure: AppUpdater.Failure): String = when (failure) {
    is AppUpdater.Failure.Permission -> "还需要「安装未知应用」权限。"
    is AppUpdater.Failure.Network -> failure.detail
    is AppUpdater.Failure.HashMismatch -> "安装包校验不通过，已停止。请到发布页手动下载。"
    is AppUpdater.Failure.SignatureMismatch ->
        "${failure.detail}，已拒绝安装。为安全起见请不要安装这个包。"
    is AppUpdater.Failure.NoInstaller -> failure.detail
    is AppUpdater.Failure.Unknown -> failure.detail
}

/** 发布页：国内优先 Gitee，打不开再回退 GitHub。 */
private const val GITEE_RELEASES_URL = "https://gitee.com/Akayya/Douge-Bead-Pattern/releases"
private const val GITHUB_RELEASES_URL = "https://github.com/Akayya/Douge-Bead-Pattern/releases"

private fun openReleasesPage(handler: UriHandler) {
    val opened = runCatching { handler.openUri(GITEE_RELEASES_URL) }.isSuccess
    if (!opened) runCatching { handler.openUri(GITHUB_RELEASES_URL) }
}
