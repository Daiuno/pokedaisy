package com.pokedaisy.app

import com.pokedaisy.app.companion.i18n.stripAccents
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.roundToLong

/**
 * Search over the manual: website/src/lib/docsearch.js ported line for line, so the app and /docs/ find
 * the same things. Keep the two in step - website/test/docsearch-cases.json holds queries both test
 * suites (DocsSearchTest, docsearch.test.js) must rank alike.
 *
 * One record per page and one per ## section. Query words are normalised (case, accents), lightly stemmed
 * and matched against each record's words: exact, then as the start of a word, then with a typo or two.
 * The manual's synonyms widen a word; rarer words count more, a title more than the text. Every word has to
 * match somewhere; when nothing matches them all, records matching most of them come back.
 */
class DocsSearch(manual: DocsApi.Manual) {

    class Hit(
        val page: String,
        val anchor: String?,
        val heading: String?,
        val pageTitle: String,
        val score: Double,
        val snippet: String,
        /** [start, end) ranges of [snippet] to highlight. */
        val marks: List<IntRange>,
    )

    private class DistanceScratch {
        var row0: IntArray? = null
        var row1: IntArray? = null
        var row2: IntArray? = null
        var wordBuf: CharArray? = null

        fun ensure(size: Int) {
            val r0 = row0
            if (r0 == null || r0.size < size) {
                val cap = maxOf(32, size)
                row0 = IntArray(cap)
                row1 = IntArray(cap)
                row2 = IntArray(cap)
            }
        }

        fun ensureWord(len: Int) {
            val w = wordBuf
            if (w == null || w.size < len) {
                wordBuf = CharArray(maxOf(32, len))
            }
        }
    }

    private val recordCount: Int
    private val recordPage: Array<String>
    private val recordAnchor: Array<String?>
    private val recordHeading: Array<String?>
    private val recordPageTitle: Array<String>
    private val recordBody: Array<String>
    private val recordSortKey: Array<String>
    private val isPageRecord: BooleanArray
    private val titleUniqueIds: Array<IntArray>

    private val vocabSize: Int
    private val vocab: Array<String>
    private val vocabByTerm: HashMap<String, Int>
    private val idf: DoubleArray
    private val charMasks: LongArray
    private val maxVocabLen: Int
    private val vocabByLen: Array<IntArray>
    private val postings: Array<LongArray>

    private val synonyms: Map<String, Array<String>>

