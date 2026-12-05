package com.animeorganizer.ml

import java.io.File

/**
 * Núcleos del procesador. Los celulares combinan núcleos rápidos y lentos (por ejemplo,
 * Samsung A53: 2 rápidos + 6 lentos; POCO X7: 4 + 4). Repartir la IA también en los
 * lentos hace que cada paso espere al más lento, así que se prueban pocas opciones:
 * solo los más rápidos, los rápidos y medianos, y 4.
 */
object Cpu {
    private val maxFreqs: List<Long> by lazy {
        val n = Runtime.getRuntime().availableProcessors()
        (0 until n).map { i ->
            runCatching {
                File("/sys/devices/system/cpu/cpu$i/cpufreq/cpuinfo_max_freq").readText().trim().toLong()
            }.getOrDefault(0L)
        }
    }

    /** Cantidades de hilos a probar, la más probable primero. */
    fun threadOptions(): List<Int> {
        val n = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        val freqs = maxFreqs.filter { it > 0 }
        if (freqs.size < n) return listOf(minOf(4, n), minOf(2, n)).distinct()
        val top = freqs.max()
        val fastest = freqs.count { it >= top * 0.95 }
        // Núcleos "grandes": hasta un 25 % por debajo del más rápido (incluye los medianos).
        val big = freqs.count { it >= top * 0.75 && it > freqs.min() || it >= top * 0.95 }
        return listOf(big, fastest, minOf(4, n))
            .map { it.coerceIn(1, 6) }
            .filter { it >= 2 || n == 1 }
            .distinct()
            .ifEmpty { listOf(minOf(4, n)) }
    }

    /** Descripción para mostrar: "2 rápidos + 6 eficientes". */
    fun describe(): String {
        val freqs = maxFreqs.filter { it > 0 }
        if (freqs.isEmpty()) return "${Runtime.getRuntime().availableProcessors()} núcleos"
        val low = freqs.min()
        val fast = freqs.count { it > low }
        return if (fast == 0 || fast == freqs.size) "${freqs.size} núcleos" else "$fast rápidos + ${freqs.size - fast} eficientes"
    }
}
