package com.pindou.app.ui.build

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pindou.app.data.BoardLayout
import com.pindou.app.data.DeductionStore
import com.pindou.app.data.InventoryDeduction
import com.pindou.app.data.InventoryStore
import com.pindou.app.data.Palette
import com.pindou.app.data.Pattern
import com.pindou.app.data.PatternStore
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.min
import kotlin.math.roundToInt

private enum class BuildView(val label: String) {
    All("全部"),
    ByColor("逐色"),
    ByRow("逐行"),
    Board("按板"),
}

private const val MAX_ZOOM = 6f

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BuildModeScreen(
    pattern: Pattern,
    palette: Palette,
    inventory: InventoryStore,
    deductions: DeductionStore,
    onBack: () -> Unit,
    onPatternChanged: (Pattern) -> Unit,
    minutesPer100: Float = 5f,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }

    val done = remember(pattern.id) { pattern.done.toMutableSet() }
    var doneVersion by remember { mutableIntStateOf(0) }
    var view by remember { mutableStateOf(BuildView.All) }
    var showCodes by remember { mutableStateOf(false) }
    var onlyUndone by remember { mutableStateOf(false) }
    // 防误触：默认开着，已打勾的格子再点不会掉勾（要取消请长按清行/清色）
    var lockDone by remember { mutableStateOf(true) }
    var highlight by remember { mutableIntStateOf(-1) }
    var row by remember { mutableIntStateOf(0) }
    var cursor by remember { mutableIntStateOf(-1) }
    var status by remember { mutableStateOf("") }

    var scale by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    var jumpTick by remember { mutableIntStateOf(0) }
    var boardSpan by remember { mutableIntStateOf(29) }
    var focusTick by remember { mutableIntStateOf(0) }

    var deducted by remember(pattern.id) { mutableStateOf(deductions.isDeducted(pattern.id)) }
    var showDeductDialog by remember(pattern.id) { mutableStateOf(false) }
    var showResetDialog by remember(pattern.id) { mutableStateOf(false) }
    var autoPromptDone by remember(pattern.id) { mutableStateOf(false) }
    var lastFinished by remember(pattern.id) { mutableIntStateOf(-1) }

    val usage = remember(pattern.id) { pattern.usage(palette) }

    fun persist() {
        val updated = Pattern(
            id = pattern.id,
            name = pattern.name,
            width = pattern.width,
            height = pattern.height,
            paletteId = pattern.paletteId,
            cells = pattern.cells,
            createdAt = pattern.createdAt,
            updatedAt = System.currentTimeMillis(),
            done = done.toMutableSet(),
        )
        PatternStore.save(context, updated)
        onPatternChanged(updated)
    }

    // 打勾后 500ms 落盘，避免每点一下都写文件
    LaunchedEffect(doneVersion) {
        if (doneVersion == 0) return@LaunchedEffect
        delay(500)
        persist()
    }

    val total = pattern.beadCount
    // done 是普通 MutableSet，靠 doneVersion 驱动重组；顶栏「重置」按钮的显示条件
    // 和进度数字都在组合体里算，所以这里必须读一次，否则打勾后顶栏不刷新
    @Suppress("UNUSED_EXPRESSION")
    doneVersion
    val finished = done.count { it in pattern.cells.indices && pattern.cells[it] >= 0 }
    val remainMinutes = ((total - finished) / 100f * minutesPer100).roundToInt()
    val complete = total > 0 && finished == total

    val boardCount = BoardLayout.count(pattern.width, pattern.height, boardSpan)
    val currentBoard = if (view == BuildView.Board) {
        highlight.coerceIn(0, (boardCount - 1).coerceAtLeast(0))
    } else {
        -1
    }
    val boardBounds = if (currentBoard >= 0) {
        BoardLayout.bounds(currentBoard, pattern.width, pattern.height, boardSpan)
    } else {
        null
    }

    fun countInBoard(bounds: BoardLayout.Bounds?, onlyDone: Boolean): Int {
        if (bounds == null) return 0
        var n = 0
        for (y in bounds.row0 until bounds.row0 + bounds.height) {
            val base = y * pattern.width
            for (x in bounds.col0 until bounds.col0 + bounds.width) {
                val idx = base + x
                if (pattern.cells[idx] >= 0 && (!onlyDone || idx in done)) n++
            }
        }
        return n
    }

    val boardTotal = countInBoard(boardBounds, onlyDone = false)
    val boardDone = countInBoard(boardBounds, onlyDone = true)

    fun focusBoard(index: Int) {
        // 手势/点击回调里不能读组合期缓存的 val，板数会停在上一次重组时的值
        val count = BoardLayout.count(pattern.width, pattern.height, boardSpan)
        if (count <= 0) return
        highlight = index.coerceIn(0, count - 1)
        status = ""
        focusTick++
    }

    fun selectSpan(span: Int) {
        val normalized = BoardLayout.normalizeSpan(span)
        if (normalized == boardSpan) return
        val firstBead = pattern.cells.indexOfFirst { it >= 0 }.takeIf { it >= 0 } ?: 0
        val anchor = if (cursor in pattern.cells.indices) cursor else firstBead
        boardSpan = normalized
        highlight = BoardLayout.indexAt(anchor, pattern.width, normalized)
        status = ""
        focusTick++
    }

    fun deductionPlan(): InventoryDeduction.Plan =
        InventoryDeduction.plan(usage) { code -> inventory.count(pattern.paletteId, code) }

    val deduction = if (complete) deductionPlan() else null

    // 只在本屏内从“没拼完”变成“拼完”的那一刻提示一次；进来时已拼完只显示下方入口。
    LaunchedEffect(finished, total, deducted) {
        val nowComplete = total > 0 && finished == total
        val wasComplete = lastFinished < 0 || (total > 0 && lastFinished == total)
        lastFinished = finished
        if (nowComplete && !wasComplete && !deducted && !autoPromptDone &&
            deductionPlan().trackedColors > 0
        ) {
            autoPromptDone = true
            showDeductDialog = true
        }
    }

    fun applyDeduction(plan: InventoryDeduction.Plan) {
        showDeductDialog = false
        if (plan.lines.isEmpty()) return
        // 先落“已扣”标记再改库存：万一中途崩溃，最多少扣，不会重复扣。
        deductions.mark(pattern.id)
        inventory.setAll(pattern.paletteId, plan.after)
        deducted = true
        val msg = buildString {
            append("豆仓已扣 ${plan.trackedColors} 色 ${plan.deductedBeads} 颗")
            if (plan.shortColors > 0) append("；${plan.shortColors} 色库存不足，已扣到 0")
        }
        status = msg
        persist()
        scope.launch { snackbar.showSnackbar(msg) }
    }

    // 注意：这里必须每次现算，不能提前存成 val——手势 lambda 只在首帧创建一次，
    // 存 val 会让「逐色/逐行/按板」的筛选条件永远停在初始值（切视图后照样能点别的格子）。
    fun groupColor(): Int = if (view == BuildView.ByColor) highlight else -1
    fun groupRow(): Int = if (view == BuildView.ByRow) highlight else -1
    fun groupBoard(): Int = if (view == BuildView.Board) {
        val count = BoardLayout.count(pattern.width, pattern.height, boardSpan)
        highlight.coerceIn(0, (count - 1).coerceAtLeast(0))
    } else {
        -1
    }

    fun inGroup(idx: Int): Boolean {
        val v = pattern.cells.getOrNull(idx) ?: -1
        val gc = groupColor()
        val gr = groupRow()
        val gb = groupBoard()
        return (gc < 0 || v == gc) &&
            (gr < 0 || idx / pattern.width == gr) &&
            (gb < 0 || BoardLayout.indexAt(idx, pattern.width, boardSpan) == gb)
    }

    fun toggle(idx: Int) {
        if (idx < 0) return
        if (pattern.cells[idx] < 0) return
        if (!inGroup(idx)) {
            val gc = groupColor()
            val gr = groupRow()
            val gb = groupBoard()
            status = when {
                gc >= 0 -> "逐色视图：只能勾 ${palette.get(gc)?.code ?: "这个色"} 的格子"
                gr >= 0 -> "逐行视图：只能勾第 ${gr + 1} 行的格子"
                gb >= 0 -> "按板视图：只能勾第 ${gb + 1} 板的格子"
                else -> "这个格子不在当前视图里"
            }
            return
        }
        if (idx in done) {
            if (lockDone) {
                status = "防误触：已打勾的格子再点不会掉，要改请长按那一行"
                return
            }
            done.remove(idx)
        } else {
            done.add(idx)
            status = ""
        }
        doneVersion++
    }

    // 逐色视图：把当前颜色剩下的格子一次勾完，适合大面积纯色
    fun markColorAll() {
        val gc = groupColor()
        if (gc < 0) return
        val targets = pattern.cells.indices.filter { pattern.cells[it] == gc && it !in done }
        if (targets.isEmpty()) {
            status = "这一色已经全勾完了"
            return
        }
        done.addAll(targets)
        doneVersion++
        status = "全勾 ${palette.get(gc)?.code ?: "这一色"}：补上 ${targets.size} 颗"
    }

    fun clearGroup(idx: Int) {
        if (idx < 0) {
            status = "这里还没有打勾"
            return
        }
        val rowOf = idx / pattern.width
        val gc = groupColor()
        val gr = groupRow()
        val gb = groupBoard()
        val targets = when {
            gc >= 0 -> done.filter { pattern.cells[it] == gc }
            gr >= 0 -> done.filter { it / pattern.width == gr }
            gb >= 0 -> done.filter { BoardLayout.indexAt(it, pattern.width, boardSpan) == gb }
            else -> done.filter { it / pattern.width == rowOf }
        }
        if (targets.isEmpty()) {
            status = "这里还没有打勾"
            return
        }
        done.removeAll(targets.toSet())
        doneVersion++
        status = "清掉 ${targets.size} 个勾"
    }

    fun jumpToNextUndone() {
        val n = pattern.width * pattern.height
        if (n <= 0) return
        val start = if (cursor in 0 until n) cursor + 1 else 0
        var found = -1
        for (k in 0 until n) {
            val idx = (start + k) % n
            if (pattern.cells[idx] >= 0 && idx !in done) {
                found = idx
                break
            }
        }
        if (found < 0) {
            status = "全部拼完了"
            return
        }
        cursor = found
        val r = found / pattern.width
        val c = found % pattern.width
        when (view) {
            BuildView.ByRow -> {
                row = r
                highlight = r
            }
            BuildView.ByColor -> highlight = pattern.cells[found]
            BuildView.Board -> highlight = BoardLayout.indexAt(found, pattern.width, boardSpan)
            BuildView.All -> Unit
        }
        val code = palette.get(pattern.cells[found])?.code ?: ""
        val boardText = if (view == BuildView.Board) "第 ${highlight + 1} 板 · " else ""
        status = "下一处：${boardText}第 ${r + 1} 行 · 第 ${c + 1} 列 · $code"
        if (view == BuildView.Board) focusTick++ else jumpTick++
    }

    /**
     * 清空全部打勾，图纸本身和豆仓库存都不动。
     *
     * 只清 done：DeductionStore 里的「已扣减」标记保留，所以同一张图纸再拼一遍
     * 到 100% 也不会重复扣库存（要退库存请到色板页手动改）。
     */
    fun resetProgress() {
        val cleared = done.size
        done.clear()
        doneVersion++
        status = ""
        scope.launch { snackbar.showSnackbar("已清空 $cleared 个勾，可以从头拼了") }
    }

    if (showResetDialog) {
        AlertDialog(
            onDismissRequest = { showResetDialog = false },
            title = { Text("清空施工进度？") },
            text = {
                Column {
                    Text(
                        "这张图纸上打过的 ${done.size} 个勾会全部清掉，回到没开始的状态。",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "图纸本身不动，豆仓库存也不动；之前拼完扣过的库存不会重复扣。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    showResetDialog = false
                    resetProgress()
                }) { Text("清空勾") }
            },
            dismissButton = {
                TextButton(onClick = { showResetDialog = false }) { Text("取消") }
            },
        )
    }

    if (showDeductDialog && deduction != null) {
        AlertDialog(
            onDismissRequest = { showDeductDialog = false },
            title = { Text("从豆仓扣减？") },
            text = {
                Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                    Text(
                        "图纸已拼完。按当前豆仓记录扣掉这些色号：",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Spacer(Modifier.height(8.dp))
                    deduction.lines.forEach { line ->
                        val color = palette.get(palette.indexOf(line.code))
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                Modifier
                                    .size(14.dp)
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(Color(color?.argb ?: 0xFFEDEDF2.toInt()))
                                    .border(1.dp, Color(0x33000000), RoundedCornerShape(3.dp)),
                            )
                            Spacer(Modifier.width(8.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    "${line.code} · 用 ${line.needed} 颗",
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                Text(
                                    "库存 ${line.stock} → ${line.after}" +
                                        if (line.shortage > 0) " · 缺 ${line.shortage}，扣到 0" else "",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (line.shortage > 0) {
                                        MaterialTheme.colorScheme.error
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                )
                            }
                        }
                    }
                    if (deduction.untrackedColors > 0) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "另有 ${deduction.untrackedColors} 色 / ${deduction.untrackedBeads} 颗没记库存，不扣。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "每张图纸只扣一次；扣错了请到色板页手动改。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { applyDeduction(deduction) }) { Text("确认扣减") }
            },
            dismissButton = {
                TextButton(onClick = { showDeductDialog = false }) { Text("暂不扣减") }
            },
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("施工 · ${pattern.name}", style = MaterialTheme.typography.titleMedium) },
                navigationIcon = {
                    TextButton(onClick = {
                        persist()
                        onBack()
                    }) { Text("返回") }
                },
                // 只有真打过勾才显示，避免新图纸上挂个没用的按钮
                actions = {
                    if (done.isNotEmpty()) {
                        TextButton(onClick = { showResetDialog = true }) { Text("重置") }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { inner ->
        Column(Modifier.fillMaxSize().padding(inner)) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 12.dp, top = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BuildView.entries.forEach { v ->
                    FilterChip(
                        selected = view == v,
                        onClick = {
                            view = v
                            highlight = when (v) {
                                BuildView.All -> -1
                                BuildView.ByColor -> usage.firstOrNull()?.let { palette.indexOf(it.color.code) } ?: -1
                                BuildView.ByRow -> row
                                BuildView.Board -> BoardLayout.indexAt(
                                    cursor.takeIf { it in pattern.cells.indices }
                                        ?: pattern.cells.indexOfFirst { it >= 0 && it !in done }.takeIf { it >= 0 }
                                        ?: 0,
                                    pattern.width,
                                    boardSpan,
                                )
                            }
                            status = ""
                            if (v == BuildView.Board) focusTick++
                        },
                        label = { Text(v.label) },
                    )
                }
            }

            // 第二行：三个开关 + 复位（缩放过才出现）
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilterChip(
                    selected = onlyUndone,
                    onClick = { onlyUndone = !onlyUndone },
                    label = { Text("未完成") },
                )
                FilterChip(
                    selected = showCodes,
                    onClick = { showCodes = !showCodes },
                    label = { Text("色号") },
                )
                FilterChip(
                    selected = lockDone,
                    onClick = { lockDone = !lockDone },
                    label = { Text("防误触") },
                )
                Spacer(Modifier.weight(1f))
                if (scale > 1.01f) {
                    TextButton(onClick = { scale = 1f; pan = Offset.Zero }) {
                        Text("复位", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }

            if (view == BuildView.ByColor) {
                LazyRow(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(usage, key = { it.color.code }) { item ->
                        val idx = palette.indexOf(item.color.code)
                        val selected = highlight == idx
                        Box(
                            Modifier
                                .size(34.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color(item.color.argb))
                                .border(
                                    width = if (selected) 3.dp else 1.dp,
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        Color(0x33000000)
                                    },
                                    shape = RoundedCornerShape(8.dp),
                                )
                                .clickable { highlight = idx; status = "" },
                        )
                    }
                }
            }

            if (view == BuildView.ByColor) {
                val active = highlight
                val colorTotal = if (active >= 0) pattern.cells.count { it == active } else 0
                val colorDone = if (active >= 0) {
                    done.count { it in pattern.cells.indices && pattern.cells[it] == active }
                } else {
                    0
                }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "已勾 $colorDone / $colorTotal",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.weight(1f))
                    TextButton(
                        onClick = { markColorAll() },
                        enabled = active >= 0 && colorDone < colorTotal,
                    ) {
                        Text("这一色全勾上")
                    }
                }
            }

            if (view == BuildView.ByRow) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TextButton(onClick = {
                        row = (row - 1).coerceAtLeast(0)
                        highlight = row
                    }) { Text("‹ 上一行") }
                    Text("第 ${row + 1} / ${pattern.height} 行", style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = {
                        row = (row + 1).coerceAtMost(pattern.height - 1)
                        highlight = row
                    }) { Text("下一行 ›") }
                }
            }

            if (view == BuildView.Board) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TextButton(
                        onClick = { focusBoard(currentBoard - 1) },
                        enabled = currentBoard > 0,
                    ) { Text("‹ 上一板") }
                    Text(
                        "第 ${currentBoard + 1} / $boardCount 板",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    TextButton(
                        onClick = { focusBoard(currentBoard + 1) },
                        enabled = currentBoard < boardCount - 1,
                    ) { Text("下一板 ›") }
                }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        "本板已勾 $boardDone / $boardTotal",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.weight(1f))
                    FilterChip(
                        selected = boardSpan == 29,
                        onClick = { selectSpan(29) },
                        label = { Text("29×29") },
                    )
                    FilterChip(
                        selected = boardSpan == 58,
                        onClick = { selectSpan(58) },
                        label = { Text("58×58") },
                    )
                }
            }

            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                LinearProgressIndicator(
                    progress = { if (total == 0) 0f else finished.toFloat() / total },
                    modifier = Modifier.weight(1f),
                )
                Text("$finished / $total", style = MaterialTheme.typography.labelMedium)
            }

            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (total - finished > 0) {
                        "还剩 ${total - finished} 颗 · 约 $remainMinutes 分钟"
                    } else {
                        "全部拼完了"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (complete) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = when {
                            deducted -> "豆仓已扣过（每张图纸只扣一次）"
                            deduction != null && deduction.trackedColors > 0 -> buildString {
                                append("豆仓可扣 ${deduction.trackedColors} 色 / ${deduction.deductedBeads} 颗")
                                if (deduction.shortBeads > 0) append("（还缺 ${deduction.shortBeads}）")
                            }
                            else -> "没有记过库存的色号，暂不扣减"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = if (deducted) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.primary
                        },
                        modifier = Modifier.weight(1f),
                    )
                    if (!deducted && deduction != null && deduction.trackedColors > 0) {
                        TextButton(onClick = { showDeductDialog = true }) { Text("扣减…") }
                    }
                }
            }

            // 状态行：跳转提示 / 视图限制提示，放这里就不会挡住按钮
            Box(Modifier.fillMaxWidth().height(22.dp).padding(horizontal = 12.dp)) {
                if (status.isNotEmpty()) {
                    Text(
                        text = status,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            BoxWithConstraints(
                Modifier.fillMaxWidth().weight(1f).background(Color(0xFFF7F7FA)),
            ) {
                val boxW = constraints.maxWidth.toFloat()
                val boxH = constraints.maxHeight.toFloat()
                val cell = min(boxW / pattern.width, boxH / pattern.height)
                val ox = (boxW - pattern.width * cell) / 2f
                val oy = (boxH - pattern.height * cell) / 2f
                val pivot = Offset(boxW / 2f, boxH / 2f)

                fun clampPan(p: Offset): Offset {
                    val maxX = (boxW * (scale - 1f)) / 2f
                    val maxY = (boxH * (scale - 1f)) / 2f
                    return Offset(p.x.coerceIn(-maxX, maxX), p.y.coerceIn(-maxY, maxY))
                }

                fun indexAt(pos: Offset): Int {
                    val bx = (pos.x - pan.x - pivot.x) / scale + pivot.x
                    val by = (pos.y - pan.y - pivot.y) / scale + pivot.y
                    val cx = ((bx - ox) / cell).toInt()
                    val cy = ((by - oy) / cell).toInt()
                    return if (cx in 0 until pattern.width && cy in 0 until pattern.height) {
                        cy * pattern.width + cx
                    } else {
                        -1
                    }
                }

                // 「下一处未完成」：放大状态下把目标挪到画面中间
                LaunchedEffect(jumpTick) {
                    if (jumpTick == 0 || cursor !in 0 until pattern.width * pattern.height) return@LaunchedEffect
                    if (scale <= 1.05f) return@LaunchedEffect
                    val c = cursor % pattern.width
                    val r = cursor / pattern.width
                    val bcx = ox + c * cell + cell / 2f
                    val bcy = oy + r * cell + cell / 2f
                    pan = clampPan(
                        Offset(
                            pivot.x - (bcx - pivot.x) * scale,
                            pivot.y - (bcy - pivot.y) * scale,
                        ),
                    )
                }

                // 按板视图：切板/换板尺寸时把当前板放大到画面中央
                LaunchedEffect(focusTick) {
                    if (focusTick == 0 || view != BuildView.Board) return@LaunchedEffect
                    val b = boardBounds ?: return@LaunchedEffect
                    val boardW = b.width * cell
                    val boardH = b.height * cell
                    if (boardW <= 0f || boardH <= 0f) return@LaunchedEffect
                    val ns = (minOf(boxW / boardW, boxH / boardH) * 0.82f).coerceIn(1f, MAX_ZOOM)
                    val cx = ox + (b.col0 + b.width / 2f) * cell
                    val cy = oy + (b.row0 + b.height / 2f) * cell
                    val maxX = (boxW * (ns - 1f)) / 2f
                    val maxY = (boxH * (ns - 1f)) / 2f
                    scale = ns
                    pan = Offset(
                        (-(cx - pivot.x) * ns).coerceIn(-maxX, maxX),
                        (-(cy - pivot.y) * ns).coerceIn(-maxY, maxY),
                    )
                }

                Canvas(
                    Modifier
                        .fillMaxSize()
                        // 放大后内容会画到框外，必须裁掉，否则会盖住上面的按钮
                        .clipToBounds()
                        .pointerInput(Unit) {
                            detectTransformGestures { centroid, panChange, zoomChange, _ ->
                                val old = scale
                                val ns = (old * zoomChange).coerceIn(1f, MAX_ZOOM)
                                // 保持捏合中心不动
                                val baseX = (centroid.x - pan.x - pivot.x) / old + pivot.x
                                val baseY = (centroid.y - pan.y - pivot.y) / old + pivot.y
                                val np = Offset(
                                    centroid.x - pivot.x - (baseX - pivot.x) * ns,
                                    centroid.y - pivot.y - (baseY - pivot.y) * ns,
                                )
                                scale = ns
                                pan = clampPan(np + panChange)
                            }
                        }
                        .pointerInput(Unit) {
                            detectTapGestures(
                                onTap = { pos -> toggle(indexAt(pos)) },
                                onLongPress = { pos -> clearGroup(indexAt(pos)) },
                                onDoubleTap = { pos ->
                                    // 双击放大 / 回到 1x，放大时以双击点为中心
                                    if (scale > 1.01f) {
                                        scale = 1f
                                        pan = Offset.Zero
                                    } else {
                                        val ns = 2.2f
                                        val bx = (pos.x - pan.x - pivot.x) / scale + pivot.x
                                        val by = (pos.y - pan.y - pivot.y) / scale + pivot.y
                                        val maxX = (boxW * (ns - 1f)) / 2f
                                        val maxY = (boxH * (ns - 1f)) / 2f
                                        pan = Offset(
                                            (pos.x - pivot.x - (bx - pivot.x) * ns).coerceIn(-maxX, maxX),
                                            (pos.y - pivot.y - (by - pivot.y) * ns).coerceIn(-maxY, maxY),
                                        )
                                        scale = ns
                                    }
                                },
                            )
                        },
                ) {
                    @Suppress("UNUSED_EXPRESSION")
                    doneVersion
                    withTransform({
                        translate(pan.x, pan.y)
                        scale(scale, scale, pivot)
                    }) {
                        for (y in 0 until pattern.height) {
                            for (x in 0 until pattern.width) {
                                val idx = y * pattern.width + x
                                val v = pattern.cells[idx]
                                val left = ox + x * cell
                                val top = oy + y * cell
                                val hidden = onlyUndone && idx in done
                                val argb = if (v < 0 || hidden) {
                                    0xFFEDEDF2.toInt()
                                } else {
                                    palette.get(v)?.argb ?: 0xFFEDEDF2.toInt()
                                }
                                drawRect(Color(argb), Offset(left, top), Size(cell, cell))
                                if (!inGroup(idx) && !hidden) {
                                    drawRect(
                                        Color(0xCCFFFFFF),
                                        Offset(left, top),
                                        Size(cell, cell),
                                    )
                                }
                                if (idx in done && !onlyUndone) {
                                    val c = Offset(left + cell / 2f, top + cell / 2f)
                                    drawCircle(Color(0x33000000), radius = cell * 0.46f, center = c)
                                    drawCircle(Color(0xFF6C4BF4), radius = cell * 0.26f, center = c)
                                    drawCircle(Color(0xFFFFFFFF), radius = cell * 0.11f, center = c)
                                }
                            }
                        }
                        if (cell * scale >= 5f) {
                            val gridColor = Color(0x22555566)
                            val hair = 1f / scale
                            for (x in 0..pattern.width) {
                                drawLine(
                                    gridColor,
                                    Offset(ox + x * cell, oy),
                                    Offset(ox + x * cell, oy + pattern.height * cell),
                                    hair,
                                )
                            }
                            for (y in 0..pattern.height) {
                                drawLine(
                                    gridColor,
                                    Offset(ox, oy + y * cell),
                                    Offset(ox + pattern.width * cell, oy + y * cell),
                                    hair,
                                )
                            }
                            val boardColor = Color(0x774A4A55)
                            var bx = boardSpan
                            while (bx < pattern.width) {
                                drawLine(
                                    boardColor,
                                    Offset(ox + bx * cell, oy),
                                    Offset(ox + bx * cell, oy + pattern.height * cell),
                                    (cell * 0.14f).coerceAtLeast(1.5f) / scale,
                                )
                                bx += boardSpan
                            }
                            var by = boardSpan
                            while (by < pattern.height) {
                                drawLine(
                                    boardColor,
                                    Offset(ox, oy + by * cell),
                                    Offset(ox + pattern.width * cell, oy + by * cell),
                                    (cell * 0.14f).coerceAtLeast(1.5f) / scale,
                                )
                                by += boardSpan
                            }
                        }

                        if (view == BuildView.Board && boardBounds != null) {
                            drawRect(
                                color = Color(0xFF6C4BF4),
                                topLeft = Offset(
                                    ox + boardBounds.col0 * cell,
                                    oy + boardBounds.row0 * cell,
                                ),
                                size = Size(boardBounds.width * cell, boardBounds.height * cell),
                                style = Stroke(width = (cell * 0.16f).coerceAtLeast(2f) / scale),
                            )
                        }

                        if (cursor in 0 until pattern.width * pattern.height) {
                            val cxx = cursor % pattern.width
                            val cyy = cursor / pattern.width
                            val ccx = ox + cxx * cell + cell / 2f
                            val ccy = oy + cyy * cell + cell / 2f
                            drawCircle(
                                color = Color(0xFF6C4BF4),
                                radius = cell * 0.46f,
                                center = Offset(ccx, ccy),
                                style = Stroke(width = (cell * 0.12f).coerceAtLeast(2f) / scale),
                            )
                        }

                        if (showCodes && cell * scale >= 9f) {
                            val paint = android.graphics.Paint().apply {
                                isAntiAlias = true
                                textAlign = android.graphics.Paint.Align.CENTER
                                textSize = (cell * 0.52f).coerceAtMost(13f)
                            }
                            drawIntoCanvas { canvas ->
                                val native = canvas.nativeCanvas
                                for (yy in 0 until pattern.height) {
                                    for (xx in 0 until pattern.width) {
                                        val ii = yy * pattern.width + xx
                                        val vv = pattern.cells[ii]
                                        if (vv < 0) continue
                                        if (onlyUndone && ii in done) continue
                                        val col = palette.get(vv) ?: continue
                                        val codeText = col.code
                                        if (codeText.length > 3) continue
                                        val lum = (0.299f * android.graphics.Color.red(col.argb) +
                                            0.587f * android.graphics.Color.green(col.argb) +
                                            0.114f * android.graphics.Color.blue(col.argb))
                                        paint.color = if (lum > 150f) 0xCC1A1A1A.toInt() else 0xEEFFFFFF.toInt()
                                        val cx = ox + xx * cell + cell / 2f
                                        val cy = oy + yy * cell + cell * 0.70f
                                        native.drawText(codeText, cx, cy, paint)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Row(
                Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = when (view) {
                        BuildView.All -> "点格子打勾，长按清这一行的勾 · 双指缩放"
                        BuildView.ByColor -> "只勾当前颜色，长按清这个颜色的勾 · 双指缩放"
                        BuildView.ByRow -> "只勾当前行，长按清这一行的勾 · 双指缩放"
                        BuildView.Board -> "只勾当前板，长按清这一板的勾 · 双指缩放"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { jumpToNextUndone() }) { Text("下一处未完成 ›") }
            }
        }
    }
}