    init {
        val rawPages = ArrayList<String>()
        val rawAnchors = ArrayList<String?>()
        val rawHeadings = ArrayList<String?>()
        val rawPageTitles = ArrayList<String>()
        val rawBodies = ArrayList<String>()
        val rawFields = ArrayList<Array<List<String>>>()

        val vocabSet = HashSet<String>(256)

        for (page in manual.pages) {
            val pageTitleTerms = terms(page.title)
            val pageKeywordsTerms = if (page.keywords.isEmpty()) emptyList() else page.keywords.flatMap(::terms)
            val pageSummaryTerms = terms(page.summary)
            val sections = sectionsOf(page)
            for (r in sections) {
                val fTitle = if (r.heading != null) terms(r.heading) else pageTitleTerms
                val fKeywords = if (r.anchor != null) emptyList() else pageKeywordsTerms
                val fContext = if (r.anchor != null) pageTitleTerms else emptyList()
                val fSummary = if (r.anchor != null) emptyList() else pageSummaryTerms
                val fText = terms(r.text)

                val fields = arrayOf(fTitle, fKeywords, fContext, fSummary, fText)
                for (list in fields) {
                    for (t in list) vocabSet.add(t)
                }

                rawPages.add(page.slug)
                rawAnchors.add(r.anchor)
                rawHeadings.add(r.heading)
                rawPageTitles.add(page.title)
                rawBodies.add(r.text)
                rawFields.add(fields)
            }
        }

        recordCount = rawPages.size
        recordPage = rawPages.toTypedArray()
        recordAnchor = rawAnchors.toTypedArray()
        recordHeading = rawHeadings.toTypedArray()
        recordPageTitle = rawPageTitles.toTypedArray()
        recordBody = rawBodies.toTypedArray()
        recordSortKey = Array(recordCount) { ri -> recordPage[ri] + (recordAnchor[ri] ?: "") }
        isPageRecord = BooleanArray(recordCount) { ri -> recordAnchor[ri] == null }

        vocabSize = vocabSet.size
        vocab = vocabSet.toTypedArray().apply { sort() }
        vocabByTerm = HashMap(maxOf(16, vocabSize * 2))
        charMasks = LongArray(vocabSize)
        var maxLen = 0
        for (tid in 0 until vocabSize) {
            val term = vocab[tid]
            vocabByTerm[term] = tid
            charMasks[tid] = computeCharMask(term)
            if (term.length > maxLen) maxLen = term.length
        }
        maxVocabLen = maxLen

        val lenCounts = IntArray(maxVocabLen + 1)
        for (tid in 0 until vocabSize) lenCounts[vocab[tid].length]++
        vocabByLen = Array(maxVocabLen + 1) { len -> IntArray(lenCounts[len]) }
        val lenCursors = IntArray(maxVocabLen + 1)
        for (tid in 0 until vocabSize) {
            val len = vocab[tid].length
            vocabByLen[len][lenCursors[len]++] = tid
        }

        // Document frequency and deduplicated first-appearance postings per (record, field)
        val df = IntArray(vocabSize)
        val lastSeenRec = IntArray(vocabSize) { -1 }
        val lastSeenFieldPos = IntArray(vocabSize) { -1 }
        val fieldUniqueTids = IntArray(64)
        val fieldUniqueCounts = IntArray(64)
        var bufCap = 64
        var fieldUniqueBufTids = fieldUniqueTids
        var fieldUniqueBufCounts = fieldUniqueCounts

        // First pass: build deduplicated first-appearance postings per (record, field) and capture titleUniqueIds
        titleUniqueIds = Array(recordCount) { EMPTY_INT_ARRAY }

        // Store per-(record, field) deduplicated lists briefly in second pass? Even simpler:
        // collect packed postings per tid in an ArrayList or two-pass? Two-pass avoids resizing per-tid ArrayLists,
        // or dynamic LongArray per tid with small capacity. Wait: init runs once, dynamic Int/Long list is tiny!
        val postingLists = Array(vocabSize) { LongList() }

        for (ri in 0 until recordCount) {
            val fields = rawFields[ri]
            for (fi in 0 until 5) {
                val termsList = fields[fi]
                if (termsList.isEmpty()) continue
                var uniqueCount = 0
                val fieldTag = (ri shl 3) or fi
                for (ti in termsList.indices) {
                    val tid = vocabByTerm.getValue(termsList[ti])
                    if (lastSeenRec[tid] != ri) {
                        lastSeenRec[tid] = ri
                        df[tid]++
                    }
                    val existingPos = lastSeenFieldPos[tid]
                    if (existingPos >= 0 && (existingPos ushr 12) == fieldTag) {
                        fieldUniqueBufCounts[existingPos and 0xFFF]++
                    } else {
                        if (uniqueCount == bufCap) {
                            bufCap *= 2
                            fieldUniqueBufTids = fieldUniqueBufTids.copyOf(bufCap)
                            fieldUniqueBufCounts = fieldUniqueBufCounts.copyOf(bufCap)
                        }
                        if (fieldTag < (1 shl 19) && uniqueCount < 0x1000) {
                            lastSeenFieldPos[tid] = (fieldTag shl 12) or uniqueCount
                            fieldUniqueBufTids[uniqueCount] = tid
                            fieldUniqueBufCounts[uniqueCount] = 1
                            uniqueCount++
                        } else {
                            // Fallback for huge field (>4096 unique terms): linear scan
                            var found = -1
                            for (k in 0 until uniqueCount) {
                                if (fieldUniqueBufTids[k] == tid) { found = k; break }
                            }
                            if (found >= 0) {
                                fieldUniqueBufCounts[found]++
                            } else {
                                fieldUniqueBufTids[uniqueCount] = tid
                                fieldUniqueBufCounts[uniqueCount] = 1
                                uniqueCount++
                            }
                        }
                    }
                }
                if (fi == 0) {
                    titleUniqueIds[ri] = fieldUniqueBufTids.copyOf(uniqueCount)
                }
                for (pos in 0 until uniqueCount) {
                    val tid = fieldUniqueBufTids[pos]
                    val cnt = fieldUniqueBufCounts[pos]
                    val packed = (ri.toLong() shl 43) or (fi.toLong() shl 40) or (pos.toLong() shl 20) or cnt.toLong()
                    postingLists[tid].add(packed)
                }
            }
        }

        val n = recordCount.toDouble()
        idf = DoubleArray(vocabSize) { tid -> ln(1 + n / df[tid]) }
        postings = Array(vocabSize) { tid -> postingLists[tid].toLongArray() }

        synonyms = if (manual.synonyms.isEmpty()) {
            emptyMap()
        } else {
            val map = HashMap<String, Array<String>>(manual.synonyms.size * 2)
            for ((k, v) in manual.synonyms) {
                map[stem(k)] = v.flatMap(::terms).toTypedArray()
            }
            map
        }
    }

    private class LongList {
        private var data = LongArray(4)
        var size = 0

        fun add(v: Long) {
            if (size == data.size) data = data.copyOf(data.size * 2)
            data[size++] = v
        }

        fun toLongArray(): LongArray = if (size == data.size) data else data.copyOf(size)
    }

    private class Section(val anchor: String?, val heading: String?, val text: String)

    /** One record per page (its text before the first ##) and one per ## section. */
    private fun sectionsOf(page: DocsApi.Page): List<Section> {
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
        return recs.map { Section(it.anchor, it.heading, it.text.joinToString(" ")) }
    }

