package com.pindou.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 实物尺寸相关的纯计算：单位换算、格宽、网格落点、校准尺长度。
 *
 * 这些数字直接决定"打印出来能不能垫在拼豆板下"，所以每个都得钉死在测试里：
 * 29 模式 5mm/格（整块 145mm），58 模式保持按页宽自适应（3.30mm/格，零回归）。
 */
class PatternPdfScaleTest {

    private val eps = 1e-4f

    @Test
    fun mmPtConversion_isExact() {
        assertEquals(2.834646f, PatternPdf.mmToPt(1f), eps)
        // 100mm 的校准尺：打印出来量它，就是量这个数
        assertEquals(283.4646f, PatternPdf.mmToPt(100f), 1e-2f)
        assertEquals(37.5f, PatternPdf.ptToMm(PatternPdf.mmToPt(37.5f)), 1e-3f)
    }

    @Test
    fun smallBoard_isFiveMillimetreCells() {
        assertEquals(14.173228f, PatternPdf.cellPt(PatternPdf.BOARD_SMALL), 1e-3f)
        assertEquals(5f, PatternPdf.cellMm(PatternPdf.BOARD_SMALL), eps)
        assertTrue(PatternPdf.isTrueScale(PatternPdf.BOARD_SMALL))
    }

    @Test
    fun largeBoard_keepsFitToWidth() {
        // 58 模式必须与改动前逐位一致：543/58，不许因为加了 1:1 而漂移
        assertEquals(543f / 58f, PatternPdf.cellPt(PatternPdf.BOARD_LARGE), eps)
        assertEquals(3.3031f, PatternPdf.cellMm(PatternPdf.BOARD_LARGE), 1e-3f)
        assertFalse(PatternPdf.isTrueScale(PatternPdf.BOARD_LARGE))
    }

    @Test
    fun boardEdge_isPhysicalSize() {
        assertEquals(145f, PatternPdf.boardMm(29, PatternPdf.BOARD_SMALL), 1e-2f)
        // 末页只裁列数，不改格宽：7 列就是 35mm
        assertEquals(35f, PatternPdf.boardMm(7, PatternPdf.BOARD_SMALL), 1e-3f)
        assertEquals(191.56f, PatternPdf.boardMm(58, PatternPdf.BOARD_LARGE), 0.02f)
    }

    @Test
    fun unknownSpan_fallsBackToSmall() {
        assertEquals(PatternPdf.cellPt(PatternPdf.BOARD_SMALL), PatternPdf.cellPt(0), eps)
        assertTrue(PatternPdf.isTrueScale(0))
    }

    @Test
    fun grid_fitsInsidePage() {
        val g = PatternPdf.grid(PatternPdf.BOARD_SMALL)
        assertEquals(91.988f, g.left, 1e-2f)
        assertEquals(411.0236f, g.board, 1e-2f)
        assertEquals(78f, g.top, eps)
        // 右边留白要够（595 - 26 = 569 是可排版边界）
        assertTrue(g.left + g.board < 569f)
        // 左边要给每 5 格的行号留位置
        assertTrue(g.left > 32f)
        // 底边不能压到校准尺/页脚区
        assertEquals(489.0236f, g.top + g.board, 1e-2f)
    }

    @Test
    fun largeGrid_unchangedFromBefore() {
        val g = PatternPdf.grid(PatternPdf.BOARD_LARGE)
        assertEquals(26f, g.left, eps)
        assertEquals(543f, g.board, 1e-3f)
        assertEquals(78f, g.top, eps)
        assertEquals(621f, g.top + g.board, 1e-3f)
    }

    @Test
    fun ruler_is100mmAndClearOfFooter() {
        assertEquals(283.4646f, PatternPdf.rulerPt(), 1e-2f)
        assertEquals(531.0236f, PatternPdf.rulerY(PatternPdf.BOARD_SMALL), 1e-2f)
        assertEquals(663f, PatternPdf.rulerY(PatternPdf.BOARD_LARGE), 1e-2f)
        // 页脚基线 816：两行说明（y+37）不能压上去
        assertTrue(PatternPdf.rulerY(PatternPdf.BOARD_SMALL) + 37f < 800f)
        assertTrue(PatternPdf.rulerY(PatternPdf.BOARD_LARGE) + 37f < 800f)
    }

    @Test
    fun paginationUnaffectedByTrueScale() {
        // 改格宽不该动页数：29 模式 59×59 → 3×3 块 + 清单页
        assertEquals(10, PatternPdf.pageCount(59, 59, PatternPdf.BOARD_SMALL))
        assertEquals(5, PatternPdf.pageCount(59, 59, PatternPdf.BOARD_LARGE))
        assertEquals(5, PatternPdf.pageCount(47, 50, PatternPdf.BOARD_SMALL))
    }
}
