package app.zhuiju.nativeapp.data

import app.zhuiju.nativeapp.domain.MediaItem
import app.zhuiju.nativeapp.domain.MediaKind
import app.zhuiju.nativeapp.domain.tmdbMediaKey
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.SSLException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

internal data class DoubanSubject(
    val id: String,
    val title: String,
    val year: Int?,
)

internal data class DoubanDetail(
    val title: String? = null,
    val originalTitle: String? = null,
    val aliases: List<String> = emptyList(),
    val year: Int? = null,
    val directors: Set<String> = emptySet(),
    val actors: Set<String> = emptySet(),
)

internal data class TmdbMatchCandidate(
    val item: MediaItem,
    val aliases: List<String> = emptyList(),
    val directors: Set<String> = emptySet(),
    val actors: Set<String> = emptySet(),
) {
    val titles: List<String>
        get() = listOf(item.title, item.originalTitle) + aliases
}

internal data class TitleMatchScore(val score: Int, val seriesRootMatch: Boolean = false)

internal data class ScoredTmdbCandidate(
    val candidate: TmdbMatchCandidate,
    val score: Int,
    val seriesRootMatch: Boolean = false,
    val baseScore: Int = score,
)

internal fun normalizeRankingTitle(title: String): String = Normalizer.normalize(title, Normalizer.Form.NFKC)
    .lowercase(Locale.ROOT)
    .filter { it.isLetterOrDigit() }

private val tvSeasonSuffix = Regex(
    "(?i)\\s*(?:[（(\\[【]\\s*)?(?:[-—_·:：.／/]\\s*)?(?:(?:season|series)\\s*\\d{1,2}|s\\s*\\d{1,2}|シーズン\\s*\\d+|시즌\\s*\\d+|第?\\s*[0-9一二三四五六七八九十两〇零]+\\s*[季期部])\\s*[）)\\]】]?\\s*[-—_·:：.／/\\s]*$",
)

internal fun hasTvSeason(title: String): Boolean = tvSeasonSuffix.containsMatchIn(title)

internal fun stripTvSeason(title: String): String = tvSeasonSuffix.replace(title, "")
    .trim()
    .trimEnd { it.isWhitespace() || it in SEASON_TRAILING_SEPARATORS }

private const val SEASON_TRAILING_SEPARATORS = "-—_·:：.／/"

internal fun scoreRankingTitles(source: String, candidate: String, kind: MediaKind): TitleMatchScore =
    scoreRankingTitleSets(listOf(source), listOf(candidate), kind)

internal fun scoreRankingTitleSets(
    sourceTitles: List<String>,
    candidateTitles: List<String>,
    kind: MediaKind,
): TitleMatchScore {
    val sourceKeys = rankingTitleKeys(sourceTitles, kind)
    val candidateKeys = candidateTitles.map(::normalizeRankingTitle).filter(String::isNotEmpty).distinct()
    if (sourceKeys.isEmpty() || candidateKeys.isEmpty()) return TitleMatchScore(0)

    val sourceRootKeys = sourceTitles.mapNotNull { title ->
        normalizeRankingTitle(if (kind == MediaKind.SHOW) stripTvSeason(title) else title).takeIf(String::isNotEmpty)
    }.toSet()
    val sourceHasSeason = kind == MediaKind.SHOW && sourceTitles.any(::hasTvSeason)
    val candidateHasSeason = kind == MediaKind.SHOW && candidateTitles.any(::hasTvSeason)
    var best = TitleMatchScore(0)

    for (sourceKey in sourceKeys) {
        for (candidateKey in candidateKeys) {
            if (sourceKey == candidateKey) {
                val isRootMatch = kind == MediaKind.SHOW && sourceKey in sourceRootKeys
                val score = if (isRootMatch) {
                    if (sourceHasSeason && candidateHasSeason) 99 else 96
                } else {
                    100
                }
                if (score > best.score || (score == best.score && isRootMatch && !best.seriesRootMatch)) {
                    best = TitleMatchScore(score, seriesRootMatch = isRootMatch)
                }
                continue
            }
            val shorter = minOf(sourceKey.length, candidateKey.length)
            val ratio = sequenceMatcherRatio(sourceKey, candidateKey)
            val score = when {
                shorter >= 5 && (sourceKey.contains(candidateKey) || candidateKey.contains(sourceKey)) -> 90
                ratio >= .985 -> 96
                ratio >= .96 -> 92
                ratio >= .91 -> 87
                else -> 0
            }
            if (score > best.score) best = TitleMatchScore(score)
        }
    }
    return best
}

