package com.pokedaisy.app

import org.apache.commons.compress.archivers.sevenz.SevenZOutputFile
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.lang.reflect.Method
import java.nio.charset.Charset
import java.nio.file.Files
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.random.Random

/**
 * Deterministic JVM microbenchmarks for Area B (DocsSearch) and Area C (RomArchive + RomIdentity).
 * Measures both wall-clock time (median & mean ms/op) and thread-allocated bytes via [ThreadMXBean],
 * asserting functional correctness on every benchmarked operation.
 */
class DocsSearchPerfBenchmarkTest {

    private class ThreadAllocTracker {
        private val bean: Any
        private val getBytesMethod: Method

        init {
            val mgmt = Class.forName("java.lang.management.ManagementFactory")
            val rawBean = mgmt.getMethod("getThreadMXBean").invoke(null)!!
            val sunBeanClass = Class.forName("com.sun.management.ThreadMXBean")
            sunBeanClass.getMethod("setThreadAllocatedMemoryEnabled", Boolean::class.javaPrimitiveType).invoke(rawBean, true)
            bean = rawBean
            getBytesMethod = sunBeanClass.getMethod("getThreadAllocatedBytes", Long::class.javaPrimitiveType)
        }

        fun currentThreadAllocatedBytes(): Long =
            (getBytesMethod.invoke(bean, Thread.currentThread().id) as Long).coerceAtLeast(0L)
    }

    private inline fun measureBenchmark(
        name: String,
        warmupRounds: Int,
        measuredRounds: Int,
        opsPerRound: Int,
        block: () -> Long,
    ) {
        val tracker = ThreadAllocTracker()
        var sink = 0L
        repeat(warmupRounds) {
            sink = sink xor block()
        }
        val roundNs = LongArray(measuredRounds)
        val roundAlloc = LongArray(measuredRounds)
        for (r in 0 until measuredRounds) {
            val a0 = tracker.currentThreadAllocatedBytes()
            val t0 = System.nanoTime()
            sink = sink xor block()
            val t1 = System.nanoTime()
            val a1 = tracker.currentThreadAllocatedBytes()
            roundNs[r] = t1 - t0
            roundAlloc[r] = (a1 - a0).coerceAtLeast(0L)
        }
        val sortedNs = roundNs.sorted()
        val sortedAlloc = roundAlloc.sorted()
        val medianMsPerOp = (sortedNs[measuredRounds / 2] / 1e6) / opsPerRound
        val meanMsPerOp = (roundNs.average() / 1e6) / opsPerRound
        val medianTotalMs = sortedNs[measuredRounds / 2] / 1e6
        val medianAllocPerOp = sortedAlloc[measuredRounds / 2].toDouble() / opsPerRound
        val meanAllocPerOp = roundAlloc.average() / opsPerRound
        println(
            String.format(
                Locale.US,
                "BENCHMARK_METRIC: name=%s rounds=%d ops_per_round=%d median_ms_per_op=%.6f mean_ms_per_op=%.6f median_total_ms=%.3f median_alloc_bytes_per_op=%.1f mean_alloc_bytes_per_op=%.1f sink=%d",
                name,
                measuredRounds,
                opsPerRound,
                medianMsPerOp,
                meanMsPerOp,
                medianTotalMs,
                medianAllocPerOp,
                meanAllocPerOp,
                sink,
            ),
        )
    }

    @Test
    fun benchmarkDocsSearchBatch() {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }
            .first { File(it, "settings.gradle.kts").isFile }
        val cases = JSONObject(File(root, "website/test/docsearch-cases.json").readText())
        val manual = DocsApi.parse(cases.getJSONObject("docs").toString())
        val search = DocsSearch(manual)
        val list = cases.getJSONArray("cases")
        val queries = Array(list.length()) { i ->
            val c = list.getJSONObject(i)
            c.getString("q") to (if (c.isNull("top")) null else c.getString("top"))
        }

        val batchesPerRound = 40
        measureBenchmark(
            name = "docs_search_batch",
            warmupRounds = 3,
            measuredRounds = 7,
            opsPerRound = batchesPerRound,
        ) {
            var acc = 0L
            for (b in 0 until batchesPerRound) {
                for ((q, expectedTop) in queries) {
                    val hits = search.search(q)
                    if (expectedTop == null) {
                        assertTrue("\"$q\" should find nothing", hits.isEmpty())
                    } else {
                        val actual = hits.firstOrNull()?.let { it.page + (it.anchor?.let { a -> "#$a" } ?: "") }
                        assertEquals("\"$q\"", expectedTop, actual)
                    }
                    acc += hits.size
                }
            }
            acc
        }
    }

}
