package com.pindou.app.data

import java.util.UUID

/**
 * 一张图纸。cells 与 width*height 一一对应，值 = 色板里的下标，-1 表示空格（不放豆）。
 * done 记录施工模式里已打勾的格子下标，供进度恢复用。
 * tags 是用户自己打的标签（最多 6 个、每个 ≤10 字，见 PatternTags），只用于库页筛选。
 */
class Pattern(
    val id: String,
    val name: String,
    val width: Int,
    val height: Int,
    val paletteId: String,
    val cells: IntArray,
    val createdAt: Long,
    val updatedAt: Long,
    val done: MutableSet<Int> = mutableSetOf(),
    val tags: List<String> = emptyList(),
) {
    init {
        require(cells.size == width * height) { "cells.size=${cells.size} != $width*$height" }
    }

    /**
     * 复制并替换部分字段。
     *
     * 这个类不是 data class（cells 是 IntArray，生成的 equals 会按引用比较，容易误用），
     * 所以每次写回都得手工构造——而手工构造的致命问题是：**加字段时会静默丢数据**。
     * 所有"拿现有图纸改几个字段再存回去"的地方都必须走这里，不要再写 `Pattern(...)`。
     *
     * 注意：done 的默认值就是原来那个集合，**会共享引用**；调用方要改内容时自己传
     * `done.toMutableSet()`，否则会就地改到旧对象上。
     */
    fun copyWith(
        id: String = this.id,
        name: String = this.name,
        width: Int = this.width,
        height: Int = this.height,
        paletteId: String = this.paletteId,
        cells: IntArray = this.cells,
        createdAt: Long = this.createdAt,
        updatedAt: Long = this.updatedAt,
        done: MutableSet<Int> = this.done,
        tags: List<String> = this.tags,
    ): Pattern = Pattern(
        id = id,
        name = name,
        width = width,
        height = height,
        paletteId = paletteId,
        cells = cells,
        createdAt = createdAt,
        updatedAt = updatedAt,
        done = done,
        tags = tags,
    )

    val beadCount: Int get() = cells.count { it >= 0 }

    val doneCount: Int get() = done.count { it in cells.indices && cells[it] >= 0 }

    val progress: Float
        get() = if (beadCount == 0) 0f else doneCount.toFloat() / beadCount

    fun usage(palette: Palette): List<ColorUsage> {
        val counts = HashMap<Int, Int>()
        for (v in cells) if (v >= 0) counts[v] = (counts[v] ?: 0) + 1
        return counts.entries
            .sortedByDescending { it.value }
            .mapNotNull { e -> palette.get(e.key)?.let { ColorUsage(it, e.value) } }
    }

    companion object {
        fun newId(): String = UUID.randomUUID().toString().replace("-", "").take(12)
    }
}

data class ColorUsage(val color: BeadColor, val count: Int)
