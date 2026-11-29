package com.pindou.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 标签的纯逻辑：解析输入、规范化、筛选、搜索。
 *
 * 规则是"窄而宽容"：超长截断、超数量截断、非字符串丢弃——用户不会读报错，只会觉得没生效。
 */
class PatternTagsTest {

    private fun pattern(name: String, tags: List<String> = emptyList()): Pattern = Pattern(
        id = "test0001",
        name = name,
        width = 2,
        height = 2,
        paletteId = PaletteId.MARD_221,
        cells = intArrayOf(0, 0, -1, 0),
        createdAt = 1L,
        updatedAt = 1L,
        done = mutableSetOf(),
        tags = tags,
    )

    @Test
    fun parse_splitsOnCommonSeparators() {
        assertEquals(listOf("夏日", "礼物", "蓝色"), PatternTags.parse("夏日 礼物,蓝色"))
        assertEquals(listOf("夏日", "礼物"), PatternTags.parse("  夏日 ，、礼物；"))
        assertEquals(emptyList<String>(), PatternTags.parse("   "))
        assertEquals(emptyList<String>(), PatternTags.parse(""))
    }

    @Test
    fun parse_dedupesAndKeepsOrder() {
        // 去重按首次出现的位置，不重排——用户填的顺序就是他想看到的顺序
        assertEquals(listOf("a", "b", "c"), PatternTags.parse("a b a c b"))
        assertEquals(listOf("夏日"), PatternTags.parse("夏日  夏日"))
    }

    @Test
    fun normalize_truncatesLongTag() {
        val long = "一二三四五六七八九十十一"
        assertEquals(listOf("一二三四五六七八九十"), PatternTags.normalize(listOf(long)))
    }

    @Test
    fun normalize_capsAtSixTags() {
        val many = (1..9).map { "t$it" }
        assertEquals(listOf("t1", "t2", "t3", "t4", "t5", "t6"), PatternTags.normalize(many))
    }

    @Test
    fun normalize_truncatesBeforeDedupe() {
        // 两个超长标签截断后相同，应该并成一个
        val a = "一二三四五六七八九十X"
        val b = "一二三四五六七八九十Y"
        assertEquals(listOf("一二三四五六七八九十"), PatternTags.normalize(listOf(a, b)))
    }

    @Test
    fun filter_emptySelectionReturnsAll() {
        val list = listOf(pattern("a", listOf("x")), pattern("b"))
        assertEquals(2, PatternTags.filter(list, emptySet()).size)
    }

    @Test
    fun filter_multiSelectIsOr() {
        val a = pattern("a", listOf("夏日"))
        val b = pattern("b", listOf("礼物"))
        val c = pattern("c", listOf("蓝色"))
        val hit = PatternTags.filter(listOf(a, b, c), setOf("夏日", "礼物"))
        assertEquals(listOf("a", "b"), hit.map { it.name })
        assertTrue(PatternTags.filter(listOf(a, b, c), setOf("不存在")).isEmpty())
    }

    @Test
    fun matches_checksNameAndTags() {
        val p = pattern("粉色兔子", listOf("礼物"))
        assertTrue(PatternTags.matches(p, "兔子"))
        assertTrue(PatternTags.matches(p, "礼物"))
        assertFalse(PatternTags.matches(p, "夏日"))
        assertTrue(PatternTags.matches(p, ""))
    }

    @Test
    fun matches_ignoresCaseForLatin() {
        val p = pattern("Summer", listOf("Gift"))
        assertTrue(PatternTags.matches(p, "summer"))
        assertTrue(PatternTags.matches(p, "gift"))
    }

    @Test
    fun allOf_sortsByUseCountThenName() {
        val list = listOf(
            pattern("1", listOf("常用")),
            pattern("2", listOf("常用", "少见")),
            pattern("3", listOf("另一个")),
        )
        assertEquals(listOf("常用", "另一个", "少见"), PatternTags.allOf(list))
    }
}
