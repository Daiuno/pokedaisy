package com.pokedaisy.app

import org.apache.commons.compress.archivers.sevenz.SevenZOutputFile
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.charset.Charset
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.abs
import kotlin.math.min
import kotlin.random.Random

/**
 * Challenger Gate 2 regression suite for `app/` & `shared-ui/` (`DocsSearch`, `RomArchive`, `RomIdentity`):
 * - `DocsSearch.distance` & `search()` reference-differential and concurrency probes.
 * - `RomArchive` & `RomIdentity` cache invalidation (path+length+lastModified), defensive copy aliasing,
 *   short files, boundary offsets, renamed `.gba` zips, and concurrent Cp437 zip access.
 */
class DocsSearchRegressionTest {

    @get:Rule
    val tmp = TemporaryFolder()

    // -------------------------------------------------------------------------
    // 1. DocsSearch differential & concurrency probes
    // -------------------------------------------------------------------------

    /** Classic 2D matrix Optimal String Alignment / Damerau-Levenshtein with row-min pruning (matching pre-opt logic). */
    private fun refDistance2d(a: String, b: String, max: Int): Int {
        if (abs(a.length - b.length) > max) return max + 1
        val d = Array(a.length + 1) { i -> IntArray(b.length + 1).also { it[0] = i } }
        for (j in 1..b.length) d[0][j] = j
        for (i in 1..a.length) {
            var rowMin = Int.MAX_VALUE
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                var v = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + cost)
                if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) {
                    v = min(v, d[i - 2][j - 2] + 1)
                }
                d[i][j] = v
                rowMin = min(rowMin, v)
            }
            if (rowMin > max) return max + 1
        }
        return d[a.length][b.length]
    }

    /** Unpruned classic 2D OSA matrix distance (exact mathematical OSA). */
    private fun exactOsaDistance(a: String, b: String): Int {
        val d = Array(a.length + 1) { i -> IntArray(b.length + 1).also { it[0] = i } }
        for (j in 1..b.length) d[0][j] = j
        for (i in 1..a.length) {
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                var v = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + cost)
                if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) {
                    v = min(v, d[i - 2][j - 2] + 1)
                }
                d[i][j] = v
            }
        }
        return d[a.length][b.length]
    }

    @Test
    fun `DocsSearch distance matches 2D matrix Damerau-Levenshtein across lengths 0 to 64 and transpositions`() {
        val rng = Random(42)
        val alphabet = "abcdé123"
        fun randStr(len: Int) = buildString(len) {
            repeat(len) { append(alphabet[rng.nextInt(alphabet.length)]) }
        }

        // Fixed edge & transposition cases
        val pairs = listOf(
            "" to "",
            "" to "a",
            "" to "ab",
            "ab" to "ba",
            "abc" to "acb",
            "shader" to "shdaer",
            "pokemon" to "pokmeon",
            "fastforward" to "fastforwrad",
            "abcdefgh" to "badcfehg",
            "a".repeat(64) to "a".repeat(64),
            "a".repeat(64) to ("ba" + "a".repeat(62)),
        )
        for ((a, b) in pairs) {
            for (max in listOf(0, 1, 2, 4, 10, 64)) {
                val expected = refDistance2d(a, b, max)
                val actual = DocsSearch.distance(a, b, max)
                assertEquals("distance('$a', '$b', $max)", expected, actual)
                if (b.isNotEmpty() && actual <= max) {
                    assertEquals("exact OSA mismatch for '$a' vs '$b'", exactOsaDistance(a, b), actual)
                }
            }
        }

        // Random differential across lengths 0..64
        repeat(500) {
            val a = randStr(rng.nextInt(0, 65))
            val b = randStr(rng.nextInt(0, 65))
            val max = rng.nextInt(0, 12)
            val expected = refDistance2d(a, b, max)
            val actual = DocsSearch.distance(a, b, max)
            assertEquals("rand distance('$a', '$b', $max)", expected, actual)
        }
    }

    @Test
    fun `DocsSearch concurrent search produces deterministic identical hits`() {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }
            .first { File(it, "settings.gradle.kts").isFile }
        val cases = JSONObject(File(root, "website/test/docsearch-cases.json").readText())
        val manual = DocsApi.parse(cases.getJSONObject("docs").toString())
        val search = DocsSearch(manual)

        val queries = listOf(
            "fast forward",
            "shdaer",
            "pokemon save backup",
            "cheats warning",
            "nonexistentxyz",
            "television",
            "how to speed up",
            "poké",
        )
        val expectedByQuery = queries.associateWith { q ->
            search.search(q).map { Triple(it.page, it.anchor, it.score) to it.marks }
        }

        val threads = 8
        val pool = Executors.newFixedThreadPool(threads)
        val start = CountDownLatch(1)
        val failure = AtomicReference<Throwable?>(null)
        val tasks = (0 until threads).map {
            pool.submit {
                try {
                    start.await()
                    repeat(100) { i ->
                        val q = queries[i % queries.size]
                        val got = search.search(q).map { Triple(it.page, it.anchor, it.score) to it.marks }
                        assertEquals("concurrent mismatch for '$q'", expectedByQuery.getValue(q), got)
                    }
                } catch (e: Throwable) {
                    failure.compareAndSet(null, e)
                }
            }
        }
        start.countDown()
        tasks.forEach { it.get(30, TimeUnit.SECONDS) }
        pool.shutdown()
        assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS))
        failure.get()?.let { throw AssertionError("Concurrent DocsSearch failure", it) }
    }

    /** Line-for-line unoptimized reference oracle matching `website/src/lib/docsearch.js`. */
    private class NaiveDocSearchRef(manual: DocsApi.Manual) {
        private class Rec(
            val page: String,
            val anchor: String?,
            val heading: String?,
            val pageTitle: String,
            val body: String,
            val fields: Map<String, List<String>>,
        )

        private val fieldWeights = linkedMapOf(
            "title" to 6.0,
            "keywords" to 4.0,
            "context" to 1.5,
            "summary" to 2.0,
            "text" to 1.0,
        )

        private val records: List<Rec>
        private val df = HashMap<String, Int>()
        private val synonyms: Map<String, List<String>>

        init {
            val recs = ArrayList<Rec>()
            for (page in manual.pages) {
                for (r in sectionsOf(page)) {
                    val fields = linkedMapOf(
                        "title" to DocsSearch.terms(r.second ?: page.title),
                        "keywords" to if (r.first != null) emptyList() else page.keywords.flatMap { DocsSearch.terms(it) },
                        "context" to if (r.first != null) DocsSearch.terms(page.title) else emptyList(),
                        "summary" to if (r.first != null) emptyList() else DocsSearch.terms(page.summary),
                        "text" to DocsSearch.terms(r.third),
                    )
                    recs.add(Rec(page.slug, r.first, r.second, page.title, r.third, fields))
                }
            }
            records = recs
            for (r in records) {
                for (t in r.fields.values.flatten().toSet()) {
                    df[t] = (df[t] ?: 0) + 1
                }
            }
            synonyms = manual.synonyms.entries.associate { (k, v) ->
                DocsSearch.stem(k) to v.flatMap { DocsSearch.terms(it) }
            }
        }

        private fun sectionsOf(page: DocsApi.Page): List<Triple<String?, String?, String>> {
            class Acc(val anchor: String?, val heading: String?) { val text = mutableListOf<String>() }
            val recs = mutableListOf(Acc(null, null))
            var cur = recs[0]
            fun plain(spans: List<DocsApi.Span>) = spans.joinToString("") { it.text }
            fun walk(blocks: List<DocsApi.Block>) {
                for (b in blocks) when (b) {
                    is DocsApi.Block.Heading -> if (b.level == 2) { cur = Acc(b.id, b.text); recs += cur } else cur.text += b.text
                    is DocsApi.Block.Paragraph -> cur.text += plain(b.spans)
                    is DocsApi.Block.Bullets -> b.items.forEach(::walk)
                    is DocsApi.Block.Note -> walk(b.blocks)
                    is DocsApi.Block.Table -> (listOf(b.head) + b.rows).forEach { row -> cur.text += row.joinToString(" ") { plain(it) } }
                    is DocsApi.Block.Image -> cur.text += (b.caption ?: b.alt)
                    DocsApi.Block.Rule -> {}
                }
            }
            walk(page.blocks)
            return recs.map { Triple(it.anchor, it.heading, it.text.joinToString(" ")) }
        }

        private fun matchScore(q: String, t: String): Double {
            if (q == t) return 1.0
            if (q.length >= 2 && t.startsWith(q)) return 0.75
            val max = if (q.length >= 8) 2 else if (q.length >= 4) 1 else 0
            if (max > 0 && DocsSearch.distance(q, t, max) <= max) return 0.5
            return 0.0
        }

        private fun expand(query: String): List<List<Pair<String, Double>>> =
            DocsSearch.terms(query).map { q ->
                buildList {
                    add(q to 1.0)
                    for (s in synonyms[q].orEmpty()) add(s to 0.8)
                }
            }

        fun search(query: String, limit: Int = 8): List<DocsSearch.Hit> {
            val groups = expand(query)
            if (groups.isEmpty() || limit == 0) return emptyList()
            val n = records.size.toDouble()
            fun idf(t: String) = kotlin.math.ln(1.0 + n / (df[t] ?: 1))
            data class Scored(val r: Rec, val total: Double, val matched: Int)
            val scored = ArrayList<Scored>()
            for (r in records) {
                var total = 0.0
                var matched = 0
                for (alts in groups) {
                    var best = 0.0
                    for ((q, w) in alts) {
                        for ((field, weight) in fieldWeights) {
                            var fieldBest = 0.0
                            var fieldTerm: String? = null
                            var hits = 0
                            for (t in r.fields.getValue(field)) {
                                val m = matchScore(q, t)
                                if (m > 0.0) hits++
                                if (m > fieldBest) {
                                    fieldBest = m
                                    fieldTerm = t
                                }
                            }
                            if (fieldBest == 0.0) continue
                            val s = weight * w * fieldBest * idf(fieldTerm!!) * (1.0 + 0.15 * min(hits - 1, 4))
                            if (s > best) best = s
                        }
                    }
                    if (best > 0.0) matched++
                    total += best
                }
                if (matched == 0) continue
                val title = r.fields.getValue("title").toSet()
                val covered = title.count { t -> groups.any { alts -> alts.any { (q, _) -> matchScore(q, t) > 0.0 } } }
                if (title.isNotEmpty()) total *= 1.0 + 0.6 * (covered.toDouble() / title.size)
                if (r.anchor == null) total *= 1.05
                scored.add(Scored(r, total, matched))
            }
            val most = scored.maxOfOrNull { it.matched } ?: 0
            return scored
                .filter { it.matched == most }
                .sortedWith { a, b ->
                    val cmp = b.total.compareTo(a.total)
                    if (cmp != 0) cmp else (a.r.page + (a.r.anchor ?: "")).compareTo(b.r.page + (b.r.anchor ?: ""))
                }
                .take(limit)
                .map { (r, total, _) ->
                    val (snip, marks) = snippet(r.body, groups)
                    DocsSearch.Hit(
                        page = r.page,
                        anchor = r.anchor,
                        heading = r.heading,
                        pageTitle = r.pageTitle,
                        score = kotlin.math.round(total * 1000.0) / 1000.0,
                        snippet = snip,
                        marks = marks,
                    )
                }
        }

        private fun snippet(body: String, groups: List<List<Pair<String, Double>>>, size: Int = 160): Pair<String, List<IntRange>> {
            if (body.isEmpty()) return "" to emptyList()
            val qs = groups.flatten().map { it.first }
            val re = Regex("[A-Za-z0-9\\u00C0-\\u024F]+")
            val hits = ArrayList<IntRange>()
            for (m in re.findAll(body)) {
                val t = DocsSearch.stem(DocsSearch.words(m.value).firstOrNull() ?: "")
                if (t.isNotEmpty() && qs.any { q -> matchScore(q, t) > 0.0 }) {
                    hits.add(m.range)
                }
            }
            val first = hits.firstOrNull()?.first ?: 0
            var start = maxOf(0, first - size / 3)
            if (start > 0) {
                val space = body.indexOf(' ', start)
                if (space in 0 until first) start = space + 1
            }
            var end = min(body.length, start + size)
            if (end < body.length) {
                val space = body.lastIndexOf(' ', end)
                if (space > first) end = space
            }
            val pre = if (start > 0) "…" else ""
            val suf = if (end < body.length) "…" else ""
            val text = pre + body.substring(start, end) + suf
            val marks = hits
                .filter { it.first >= start && (it.last + 1) <= end }
                .map { (it.first - start + pre.length) until (it.last + 1 - start + pre.length) }
            return text to marks
        }
    }

    private fun assertHitsEqual(context: String, expected: List<DocsSearch.Hit>, actual: List<DocsSearch.Hit>) {
        assertEquals("$context: hit count", expected.size, actual.size)
        for (i in expected.indices) {
            val e = expected[i]
            val a = actual[i]
            assertEquals("$context[$i].page", e.page, a.page)
            assertEquals("$context[$i].anchor", e.anchor, a.anchor)
            assertEquals("$context[$i].heading", e.heading, a.heading)
            assertEquals("$context[$i].pageTitle", e.pageTitle, a.pageTitle)
            assertEquals("$context[$i].score", e.score, a.score, 0.0)
            assertEquals("$context[$i].snippet", e.snippet, a.snippet)
            assertEquals("$context[$i].marks", e.marks, a.marks)
        }
    }

    private fun buildSyntheticEdgeManual(): DocsApi.Manual {
        val pagesJson = org.json.JSONArray()
        fun addPage(
            slug: String,
            title: String,
            summary: String = "",
            keywords: List<String> = emptyList(),
            blocks: List<JSONObject> = emptyList(),
        ) {
            pagesJson.put(
                JSONObject()
                    .put("slug", slug)
                    .put("title", title)
                    .put("section", "s")
                    .put("summary", summary)
                    .put("keywords", org.json.JSONArray(keywords))
                    .put("blocks", org.json.JSONArray(blocks)),
            )
        }
        fun pBlock(text: String) = JSONObject()
            .put("t", "p")
            .put("c", org.json.JSONArray().put(JSONObject().put("text", text)))
        fun h2Block(id: String, text: String) = JSONObject()
            .put("t", "h2")
            .put("id", id)
            .put("text", text)

        // kCount == 2 typo tie-breaking: "spade" matches "spare" (rare) and "shade" (common) both at dist 1 (0.5)
        addPage("tie-first-spare", "Tie A", blocks = listOf(pBlock("spare shade")))
        addPage("tie-first-shade", "Tie B", blocks = listOf(pBlock("shade spare")))

        // kCount == 2 prefix tie-breaking: "save" matches "saver" (rare) and "savestate" (common) at 0.75
        addPage("prefix-tie-a", "Prefix A", blocks = listOf(pBlock("saver savestate")))
        addPage("prefix-tie-b", "Prefix B", blocks = listOf(pBlock("savestate saver")))

        // kCount >= 3 prefix tie-breaking: "sav" matches savage, saver, savestate, savings, savant
        addPage("k3-r1", "R1", blocks = listOf(pBlock("savage saver savestate savings savant savant")))
        addPage("k3-r2", "R2", blocks = listOf(pBlock("savant savestate saver savage savings savant")))
        addPage("empty-body", "Empty Body Savant", blocks = emptyList())

        // Accents, Latin-Extended, and German sharp-s snippet boundary cases
        addPage(
            "accents-page",
            "Poké Ball & Café Guide",
            summary = "Déjà vu with naïve résumé and über façade.",
            keywords = listOf("pokémon", "pokéball"),
            blocks = listOf(
                pBlock("Catch a Pokémon with a Poké Ball near the café! Also test Pokés, Pokéballs, Straße, ß, Ø, Āā, and 100% speed."),
                h2Block("long-body", "Long Body Section"),
                pBlock(
                    "Alpha beta gamma delta epsilon zeta eta theta iota kappa lambda mu nu xi omicron pi rho sigma tau upsilon phi chi psi omega " +
                        "Pokémon café naïve résumé façade Poké Ball " +
                        "alpha beta gamma delta epsilon zeta eta theta iota kappa lambda mu nu xi omicron pi rho sigma tau upsilon phi chi psi omega endword.",
                ),
            ),
        )
        addPage("beta-words", "Beta Words", blocks = listOf(pBlock("fooßbar ßfoo PokéBall Poké-Ball")))

        // Duplicate-word hits cap: min(hits - 1, 4) -> 1, 3, 5, 8 occurrences
        addPage("dup-hits-1", "Hits 1", blocks = listOf(pBlock("uniquekeyword")))
        addPage("dup-hits-3", "Hits 3", blocks = listOf(pBlock("uniquekeyword uniquekeyword uniquekeyword")))
        addPage("dup-hits-5", "Hits 5", blocks = listOf(pBlock(List(5) { "uniquekeyword" }.joinToString(" "))))
        addPage("dup-hits-8", "Hits 8", blocks = listOf(pBlock(List(8) { "uniquekeyword" }.joinToString(" "))))

        // Stemming edge cases
        addPage(
            "stem-and-snippet",
            "Stemming & Snippets",
            blocks = listOf(pBlock("Berries berry tries try cries cry flies fly lies lie pass boss gas being playing used saved tied cheating Pokés cafés.")),
        )

        // >64 sparse records to exercise trackSparse and candCount > 64 sort paths
        for (i in 0 until 65) {
            val slug = "bulk-${i.toString().padStart(2, '0')}"
            val parity = if (i % 2 == 0) "evenkey" else "oddkey"
            val extra = if (i < 5) "savestate" else "other"
            addPage(slug, "Bulk Page $i", blocks = listOf(pBlock("bulkcommon shade word$i $parity $extra")))
        }

        val doc = JSONObject()
            .put("version", 1)
            .put("rev", "synth")
            .put("site", "https://pokedaisy.com")
            .put(
                "synonyms",
                JSONObject()
                    .put("pk", org.json.JSONArray(listOf("poké", "ball")))
                    .put("cheating", org.json.JSONArray(listOf("cheat")))
                    .put("ss", org.json.JSONArray(listOf("savestate"))),
            )
            .put("sections", org.json.JSONArray())
            .put("pages", pagesJson)
        return DocsApi.parse(doc.toString())
    }

    @Test
    fun `DocsSearch matches reference oracle across real cases and edge manuals`() {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }
            .first { File(it, "settings.gradle.kts").isFile }
        val cases = JSONObject(File(root, "website/test/docsearch-cases.json").readText())
        val realManual = DocsApi.parse(cases.getJSONObject("docs").toString())
        val realSearch = DocsSearch(realManual)
        val realRef = NaiveDocSearchRef(realManual)

        val realQueries = buildList {
            val list = cases.getJSONArray("cases")
            for (i in 0 until list.length()) add(list.getJSONObject(i).getString("q"))
            addAll(
                listOf(
                    "", "   ", "a an the", "fast fast", "fast forward smart",
                    "shdaers savestate backup", "0.25x", "4x", "crt lcd",
                    "cheat warning", "nonexistent term fast", "sa", "s", "f",
                    "fastforwrad", "achievemnts", "poké", "Pokémon",
                ),
            )
        }
        for (q in realQueries) {
            assertHitsEqual("real($q, 10)", realRef.search(q, 10), realSearch.search(q, 10))
            assertHitsEqual("real($q, 1)", realRef.search(q, 1), realSearch.search(q, 1))
            assertHitsEqual("real($q, 0)", realRef.search(q, 0), realSearch.search(q, 0))
        }

        val synthManual = buildSyntheticEdgeManual()
        val synthSearch = DocsSearch(synthManual)
        val synthRef = NaiveDocSearchRef(synthManual)
        val synthQueries = listOf(
            "spade", "save", "sav", "poke", "poké ball", "pk", "cafe",
            "naive resume facade", "pokés", "strasse", "uniquekeyword",
            "berry", "cry", "lie", "play", "pass", "boss", "cheat",
            "cheating", "ss", "bulkcommon", "bulkcommon evenkey",
            "bulkcommon nonexist", "longwordtypo", "longbodysection",
            "endword", "alpha", "foo", "bar", "pokeball",
        )
        for (q in synthQueries) {
            for (lim in listOf(0, 1, 8, 16, 17, 20)) {
                assertHitsEqual("synth($q, $lim)", synthRef.search(q, lim), synthSearch.search(q, lim))
            }
        }

        // Explicit JS-oracle-verified checks for fieldBest tie-breaking, hit cap, and empty manual
        val spadeHits = synthSearch.search("spade", 10)
        assertTrue(spadeHits.indexOfFirst { it.page == "tie-first-spare" } < spadeHits.indexOfFirst { it.page == "tie-first-shade" })

        val savHits = synthSearch.search("sav", 10)
        assertEquals("empty-body", savHits[0].page)
        assertEquals("", savHits[0].snippet)
        assertTrue(savHits[0].marks.isEmpty())
        val k3r1 = savHits.first { it.page == "k3-r1" }
        val k3r2 = savHits.first { it.page == "k3-r2" }
        assertTrue("first-appearance fieldTerm IDF must make k3-r1 ($k3r1) > k3-r2 ($k3r2)", k3r1.score > k3r2.score)

        // Duplicate hits capped at min(hits - 1, 4): dup-hits-5 == dup-hits-8 > dup-hits-3 > dup-hits-1
        val dupHits = synthSearch.search("uniquekeyword", 10).associateBy { it.page }
        assertEquals(dupHits.getValue("dup-hits-5").score, dupHits.getValue("dup-hits-8").score, 0.0)
        assertTrue(dupHits.getValue("dup-hits-5").score > dupHits.getValue("dup-hits-3").score)
        assertTrue(dupHits.getValue("dup-hits-3").score > dupHits.getValue("dup-hits-1").score)

        // Empty manual & negative limit contract
        val emptyManual = DocsApi.Manual("0", "https://pokedaisy.com", emptyList(), emptyList(), emptyMap())
        assertTrue(DocsSearch(emptyManual).search("fast").isEmpty())
        var threwNegativeLimit = false
        try {
            synthSearch.search("save", -1)
        } catch (_: IllegalArgumentException) {
            threwNegativeLimit = true
        }
        assertTrue("negative limit should throw IllegalArgumentException", threwNegativeLimit)
    }

    @Test
    fun `DocsSearch tokenization, stemming, and accented snippet marks match JS semantics`() {
        assertEquals(listOf("poke", "ball"), DocsSearch.words("Poké Ball"))
        assertEquals(listOf("pokemon"), DocsSearch.words("Pokémon"))
        assertEquals(listOf("deja", "vu"), DocsSearch.words("Déjà vu"))
        assertEquals(listOf("stra", "e", "aa"), DocsSearch.words("Straße ß Ø Āā"))
        assertEquals(listOf("pokemon"), DocsSearch.words("한글 pokemon 日本語"))
        assertEquals(listOf("fast", "forward", "0", "25x", "4x"), DocsSearch.words("fast-forward 0.25x 4x"))
        assertEquals(
            listOf("cheat", "sav", "berry", "lie", "pass", "boss", "gas", "being"),
            DocsSearch.terms("cheating saved berries lies pass boss gas being"),
        )

        val synthSearch = DocsSearch(buildSyntheticEdgeManual())
        val betaFoo = synthSearch.search("foo", 5).single()
        assertEquals(listOf("fooßbar", "ßfoo"), betaFoo.marks.map { betaFoo.snippet.substring(it.first, it.last + 1) })
        val betaBar = synthSearch.search("bar", 5).single()
        assertTrue("fooßbar stems from first sub-word 'foo', not 'bar', in snippet()", betaBar.marks.isEmpty())
        val betaPokeball = synthSearch.search("pokeball", 5).first { it.page == "beta-words" }
        assertEquals(listOf("PokéBall"), betaPokeball.marks.map { betaPokeball.snippet.substring(it.first, it.last + 1) })

        val longHit = synthSearch.search("naive resume", 10).first { it.anchor == "long-body" }
        assertTrue(longHit.snippet.startsWith("…"))
        assertTrue(longHit.snippet.endsWith("…"))
        assertEquals(listOf("naïve", "résumé"), longHit.marks.map { longHit.snippet.substring(it.first, it.last + 1) })
    }

    @Test
    fun `DocsSearch randomized differential fuzzing against naive reference oracle`() {
        val synthManual = buildSyntheticEdgeManual()
        val fast = DocsSearch(synthManual)
        val ref = NaiveDocSearchRef(synthManual)

        val vocabPool = listOf(
            "a", "the", "sa", "sav", "save", "saver", "savestate", "savage", "savant",
            "spade", "spare", "shade", "shdae", "poke", "poké", "ball", "pk", "cafe",
            "café", "naive", "résumé", "facade", "pkball", "uniquekeyword", "bulkcommon",
            "evenkey", "oddkey", "word0", "word42", "berry", "berries", "cry", "cheating",
            "ss", "longwordtypo", "nonexistent", "endword", "alpha", "foo", "pokeball",
        )
        val rng = Random(20261208)
        val limits = intArrayOf(0, 1, 8, 16, 17, 20)
        repeat(150) { iter ->
            val wordCount = rng.nextInt(1, 5)
            val query = (0 until wordCount).joinToString(" ") { vocabPool[rng.nextInt(vocabPool.size)] }
            val limit = limits[iter % limits.size]
            assertHitsEqual("fuzz[$iter]($query, $limit)", ref.search(query, limit), fast.search(query, limit))
        }
    }

    @Test
    fun `DocsSearch concurrent search stress across sparse and accented queries`() {
        val synthSearch = DocsSearch(buildSyntheticEdgeManual())
        val queries = listOf(
            "spade", "save", "sav", "poké ball", "pk", "naive resume facade",
            "uniquekeyword", "bulkcommon", "bulkcommon evenkey", "nonexistentxyz",
        )
        val expectedByQuery = queries.associateWith { q ->
            synthSearch.search(q, 20).map { Triple(it.page, it.anchor, it.score) to (it.snippet to it.marks) }
        }
        val threads = 8
        val pool = Executors.newFixedThreadPool(threads)
        val start = CountDownLatch(1)
        val failure = AtomicReference<Throwable?>(null)
        val tasks = (0 until threads).map {
            pool.submit {
                try {
                    start.await()
                    repeat(100) { i ->
                        val q = queries[i % queries.size]
                        val got = synthSearch.search(q, 20).map { Triple(it.page, it.anchor, it.score) to (it.snippet to it.marks) }
                        assertEquals("concurrent sparse mismatch for '$q'", expectedByQuery.getValue(q), got)
                    }
                } catch (e: Throwable) {
                    failure.compareAndSet(null, e)
                }
            }
        }
        start.countDown()
        tasks.forEach { it.get(30, TimeUnit.SECONDS) }
        pool.shutdown()
        assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS))
        failure.get()?.let { throw AssertionError("Concurrent sparse DocsSearch failure", it) }
    }
}
