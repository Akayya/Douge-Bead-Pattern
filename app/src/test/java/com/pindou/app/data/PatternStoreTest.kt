package com.pindou.app.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 图纸 JSON 的标签读写。
 *
 * 重点是**往回兼容**：0.6.28 及更早的文件没有 `tags` 键，必须照常读出来（空列表）而不是报错；
 * 而备份/单图分享来的文件不可信，非字符串、超长、超数量的标签要清洗掉而不是让整张图导入失败。
 */
class PatternStoreTest {

    private fun sample(tags: List<String> = emptyList()): Pattern = Pattern(
        id = "abc12345",
        name = "心形",
        width = 3,
        height = 2,
        paletteId = PaletteId.MARD_221,
        cells = intArrayOf(0, 1, 2, -1, 0, 1),
        createdAt = 100L,
        updatedAt = 200L,
        done = mutableSetOf(0, 5),
        tags = tags,
    )

    @Test
    fun tags_roundTrip() {
        val p = sample(listOf("夏日", "礼物"))
        val back = PatternStore.deserialize(PatternStore.serialize(p))
        assertNotNull(back)
        assertEquals(listOf("夏日", "礼物"), back!!.tags)
        // 顺手确认没碰到别的字段
        assertEquals(p.name, back.name)
        assertEquals(p.width, back.width)
        assertEquals(p.done, back.done)
        assertEquals(p.cells.toList(), back.cells.toList())
    }

    @Test
    fun oldFileWithoutTags_readsAsEmpty() {
        val json = PatternStore.serialize(sample())
        val root = JSONObject(json).apply { remove("tags") }
        val back = PatternStore.deserialize(root.toString())
        assertNotNull(back)
        assertTrue(back!!.tags.isEmpty())
    }

    @Test
    fun mixedTypes_onlyStringsSurvive() {
        val root = JSONObject(PatternStore.serialize(sample()))
        root.put("tags", JSONArray().apply {
            put("夏日")
            put(42)
            put(JSONObject.NULL)
            put("")
            put("礼物")
        })
        val back = PatternStore.deserialize(root.toString())
        assertEquals(listOf("夏日", "礼物"), back!!.tags)
    }

    @Test
    fun tooManyTags_areTruncated() {
        val root = JSONObject(PatternStore.serialize(sample()))
        root.put("tags", JSONArray((1..9).map { "t$it" }))
        val back = PatternStore.deserialize(root.toString())
        assertEquals(PatternTags.MAX_TAGS, back!!.tags.size)
        assertEquals("t1", back.tags.first())
    }

    @Test
    fun longTag_isTruncatedNotRejected() {
        val root = JSONObject(PatternStore.serialize(sample()))
        root.put("tags", JSONArray(listOf("一二三四五六七八九十十一十二")))
        val back = PatternStore.deserialize(root.toString())
        assertEquals(PatternTags.MAX_LEN, back!!.tags.single().length)
    }

    @Test
    fun emptyTagsArray_readsAsEmpty() {
        val json = PatternStore.serialize(sample())
        val root = JSONObject(json).apply { put("tags", JSONArray()) }
        assertTrue(PatternStore.deserialize(root.toString())!!.tags.isEmpty())
    }

    @Test
    fun invalidPattern_stillRejected() {
        // 标签不能成为"绕过校验"的后门：cells 长度不对仍然要拒绝
        val root = JSONObject(PatternStore.serialize(sample())).apply {
            put("tags", JSONArray(listOf("夏日")))
            put("cells", JSONArray(listOf(0, 1)))
        }
        assertNull(PatternStore.deserialize(root.toString()))
    }

    @Test
    fun copyWith_keepsTagsByDefault() {
        val p = sample(listOf("夏日"))
        val copy = p.copyWith(name = "改名了", updatedAt = 999L)
        assertEquals(listOf("夏日"), copy.tags)
        assertEquals("改名了", copy.name)
        assertEquals(p.id, copy.id)
    }
}