private fun rankingTitleKeys(titles: List<String>, kind: MediaKind): List<String> = titles.flatMap { title ->
    val full = normalizeRankingTitle(title)
    if (full.isEmpty()) return@flatMap emptyList()
    if (kind == MediaKind.MOVIE) listOf(full)
    else listOf(full, normalizeRankingTitle(stripTvSeason(title)))
}.filter(String::isNotEmpty).distinct()

internal fun applyRankingYear(
    titleScore: TitleMatchScore,
    sourceYear: Int?,
    candidateYear: Int?,
    strongMatch: Boolean = false,
): Int? {
    if (sourceYear == null || candidateYear == null) return titleScore.score
    val difference = kotlin.math.abs(sourceYear - candidateYear)
    if (difference == 0) return titleScore.score + 5
    if (titleScore.seriesRootMatch || strongMatch) return titleScore.score
    if (difference > 1) return null
    return titleScore.score - 7
}

internal fun scoreCandidates(
    sourceTitles: List<String>,
    sourceYear: Int?,
    kind: MediaKind,
    candidates: List<TmdbMatchCandidate>,
): List<ScoredTmdbCandidate> = candidates.mapNotNull { candidate ->
    val titleScore = scoreRankingTitleSets(sourceTitles, candidate.titles, kind)
    val adjusted = if (titleScore.score == 0) 0 else
        applyRankingYear(titleScore, sourceYear, candidate.item.firstAirDate?.take(4)?.toIntOrNull()) ?: 0
    ScoredTmdbCandidate(candidate, adjusted, titleScore.seriesRootMatch, titleScore.score)
}.sortedByDescending { it.score }

internal fun chooseRankingCandidate(scored: List<ScoredTmdbCandidate>): TmdbMatchCandidate? =
    scored.maxByOrNull { it.score }?.takeIf { it.score >= 96 }?.candidate

internal fun rankingQueryTitles(sourceTitles: List<String>, kind: MediaKind): List<String> {
    val result = LinkedHashMap<String, String>()
    for (title in sourceTitles) {
        val options = if (kind == MediaKind.SHOW) listOf(title, stripTvSeason(title)) else listOf(title)
        for (option in options) {
            val key = normalizeRankingTitle(option)
            if (key.isNotEmpty()) result.putIfAbsent(key, option.trim())
            if (result.size >= 5) return result.values.toList()
        }
    }
    return result.values.toList()
}

internal fun rankingSourceTitles(
    itemTitle: String,
    detailTitle: String?,
    originalTitle: String?,
    aliases: List<String>,
): List<String> {
    val result = LinkedHashMap<String, String>()
    for (title in listOf(itemTitle, detailTitle.orEmpty(), originalTitle.orEmpty()) + aliases) {
        val key = normalizeRankingTitle(title)
        if (key.isNotEmpty()) result.putIfAbsent(key, title.trim())
    }
    return result.values.toList()
}

