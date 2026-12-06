package com.schoolbustracker.icc.perf

import java.io.File
import java.util.Locale

/** Percentiles over nanosecond samples, reported in microseconds. Results are also appended to build/perf/results.txt. */
object PerfStats {
    data class Summary(val n: Int, val p50Us: Double, val p95Us: Double, val maxUs: Double)

    fun summarize(samplesNs: List<Long>): Summary {
        val s = samplesNs.sorted()
        fun pct(p: Double) = s[((s.size - 1) * p).toInt()] / 1_000.0
        return Summary(s.size, pct(0.50), pct(0.95), s.last() / 1_000.0)
    }

    fun fmt(s: Summary) = String.format(Locale.US, "n=%d p50=%.1fµs p95=%.1fµs max=%.1fµs", s.n, s.p50Us, s.p95Us, s.maxUs)

    fun record(line: String) {
        println("PERF | $line")
        runCatching {
            val f = File("build/perf/results.txt")
            f.parentFile.mkdirs()
            f.appendText(line + "\n")
        }
    }
}
