package com.pindou.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 跨色板映射的纯逻辑。
 *
 * 重点不是"能不能找到最近色"（那是 ImageToPattern 早就验证过的），而是：
 * 空位别动、同一个源色号必须映射一致、下标错配要拒绝、统计要能支撑 UI 的提示。
 */
class PaletteRemapTest {

    private fun palette(id: String, vararg colors: Pair<String, String>): Palette = Palette(
        id = id,
        title = id,
        groups = listOf("A"),
        colors = colors.map { BeadColor(it.first, it.second, "A") },
    )

    private val red = "A1" to "#FF0000"
    private val blue = "A2" to "#0000FF"
    private val nearRed = "B1" to "#FE0101"
    private val black = "C1" to "#000000"
    private val white = "C2" to "#FFFFFF"

    @Test
    fun samePalette_isIdentity() {
        val p = palette("p1", red, blue)
        val cells = intArrayOf(0, 1, -1, 0, 1)
        val r = PaletteRemap.remap(cells, p, p)!!
        assertTrue(r.samePalette)
        assertEquals(0, r.changedCells)
        assertEquals(0, r.farCount)
        assertEquals(0, r.mergedColors)
        assertEquals(cells.toList(), r.cells.toList())
        // 恒等映射的距离必须全为 0
        assertTrue(r.pairs.all { it.distance == 0 })
    }

    @Test
    fun onlyCandidatesAreUsed() {
        val source = palette("mard", red)
        val target = palette("artkal", blue, red)
        // 只给蓝色当候选：红色必须落到蓝，不能落到同色板里更接近的红
        val r = PaletteRemap.remap(intArrayOf(0, 0), source, target, listOf(target.colors[0]))!!
        assertEquals(listOf(0, 0), r.cells.toList())
        assertEquals("A2", r.pairs.single().toCode)
        assertEquals(1, r.targetColors)
    }

    @Test
    fun blankCellsStayBlank() {
        val source = palette("p1", red)
        val target = palette("p2", nearRed)
        val r = PaletteRemap.remap(intArrayOf(-1, 0, -1), source, target)!!
        assertEquals(-1, r.cells[0])
        assertEquals(-1, r.cells[2])
        assertEquals(0, r.cells[1])
    }

    @Test
    fun sameSourceColorMapsConsistently() {
        val source = palette("p1", red, blue)
        val target = palette("p2", blue, red)  // 顺序故意反过来
        val r = PaletteRemap.remap(intArrayOf(0, 0, 0, 1), source, target)!!
        // 红色在目标里的下标是 1，蓝色是 0
        assertEquals(listOf(1, 1, 1, 0), r.cells.toList())
        assertEquals(2, r.pairs.size)
    }

    @Test
    fun stats_reportMergeAndChangedCells() {
        val source = palette("p1", red, blue)
        val target = palette("p2", nearRed)
        val r = PaletteRemap.remap(intArrayOf(0, 1, 0, 1), source, target)!!
        assertEquals(2, r.sourceColors)
        assertEquals(1, r.targetColors)
        assertEquals(1, r.mergedColors)
        // 4 格颜色都变了（HEX 不同）
        assertEquals(4, r.changedCells)
    }

    @Test
    fun singleColorTarget_mapsEverything() {
        val source = palette("p1", red, blue, black)
        val target = palette("p2", white)
        val r = PaletteRemap.remap(intArrayOf(0, 1, 2), source, target)!!
        assertEquals(listOf(0, 0, 0), r.cells.toList())
        assertEquals(3, r.sourceColors)
        assertEquals(1, r.targetColors)
    }

    @Test
    fun sourceIndexOutOfRange_returnsNull() {
        val source = palette("p1", red)
        val target = palette("p2", blue)
        // 图纸引用了一个源色板里不存在的下标：宁可失败，也不能写出一张错图
        assertNull(PaletteRemap.remap(intArrayOf(0, 5), source, target))
    }

    @Test
    fun emptyCandidates_returnsNull() {
        val p = palette("p1", red)
        assertNull(PaletteRemap.remap(intArrayOf(0), p, p, emptyList()))
    }

    @Test
    fun farCount_onlyCountsBeyondThreshold() {
        // 同色映射距离为 0，不算"差异大"
        val p = palette("p1", black, white)
        assertEquals(0, PaletteRemap.remap(intArrayOf(0, 1), p, p)!!.farCount)

        // 黑映射到白，距离 585225，远超 6000
        val source = palette("p1", black)
        val target = palette("p2", white)
        val r = PaletteRemap.remap(intArrayOf(0), source, target)!!
        assertEquals(1, r.farCount)
        assertTrue(r.pairs.single().distance > PaletteRemap.FAR_DISTANCE)
    }

    @Test
    fun pairs_areSortedByDistanceDescending() {
        val source = palette("p1", red, black)
        val target = palette("p2", nearRed, white)
        val r = PaletteRemap.remap(intArrayOf(0, 1), source, target)!!
        assertEquals(2, r.pairs.size)
        // 黑色→白色 的色差远大于 红色→近红
        assertEquals("C1", r.pairs.first().fromCode)
        assertEquals("A1", r.pairs.last().fromCode)
        assertFalse(r.pairs[0].distance < r.pairs[1].distance)
    }

    @Test
    fun resultCellsAreIndependentCopy() {
        val p = palette("p1", red)
        val cells = intArrayOf(0, 0)
        val r = PaletteRemap.remap(cells, p, p)!!
        r.cells[0] = 99
        assertEquals(0, cells[0])
    }

    @Test
    fun emptyPattern_isHandled() {
        val p = palette("p1", red)
        val r = PaletteRemap.remap(IntArray(0), p, p)
        assertNotNull(r)
        assertEquals(0, r!!.cells.size)
        assertEquals(0, r.sourceColors)
        assertEquals(0, r.farCount)
    }
}
