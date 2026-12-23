package com.screendialogue.translator.core

object FontFitter {
    /**
     * Cỡ chữ lớn nhất trong [minSize, maxSize] thỏa [fits] (binary search).
     * Trả về null nếu ngay cả minSize cũng không vừa.
     */
    fun largestFitting(minSize: Int, maxSize: Int, fits: (Int) -> Boolean): Int? {
        var low = minSize
        var high = maxSize
        var best: Int? = null
        while (low <= high) {
            val middle = (low + high) / 2
            if (fits(middle)) {
                best = middle
                low = middle + 1
            } else {
                high = middle - 1
            }
        }
        return best
    }
}