private fun sequenceMatcherRatio(left: String, right: String): Double {
    if (left.isEmpty() && right.isEmpty()) return 1.0
    val ranges = ArrayDeque<MatchRange>()
    ranges.add(MatchRange(0, left.length, 0, right.length))
    var matched = 0
    while (ranges.isNotEmpty()) {
        val range = ranges.removeLast()
        var bestLength = 0
        var bestLeft = range.leftStart
        var bestRight = range.rightStart
        var previousDiagonal = 0
        val lengths = IntArray(range.rightEnd - range.rightStart + 1)
        for (leftIndex in range.leftStart until range.leftEnd) {
            previousDiagonal = 0
            for (rightIndex in range.rightStart until range.rightEnd) {
                val slot = rightIndex - range.rightStart + 1
                val old = lengths[slot]
                lengths[slot] = if (left[leftIndex] == right[rightIndex]) previousDiagonal + 1 else 0
                previousDiagonal = old
                if (lengths[slot] > bestLength) {
                    bestLength = lengths[slot]
                    bestLeft = leftIndex - bestLength + 1
                    bestRight = rightIndex - bestLength + 1
                }
            }
        }
        if (bestLength == 0) continue
        matched += bestLength
        ranges.add(MatchRange(bestLeft + bestLength, range.leftEnd, bestRight + bestLength, range.rightEnd))
        ranges.add(MatchRange(range.leftStart, bestLeft, range.rightStart, bestRight))
    }
    return 2.0 * matched / (left.length + right.length)
}

private data class MatchRange(val leftStart: Int, val leftEnd: Int, val rightStart: Int, val rightEnd: Int)

internal data class DoubanRankingResult(val items: List<MediaItem>, val complete: Boolean)