    /** The best [limit] records for [query], best first. An empty query gives nothing. */
    fun search(query: String, limit: Int = 8): List<Hit> {
        if (limit < 0) throw IllegalArgumentException("Requested element count $limit is less than zero.")
        if (limit == 0 || recordCount == 0 || query.isEmpty()) return emptyList()

        // Expand query into flat group/alt buffers without allocating List<List<Alt>> or List<String>
        var groupCap = 4
        var groupCount = 0
        var groupEnds = IntArray(groupCap)

        var altCap = 8
        var altCount = 0
        var altUniqueIdx = IntArray(altCap)
        var altWeights = DoubleArray(altCap)

        var uniqueCap = 8
        var uniqueQCount = 0
        var uniqueQs = arrayOfNulls<String>(uniqueCap)

        forEachTerm(query) { q ->
            var ui = -1
            for (i in 0 until uniqueQCount) {
                if (uniqueQs[i] == q) { ui = i; break }
            }
            if (ui < 0) {
                if (uniqueQCount == uniqueCap) {
                    uniqueCap *= 2
                    uniqueQs = uniqueQs.copyOf(uniqueCap)
                }
                ui = uniqueQCount++
                uniqueQs[ui] = q
            }
            if (altCount == altCap) {
                altCap *= 2
                altUniqueIdx = altUniqueIdx.copyOf(altCap)
                altWeights = altWeights.copyOf(altCap)
            }
            altUniqueIdx[altCount] = ui
            altWeights[altCount] = 1.0
            altCount++

            val syns = synonyms[q]
            if (syns != null) {
                for (si in syns.indices) {
                    val syn = syns[si]
                    var sui = -1
                    for (i in 0 until uniqueQCount) {
                        if (uniqueQs[i] == syn) { sui = i; break }
                    }
                    if (sui < 0) {
                        if (uniqueQCount == uniqueCap) {
                            uniqueCap *= 2
                            uniqueQs = uniqueQs.copyOf(uniqueCap)
                        }
                        sui = uniqueQCount++
                        uniqueQs[sui] = syn
                    }
                    if (altCount == altCap) {
                        altCap *= 2
                        altUniqueIdx = altUniqueIdx.copyOf(altCap)
                        altWeights = altWeights.copyOf(altCap)
                    }
                    altUniqueIdx[altCount] = sui
                    altWeights[altCount] = 0.8
                    altCount++
                }
            }

            if (groupCount == groupCap) {
                groupCap *= 2
                groupEnds = groupEnds.copyOf(groupCap)
            }
            groupEnds[groupCount++] = altCount
        }

        if (groupCount == 0 || vocabSize == 0) return emptyList()

        // Match each unique query term against the pre-indexed vocabulary once
        val uMatchStart = IntArray(uniqueQCount)
        val uMatchEnd = IntArray(uniqueQCount)
        val uniqueQMasks = LongArray(uniqueQCount)
        var matchCap = 16
        var matchTids = IntArray(matchCap)
        var matchScores = DoubleArray(matchCap)
        var totalMatches = 0
        var scratch: DistanceScratch? = null

        for (ui in 0 until uniqueQCount) {
            val q = uniqueQs[ui]!!
            val qLen = q.length
            val qMask = computeCharMask(q)
            uniqueQMasks[ui] = qMask
            uMatchStart[ui] = totalMatches

            if (qLen == 1) {
                val tid = vocabByTerm[q]
                if (tid != null) {
                    if (totalMatches == matchCap) {
                        matchCap *= 2
                        matchTids = matchTids.copyOf(matchCap)
                        matchScores = matchScores.copyOf(matchCap)
                    }
                    matchTids[totalMatches] = tid
                    matchScores[totalMatches] = 1.0
                    totalMatches++
                }
            } else {
                val lo = lowerBoundVocab(q)
                var tid = lo
                while (tid < vocabSize && vocab[tid].startsWith(q)) {
                    val m = if (tid == lo && vocab[tid] == q) 1.0 else 0.75
                    if (totalMatches == matchCap) {
                        matchCap *= 2
                        matchTids = matchTids.copyOf(matchCap)
                        matchScores = matchScores.copyOf(matchCap)
                    }
                    matchTids[totalMatches] = tid
                    matchScores[totalMatches] = m
                    totalMatches++
                    tid++
                }
                val prefixEnd = tid

                if (qLen >= 4) {
                    val max = if (qLen >= 8) 2 else 1
                    val minLen = maxOf(1, qLen - max)
                    val maxLen = minOf(maxVocabLen, qLen + max)
                    for (len in minLen..maxLen) {
                        val bucket = vocabByLen[len]
                        for (bi in bucket.indices) {
                            val candTid = bucket[bi]
                            if (candTid in lo until prefixEnd) continue
                            val tMask = charMasks[candTid]
                            if ((qMask and tMask.inv()).countOneBits() > max ||
                                (tMask and qMask.inv()).countOneBits() > max
                            ) {
                                continue
                            }
                            val sc = scratch ?: DistanceScratch().also { scratch = it }
                            if (distanceWithScratch(q, vocab[candTid], max, sc) <= max) {
                                if (totalMatches == matchCap) {
                                    matchCap *= 2
                                    matchTids = matchTids.copyOf(matchCap)
                                    matchScores = matchScores.copyOf(matchCap)
                                }
                                matchTids[totalMatches] = candTid
                                matchScores[totalMatches] = 0.5
                                totalMatches++
                            }
                        }
                    }
                }
            }
            uMatchEnd[ui] = totalMatches
        }

        if (totalMatches == 0) return emptyList()

        // Score records using inverted posting lists
        val rCount = recordCount
        val recTotal = DoubleArray(rCount)
        val recMatched = IntArray(rCount)
        val groupBest = DoubleArray(rCount)
        val trackSparse = rCount > 64
        val groupTouched = if (trackSparse) IntArray(rCount) else EMPTY_INT_ARRAY
        val activeRecords = if (trackSparse) IntArray(rCount) else EMPTY_INT_ARRAY
        var groupTouchedCount = 0
        var activeCount = 0
        var kCursors: IntArray? = null

        var gStart = 0
        for (gi in 0 until groupCount) {
            val gEnd = groupEnds[gi]
            groupTouchedCount = 0
            for (ai in gStart until gEnd) {
                val ui = altUniqueIdx[ai]
                val altW = altWeights[ai]
                val mStart = uMatchStart[ui]
                val mEnd = uMatchEnd[ui]
                val kCount = mEnd - mStart
                if (kCount == 0) continue

                if (kCount == 1) {
                    val tid = matchTids[mStart]
                    val m = matchScores[mStart]
                    val tidIdf = idf[tid]
                    val ps = postings[tid]
                    for (pi in ps.indices) {
                        val p = ps[pi]
                        val ri = (p ushr 43).toInt()
                        val fi = ((p ushr 40) and 7L).toInt()
                        val cnt = (p and 0xFFFFFL).toInt()
                        val s = FIELD_WEIGHTS[fi] * altW * m * tidIdf * (1 + 0.15 * min(cnt - 1, 4))
                        if (s > groupBest[ri]) {
                            if (trackSparse && groupBest[ri] == 0.0) {
                                groupTouched[groupTouchedCount++] = ri
                            }
                            groupBest[ri] = s
                        }
                    }
                } else if (kCount == 2) {
                    val tid0 = matchTids[mStart]
                    val tid1 = matchTids[mStart + 1]
                    val m0 = matchScores[mStart]
                    val m1 = matchScores[mStart + 1]
                    val ps0 = postings[tid0]
                    val ps1 = postings[tid1]
                    var i0 = 0
                    var i1 = 0
                    val n0 = ps0.size
                    val n1 = ps1.size
                    while (i0 < n0 || i1 < n1) {
                        val key0 = if (i0 < n0) ps0[i0] ushr 40 else Long.MAX_VALUE
                        val key1 = if (i1 < n1) ps1[i1] ushr 40 else Long.MAX_VALUE
                        val minKey = if (key0 <= key1) key0 else key1
                        var fieldBest = 0.0
                        var fieldBestPos = Int.MAX_VALUE
                        var fieldBestTid = -1
                        var hits = 0
                        if (key0 == minKey) {
                            val p = ps0[i0++]
                            val pos = ((p ushr 20) and 0xFFFFFL).toInt()
                            val cnt = (p and 0xFFFFFL).toInt()
                            hits += cnt
                            fieldBest = m0
                            fieldBestPos = pos
                            fieldBestTid = tid0
                        }
                        if (key1 == minKey) {
                            val p = ps1[i1++]
                            val pos = ((p ushr 20) and 0xFFFFFL).toInt()
                            val cnt = (p and 0xFFFFFL).toInt()
                            hits += cnt
                            if (m1 > fieldBest || (m1 == fieldBest && pos < fieldBestPos)) {
                                fieldBest = m1
                                fieldBestPos = pos
                                fieldBestTid = tid1
                            }
                        }
                        val ri = (minKey ushr 3).toInt()
                        val fi = (minKey and 7L).toInt()
                        val s = FIELD_WEIGHTS[fi] * altW * fieldBest * idf[fieldBestTid] * (1 + 0.15 * min(hits - 1, 4))
                        if (s > groupBest[ri]) {
                            if (trackSparse && groupBest[ri] == 0.0) {
                                groupTouched[groupTouchedCount++] = ri
                            }
                            groupBest[ri] = s
                        }
                    }
                } else {
                    var cursors = kCursors
                    if (cursors == null || cursors.size < kCount) {
                        cursors = IntArray(kCount)
                        kCursors = cursors
                    } else {
                        for (k in 0 until kCount) cursors[k] = 0
                    }
                    var rem = kCount
                    while (rem > 0) {
                        var minKey = Long.MAX_VALUE
                        for (k in 0 until kCount) {
                            val cur = cursors[k]
                            val ps = postings[matchTids[mStart + k]]
                            if (cur < ps.size) {
                                val key = ps[cur] ushr 40
                                if (key < minKey) minKey = key
                            }
                        }
                        var fieldBest = 0.0
                        var fieldBestPos = Int.MAX_VALUE
                        var fieldBestTid = -1
                        var hits = 0
                        for (k in 0 until kCount) {
                            val cur = cursors[k]
                            val tid = matchTids[mStart + k]
                            val ps = postings[tid]
                            if (cur < ps.size && (ps[cur] ushr 40) == minKey) {
                                val p = ps[cur]
                                cursors[k] = cur + 1
                                if (cur + 1 == ps.size) rem--
                                val pos = ((p ushr 20) and 0xFFFFFL).toInt()
                                val cnt = (p and 0xFFFFFL).toInt()
                                val m = matchScores[mStart + k]
                                hits += cnt
                                if (m > fieldBest || (m == fieldBest && pos < fieldBestPos)) {
                                    fieldBest = m
                                    fieldBestPos = pos
                                    fieldBestTid = tid
                                }
                            }
                        }
                        val ri = (minKey ushr 3).toInt()
                        val fi = (minKey and 7L).toInt()
                        val s = FIELD_WEIGHTS[fi] * altW * fieldBest * idf[fieldBestTid] * (1 + 0.15 * min(hits - 1, 4))
                        if (s > groupBest[ri]) {
                            if (trackSparse && groupBest[ri] == 0.0) {
                                groupTouched[groupTouchedCount++] = ri
                            }
                            groupBest[ri] = s
                        }
                    }
                }
            }

            if (trackSparse) {
                for (ti in 0 until groupTouchedCount) {
                    val ri = groupTouched[ti]
                    val b = groupBest[ri]
                    groupBest[ri] = 0.0
                    if (recMatched[ri] == 0) activeRecords[activeCount++] = ri
                    recMatched[ri]++
                    recTotal[ri] += b
                }
            } else {
                for (ri in 0 until rCount) {
                    val b = groupBest[ri]
                    if (b > 0.0) {
                        groupBest[ri] = 0.0
                        recMatched[ri]++
                        recTotal[ri] += b
                    }
                }
            }
            gStart = gEnd
        }

        // Compute title coverage, anchor boost, and find maximum matched group count
        var most = 0
        if (trackSparse) {
            for (ai in 0 until activeCount) {
                val ri = activeRecords[ai]
                val m = recMatched[ri]
                if (m > most) most = m
                applyRecordBoosts(ri, recTotal, matchTids, totalMatches)
            }
        } else {
            for (ri in 0 until rCount) {
                val m = recMatched[ri]
                if (m == 0) continue
                if (m > most) most = m
                applyRecordBoosts(ri, recTotal, matchTids, totalMatches)
            }
        }

        if (most == 0) return emptyList()

        // Collect candidates with recMatched[ri] == most
        val candidates: IntArray
        var candCount = 0
        if (trackSparse) {
            for (ai in 0 until activeCount) {
                val ri = activeRecords[ai]
                if (recMatched[ri] == most) activeRecords[candCount++] = ri
            }
            candidates = activeRecords
        } else {
            for (ri in 0 until rCount) {
                if (recMatched[ri] == most) recMatched[candCount++] = ri
            }
            candidates = recMatched
        }
        val resultCount = min(limit, candCount)
        val result = ArrayList<Hit>(resultCount)

        if (candCount <= 64 || resultCount <= 16) {
            // Partial selection sort for top resultCount entries (zero Comparator/wrapper allocations)
            for (k in 0 until resultCount) {
                var bestIdx = k
                var bestRi = candidates[k]
                var bestScore = recTotal[bestRi]
                var bestKey = recordSortKey[bestRi]
                for (j in k + 1 until candCount) {
                    val ri = candidates[j]
                    val sc = recTotal[ri]
                    if (sc > bestScore || (sc == bestScore && recordSortKey[ri] < bestKey)) {
                        bestIdx = j
                        bestRi = ri
                        bestScore = sc
                        bestKey = recordSortKey[ri]
                    }
                }
                if (bestIdx != k) {
                    candidates[bestIdx] = candidates[k]
                    candidates[k] = bestRi
                }
                result.add(
                    buildHit(
                        bestRi,
                        bestScore,
                        uniqueQs,
                        uniqueQMasks,
                        uniqueQCount,
                        scratch,
                    ),
                )
            }
        } else {
            val boxed = Array(candCount) { i -> candidates[i] }
            boxed.sortWith { a, b ->
                val cmp = recTotal[b].compareTo(recTotal[a])
                if (cmp != 0) cmp else recordSortKey[a].compareTo(recordSortKey[b])
            }
            for (k in 0 until resultCount) {
                val ri = boxed[k]
                result.add(
                    buildHit(
                        ri,
                        recTotal[ri],
                        uniqueQs,
                        uniqueQMasks,
                        uniqueQCount,
                        scratch,
                    ),
                )
            }
        }
        return result
    }

