package com.pindou.app.data

/**
 * 跨色板映射：把一张图纸里的所有色号，翻译成另一个色板的色号。
 *
 * 场景：图纸是 MARD 色号，但用户手上只有别的牌子（导入过对方的自定义色板 CSV）。
 * 换色板**不改变格子位置**，只替换每个格子存的色号下标，所以施工进度（done 按位置记）依然有效。
 *
 * 只做纯计算，不碰文件与 UI；结果交给调用方去落盘（通常是另存副本，不覆盖原图）。
 */
object PaletteRemap {

    /**
     * 色差超过这个值就算「差异较大」。加权 RGB 距离满量程约 585k（2R²+4G²+3B²），
     * 6000 大约等于每通道差 26～30，肉眼能看出明显不同。
     */
    internal const val FAR_DISTANCE = 6000

    /** 一个源色号被映射到哪个目标色号。UI 用它列「差异较大」的对照。 */
    data class Pair(
        val fromCode: String,
        val fromHex: String,
        val toCode: String,
        val toHex: String,
        val distance: Int,
    )

    data class Result(
        /** 换板后的 cells，空位仍是 -1。调用方不要假设它与入参是同一个数组。 */
        val cells: IntArray,
        /** 每个源色号的映射结果，按色差从大到小排，便于 UI 只显示前几个。 */
        val pairs: List<Pair>,
        val sourceColors: Int,
        val targetColors: Int,
        val changedCells: Int,
        val farCount: Int,
        val samePalette: Boolean,
    ) {
        /** 有几个源色号被并进了别的色号（多对一）。 */
        val mergedColors: Int get() = (sourceColors - targetColors).coerceAtLeast(0)
    }

    /**
     * 把 [cells] 从 [source] 映射到 [target]。
     *
     * @param candidates 目标色板里允许使用的色号（默认全部）。传 `store.enabledColors(id)`
     *   就是「只用手上有的」，这也是 UI 的默认档。
     * @return 候选为空、或 cells 里的下标与源色板对不上时返回 null——宁可失败，不要写出一张错图。
     */
    fun remap(
        cells: IntArray,
        source: Palette,
        target: Palette,
        candidates: List<BeadColor> = target.colors,
    ): Result? {
        if (candidates.isEmpty()) return null

        // 候选色号在目标色板里的下标，找不到的（脏数据）跳过
        val candColors = ArrayList<BeadColor>(candidates.size)
        val candIndex = ArrayList<Int>(candidates.size)
        for (c in candidates) {
            val i = target.indexOf(c.code)
            if (i >= 0) {
                candColors.add(c)
                candIndex.add(i)
            }
        }
        if (candColors.isEmpty()) return null

        // 第一遍：按「源色号」建映射表（最多几百次比较），避免逐格算距离
        val mapping = HashMap<Int, Int>()
        val srcHex = HashMap<Int, String>()
        val pairs = ArrayList<Pair>()
        for (v in cells) {
            if (v < 0) continue
            if (v >= source.count) return null
            val from = source.get(v) ?: return null
            if (mapping.containsKey(v)) continue

            val r = (from.argb shr 16) and 0xFF
            val g = (from.argb shr 8) and 0xFF
            val b = from.argb and 0xFF
            var bestPos = 0
            var bestDist = Int.MAX_VALUE
            for (k in candColors.indices) {
                val d = ImageToPattern.distance(candColors[k].argb, r, g, b)
                if (d < bestDist) {
                    bestDist = d
                    bestPos = k
                }
            }
            val to = candColors[bestPos]
            mapping[v] = candIndex[bestPos]
            srcHex[v] = from.hex
            pairs.add(Pair(from.code, from.hex, to.code, to.hex, bestDist))
        }

        // 第二遍：替换下标并统计
        val out = IntArray(cells.size)
        var changed = 0
        val targets = HashSet<Int>()
        for (i in cells.indices) {
            val v = cells[i]
            if (v < 0) {
                out[i] = -1
                continue
            }
            val t = mapping.getValue(v)
            out[i] = t
            targets.add(t)
            val toHex = target.get(t)?.hex ?: return null
            if (!srcHex.getValue(v).equals(toHex, ignoreCase = true)) changed++
        }

        pairs.sortByDescending { it.distance }
        return Result(
            cells = out,
            pairs = pairs,
            sourceColors = mapping.size,
            targetColors = targets.size,
            changedCells = changed,
            farCount = pairs.count { it.distance > FAR_DISTANCE },
            samePalette = source.id == target.id,
        )
    }
}
