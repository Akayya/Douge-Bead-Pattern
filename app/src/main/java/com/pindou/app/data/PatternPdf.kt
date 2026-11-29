package com.pindou.app.data

import android.content.ContentValues
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.ceil

/**
 * A4 施工图 PDF：
 * 第 1 页是总览 + 色号清单（含成本），后面按拼豆板切块，
 * 每页固定 29×29（一块板）或 58×58（2×2 块板），页边界与板边界对齐。
 *
 * 29 模式是 **1:1 实物尺寸**：每格 5mm，整块 29 格 = 145mm（对应 14.5cm 拼豆板），
 * 打印后可直接垫在板下照着拼；58 模式受 A4 页宽限制只能缩小到 3.3mm/格，仅作对照。
 * 每张图纸页都印一条 100mm 校准尺，用来验证打印机有没有偷偷缩放。
 */
object PatternPdf {

    data class Result(val savedAs: String, val pages: Int)

    const val BOARD_SMALL = 29
    const val BOARD_LARGE = 58

    private const val A4_W = 595
    private const val A4_H = 842
    private const val MARGIN = 26f
    private const val HEADER = 44f
    private const val FOOTER = 26f

    // ---- 物理尺寸 ----
    // 1mm = 72/25.4 pt。手工拼豆板是 5mm 一格（29 格 = 145mm），29 模式按此出图，
    // 打印后可直接垫在板下照着拼；58 模式 5mm 会撑到 290mm 超出 A4，只能按页宽缩放。
    private const val PT_PER_MM = 72f / 25.4f
    private const val BEAD_MM = 5f
    private const val RULER_MM = 100f
    private const val RULER_GAP = 42f
    private const val RULER_MAX_Y = 742f

    fun export(
        context: Context,
        pattern: Pattern,
        palette: Palette,
        cost: CostSettings,
        boardSpan: Int = BOARD_SMALL,
    ): Result? {
        val span = normalizeSpan(boardSpan)
        val usage = pattern.usage(palette)
        val doc = PdfDocument()
        val text = Paint().apply { isAntiAlias = true; color = Color.BLACK }
        val fill = Paint().apply { isAntiAlias = false; style = Paint.Style.FILL }

        try {
            drawSummary(doc, pattern, usage, cost, span, text, fill)

            val tilesX = ceil(pattern.width.toFloat() / span).toInt()
            val tilesY = ceil(pattern.height.toFloat() / span).toInt()
            val totalTiles = tilesX * tilesY

            var index = 0
            for (ty in 0 until tilesY) {
                for (tx in 0 until tilesX) {
                    index++
                    val info = PdfDocument.PageInfo.Builder(A4_W, A4_H, index + 1).create()
                    val page = doc.startPage(info)
                    drawTile(
                        page.canvas, pattern, palette, text, fill,
                        pageNo = index, pageTotal = totalTiles,
                        tileX = tx, tileY = ty, span = span,
                    )
                    doc.finishPage(page)
                }
            }
            return save(context, doc, pattern)
        } finally {
            runCatching { doc.close() }
        }
    }

