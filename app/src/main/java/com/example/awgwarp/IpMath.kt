package com.example.awgwarp

/**
 * Арифметика IPv4-диапазонов: вычисление AllowedIPs вида
 * «всё, кроме выбранных исключений» (как на warp-generation-config.github.io).
 */
object IpMath {

    /** Диапазон start..end включительно, адрес как unsigned в Long. */
    private data class Range(val start: Long, val end: Long)

    private fun ipToLong(ip: String): Long =
        ip.split('.').fold(0L) { acc, part -> (acc shl 8) or part.toLong() }

    private fun longToIp(v: Long): String =
        listOf(
            (v shr 24) and 0xFF,
            (v shr 16) and 0xFF,
            (v shr 8) and 0xFF,
            v and 0xFF
        ).joinToString(".")

    private fun cidrToRange(cidr: String): Range {
        val parts = cidr.trim().split('/')
        val addr = ipToLong(parts[0])
        val prefix = if (parts.size > 1) parts[1].toInt() else 32
        require(prefix in 0..32) { "Некорректный CIDR: $cidr" }
        val mask = if (prefix == 0) 0L else (0xFFFFFFFFL shl (32 - prefix)) and 0xFFFFFFFFL
        val start = addr and mask
        val end = start + (1L shl (32 - prefix)) - 1
        return Range(start, end)
    }

    /**
     * Дополнение объединения исключений до всего адресного пространства IPv4,
     * результат — минимальный список CIDR.
     */
    fun complementAsCidrs(excludedCidrs: List<String>): List<String> {
        if (excludedCidrs.isEmpty()) return listOf("0.0.0.0/0")

        val ranges = excludedCidrs.map { cidrToRange(it) }
            .sortedBy { it.start }
            .toMutableList()

        // Слияние пересекающихся и касающихся диапазонов
        val merged = mutableListOf(ranges[0])
        for (r in ranges.drop(1)) {
            val last = merged.last()
            if (r.start <= last.end + 1) {
                if (r.end > last.end) merged[merged.size - 1] = Range(last.start, r.end)
            } else {
                merged.add(r)
            }
        }

        val out = mutableListOf<String>()
        var cursor = 0L
        val maxAddr = 0xFFFFFFFFL
        for (r in merged) {
            if (r.start > cursor) out += rangeToCidrs(cursor, r.start - 1)
            cursor = maxOf(cursor, r.end + 1)
        }
        if (cursor <= maxAddr) out += rangeToCidrs(cursor, maxAddr)
        return out
    }

    /** Разбиение диапазона на минимальный набор CIDR. */
    private fun rangeToCidrs(start: Long, end: Long): List<String> {
        val out = mutableListOf<String>()
        var s = start
        while (s <= end) {
            val span = end - s + 1
            // Максимальный блок, выровненный по s: 2^ntz(s)
            val byAlign: Int = if (s == 0L) 32 else java.lang.Long.numberOfTrailingZeros(s)
            // Максимальная степень двойки, помещающаяся в остаток: floor(log2(span))
            val bySpan: Int = 63 - java.lang.Long.numberOfLeadingZeros(span)
            val bits = minOf(byAlign, bySpan)
            out += "${longToIp(s)}/${32 - bits}"
            s += 1L shl bits
        }
        return out
    }
}
