package com.pindou.app.data

/**
 * 图纸标签的纯逻辑：解析用户输入、规范化、筛选。
 *
 * 规则刻意定得很窄——标签只是帮你在几十张图纸里找人，不是分类系统：
 * 每张图最多 6 个、每个最多 10 字，超出截断而不是报错（用户不会读提示，只会觉得"没生效"）。
 */
object PatternTags {

    const val MAX_TAGS = 6
    const val MAX_LEN = 10

    /** 空格、中英文逗号、顿号、分号都算分隔符。 */
    private val SEPARATORS = Regex("[\\s,，、;；]+")

    /** 把一行输入切成标签列表：切分 → trim → 截断 → 去重。 */
    fun parse(input: String): List<String> = normalize(input.split(SEPARATORS))

    /**
     * 规范化一批标签：去掉空白项、单条超长截断、去重（保持输入顺序）、最多 6 个。
     *
     * 外部文件（备份、单图分享）也走这里，所以顺手承担了"脏数据清洗"的职责。
     */
    fun normalize(raw: Iterable<String>): List<String> {
        val out = LinkedHashSet<String>()
        for (item in raw) {
            val trimmed = item.trim()
            if (trimmed.isEmpty()) continue
            out.add(if (trimmed.length > MAX_LEN) trimmed.take(MAX_LEN) else trimmed)
            if (out.size == MAX_TAGS) break
        }
        return out.toList()
    }

    /** 库里出现过的所有标签，按使用次数降序、同次数按名称排，用于筛选 chip。 */
    fun allOf(patterns: List<Pattern>): List<String> {
        val counts = HashMap<String, Int>()
        for (p in patterns) for (t in p.tags) counts[t] = (counts[t] ?: 0) + 1
        return counts.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .map { it.key }
    }

    /** 多选筛选：空选择 = 全部；否则命中任一标签即可（OR）。 */
    fun filter(patterns: List<Pattern>, selected: Set<String>): List<Pattern> =
        if (selected.isEmpty()) patterns else patterns.filter { p -> p.tags.any { it in selected } }

    /** 搜索：名称或任一标签包含关键词即命中（关键词需已 trim）。 */
    fun matches(pattern: Pattern, query: String): Boolean {
        if (query.isEmpty()) return true
        if (pattern.name.contains(query, ignoreCase = true)) return true
        return pattern.tags.any { it.contains(query, ignoreCase = true) }
    }
}