    private fun applyRecordBoosts(
        ri: Int,
        recTotal: DoubleArray,
        matchTids: IntArray,
        totalMatches: Int,
    ) {
        val titleIds = titleUniqueIds[ri]
        if (titleIds.isNotEmpty()) {
            var covered = 0
            for (ti in titleIds.indices) {
                val tTid = titleIds[ti]
                for (mi in 0 until totalMatches) {
                    if (matchTids[mi] == tTid) {
                        covered++
                        break
                    }
                }
            }
            recTotal[ri] *= 1 + 0.6 * (covered.toDouble() / titleIds.size)
        }
        if (isPageRecord[ri]) recTotal[ri] *= 1.05
    }

    private fun lowerBoundVocab(q: String): Int {
        var lo = 0
        var hi = vocabSize
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (vocab[mid] < q) lo = mid + 1 else hi = mid
        }
        return lo
    }

    /** ~160 characters of [body] around the first word that matched, with the ranges to highlight. */
    private fun buildHit(
        ri: Int,
        rawScore: Double,
        uniqueQs: Array<String?>,
        uniqueQMasks: LongArray,
        uniqueQCount: Int,
        scratchIn: DistanceScratch?,
        size: Int = 160,
    ): Hit {
        val body = recordBody[ri]
        val roundedScore = (rawScore * 1000).roundToLong() / 1000.0
        if (body.isEmpty()) {
            return Hit(recordPage[ri], recordAnchor[ri], recordHeading[ri], recordPageTitle[ri], roundedScore, "", emptyList())
        }
        var scratch = scratchIn
        var hitCap = 8
        var hitStarts = IntArray(hitCap)
        var hitEnds = IntArray(hitCap)
        var hitCount = 0

        val len = body.length
        var i = 0
        while (i < len) {
            val c = body[i]
            if (!isSnippetWordChar(c)) {
                i++
                continue
            }
            val tokStart = i
            var hasNonAscii = c.code >= 128
            i++
            while (i < len) {
                val ch = body[i]
                if (!isSnippetWordChar(ch)) break
                if (ch.code >= 128) hasNonAscii = true
                i++
            }
            val tokEnd = i
            val matched = if (!hasNonAscii) {
                val tokLen = tokEnd - tokStart
                var stemmedLen = tokLen
                var iesToY = false
                if (tokLen > 3) {
                    when (asciiLower(body[tokStart + tokLen - 1])) {
                        's' -> {
                            val prev = asciiLower(body[tokStart + tokLen - 2])
                            if (tokLen > 4 && prev == 'e' && asciiLower(body[tokStart + tokLen - 3]) == 'i') {
                                stemmedLen = tokLen - 2
                                iesToY = true
                            } else if (prev != 's') {
                                stemmedLen = tokLen - 1
                            }
                        }
                        'g' -> {
                            if (tokLen > 5 &&
                                asciiLower(body[tokStart + tokLen - 2]) == 'n' &&
                                asciiLower(body[tokStart + tokLen - 3]) == 'i'
                            ) {
                                stemmedLen = tokLen - 3
                            }
                        }
                        'd' -> {
                            if (tokLen > 4 && asciiLower(body[tokStart + tokLen - 2]) == 'e') {
                                stemmedLen = tokLen - 2
                            }
                        }
                    }
                }
                if (scratch == null && needsScratchForWord(uniqueQs, uniqueQMasks, uniqueQCount, body, tokStart, stemmedLen, iesToY)) {
                    scratch = DistanceScratch()
                }
                asciiWordMatchesAnyQuery(
                    uniqueQs,
                    uniqueQMasks,
                    uniqueQCount,
                    body,
                    tokStart,
                    stemmedLen,
                    iesToY,
                    scratch,
                )
            } else {
                val w = words(body.substring(tokStart, tokEnd))
                if (w.isEmpty()) {
                    false
                } else {
                    val t = stem(w[0])
                    if (t.isEmpty()) {
                        false
                    } else {
                        var any = false
                        for (ui in 0 until uniqueQCount) {
                            val q = uniqueQs[ui]!!
                            val m = if (q == t) 1.0
                            else if (q.length >= 2 && t.startsWith(q)) 0.75
                            else {
                                val max = if (q.length >= 8) 2 else if (q.length >= 4) 1 else 0
                                if (max > 0) {
                                    val sc = scratch ?: DistanceScratch().also { scratch = it }
                                    if (distanceWithScratch(q, t, max, sc) <= max) 0.5 else 0.0
                                } else 0.0
                            }
                            if (m > 0.0) {
                                any = true
                                break
                            }
                        }
                        any
                    }
                }
            }
            if (matched) {
                if (hitCount == hitCap) {
                    hitCap *= 2
                    hitStarts = hitStarts.copyOf(hitCap)
                    hitEnds = hitEnds.copyOf(hitCap)
                }
                hitStarts[hitCount] = tokStart
                hitEnds[hitCount] = tokEnd
                hitCount++
            }
        }

        val first = if (hitCount > 0) hitStarts[0] else 0
        var start = maxOf(0, first - size / 3)
        if (start > 0) {
            val space = body.indexOf(' ', start)
            if (space in 0 until first) start = space + 1
        }
        var end = min(len, start + size)
        if (end < len) {
            val space = body.lastIndexOf(' ', end)
            if (space > first) end = space
        }
        val pre = if (start > 0) "…" else ""
        val suf = if (end < len) "…" else ""
        val text = if (pre.isEmpty() && suf.isEmpty() && start == 0 && end == len) {
            body
        } else {
            buildString(pre.length + (end - start) + suf.length) {
                append(pre)
                append(body, start, end)
                append(suf)
            }
        }
        val preLen = pre.length
        var markCount = 0
        for (hi in 0 until hitCount) {
            if (hitStarts[hi] >= start && hitEnds[hi] <= end) markCount++
        }
        val marks: List<IntRange> = if (markCount == 0) {
            emptyList()
        } else {
            ArrayList<IntRange>(markCount).apply {
                for (hi in 0 until hitCount) {
                    val a = hitStarts[hi]
                    val b = hitEnds[hi]
                    if (a >= start && b <= end) {
                        add((a - start + preLen) until (b - start + preLen))
                    }
                }
            }
        }
        return Hit(recordPage[ri], recordAnchor[ri], recordHeading[ri], recordPageTitle[ri], roundedScore, text, marks)
    }

    companion object {
        private val FIELD_WEIGHTS = doubleArrayOf(6.0, 4.0, 1.5, 2.0, 1.0)
        private val EMPTY_INT_ARRAY = IntArray(0)
        private val STOP = setOf(
            "a", "an", "the", "to", "of", "in", "on", "at", "and", "or", "is", "it", "its", "how", "do", "does",
            "i", "me", "my", "what", "can", "for", "with", "you", "your", "be", "are", "from", "by", "this", "that", "there", "when",
        )

        private fun isSnippetWordChar(c: Char): Boolean =
            c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c in '\u00C0'..'\u024F'

        private fun isAsciiAlnum(c: Char): Boolean =
            c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9'

        private fun isLowerAsciiAlnum(c: Char): Boolean =
            c in 'a'..'z' || c in '0'..'9'

        private fun asciiLower(c: Char): Char =
            if (c in 'A'..'Z') (c.code + 32).toChar() else c

        private fun computeCharMask(s: String): Long {
            var mask = 0L
            for (i in s.indices) {
                val c = s[i]
                val bit = when (c) {
                    in 'a'..'z' -> c.code - 'a'.code
                    in '0'..'9' -> 26 + (c.code - '0'.code)
                    else -> 36
                }
                mask = mask or (1L shl bit)
            }
            return mask
        }

        private fun computeAsciiWordMask(body: String, tokStart: Int, stemmedLen: Int, iesToY: Boolean): Long {
            var mask = 0L
            val limit = if (iesToY) stemmedLen - 1 else stemmedLen
            for (k in 0 until limit) {
                val c = asciiLower(body[tokStart + k])
                val bit = when (c) {
                    in 'a'..'z' -> c.code - 'a'.code
                    in '0'..'9' -> 26 + (c.code - '0'.code)
                    else -> 36
                }
                mask = mask or (1L shl bit)
            }
            if (iesToY) {
                mask = mask or (1L shl ('y'.code - 'a'.code))
            }
            return mask
        }

        private fun needsScratchForWord(
            uniqueQs: Array<String?>,
            uniqueQMasks: LongArray,
            uniqueQCount: Int,
            body: String,
            tokStart: Int,
            stemmedLen: Int,
            iesToY: Boolean,
        ): Boolean {
            var tMask = -1L
            for (ui in 0 until uniqueQCount) {
                val q = uniqueQs[ui]!!
                val qLen = q.length
                val max = if (qLen >= 8) 2 else if (qLen >= 4) 1 else 0
                if (max > 0 && abs(qLen - stemmedLen) <= max) {
                    if (tMask == -1L) tMask = computeAsciiWordMask(body, tokStart, stemmedLen, iesToY)
                    val qMask = uniqueQMasks[ui]
                    if ((qMask and tMask.inv()).countOneBits() <= max &&
                        (tMask and qMask.inv()).countOneBits() <= max
                    ) {
                        return true
                    }
                }
            }
            return false
        }

        private fun asciiWordMatchesAnyQuery(
            uniqueQs: Array<String?>,
            uniqueQMasks: LongArray,
            uniqueQCount: Int,
            body: String,
            tokStart: Int,
            stemmedLen: Int,
            iesToY: Boolean,
            scratch: DistanceScratch?,
        ): Boolean {
            var tMask = -1L
            for (ui in 0 until uniqueQCount) {
                val q = uniqueQs[ui]!!
                val qLen = q.length
                if (qLen == stemmedLen) {
                    var eq = true
                    for (k in 0 until qLen) {
                        val tc = if (iesToY && k == stemmedLen - 1) 'y' else asciiLower(body[tokStart + k])
                        if (q[k] != tc) { eq = false; break }
                    }
                    if (eq) return true
                } else if (qLen >= 2 && stemmedLen > qLen) {
                    var sw = true
                    for (k in 0 until qLen) {
                        val tc = if (iesToY && k == stemmedLen - 1) 'y' else asciiLower(body[tokStart + k])
                        if (q[k] != tc) { sw = false; break }
                    }
                    if (sw) return true
                }
                val max = if (qLen >= 8) 2 else if (qLen >= 4) 1 else 0
                if (max > 0 && abs(qLen - stemmedLen) <= max) {
                    if (tMask == -1L) {
                        tMask = computeAsciiWordMask(body, tokStart, stemmedLen, iesToY)
                    }
                    val qMask = uniqueQMasks[ui]
                    if ((qMask and tMask.inv()).countOneBits() <= max &&
                        (tMask and qMask.inv()).countOneBits() <= max
                    ) {
                        val sc = scratch!!
                        sc.ensure(stemmedLen + 1)
                        sc.ensureWord(stemmedLen)
                        val w = sc.wordBuf!!
                        for (k in 0 until stemmedLen) {
                            w[k] = if (iesToY && k == stemmedLen - 1) 'y' else asciiLower(body[tokStart + k])
                        }
                        if (distanceRowsChars(q, w, stemmedLen, max, sc.row0!!, sc.row1!!, sc.row2!!) <= max) {
                            return true
                        }
                    }
                }
            }
            return false
        }

        private inline fun scanWords(text: String, onWord: (String) -> Unit) {
            val len = text.length
            var hasNonAscii = false
            for (i in 0 until len) {
                if (text[i].code >= 128) {
                    hasNonAscii = true
                    break
                }
            }
            if (!hasNonAscii) {
                var i = 0
                var lowerBuf: CharArray? = null
                while (i < len) {
                    val c = text[i]
                    if (!isAsciiAlnum(c)) {
                        i++
                        continue
                    }
                    val start = i
                    var hasUpper = c in 'A'..'Z'
                    i++
                    while (i < len) {
                        val ch = text[i]
                        if (!isAsciiAlnum(ch)) break
                        if (ch in 'A'..'Z') hasUpper = true
                        i++
                    }
                    val word = if (!hasUpper) {
                        text.substring(start, i)
                    } else {
                        val wLen = i - start
                        var buf = lowerBuf
                        if (buf == null || buf.size < wLen) {
                            buf = CharArray(maxOf(32, wLen))
                            lowerBuf = buf
                        }
                        for (k in 0 until wLen) {
                            buf[k] = asciiLower(text[start + k])
                        }
                        buf.concatToString(0, wLen)
                    }
                    onWord(word)
                }
            } else {
                val norm = stripAccents(text).lowercase()
                val nLen = norm.length
                var i = 0
                while (i < nLen) {
                    if (!isLowerAsciiAlnum(norm[i])) {
                        i++
                        continue
                    }
                    val start = i
                    i++
                    while (i < nLen && isLowerAsciiAlnum(norm[i])) i++
                    onWord(norm.substring(start, i))
                }
            }
        }

        private inline fun forEachTerm(text: String, onTerm: (String) -> Unit) {
            scanWords(text) { w ->
                if (w.length > 5 || w !in STOP) {
                    onTerm(stem(w))
                }
            }
        }

        /** Lowercase words without accents ("Poké Ball" -> [poke, ball]). */
        fun words(text: String): List<String> {
            val out = ArrayList<String>(8)
            scanWords(text) { out.add(it) }
            return out
        }

        /** A light English stemmer: plurals, -ing, -ed. */
        fun stem(w: String): String {
            val len = w.length
            if (len <= 3) return w
            return when (w[len - 1]) {
                's' -> {
                    val prev = w[len - 2]
                    if (len > 4 && prev == 'e' && w[len - 3] == 'i') w.substring(0, len - 3) + "y"
                    else if (prev != 's') w.substring(0, len - 1)
                    else w
                }
                'g' -> if (len > 5 && w[len - 2] == 'n' && w[len - 3] == 'i') w.substring(0, len - 3) else w
                'd' -> if (len > 4 && w[len - 2] == 'e') w.substring(0, len - 2) else w
                else -> w
            }
        }

        fun terms(text: String): List<String> {
            val out = ArrayList<String>(8)
            forEachTerm(text) { out.add(it) }
            return out
        }

        private fun distanceRows(a: String, b: String, max: Int, row0: IntArray, row1: IntArray, row2: IntArray): Int {
            val bLen = b.length
            var prev2 = row0
            var prev = row1
            var curr = row2
            for (j in 0..bLen) prev[j] = j
            for (i in 1..a.length) {
                curr[0] = i
                var rowMin = Int.MAX_VALUE
                val ai1 = a[i - 1]
                val ai2 = if (i > 1) a[i - 2] else '\u0000'
                for (j in 1..bLen) {
                    val bj1 = b[j - 1]
                    val cost = if (ai1 == bj1) 0 else 1
                    var v = minOf(prev[j] + 1, curr[j - 1] + 1, prev[j - 1] + cost)
                    if (i > 1 && j > 1 && ai1 == b[j - 2] && ai2 == bj1) v = min(v, prev2[j - 2] + 1)
                    curr[j] = v
                    if (v < rowMin) rowMin = v
                }
                if (rowMin > max) return max + 1
                val tmp = prev2
                prev2 = prev
                prev = curr
                curr = tmp
            }
            return prev[bLen]
        }

        private fun distanceRowsChars(
            a: String,
            b: CharArray,
            bLen: Int,
            max: Int,
            row0: IntArray,
            row1: IntArray,
            row2: IntArray,
        ): Int {
            var prev2 = row0
            var prev = row1
            var curr = row2
            for (j in 0..bLen) prev[j] = j
            for (i in 1..a.length) {
                curr[0] = i
                var rowMin = Int.MAX_VALUE
                val ai1 = a[i - 1]
                val ai2 = if (i > 1) a[i - 2] else '\u0000'
                for (j in 1..bLen) {
                    val bj1 = b[j - 1]
                    val cost = if (ai1 == bj1) 0 else 1
                    var v = minOf(prev[j] + 1, curr[j - 1] + 1, prev[j - 1] + cost)
                    if (i > 1 && j > 1 && ai1 == b[j - 2] && ai2 == bj1) v = min(v, prev2[j - 2] + 1)
                    curr[j] = v
                    if (v < rowMin) rowMin = v
                }
                if (rowMin > max) return max + 1
                val tmp = prev2
                prev2 = prev
                prev = curr
                curr = tmp
            }
            return prev[bLen]
        }

        private fun distanceWithScratch(a: String, b: String, max: Int, scratch: DistanceScratch): Int {
            if (abs(a.length - b.length) > max) return max + 1
            scratch.ensure(b.length + 1)
            return distanceRows(a, b, max, scratch.row0!!, scratch.row1!!, scratch.row2!!)
        }

        /** Edit distance with transpositions, giving up past [max]. */
        fun distance(a: String, b: String, max: Int): Int {
            if (abs(a.length - b.length) > max) return max + 1
            val n = b.length + 1
            return distanceRows(a, b, max, IntArray(n), IntArray(n), IntArray(n))
        }
    }
}