    private fun drawSummary(
        doc: PdfDocument,
        pattern: Pattern,
        usage: List<ColorUsage>,
        cost: CostSettings,
        span: Int,
        text: Paint,
        fill: Paint,
    ) {
        val info = PdfDocument.PageInfo.Builder(A4_W, A4_H, 1).create()
        val page = doc.startPage(info)
        val c = page.canvas

        var y = MARGIN + 22f
        text.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        text.textSize = 20f
        c.drawText(pattern.name, MARGIN, y, text)
        y += 18f
        text.typeface = Typeface.DEFAULT
        text.textSize = 10f
        text.color = Color.DKGRAY
        c.drawText(
            "${pattern.width} × ${pattern.height} 格 · ${pattern.beadCount} 颗 · ${usage.size} 色" +
                "  |  豆子 ${CostSettings.yuan(cost.priceOf(pattern.beadCount))}" +
                "  |  预计 ${CostSettings.duration(cost.minutesOf(pattern.beadCount))}",
            MARGIN, y, text,
        )
        y += 14f
        text.textSize = 8.5f
        c.drawText(
            "分页：每页 ${span}×${span}（${spanTitle(span)}），" +
                "共 ${pageCount(pattern.width, pattern.height, span) - 1} 页图纸",
            MARGIN, y, text,
        )
        // 打印须知：只在清单还没超出版面时插（超过 52 色本来就溢出，别再往里叠字）
        if (usage.size <= 52) {
            y += 11f
            text.textSize = 8.5f
            c.drawText(
                if (isTrueScale(span))
                    "打印选「实际大小 / 100%」：每格 5mm，29 格正好 145mm，能垫在板下照着拼。"
                else
                    "这是缩小预览（每格约 ${cellMmText(span)}mm），只能照着数格子，不能垫在板下。",
                MARGIN, y, text,
            )
            y += 11f
            c.drawText("每页图纸下方有 100mm 校准尺，打完先量一下再动手。", MARGIN, y, text)
        }
        text.color = Color.BLACK
        y += 16f
        fill.color = Color.parseColor("#33000000")
        c.drawRect(MARGIN, y, A4_W - MARGIN, y + 0.8f, fill)
        y += 16f

        text.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        text.textSize = 12f
        c.drawText("取豆清单", MARGIN, y, text)
        text.typeface = Typeface.DEFAULT
        y += 14f

        // 两列排布
        val colW = (A4_W - MARGIN * 2) / 2f
        val rowH = 22f
        var row = 0
        for (item in usage) {
            val col = row / 26
            val line = row % 26
            val x0 = MARGIN + col * colW
            val yy = y + line * rowH
            fill.color = item.color.argb
            c.drawRect(x0, yy, x0 + 16f, yy + 16f, fill)
            fill.color = Color.parseColor("#B0B0B8")
            c.drawRect(x0, yy, x0 + 16f, yy + 0.8f, fill)
            c.drawRect(x0, yy + 15.2f, x0 + 16f, yy + 16f, fill)
            c.drawRect(x0, yy, x0 + 0.8f, yy + 16f, fill)
            c.drawRect(x0 + 15.2f, yy, x0 + 16f, yy + 16f, fill)

            text.textSize = 10f
            c.drawText(item.color.code, x0 + 22f, yy + 12f, text)
            text.textSize = 8f
            text.color = Color.GRAY
            c.drawText(item.color.hex, x0 + 58f, yy + 12f, text)
            text.color = Color.BLACK
            text.textSize = 10f
            c.drawText("${item.count} 颗", x0 + 112f, yy + 12f, text)
            text.textSize = 8f
            text.color = Color.GRAY
            c.drawText(CostSettings.yuan(cost.priceOf(item.count)), x0 + 152f, yy + 12f, text)
            text.color = Color.BLACK
            row++
        }

        // 页脚
        text.textSize = 8f
        text.color = Color.GRAY
        val footY = A4_H - MARGIN
        c.drawText("第 1 页 · 清单", MARGIN, footY, text)
        c.drawText("后面每页是 ${span}×${span}（${spanTitle(span)}），按页码顺序拼", A4_W - MARGIN - 240f, footY, text)
        doc.finishPage(page)
    }

