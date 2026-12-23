package com.screendialogue.translator.core

import kotlin.math.max
import kotlin.math.min

/** Gom các TextBlock gần nhau thành từng khung thoại và sắp theo thứ tự đọc. */
object SpatialClusterer {

    private class Node(val block: OcrBlock, val vertical: Boolean, val glyph: Int)

    fun cluster(
        blocks: List<OcrBlock>,
        language: OcrLanguage,
        order: ReadingOrder
    ): List<TextCluster> {
        val nodes = blocks
            .map { block ->
                if (block.lines.isEmpty()) block.copy(lines = listOf(OcrLine("", block.bounds))) else block
            }
            .map { block ->
                val vertical = isVertical(block, language)
                Node(block, vertical, glyphSize(block, vertical))
            }

        val parent = IntArray(nodes.size) { it }
        fun find(index: Int): Int {
            var i = index
            while (parent[i] != i) {
                parent[i] = parent[parent[i]]
                i = parent[i]
            }
            return i
        }
        for (i in nodes.indices) {
            for (j in i + 1 until nodes.size) {
                if (shouldMerge(nodes[i], nodes[j])) parent[find(i)] = find(j)
            }
        }

        val clusters = nodes.indices
            .groupBy { find(it) }
            .values
            .map { indices -> buildCluster(indices.map { nodes[it] }, language) }
            .filter { it.text.isNotBlank() }

        return sortForReading(clusters, order)
    }

    private fun isVertical(block: OcrBlock, language: OcrLanguage): Boolean {
        if (language != OcrLanguage.JAPANESE && language != OcrLanguage.CHINESE) return false
        val tall = block.lines.count { it.text.length >= 2 && it.bounds.height > it.bounds.width * 1.5 }
        return tall * 2 > block.lines.size
    }

    private fun glyphSize(block: OcrBlock, vertical: Boolean): Int {
        val sizes = block.lines
            .map { if (vertical) it.bounds.width else it.bounds.height }
            .sorted()
        return max(1, sizes[sizes.size / 2])
    }

    private fun shouldMerge(a: Node, b: Node): Boolean {
        if (a.vertical != b.vertical) return false
        val small = min(a.glyph, b.glyph)
        val large = max(a.glyph, b.glyph)
        if (large > small * 2) return false

        val first = a.block.bounds
        val second = b.block.bounds
        val gapX = max(0, max(first.left, second.left) - min(first.right, second.right))
        val gapY = max(0, max(first.top, second.top) - min(first.bottom, second.bottom))
        val overlapX = min(first.right, second.right) - max(first.left, second.left)
        val overlapY = min(first.bottom, second.bottom) - max(first.top, second.top)
        val unit = (small + large) / 2f

        return if (a.vertical) {
            val neighbourColumns = overlapY > 0 && gapX <= unit * 1.0f
            val splitColumn = overlapX > min(first.width, second.width) / 2 && gapY <= unit * 1.2f
            neighbourColumns || splitColumn
        } else {
            val nextLine = overlapX > 0 && gapY <= unit * 0.9f
            val splitLine = overlapY > min(first.height, second.height) / 2 && gapX <= unit * 1.5f
            nextLine || splitLine
        }
    }

    private fun buildCluster(nodes: List<Node>, language: OcrLanguage): TextCluster {
        val vertical = nodes.first().vertical
        val lines = nodes.flatMap { it.block.lines }
        val ordered = if (vertical) {
            bands(lines.sortedByDescending { it.bounds.right }) { anchor, item ->
                item.bounds.centerX >= anchor.bounds.left
            }.flatMap { column -> column.sortedBy { it.bounds.top } }
        } else {
            bands(lines.sortedBy { it.bounds.top }) { anchor, item ->
                item.bounds.centerY <= anchor.bounds.bottom
            }.flatMap { row -> row.sortedBy { it.bounds.left } }
        }
        val separator = if (language.joinsWithoutSpace) "" else " "
        val text = ordered.map { it.text.trim() }.filter { it.isNotEmpty() }.joinToString(separator)
        val bounds = nodes.map { it.block.bounds }.reduce(IntRect::union)
        val glyph = nodes.map { it.glyph }.sorted()[nodes.size / 2]
        return TextCluster(text, bounds, vertical, glyph)
    }

    private fun sortForReading(clusters: List<TextCluster>, order: ReadingOrder): List<TextCluster> {
        val rows = bands(clusters.sortedBy { it.bounds.top }) { anchor, item ->
            item.bounds.top <= anchor.bounds.centerY
        }
        return rows.flatMap { row ->
            when (order) {
                ReadingOrder.LEFT_TO_RIGHT -> row.sortedBy { it.bounds.centerX }
                ReadingOrder.RIGHT_TO_LEFT -> row.sortedByDescending { it.bounds.centerX }
            }
        }
    }

    /** Chia danh sách đã sắp xếp thành các dải (hàng hoặc cột) theo phần tử neo đầu dải. */
    private fun <T> bands(sorted: List<T>, sameBand: (anchor: T, item: T) -> Boolean): List<List<T>> {
        val result = mutableListOf<MutableList<T>>()
        for (item in sorted) {
            val current = result.lastOrNull()
            if (current != null && sameBand(current.first(), item)) {
                current.add(item)
            } else {
                result.add(mutableListOf(item))
            }
        }
        return result
    }
}
