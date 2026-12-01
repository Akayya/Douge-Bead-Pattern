package com.pindou.app.ui.about

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/**
 * 关于页。里面的"赞助支持"是纯自愿的：不放广告、不锁功能、不弹窗催促，
 * 只有本页一个入口。爱发电和 GitHub 都只是普通链接，只有用户主动点开时才会跳浏览器。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AboutScreen(
    onBack: () -> Unit,
    patternCount: Int = 0,
    onBackupImported: () -> Unit = {},
) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val version = remember {
        runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull() ?: "0.1.0"
    }
    var dataVersion by remember { mutableIntStateOf(0) }
    val onDataRestored = {
        dataVersion += 1
        onBackupImported()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("关于", style = MaterialTheme.typography.titleLarge) },
                navigationIcon = {
                    Text(
                        text = "返回",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .clickable(onClick = onBack)
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { inner ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(inner)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Spacer(Modifier.height(4.dp))
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("豆格", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                Text(
                    text = "版本 $version",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = "作者 Akayya",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            UpdateCard(currentVersion = version)

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(
                    onClick = {
                        // 国内优先 Gitee，打不开再回退 GitHub；只交给浏览器，App 自身不联网
                        val opened = runCatching { uriHandler.openUri(GITEE_RELEASES_URL) }.isSuccess
                        if (!opened) runCatching { uriHandler.openUri(GITHUB_RELEASES_URL) }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("下载最新版", style = MaterialTheme.typography.labelLarge)
                }
                Text(
                    text = "国内用 Gitee，海外用 GitHub，两个渠道是同一个安装包",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            BackupCard(
                patternCount = patternCount,
                onImported = onDataRestored,
                showMessage = { message -> scope.launch { snackbar.showSnackbar(message) } },
            )

            SnapshotCard(
                refreshKey = dataVersion,
                showMessage = { message -> scope.launch { snackbar.showSnackbar(message) } },
                onRestored = onDataRestored,
            )

            SupportCard()

            InfoCard(
                title = "色板数据来源",
                lines = listOf(
                    "MARD 221 / 291 色号与色值来自开源数据集 HansBug/pindou-color-data（MIT 许可）。",
                    "屏幕色值仅是参考，和实物豆子有材质、批次差异；对不上时可在色板页长按色块校准。",
                ),
            )

            InfoCard(
                title = "开源许可",
                lines = listOf(
                    "豆格本体：MIT License（Copyright (c) 2026 Akayya）",
                    "界面：Jetpack Compose（Apache-2.0）",
                    "色板数据：pindou-color-data（MIT，Copyright (c) 2026 HansBug）",
                ),
            )

            Text(
                text = "没有账号、没有社区，图纸只存在你自己的手机里。",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
            )
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun SupportCard() {
    val uriHandler = LocalUriHandler.current

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("赞助支持", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(
                text = "这个 App 是我自己写的小工具，一直免费、无广告、功能不锁。\n" +
                    "如果它帮你省了时间，可以到爱发电主页请我吃个面包——完全自愿，不赞助也一点不影响使用。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )

            // 站外链接：只有用户主动点才会打开浏览器，App 自身不发起请求。
            Spacer(Modifier.height(2.dp))
            OutlinedButton(
                onClick = {
                    // 主域名打不开时再试备用域名，避免个别网络下 afdian.com 走不通
                    val opened = runCatching { uriHandler.openUri(AFDIAN_URL) }.isSuccess
                    if (!opened) runCatching { uriHandler.openUri(AFDIAN_BACKUP_URL) }
                },
            ) {
                Text("在爱发电支持我", style = MaterialTheme.typography.labelLarge)
            }
            Text(
                text = "afdian.com/a/Akayya　·　备用 ifdian.net/a/Akayya\n点开需要联网，不点不影响任何功能",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )

            HorizontalDivider(Modifier.padding(vertical = 4.dp))

            Text(
                text = "代码以 MIT 协议开源在 GitHub，欢迎来看源码或提问题。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            OutlinedButton(
                onClick = { runCatching { uriHandler.openUri(GITHUB_URL) } },
            ) {
                Text("在 GitHub 看源码", style = MaterialTheme.typography.labelLarge)
            }
            Text(
                text = "github.com/Akayya/Douge-Bead-Pattern",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** 爱发电主页：主域名 afdian.com，ifdian.net 作为备用（个别网络下主站可能打不开）。 */
private const val AFDIAN_URL = "https://afdian.com/a/Akayya"
private const val AFDIAN_BACKUP_URL = "https://ifdian.net/a/Akayya"

/** 下载页：国内优先 Gitee，GitHub 作为海外入口与失败回退。 */
private const val GITEE_RELEASES_URL = "https://gitee.com/Akayya/Douge-Bead-Pattern/releases"
private const val GITHUB_RELEASES_URL = "https://github.com/Akayya/Douge-Bead-Pattern/releases"

/** 项目开源地址。 */
private const val GITHUB_URL = "https://github.com/Akayya/Douge-Bead-Pattern"

@Composable
private fun InfoCard(title: String, lines: List<String>) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            lines.forEach {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