    private fun drawTile(
        c: Canvas,
        pattern: Pattern,
        palette: Palette,
        text: Paint,
        fill: Paint,
        pageNo: Int,
        pageTotal: Int,
        tileX: Int,
        tileY: Int,
        span: Int,
    ) {
        val x0 = tileX * span
        val y0 = tileY * span
        val cols = minOf(span, pattern.width - x0)
        val rows = minOf(span, pattern.height - y0)

        // 格宽只由 span 决定，与 tileX/tileY、剩余 cols/rows 无关，保证跨页原点一致
        val g = grid(span)
        val cell = g.cell
        val gridLeft = g.left
        val gridTop = g.top

        // 页眉
        text.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        text.textSize = 13f
        text.color = Color.BLACK
        c.drawText(pattern.name, MARGIN, MARGIN + 12f, text)
        text.typeface = Typeface.DEFAULT
        text.textSize = 9f
        text.color = Color.DKGRAY
        c.drawText(
            "图纸 $pageNo / $pageTotal · 列 ${x0 + 1}–${x0 + cols} · 行 ${y0 + 1}–${y0 + rows}" +
                " · 每页 $span 格 · " + scaleNote(span),
            MARGIN, MARGIN + 26f, text,
        )
        text.color = Color.BLACK

        // 格子
        for (y in 0 until rows) {
            for (x in 0 until cols) {
                val v = pattern.cells[(y0 + y) * pattern.width + (x0 + x)]
                val left = gridLeft + x * cell
                val top = gridTop + y * cell
                if (v >= 0) {
                    fill.color = palette.get(v)?.argb ?: Color.WHITE
                    c.drawRect(left, top, left + cell, top + cell, fill)
                }
            }
        }

        // 空格填淡灰：打印后能一眼分开「白豆」和「不放豆」
        val emptyFill = Paint().apply {
            isAntiAlias = false
            color = Color.parseColor("#ECECF1")
        }
        for (y in 0 until rows) {
            for (x in 0 until cols) {
                val v = pattern.cells[(y0 + y) * pattern.width + (x0 + x)]
                if (v >= 0) continue
                val left = gridLeft + x * cell
                val top = gridTop + y * cell
                c.drawRect(left, top, left + cell, top + cell, emptyFill)
            }
        }

        // 网格线
        val thin = Paint().apply {
            isAntiAlias = false
            style = Paint.Style.STROKE
            strokeWidth = 0.4f
            color = Color.parseColor("#6690909C")
        }
        val thick = Paint().apply {
            isAntiAlias = false
            style = Paint.Style.STROKE
            strokeWidth = 1.3f
            color = Color.parseColor("#88101018")
        }
        for (gx in 0..cols) {
            val px = gridLeft + gx * cell
            val boardLine = (x0 + gx) % 29 == 0 && gx != 0
            c.drawLine(
                px, gridTop, px, gridTop + rows * cell,
                if (boardLine) thick else thin,
            )
        }
        for (gy in 0..rows) {
            val py = gridTop + gy * cell
            val boardLine = (y0 + gy) % 29 == 0 && gy != 0
            c.drawLine(
                gridLeft, py, gridLeft + cols * cell, py,
                if (boardLine) thick else thin,
            )
        }

        // 行列刻度：每 5 格标一次绝对行列号，拼的时候好数
        val tick = Paint().apply {
            isAntiAlias = true
            textSize = 6f
            color = Color.parseColor("#99101018")
        }
        tick.textAlign = Paint.Align.CENTER
        var cxTick = 0
        while (cxTick < cols) {
            c.drawText(
                "${x0 + cxTick + 1}",
                gridLeft + cxTick * cell + cell / 2f,
                gridTop - 4f,
                tick,
            )
            cxTick += 5
        }
        tick.textAlign = Paint.Align.RIGHT
        var ryTick = 0
        while (ryTick < rows) {
            c.drawText(
                "${y0 + ryTick + 1}",
                gridLeft - 3f,
                gridTop + ryTick * cell + cell * 0.7f,
                tick,
            )
            ryTick += 5
        }

        // 色号字（格子够大时才画）
        if (cell >= 13f) {
            val code = Paint().apply {
                isAntiAlias = true
                textSize = cell * 0.42f
                color = Color.parseColor("#66000000")
                textAlign = Paint.Align.CENTER
            }
            for (y in 0 until rows) {
                for (x in 0 until cols) {
                    val v = pattern.cells[(y0 + y) * pattern.width + (x0 + x)]
                    if (v < 0) continue
                    val cc = palette.get(v) ?: continue
                    val cx = gridLeft + x * cell + cell / 2f
                    val cy = gridTop + y * cell + cell / 2f + code.textSize / 3f
                    c.drawText(cc.code, cx, cy, code)
                }
            }
        }

        // 校准尺：每张图纸页都印，用户打完先量一下再动手
        drawCalibrationRuler(c, text, span)

        // 拼接提示
        text.textSize = 8f
        text.color = Color.GRAY
        val footY = A4_H - MARGIN
        c.drawText("第 ${pageNo + 1} 页 / 共 ${pageTotal + 1} 页", MARGIN, footY, text)
        val hint = buildString {
            if (tileX > 0) append("← 与左页拼接  ")
            if (tileY > 0) append("↑ 与上页拼接")
        }
        if (hint.isNotBlank()) {
            c.drawText(hint, A4_W - MARGIN - 130f, footY, text)
        }
        text.color = Color.BLACK
    }