class DoubanRankingRepository(
    private val filesDir: File,
    private val tmdb: TmdbRepository = TmdbRepository(),
    private val nowMillis: () -> Long = { System.currentTimeMillis() },
    private val retryDelayMillis: suspend (Long) -> Unit = { delay(it) },
) {
    private val cacheFile = File(filesDir, "douban-ranking-cache.json")
    private val rankingListCacheFile = File(filesDir, "douban-ranking-lists-cache.json")
    private val cacheLock = Any()
    private val cache = readCache()
    private val rankingListCache = readRankingListCache()

    internal suspend fun load(collectionId: String, kind: MediaKind, forceRefresh: Boolean): DoubanRankingResult =
        withContext(Dispatchers.Default) {
            load(collectionId, kind, ::fetchSubjects, forceRefresh, ::fetchDetail)
        }

    internal suspend fun load(
        collectionId: String,
        kind: MediaKind,
        subjectLoader: suspend (String) -> List<DoubanSubject>,
        forceRefresh: Boolean = false,
        detailLoader: suspend (String, MediaKind) -> DoubanDetail,
    ): DoubanRankingResult {
        if (!forceRefresh) cachedRankingList(collectionId)?.let { return DoubanRankingResult(it, complete = true) }
        val subjects = subjectLoader(collectionId)
        val result = loadSubjectsWithStatus(subjects, kind, detailLoader)
        if (result.complete) saveRankingList(collectionId, result.items)
        return result
    }

    internal suspend fun loadSubjects(
        subjects: List<DoubanSubject>,
        kind: MediaKind,
        detailLoader: suspend (String, MediaKind) -> DoubanDetail = ::fetchDetail,
    ): List<MediaItem> = loadSubjectsWithStatus(subjects, kind, detailLoader).items

    private suspend fun loadSubjectsWithStatus(
        subjects: List<DoubanSubject>,
        kind: MediaKind,
        detailLoader: suspend (String, MediaKind) -> DoubanDetail,
    ): DoubanRankingResult = coroutineScope {
        val subjectSemaphore = Semaphore(RANKING_MATCH_CONCURRENCY)
        val results = subjects.map { subject ->
            async {
                subjectSemaphore.withPermit {
                    val cached = cached(subject.id)
                    if (cached.found) {
                        SubjectLoadResult(succeeded = true, item = cached.item)
                    } else {
                        val outcome = try {
                            match(subject, kind, detailLoader, MatchContext())
                        } catch (cancellation: CancellationException) {
                            throw cancellation
                        } catch (error: Exception) {
                            MatchOutcome(item = null, conclusive = false, failure = error)
                        }
                        if (outcome.conclusive) {
                            saveCache(subject.id, outcome.item)
                            SubjectLoadResult(succeeded = true, item = outcome.item)
                        } else {
                            SubjectLoadResult(succeeded = false, item = null, failure = outcome.failure)
                        }
                    }
                }
            }
        }.awaitAll()

        if (subjects.isNotEmpty() && results.none { it.succeeded }) {
            throw results.mapNotNull { it.failure }.lastOrNull()
                ?: IOException("Douban ranking subjects could not be matched")
        }
        DoubanRankingResult(
            items = results.mapNotNull { it.item }.distinctBy { it.key },
            complete = results.all { it.succeeded },
        )
    }

    private suspend fun match(
        subject: DoubanSubject,
        kind: MediaKind,
        detailLoader: suspend (String, MediaKind) -> DoubanDetail,
        context: MatchContext,
    ): MatchOutcome {
        val (detail, detailFailure) = try {
            detailLoader(subject.id, kind) to null
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            DoubanDetail() to error
        }
        val sourceTitles = rankingSourceTitles(subject.title, detail.title, detail.originalTitle, detail.aliases)
        val sourceYear = detail.year ?: subject.year
        val queryTitles = rankingQueryTitles(sourceTitles, kind)
        var candidates = searchCandidates(queryTitles, kind, context)
        val creditsCache = ConcurrentHashMap<String, TmdbMatchCandidate>()
        var scored = scoreCandidatesWithCredits(
            sourceTitles,
            sourceYear,
            kind,
            candidates,
            detail.directors + detail.actors,
            creditsCache,
            context,
        )
        chooseRankingCandidate(scored)?.let { return MatchOutcome(it.item, conclusive = true) }

        val rescueCandidateKeys = scored.sortedByDescending { it.score }
            .take(6).map { it.candidate.item.key }
        val rescueCandidates = rescueCandidateKeys.mapNotNull { candidateKey ->
            candidates.firstOrNull { it.item.key == candidateKey }?.let { candidateKey to it }
        }
        val alternativeResults = coroutineScope {
            rescueCandidates.map { (candidateKey, candidate) ->
                async {
                    val result = try {
                        retryTmdb { tmdb.fetchAlternativeTitles(candidate) } to null
                    } catch (cancellation: CancellationException) {
                        throw cancellation
                    } catch (error: IOException) {
                        candidate to error
                    }
                    listOf(candidateKey, candidate, result.first, result.second)
                }
            }.awaitAll()
        }
        for (entry in alternativeResults) {
            val candidateKey = entry[0] as String
            val candidate = entry[1] as TmdbMatchCandidate
            val withAlternatives = entry[2] as TmdbMatchCandidate
            val failure = entry[3] as IOException?
            val candidateIndex = candidates.indexOfFirst { it.item.key == candidateKey }
            if (candidateIndex < 0) continue
            failure?.let { context.lastTmdbFailure = it }
            if (withAlternatives.aliases == candidate.aliases) continue
            val trialCandidates = candidates.toMutableList().apply { set(candidateIndex, withAlternatives) }
            val trialScored = scoreCandidatesWithCredits(
                sourceTitles,
                sourceYear,
                kind,
                trialCandidates,
                detail.directors + detail.actors,
                creditsCache,
                context,
            )
            val oldScore = scored.firstOrNull { it.candidate.item.key == candidateKey }
            val newScore = trialScored.firstOrNull { it.candidate.item.key == candidateKey }
            if (newScore != null && oldScore != null &&
                (newScore.score > oldScore.score ||
                    (newScore.score == oldScore.score && newScore.baseScore > oldScore.baseScore))
            ) {
                candidates = trialCandidates
                scored = trialScored
            }
            chooseRankingCandidate(scored)?.let { return MatchOutcome(it.item, conclusive = true) }
        }
        val failure = context.lastTmdbFailure ?: detailFailure
        return MatchOutcome(
            item = null,
            conclusive = failure == null,
            failure = failure,
        )
    }

    private suspend fun searchCandidates(
        titles: List<String>,
        kind: MediaKind,
        context: MatchContext,
    ): List<TmdbMatchCandidate> = coroutineScope {
        val searchResults = titles.distinct().flatMap { title ->
            TMDB_SEARCH_LANGUAGES.map { language ->
                async {
                    try {
                        retryTmdb {
                            if (kind == MediaKind.MOVIE) {
                                tmdb.searchMovies(title, language)
                            } else {
                                tmdb.searchTv(title, language)
                            }
                        }
                    } catch (cancellation: CancellationException) {
                        throw cancellation
                    } catch (error: IOException) {
                        context.lastTmdbFailure = error
                        emptyList()
                    }
                }
            }
        }.awaitAll()
        val result = LinkedHashMap<String, TmdbMatchCandidate>()
        for (matches in searchResults) {
            for (candidate in matches) {
                val existing = result[candidate.item.key]
                if (existing == null) {
                    result[candidate.item.key] = candidate
                } else {
                    result[candidate.item.key] = existing.copy(
                        aliases = (existing.aliases + candidate.item.title + candidate.item.originalTitle + candidate.aliases)
                            .filter(String::isNotBlank).distinct(),
                    )
                }
            }
        }
        result.values.toList()
    }

    private suspend fun scoreCandidatesWithCredits(
        sourceTitles: List<String>,
        sourceYear: Int?,
        kind: MediaKind,
        candidates: List<TmdbMatchCandidate>,
        sourceCredits: Set<String>,
        creditsCache: MutableMap<String, TmdbMatchCandidate>,
        context: MatchContext,
    ): List<ScoredTmdbCandidate> = coroutineScope {
        val normalizedSourceCredits = sourceCredits.map(::normalizeRankingTitle).filter(String::isNotEmpty).toSet()
        val results = candidates.map { candidate ->
            async {
                val titleScore = scoreRankingTitleSets(sourceTitles, candidate.titles, kind)
                val candidateYear = candidate.item.firstAirDate?.take(4)?.toIntOrNull()
                val yearsDiffer = sourceYear != null && candidateYear != null && sourceYear != candidateYear
                var failure: IOException? = null
                val strongMatch = if (
                    kind == MediaKind.MOVIE && titleScore.score >= 100 && yearsDiffer && normalizedSourceCredits.isNotEmpty()
                ) {
                    val withCredits = creditsCache[candidate.item.key] ?: try {
                        retryTmdb { tmdb.fetchCredits(candidate) }.also { creditsCache[candidate.item.key] = it }
                    } catch (cancellation: CancellationException) {
                        throw cancellation
                    } catch (error: IOException) {
                        failure = error
                        candidate.also { creditsCache[candidate.item.key] = it }
                    }
                    val candidateCredits = (withCredits.directors + withCredits.actors)
                        .map(::normalizeRankingTitle).filter(String::isNotEmpty).toSet()
                    normalizedSourceCredits.any(candidateCredits::contains)
                } else {
                    false
                }
                val adjusted = if (titleScore.score == 0) 0 else
                    applyRankingYear(titleScore, sourceYear, candidateYear, strongMatch) ?: 0
                ScoredCandidateResult(
                    ScoredTmdbCandidate(candidate, adjusted, titleScore.seriesRootMatch, titleScore.score),
                    failure,
                )
            }
        }.awaitAll()
        results.mapNotNull { it.failure }.forEach { context.lastTmdbFailure = it }
        results.map { it.result }.sortedByDescending { it.score }
    }

    private suspend fun <T> retryTmdb(block: suspend () -> T): T {
        var lastError: IOException? = null
        for (attempt in 0..3) {
            try {
                return block()
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: IOException) {
                lastError = error
            }
            if (attempt < 3) {
                val retryAfterMillis = (lastError as? TmdbRateLimitException)?.retryAfterMillis ?: 0L
                retryDelayMillis(maxOf(1_000L shl attempt, retryAfterMillis))
            }
        }
        throw lastError ?: IOException("TMDB ranking request failed")
    }

    private suspend fun fetchSubjects(collectionId: String): List<DoubanSubject> {
        val subjects = mutableListOf<DoubanSubject>()
        for (start in listOf(0, 50)) {
            if (start > 0) delay(1_500)
            val page = fetchPage(collectionId, start)
            subjects += page
            if (page.size < 50 || subjects.size >= 100) break
        }
        return subjects.take(100)
    }

    private suspend fun fetchPage(collectionId: String, start: Int): List<DoubanSubject> {
        return retryDouban {
            doubanRequestSemaphore.withPermit {
                withContext(Dispatchers.IO) {
                    val url = URL("https://m.douban.com/rexxar/api/v2/subject_collection/$collectionId/items?start=$start&count=50")
                    val connection = (url.openConnection() as HttpURLConnection).apply {
                        requestMethod = "GET"
                        connectTimeout = 12_000
                        readTimeout = 20_000
                        setRequestProperty("Accept", "application/json")
                        setRequestProperty("User-Agent", DOUBAN_USER_AGENT)
                        setRequestProperty("Referer", "https://m.douban.com/")
                    }
                    try {
                        val status = connection.responseCode
                        val stream = if (status in 200..299) connection.inputStream else connection.errorStream
                        val body = stream?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText() }.orEmpty()
                        if (status !in 200..299) throw IOException("Douban 请求失败 ($status)")
                        val json = JSONObject(body)
                        val rows = json.optJSONArray("subject_collection_items") ?: json.optJSONArray("items")
                            ?: throw IOException("豆瓣返回了无效的榜单响应")
                        rows.jsonObjects().mapNotNull { it.toDoubanSubject() }
                    } finally {
                        connection.disconnect()
                    }
                }
            }
        }
    }

    private suspend fun fetchDetail(id: String, kind: MediaKind): DoubanDetail = retryDouban {
        doubanRequestSemaphore.withPermit {
            withContext(Dispatchers.IO) {
                val type = if (kind == MediaKind.MOVIE) "movie" else "tv"
                val url = URL("https://m.douban.com/rexxar/api/v2/$type/${encode(id)}")
                val connection = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 12_000
                    readTimeout = 20_000
                    setRequestProperty("Accept", "application/json")
                    setRequestProperty("User-Agent", DOUBAN_USER_AGENT)
                    setRequestProperty("Referer", "https://m.douban.com/")
                }
                try {
                    val status = connection.responseCode
                    if (status !in 200..299) throw IOException("Douban 详情请求失败 ($status)")
                    val body = connection.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
                    val raw = JSONObject(body)
                    DoubanDetail(
                        title = raw.optString("title").takeIf { it.isNotBlank() && it != "null" },
                        originalTitle = raw.optString("original_title").takeIf { it.isNotBlank() && it != "null" },
                        aliases = raw.optJSONArray("aka").stringValues(),
                        year = rankingYear(raw.opt("year")?.toString(), raw.optString("release_date")),
                        directors = raw.optJSONArray("directors").nameValues(),
                        actors = raw.optJSONArray("actors").nameValues(),
                    )
                } finally {
                    connection.disconnect()
                }
            }
        }
    }

    private suspend fun <T> retryDouban(block: suspend () -> T): T {
        var lastError: IOException? = null
        for (attempt in 0..3) {
            try {
                return block()
            } catch (error: SSLException) {
                lastError = error
            } catch (error: IOException) {
                lastError = error
            }
            if (attempt < 3) delay((attempt + 1) * 2_000L)
        }
        throw lastError ?: IOException("Douban 请求失败")
    }

    private fun JSONObject.toDoubanSubject(): DoubanSubject? {
        val id = opt("id")?.toString()?.takeIf { it.isNotBlank() && it != "null" } ?: return null
        val title = optString("title").takeIf(String::isNotBlank) ?: return null
        val year = rankingYear(opt("year")?.toString(), optString("release_date"))
        return DoubanSubject(id, title, year)
    }

    private suspend fun cached(id: String): CachedItem = withContext(Dispatchers.IO) {
        synchronized(cacheLock) {
            val entry = cache[id] ?: return@synchronized CachedItem(false, null)
            if (nowMillis() - entry.savedAt > CACHE_TTL_MILLIS) {
                cache.remove(id)
                writeCache()
                CachedItem(false, null)
            } else {
                CachedItem(true, entry.item)
            }
        }
    }

    private suspend fun saveCache(id: String, item: MediaItem?) = withContext(Dispatchers.IO) {
        synchronized(cacheLock) {
            cache[id] = CacheEntry(nowMillis(), item)
            writeCache()
        }
    }

    internal suspend fun cachedRankingList(collectionId: String): List<MediaItem>? = withContext(Dispatchers.IO) {
        synchronized(cacheLock) {
            val entry = rankingListCache[collectionId] ?: return@synchronized null
            entry.items.takeIf { nowMillis() - entry.savedAt < RANKING_LIST_CACHE_TTL_MILLIS }
        }
    }

    private suspend fun saveRankingList(collectionId: String, items: List<MediaItem>) = withContext(Dispatchers.IO) {
        synchronized(cacheLock) {
            rankingListCache[collectionId] = RankingListCacheEntry(nowMillis(), items)
            writeRankingListCache()
        }
    }

    private fun readRankingListCache(): MutableMap<String, RankingListCacheEntry> = runCatching {
        if (!rankingListCacheFile.isFile) return@runCatching mutableMapOf<String, RankingListCacheEntry>()
        val collections = JSONObject(rankingListCacheFile.readText()).optJSONObject("collections")
            ?: return@runCatching mutableMapOf<String, RankingListCacheEntry>()
        val itemListType = object : TypeToken<List<MediaItem>>() {}.type
        buildMap<String, RankingListCacheEntry> {
            val keys = collections.keys()
            while (keys.hasNext()) {
                val collectionId = keys.next()
                val raw = collections.optJSONObject(collectionId) ?: continue
                val savedAt = raw.optLong("savedAt", 0L)
                if (savedAt <= 0L || nowMillis() - savedAt >= RANKING_LIST_CACHE_TTL_MILLIS) continue
                val items = rankingListGson.fromJson<List<MediaItem>>(raw.optString("items"), itemListType) ?: continue
                put(collectionId, RankingListCacheEntry(savedAt, items))
            }
        }.toMutableMap()
    }.getOrDefault(mutableMapOf())

    private fun writeRankingListCache() {
        runCatching {
            rankingListCacheFile.parentFile?.mkdirs()
            val collections = JSONObject()
            rankingListCache.forEach { (collectionId, entry) ->
                collections.put(
                    collectionId,
                    JSONObject()
                        .put("savedAt", entry.savedAt)
                        .put("items", rankingListGson.toJson(entry.items)),
                )
            }
            val temporary = File(rankingListCacheFile.parentFile, "${rankingListCacheFile.name}.tmp")
            temporary.writeText(JSONObject().put("collections", collections).toString())
            if (!temporary.renameTo(rankingListCacheFile)) {
                rankingListCacheFile.writeText(temporary.readText())
                temporary.delete()
            }
        }
    }

    private fun readCache(): MutableMap<String, CacheEntry> = runCatching {
        if (!cacheFile.isFile) return@runCatching mutableMapOf<String, CacheEntry>()
        val entries = JSONObject(cacheFile.readText()).optJSONObject("entries")
            ?: return@runCatching mutableMapOf<String, CacheEntry>()
        buildMap<String, CacheEntry> {
            val keys = entries.keys()
            while (keys.hasNext()) {
                val id = keys.next()
                val raw = entries.optJSONObject(id) ?: continue
                val savedAt = raw.optLong("savedAt", 0L)
                if (savedAt <= 0L || nowMillis() - savedAt > CACHE_TTL_MILLIS) continue
                val media = raw.optJSONObject("item")?.toMediaItem()
                put(id, CacheEntry(savedAt, media))
            }
        }.toMutableMap()
    }.getOrDefault(mutableMapOf())

    private fun writeCache() {
        runCatching {
            cacheFile.parentFile?.mkdirs()
            val entries = JSONObject()
            cache.forEach { (id, entry) ->
                entries.put(id, JSONObject().put("savedAt", entry.savedAt).put("item", entry.item?.toCacheJson() ?: JSONObject.NULL))
            }
            val temporary = File(cacheFile.parentFile, "${cacheFile.name}.tmp")
            temporary.writeText(JSONObject().put("entries", entries).toString())
            if (!temporary.renameTo(cacheFile)) {
                cacheFile.writeText(temporary.readText())
                temporary.delete()
            }
        }
    }

    private fun MediaItem.toCacheJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("kind", kind.name)
        .put("title", title)
        .put("originalTitle", originalTitle)
        .put("posterUrl", posterUrl ?: JSONObject.NULL)
        .put("rating", rating ?: JSONObject.NULL)
        .put("firstAirDate", firstAirDate ?: JSONObject.NULL)
        .put("summary", summary)
        .put("genres", JSONArray(genres))

    private fun JSONObject.toMediaItem(): MediaItem? {
        val id = optInt("id", 0)
        val kind = runCatching { MediaKind.valueOf(optString("kind")) }.getOrNull() ?: return null
        if (id <= 0) return null
        return MediaItem(
            key = tmdbMediaKey(id, kind),
            id = id,
            kind = kind,
            title = optString("title"),
            originalTitle = optString("originalTitle"),
            posterUrl = optNullableString("posterUrl"),
            rating = if (isNull("rating")) null else optDouble("rating"),
            firstAirDate = optNullableString("firstAirDate"),
            summary = optString("summary"),
            genres = optJSONArray("genres").stringValues(),
        )
    }

    private fun JSONObject.optNullableString(name: String): String? =
        if (!has(name) || isNull(name)) null else optString(name).takeIf(String::isNotBlank)

    private data class CacheEntry(val savedAt: Long, val item: MediaItem?)
    private data class RankingListCacheEntry(val savedAt: Long, val items: List<MediaItem>)
    private data class CachedItem(val found: Boolean, val item: MediaItem?)
    private data class ScoredCandidateResult(val result: ScoredTmdbCandidate, val failure: IOException?)
    private data class SubjectLoadResult(val succeeded: Boolean, val item: MediaItem?, val failure: Exception? = null)
    private data class MatchOutcome(
        val item: MediaItem?,
        val conclusive: Boolean,
        val failure: Exception? = null,
    )

    private class MatchContext {
        @Volatile
        var lastTmdbFailure: IOException? = null
    }

    private fun encode(value: String): String = URLEncoder.encode(value, StandardCharsets.UTF_8.name())

    private companion object {
        const val CACHE_TTL_MILLIS = 7L * 24 * 60 * 60 * 1_000
        const val RANKING_LIST_CACHE_TTL_MILLIS = 60L * 60 * 1_000
        const val RANKING_MATCH_CONCURRENCY = 6
        const val DOUBAN_REQUEST_CONCURRENCY = 6
        val doubanRequestSemaphore = Semaphore(DOUBAN_REQUEST_CONCURRENCY)
        val rankingListGson = Gson()
        val TMDB_SEARCH_LANGUAGES = listOf("zh-CN", "en-US")
        const val DOUBAN_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Safari/537.36"
    }
}

private fun rankingYear(year: String?, releaseDate: String?): Int? =
    listOfNotNull(year, releaseDate).firstNotNullOfOrNull { Regex("\\d{4}").find(it)?.value?.toIntOrNull() }

private fun JSONArray?.jsonObjects(): List<JSONObject> = if (this == null) emptyList() else
    (0 until length()).mapNotNull { optJSONObject(it) }

private fun JSONArray?.stringValues(): List<String> = if (this == null) emptyList() else
    (0 until length()).mapNotNull { index -> optString(index).takeIf { it.isNotBlank() && it != "null" } }

private fun JSONArray?.nameValues(): Set<String> = if (this == null) emptySet() else
    (0 until length()).mapNotNull { index ->
        when (val value = opt(index)) {
            is JSONObject -> value.optString("name").takeIf(String::isNotBlank)
            is String -> value.takeIf(String::isNotBlank)
            else -> null
        }
    }.toSet()
