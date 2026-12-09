package com.pindou.app.ui.library

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.pindou.app.data.Palette
import com.pindou.app.data.Pattern
import com.pindou.app.data.PatternFile
import com.pindou.app.data.PatternTags
import com.pindou.app.ui.PatternThumb
import java.text.Collator
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class LibrarySort(val label: String) {
    Updated("最近更新"),
    Created("最近创建"),
    Name("名称"),
    Beads("豆数"),
}

private const val PREFS_NAME = "library_prefs"
private const val KEY_SORT = "sort"
private const val KEY_ONBOARDED = "onboarded"

private fun readSort(context: Context): LibrarySort {
    val saved = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        .getString(KEY_SORT, null)
    return LibrarySort.entries.firstOrNull { it.name == saved } ?: LibrarySort.Updated
}

private fun saveSort(context: Context, sort: LibrarySort) {
    context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        .edit().putString(KEY_SORT, sort.name).apply()
}

/** 首次引导是否已被用户关掉。关掉一次就永久记住，不再打扰。 */
private fun readOnboarded(context: Context): Boolean =
    context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        .getBoolean(KEY_ONBOARDED, false)

private fun saveOnboarded(context: Context) {
    context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        .edit().putBoolean(KEY_ONBOARDED, true).apply()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    patterns: List<Pattern>,
    palette: Palette,
    paletteTitle: String,
    paletteFor: (String) -> Palette = { palette },
    onOpenPattern: (Pattern) -> Unit,
    onOpenPalette: () -> Unit,
    onOpenAbout: () -> Unit,
    onNewPattern: () -> Unit,
    onNewBlank: (Int, Int) -> Unit = { _, _ -> },
    onRename: (Pattern, String) -> Unit = { _, _ -> },
    onDuplicate: (Pattern) -> Unit = {},
    onDelete: suspend (Pattern) -> Boolean = { true },
    onRestore: (Pattern) -> Unit = {},
    onImportPattern: suspend (Uri) -> PatternFile.Outcome = {
        PatternFile.Outcome.Failure("导入功能不可用")
    },
    onSetTags: (Pattern, List<String>) -> Unit = { _, _ -> },
    /** 批量删除；返回是否成功留了快照（与单张删除语义一致）。 */
    onDeleteMany: suspend (List<Pattern>) -> Boolean = { true },
    /** 给多张图纸追加标签（与已有标签合并，不是覆盖）。 */
    onAddTagsMany: (List<Pattern>, List<String>) -> Unit = { _, _ -> },
) {
    var renameTarget by remember { mutableStateOf<Pattern?>(null) }
    var tagTarget by remember { mutableStateOf<Pattern?>(null) }
    // 标签筛选只在本次会话内有效，和搜索框一样，重启就清空
    var tagFilter by remember { mutableStateOf<Set<String>>(emptySet()) }
    var deleteTarget by remember { mutableStateOf<Pattern?>(null) }
    var showBlank by remember { mutableStateOf(false) }
    var blankW by remember { mutableStateOf("29") }
    var blankH by remember { mutableStateOf("29") }
    var query by remember { mutableStateOf("") }
    val context = LocalContext.current
    var sort by remember { mutableStateOf(readSort(context)) }
    var showSort by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }
    var importNotice by remember { mutableStateOf<String?>(null) }
    var scrollTopAfterImport by remember { mutableStateOf(false) }
    var onboarded by remember { mutableStateOf(readOnboarded(context)) }
    // 多选模式：长按菜单里的「多选」进入，选中的图纸用选择态卡片展示
    var selecting by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var bulkTagOpen by remember { mutableStateOf(false) }
    var bulkDeleteOpen by remember { mutableStateOf(false) }
    var sharingBatch by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val collator = remember { Collator.getInstance(Locale.SIMPLIFIED_CHINESE) }
    val listState = rememberLazyListState()

    // 多选态下系统返回键先退出多选，而不是把整个 App 退到桌面。
    // 库页时 AppRoot 的 BackHandler 是关闭的，不注册这里就会直接退出 Activity。
    BackHandler(enabled = selecting) {
        selecting = false
        selectedIds = emptySet()
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null || importing) return@rememberLauncherForActivityResult
        importing = true
        scope.launch {
            val outcome = onImportPattern(uri)
            importing = false
            when (outcome) {
                is PatternFile.Outcome.Success -> {
                    scrollTopAfterImport = true
                    val mismatches = outcome.mismatchedColors
                    val note = outcome.paletteNote?.let { "，$it" } ?: ""
                    if (mismatches == 0) {
                        snackbar.showSnackbar("已导入「${outcome.pattern.name}」$note")
                    } else {
                        importNotice = "已导入「${outcome.pattern.name}」$note。\n\n" +
                            "来源图纸有 $mismatches 个色号的颜色与本地不同，" +
                            "可能是色板校准差异，显示会有偏差。"
                    }
                }
                is PatternFile.Outcome.Failure -> snackbar.showSnackbar(outcome.message)
            }
        }
    }

    LaunchedEffect(sort, query) {
        listState.scrollToItem(0)
    }

    // 等新图纸进入列表并完成重组后再滚，直接滚会被旧的 key 锚点抵消
    LaunchedEffect(scrollTopAfterImport, patterns.size) {
        if (scrollTopAfterImport) {
            listState.scrollToItem(0)
            scrollTopAfterImport = false
        }
    }

    // patterns 是 SnapshotStateList，直接在组合里算，增删改名后才会跟着刷新
    val trimmedQuery = query.trim()
    val allTags = PatternTags.allOf(patterns)
    val visible = patterns
        .filter { PatternTags.matches(it, trimmedQuery) }
        .let { list -> PatternTags.filter(list, tagFilter) }
        .let { list ->
            when (sort) {
                LibrarySort.Updated -> list.sortedByDescending { it.updatedAt }
                LibrarySort.Created -> list.sortedByDescending { it.createdAt }
                LibrarySort.Name -> list.sortedWith(compareBy(collator) { it.name })
                LibrarySort.Beads -> list.sortedByDescending { it.beadCount }
            }
        }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    if (selecting) {
                        Column {
                            Text("已选 ${selectedIds.size} 张", style = MaterialTheme.typography.titleLarge)
                            Text(
                                "点图纸加选或取消，右上角可全选",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    } else {
                    Column {
                        Text("豆格", style = MaterialTheme.typography.titleLarge)
                        Text(
                            text = if (trimmedQuery.isEmpty() && tagFilter.isEmpty()) {
                                "色板 $paletteTitle · ${patterns.size} 张图纸"
                            } else {
                                "色板 $paletteTitle · 找到 ${visible.size} / ${patterns.size} 张"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    }
                },
                actions = {
                    if (selecting) {
                        Text(
                            text = "全选",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .clickable { selectedIds = visible.map { it.id }.toSet() }
                                .padding(horizontal = 8.dp, vertical = 8.dp),
                        )
                        Text(
                            text = "取消",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .clickable {
                                    selecting = false
                                    selectedIds = emptySet()
                                }
                                .padding(start = 8.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
                        )
                        return@TopAppBar
                    }
                    Text(
                        text = "关于",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .clickable(onClick = onOpenAbout)
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                    )
                    Text(
                        text = if (importing) "导入中…" else "导入图纸",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .clickable(enabled = !importing) {
                                importLauncher.launch(arrayOf("*/*"))
                            }
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                    )
                    Text(
                        text = "色板",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .clickable(onClick = onOpenPalette)
                            .padding(start = 8.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
                    )
                },
            )
        },
        floatingActionButton = {
            Column(
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ExtendedFloatingActionButton(
                    onClick = { showBlank = true },
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    text = { Text("空白画布") },
                    icon = {},
                )
                ExtendedFloatingActionButton(
                    onClick = onNewPattern,
                    text = { Text("图片转图纸") },
                    icon = {},
                )
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { inner ->
        Column(Modifier.fillMaxSize().padding(inner)) {
            // 首次启动的引导卡：关掉一次就永久不再出现；库为空时让空状态自己说话
            if (!onboarded && patterns.isNotEmpty()) {
                OnboardingCard(
                    onDismiss = {
                        onboarded = true
                        saveOnboarded(context)
                    },
                )
            }

            if (patterns.isNotEmpty()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        modifier = Modifier.weight(1f),
                        placeholder = { Text("搜索名称或标签") },
                        singleLine = true,
                        trailingIcon = {
                            if (query.isNotEmpty()) {
                                Box(
                                    Modifier.size(36.dp).clickable { query = "" },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = "×",
                                        style = MaterialTheme.typography.titleMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        },
                    )
                    Box {
                        OutlinedButton(
                            onClick = { showSort = true },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        ) {
                            Text("${sort.label} ▼", style = MaterialTheme.typography.labelLarge)
                        }
                        DropdownMenu(
                            expanded = showSort,
                            onDismissRequest = { showSort = false },
                        ) {
                            LibrarySort.entries.forEach { option ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = if (option == sort) "✓ ${option.label}" else option.label,
                                            color = if (option == sort) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.onSurface
                                            },
                                        )
                                    },
                                    onClick = {
                                        sort = option
                                        saveSort(context, option)
                                        showSort = false
                                    },
                                )
                            }
                        }
                    }
                }
            }

            // 标签筛选：只列库里真实存在的标签，多选 = 命中任一
            if (allTags.isNotEmpty()) {
                LazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(allTags) { tag ->
                        FilterChip(
                            selected = tag in tagFilter,
                            onClick = {
                                tagFilter = if (tag in tagFilter) tagFilter - tag else tagFilter + tag
                            },
                            label = { Text("#$tag", style = MaterialTheme.typography.labelMedium) },
                        )
                    }
                }
            }

            if (selecting) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val hasSelection = selectedIds.isNotEmpty()
                    OutlinedButton(
                        onClick = { bulkTagOpen = true },
                        modifier = Modifier.weight(1f),
                        enabled = hasSelection,
                    ) { Text("打标签") }
                    OutlinedButton(
                        onClick = {
                            if (sharingBatch || !hasSelection) return@OutlinedButton
                            sharingBatch = true
                            val chosen = patterns.filter { it.id in selectedIds }
                            scope.launch {
                                val uris = withContext(Dispatchers.IO) {
                                    runCatching {
                                        PatternFile.shareMany(
                                            context,
                                            chosen.map { it to paletteFor(it.paletteId) },
                                        )
                                    }.getOrNull()
                                }
                                sharingBatch = false
                                if (uris.isNullOrEmpty()) {
                                    snackbar.showSnackbar("分享失败，检查存储空间")
                                    return@launch
                                }
                                val send = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                                    type = PatternFile.MIME
                                    putParcelableArrayListExtra(
                                        Intent.EXTRA_STREAM,
                                        ArrayList<android.net.Uri>(uris),
                                    )
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                val opened = runCatching {
                                    context.startActivity(
                                        Intent.createChooser(send, "分享 ${uris.size} 张图纸"),
                                    )
                                }.isSuccess
                                if (!opened) snackbar.showSnackbar("没有可分享的应用")
                            }
                        },
                        modifier = Modifier.weight(1f),
                        enabled = hasSelection && !sharingBatch,
                    ) { Text(if (sharingBatch) "准备中…" else "分享") }
                    OutlinedButton(
                        onClick = { bulkDeleteOpen = true },
                        modifier = Modifier.weight(1f),
                        enabled = hasSelection,
                    ) { Text("删除", color = MaterialTheme.colorScheme.error) }
                }
            }

            when {
                patterns.isEmpty() -> {
                    Box(
                        modifier = Modifier.fillMaxWidth().weight(1f).padding(32.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("还没有图纸", style = MaterialTheme.typography.titleMedium)
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = "点右下角「图片转图纸」把照片转成图纸，或者用「空白画布」从零开始画。\n也可以先到「色板」里勾掉你手上没有的色号，出图就只用你有的豆子。",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
                visible.isEmpty() -> {
                    Box(
                        modifier = Modifier.fillMaxWidth().weight(1f).padding(32.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = if (trimmedQuery.isNotEmpty()) {
                                    "没有找到「$trimmedQuery」"
                                } else {
                                    "没有带「${tagFilter.joinToString("、")}」的图纸"
                                },
                                style = MaterialTheme.typography.titleMedium,
                                textAlign = TextAlign.Center,
                            )
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = if (tagFilter.isNotEmpty()) {
                                    "换个标签，或者清除筛选看全部。"
                                } else {
                                    "换个关键词试试，或者清空搜索。"
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(4.dp))
                            TextButton(onClick = {
                                query = ""
                                tagFilter = emptySet()
                            }) { Text("清除搜索和筛选") }
                        }
                    }
                }
                else -> {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(visible, key = { it.id }) { pattern ->
                            PatternRow(
                                pattern = pattern,
                                palette = paletteFor(pattern.paletteId),
                                onClick = { onOpenPattern(pattern) },
                                onRename = { renameTarget = pattern },
                                onDuplicate = { onDuplicate(pattern) },
                                onDelete = { deleteTarget = pattern },
                                onEditTags = { tagTarget = pattern },
                                selecting = selecting,
                                selected = pattern.id in selectedIds,
                                onToggleSelect = {
                                    selectedIds = if (pattern.id in selectedIds) {
                                        selectedIds - pattern.id
                                    } else {
                                        selectedIds + pattern.id
                                    }
                                },
                                onEnterSelect = {
                                    selecting = true
                                    selectedIds = setOf(pattern.id)
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    if (bulkDeleteOpen) {
        val targets = patterns.filter { it.id in selectedIds }
        AlertDialog(
            onDismissRequest = { bulkDeleteOpen = false },
            title = { Text("删除 ${targets.size} 张图纸？") },
            text = {
                Column {
                    Text(
                        text = targets.take(5).joinToString("、") { it.name } +
                            if (targets.size > 5) " 等 ${targets.size} 张" else "",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "图纸会从这台手机里删掉。删除前会自动留一份快照，删错了可在「关于 → 本地快照」恢复。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    bulkDeleteOpen = false
                    val list = targets
                    scope.launch {
                        val snapshotted = onDeleteMany(list)
                        selectedIds = emptySet()
                        selecting = false
                        snackbar.showSnackbar(
                            if (snapshotted) {
                                "已删除 ${list.size} 张图纸（已留快照）"
                            } else {
                                "已删除 ${list.size} 张，但自动快照失败"
                            },
                        )
                    }
                }) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { bulkDeleteOpen = false }) { Text("取消") }
            },
        )
    }

    if (bulkTagOpen) {
        var text by remember { mutableStateOf("") }
        val typed = remember(text) { PatternTags.parse(text) }
        val targets = patterns.filter { it.id in selectedIds }
        AlertDialog(
            onDismissRequest = { bulkTagOpen = false },
            title = { Text("给 ${targets.size} 张加标签") },
            text = {
                Column {
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("空格或逗号分隔") },
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "标签会追加到每张图纸已有的标签后面，每张最多 ${PatternTags.MAX_TAGS} 个。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    val suggestions = allTags.filter { it !in typed }
                    if (suggestions.isNotEmpty()) {
                        Spacer(Modifier.height(10.dp))
                        Text(
                            "点一下直接加上",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(4.dp))
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(suggestions) { tag ->
                                FilterChip(
                                    selected = false,
                                    onClick = {
                                        text = PatternTags.normalize(typed + tag).joinToString(" ")
                                    },
                                    label = {
                                        Text("#$tag", style = MaterialTheme.typography.labelMedium)
                                    },
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = typed.isNotEmpty() && targets.isNotEmpty(),
                    onClick = {
                        val added = typed
                        val list = targets
                        bulkTagOpen = false
                        onAddTagsMany(list, added)
                        scope.launch {
                            snackbar.showSnackbar("已给 ${list.size} 张加上 ${added.size} 个标签")
                        }
                    },
                ) { Text("加上") }
            },
            dismissButton = {
                TextButton(onClick = { bulkTagOpen = false }) { Text("取消") }
            },
        )
    }

    importNotice?.let { text ->
        AlertDialog(
            onDismissRequest = { importNotice = null },
            title = { Text("导入完成") },
            text = { Text(text) },
            confirmButton = {
                TextButton(onClick = { importNotice = null }) { Text("知道了") }
            },
        )
    }

    renameTarget?.let { target ->
        var text by remember(target.id) { mutableStateOf(target.name) }
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("重命名") },
            text = {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    singleLine = true,
                    label = { Text("图纸名称") },
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val name = text.trim()
                    if (name.isNotEmpty()) onRename(target, name)
                    renameTarget = null
                }) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { renameTarget = null }) { Text("取消") } },
        )
    }

    tagTarget?.let { target ->
        var text by remember(target.id) { mutableStateOf(target.tags.joinToString(" ")) }
        val typed = remember(text) { PatternTags.parse(text) }
        AlertDialog(
            onDismissRequest = { tagTarget = null },
            title = { Text("标签") },
            text = {
                Column {
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("空格或逗号分隔") },
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "最多 ${PatternTags.MAX_TAGS} 个、每个 ${PatternTags.MAX_LEN} 字，超出自动截断。标签只用来在库里筛选，不影响图纸。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    val suggestions = allTags.filter { it !in typed }
                    if (suggestions.isNotEmpty()) {
                        Spacer(Modifier.height(10.dp))
                        Text(
                            "点一下直接加上",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(4.dp))
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(suggestions) { tag ->
                                FilterChip(
                                    selected = false,
                                    onClick = {
                                        text = PatternTags.normalize(typed + tag).joinToString(" ")
                                    },
                                    label = {
                                        Text("#$tag", style = MaterialTheme.typography.labelMedium)
                                    },
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    onSetTags(target, PatternTags.parse(text))
                    tagTarget = null
                }) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { tagTarget = null }) { Text("取消") } },
        )
    }

    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("删除图纸") },
            text = { Text("「${target.name}」会从这座手机里删掉。删错了可以点下面的「撤销」。") },
            confirmButton = {
                TextButton(onClick = {
                    val deleted = target
                    deleteTarget = null
                    scope.launch {
                        val snapshotted = onDelete(deleted)
                        val result = snackbar.showSnackbar(
                            message = if (snapshotted) "已删除「${deleted.name}」"
                            else "已删除「${deleted.name}」，但自动快照失败",
                            actionLabel = "撤销",
                            withDismissAction = true,
                            duration = SnackbarDuration.Long,
                        )
                        if (result == SnackbarResult.ActionPerformed) onRestore(deleted)
                    }
                }) { Text("删除") }
            },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text("取消") } },
        )
    }

    if (showBlank) {
        val w = blankW.toIntOrNull() ?: 0
        val h = blankH.toIntOrNull() ?: 0
        val valid = w in 4..200 && h in 4..200
        AlertDialog(
            onDismissRequest = { showBlank = false },
            title = { Text("新建空白画布") },
            text = {
                Column {
                    Text(
                        text = "按格子数填。29 是一块标准拼豆板，57 是两块拼起来。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(
                            value = blankW,
                            onValueChange = { blankW = it.filter { c -> c.isDigit() }.take(3) },
                            label = { Text("宽（格）") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        )
                        OutlinedTextField(
                            value = blankH,
                            onValueChange = { blankH = it.filter { c -> c.isDigit() }.take(3) },
                            label = { Text("高（格）") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(29 to 29, 57 to 57, 29 to 57).forEach { (pw, ph) ->
                            OutlinedButton(
                                onClick = { blankW = "$pw"; blankH = "$ph" },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            ) {
                                Text("$pw×$ph", maxLines = 1)
                            }
                        }
                    }
                    if (!valid) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "宽高要在 4 到 200 之间",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (valid) {
                            showBlank = false
                            onNewBlank(w, h)
                        }
                    },
                    enabled = valid,
                ) { Text("创建") }
            },
            dismissButton = { TextButton(onClick = { showBlank = false }) { Text("取消") } },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PatternRow(
    pattern: Pattern,
    palette: Palette,
    onClick: () -> Unit,
    onRename: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
    onEditTags: () -> Unit,
    selecting: Boolean = false,
    selected: Boolean = false,
    onToggleSelect: () -> Unit = {},
    onEnterSelect: () -> Unit = {},
) {
    val stamp = remember(pattern.updatedAt) {
        SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(pattern.updatedAt))
    }
    var menu by remember { mutableStateOf(false) }
    Box {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .combinedClickable(
                    onClick = { if (selecting) onToggleSelect() else onClick() },
                    onLongClick = if (selecting) null else ({ menu = true }),
                ),
            // 多选态下靠边框 + 底色明确"这张被选中了"，只靠左上角的勾太弱
            colors = CardDefaults.cardColors(
                containerColor = if (selected) {
                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                } else {
                    MaterialTheme.colorScheme.surface
                },
            ),
            border = if (selected) {
                BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
            } else {
                null
            },
            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        ) {
            Row(
                modifier = Modifier.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (selecting) {
                    Checkbox(checked = selected, onCheckedChange = null)
                    Spacer(Modifier.width(2.dp))
                }
                PatternThumb(pattern = pattern, palette = palette, size = 68.dp)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    // 名称是卡片里唯一需要被一眼扫到的信息：加粗、单行、长名省略，
                    // 下面的规格和时间都降一级，避免四个字号差不多互相抢
                    Text(
                        text = pattern.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "${pattern.width} × ${pattern.height} · ${pattern.beadCount} 颗 · ${pattern.usage(palette).size} 色",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "更新 $stamp",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                    )
                    if (pattern.tags.isNotEmpty()) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            // 最多显示 3 个，多的用 +N 收住，避免撑高卡片
                            text = pattern.tags.take(3).joinToString(" ") { "#$it" } +
                                if (pattern.tags.size > 3) " +${pattern.tags.size - 3}" else "",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    if (pattern.doneCount > 0) {
                        Spacer(Modifier.height(8.dp))
                        val pct = (pattern.progress * 100).toInt()
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            LinearProgressIndicator(
                                progress = { pattern.progress },
                                modifier = Modifier.weight(1f).height(6.dp),
                                strokeCap = androidx.compose.ui.graphics.StrokeCap.Round,
                                color = if (pct >= 100) {
                                    MaterialTheme.colorScheme.tertiary
                                } else {
                                    MaterialTheme.colorScheme.primary
                                },
                                trackColor = MaterialTheme.colorScheme.surfaceVariant,
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = when {
                                    pct >= 100 -> "已拼完 ${pattern.doneCount}/${pattern.beadCount}"
                                    pct < 1 -> "施工 ${pattern.doneCount}/${pattern.beadCount}"
                                    else -> "施工 $pct%  ${pattern.doneCount}/${pattern.beadCount}"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = if (pct >= 100) {
                                    MaterialTheme.colorScheme.tertiary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                        }
                    }
                }
            }
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(text = { Text("重命名") }, onClick = { menu = false; onRename() })
            DropdownMenuItem(text = { Text("复制一份") }, onClick = { menu = false; onDuplicate() })
            DropdownMenuItem(text = { Text("标签…") }, onClick = { menu = false; onEditTags() })
            DropdownMenuItem(text = { Text("多选") }, onClick = { menu = false; onEnterSelect() })
            DropdownMenuItem(
                text = { Text("删除", color = MaterialTheme.colorScheme.error) },
                onClick = { menu = false; onDelete() },
            )
        }
    }
}

/**
 * 首次启动的引导卡。做成可关闭的卡片而不是弹窗：
 * 这个 App 的定位是"零打扰"，一进来就糊一个必须点掉的对话框与它冲突。
 */
@Composable
private fun OnboardingCard(onDismiss: () -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 8.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.08f),
        ),
    ) {
        Column(Modifier.padding(14.dp)) {
            Text(
                "第一次用豆格？三步就够",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = "1. 右下角「图片转图纸」选一张图，它会数出每个色号要几颗豆子\n" +
                    "2. 进图纸点「开始施工」，拼一颗勾一颗，退出再进进度还在\n" +
                    "3. 详情页「导出 A4 PDF」，29 格模式是实物尺寸，打印后能垫在拼豆板下",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                lineHeight = 19.sp,
            )
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = onDismiss) { Text("知道了") }
        }
    }
}