    private fun save(context: Context, doc: PdfDocument, pattern: Pattern): Result? {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val safeName = pattern.name.replace(Regex("[\\\\/:*?\"<>|]"), "_").take(24)
        val fileName = "豆格-$safeName-$stamp.pdf"
        val pages = doc.pages.size

        // minSdk 30：MediaStore.Downloads 从 API 29 起可用
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            put(MediaStore.MediaColumns.MIME_TYPE, "application/pdf")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/豆格")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri: Uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return null
        try {
            resolver.openOutputStream(uri)?.use { out ->
                doc.writeTo(out)
                out.flush()
            } ?: return null
        } catch (e: IOException) {
            return null
        }
        values.clear()
        values.put(MediaStore.MediaColumns.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
        return Result(savedAs = "下载/豆格/$fileName", pages = pages)
    }

    /** 供界面预估页数用，不用真的生成。返回含第 1 页清单在内的总页数。 */
    fun pageCount(pattern: Pattern, boardSpan: Int = BOARD_SMALL): Int =
        pageCount(pattern.width, pattern.height, boardSpan)

    internal fun pageCount(width: Int, height: Int, boardSpan: Int): Int {
        val span = normalizeSpan(boardSpan)
        val tilesX = ceil(width.toFloat() / span).toInt()
        val tilesY = ceil(height.toFloat() / span).toInt()
        return 1 + tilesX * tilesY
    }

    private fun normalizeSpan(boardSpan: Int): Int =
        if (boardSpan == BOARD_LARGE) BOARD_LARGE else BOARD_SMALL

    // ---- 纯计算：单位、格宽、网格落点、校准尺 ----
    // 这些不碰 Canvas，全部可在 JVM 单测里验（见 PatternPdfScaleTest）。

    internal fun mmToPt(mm: Float): Float = mm * PT_PER_MM

    internal fun ptToMm(pt: Float): Float = pt / PT_PER_MM

    /** 29 模式是 1:1 实物尺寸；58 模式受 A4 页宽限制只能缩小。 */
    internal fun isTrueScale(boardSpan: Int): Boolean = normalizeSpan(boardSpan) == BOARD_SMALL

    /**
     * 每格边长（pt）。29 模式固定 5mm，58 模式按可用页宽自适应。
     *
     * 必须按 span 硬分流，别写成 minOf(5mm, availW/span)：后者在 58 模式下会悄悄退回
     * 自适应，看代码的人就分不清到底哪种模式是真尺寸。
     */
    internal fun cellPt(boardSpan: Int): Float {
        val span = normalizeSpan(boardSpan)
        if (span == BOARD_SMALL) return BEAD_MM * PT_PER_MM
        val availW = A4_W - MARGIN * 2
        val availH = A4_H - MARGIN * 2 - HEADER - FOOTER
        return minOf(availW / span, availH / span)
    }

    internal fun cellMm(boardSpan: Int): Float = ptToMm(cellPt(boardSpan))

    /** 若干格连起来的物理长度（mm）。末页只裁列数、不改格宽，所以乘数用实际列数。 */
    internal fun boardMm(count: Int, boardSpan: Int): Float = count * cellMm(boardSpan)

    internal fun rulerPt(): Float = RULER_MM * PT_PER_MM

    internal fun rulerY(boardSpan: Int): Float {
        val span = normalizeSpan(boardSpan)
        val bottom = MARGIN + HEADER + 8f + span * cellPt(span)
        return minOf(bottom + RULER_GAP, RULER_MAX_Y)
    }

    internal fun cellMmText(boardSpan: Int): String =
        String.format(Locale.US, "%.2f", cellMm(boardSpan))

    internal data class Grid(val left: Float, val top: Float, val cell: Float, val board: Float)

    /**
     * 网格在页面上的落点。left/board 只由 span 决定，与 tileX/tileY、剩余行列数无关——
     * 这是"每页原点一致、几张纸拼起来不错位"的根据，别改成按实际 cols/rows 算。
     */
    internal fun grid(boardSpan: Int): Grid {
        val span = normalizeSpan(boardSpan)
        val cell = cellPt(span)
        val board = span * cell
        val availW = A4_W - MARGIN * 2
        return Grid(
            left = MARGIN + (availW - board) / 2f,
            top = MARGIN + HEADER + 8f,
            cell = cell,
            board = board,
        )
    }

    private fun scaleNote(span: Int): String =
        if (isTrueScale(span)) "每格 ${cellMmText(span)}mm 实物（1:1）"
        else "缩小预览 ${cellMmText(span)}mm/格"

    /** 100mm 校准尺：打完拿尺子量一下，就能判断打印机有没有偷偷缩放。 */
    private fun drawCalibrationRuler(c: Canvas, text: Paint, span: Int) {
        val x0 = MARGIN
        val len = rulerPt()
        val x1 = x0 + len
        val y = rulerY(span)
        val ink = Paint().apply {
            isAntiAlias = false
            style = Paint.Style.STROKE
            strokeWidth = 0.9f
            color = Color.parseColor("#CC101018")
        }
        c.drawLine(x0, y, x1, y, ink)
        c.drawLine(x0, y - 6f, x0, y + 6f, ink)
        c.drawLine(x1, y - 6f, x1, y + 6f, ink)
        for (i in 1 until 10) {
            val x = x0 + len * i / 10f
            c.drawLine(x, y - 2.5f, x, y + 2.5f, ink)
        }

        text.typeface = Typeface.DEFAULT
        text.textAlign = Paint.Align.LEFT
        text.textSize = 8f
        text.color = Color.DKGRAY
        c.drawText("校准尺 · 这一段应该正好 100mm", x0, y - 10f, text)
        text.textSize = 7f
        text.color = Color.GRAY
        c.drawText("0", x0, y + 12f, text)
        c.drawText("50", x0 + len / 2f - 3.5f, y + 12f, text)
        c.drawText("100mm", x1 + 3f, y + 12f, text)

        text.textSize = 7.5f
        if (isTrueScale(span)) {
            c.drawText("打印时选「实际大小 / 100%」，别选「适合页面」。", x0, y + 26f, text)
            c.drawText("量出来不是 100mm，就是缩放没设对，改回 100% 重打。", x0, y + 37f, text)
        } else {
            c.drawText("打印时选「实际大小 / 100%」，这条尺一样能量。", x0, y + 26f, text)
            c.drawText(
                "58 模式是缩小预览（每格约 ${cellMmText(span)}mm），" +
                    "只能照着数格子，不能垫在板下。",
                x0, y + 37f, text,
            )
        }
        text.textAlign = Paint.Align.LEFT
        text.color = Color.BLACK
    }

    private fun spanTitle(span: Int): String =
        if (span == BOARD_LARGE) "2×2 块拼豆板" else "单块拼豆板"
}
