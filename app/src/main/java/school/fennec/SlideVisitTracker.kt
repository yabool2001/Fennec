package school.fennec

import android.content.Context
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit

const val LAST_VISIT_END_TIME_KEY = "last_visit_end_time"

/**
 * Zwraca aktualny lub podany znacznik czasu w formacie ISO-8601 UTC (np. "2026-12-12T11:27:50.123Z"),
 * całkowicie niezależny od lokalnej strefy czasowej i zmian czasu letniego/zimowego.
 */
fun formatUtcTimestamp(instant: Instant = Instant.now()): String =
    instant.truncatedTo(ChronoUnit.MILLIS).toString()

/**
 * Parsuje zapisany znacznik czasu UTC (ISO-8601 z sufiksem Z lub awaryjnie epoch ms jako Long).
 */
fun parseUtcTimestamp(raw: String?): Instant? {
    val trimmed = raw?.trim().orEmpty()
    if (trimmed.isEmpty()) return null
    return try {
        Instant.parse(trimmed)
    } catch (_: Exception) {
        trimmed.toLongOrNull()?.let { Instant.ofEpochMilli(it) }
    }
}

/**
 * Oblicza liczbę milisekund, jaka upłynęła od ostatniego opuszczenia slajdu do chwili [now] (UTC).
 * Zwraca null, jeśli slajd nie ma zapisanego poprawnego czasu ostatniego opuszczenia.
 */
fun calculateElapsedSinceLastVisitMs(
    lastVisitEndTime: String?,
    now: Instant = Instant.now(),
): Long? {
    val lastEnd = parseUtcTimestamp(lastVisitEndTime) ?: return null
    return Duration.between(lastEnd, now).toMillis().coerceAtLeast(0L)
}

internal class SlideVisitCoordinator(
    private val nowProvider: () -> Instant = { Instant.now() },
    private val onPersist: (databaseFilename: String, lessonId: Int, utcTimestamp: String) -> Unit,
) {
    private data class ActiveSlide(
        val databaseFilename: String,
        val lessonId: Int,
        var onVisitEnded: ((String) -> Unit)?,
    )

    private var activeSlide: ActiveSlide? = null

    @Synchronized
    fun enterSlide(
        databaseFilename: String,
        lessonId: Int,
        onVisitEnded: ((String) -> Unit)? = null,
    ): String? {
        val normalizedDb = databaseFilename.ifEmpty { "bio_lekcje.json" }
        val current = activeSlide
        var savedPreviousTimestamp: String? = null
        if (current != null) {
            if (current.databaseFilename == normalizedDb && current.lessonId == lessonId) {
                current.onVisitEnded = onVisitEnded
                return null
            }
            savedPreviousTimestamp = finishSlideLocked(current)
        }
        activeSlide = ActiveSlide(
            databaseFilename = normalizedDb,
            lessonId = lessonId,
            onVisitEnded = onVisitEnded,
        )
        return savedPreviousTimestamp
    }

    @Synchronized
    fun exitCurrentSlide(): String? {
        val current = activeSlide ?: return null
        activeSlide = null
        return finishSlideLocked(current)
    }

    @Synchronized
    fun activeSlideKey(): Pair<String, Int>? =
        activeSlide?.let { Pair(it.databaseFilename, it.lessonId) }

    private fun finishSlideLocked(slide: ActiveSlide): String {
        val timestamp = formatUtcTimestamp(nowProvider())
        onPersist(slide.databaseFilename, slide.lessonId, timestamp)
        slide.onVisitEnded?.invoke(timestamp)
        return timestamp
    }
}

object SlideVisitTracker {
    @Volatile
    private var appContext: Context? = null

    private val coordinator = SlideVisitCoordinator(
        onPersist = { databaseFilename, lessonId, utcTimestamp ->
            val ctx = appContext ?: return@SlideVisitCoordinator
            saveLessonLastVisitEndTime(
                context = ctx,
                databaseFilename = databaseFilename,
                lessonId = lessonId,
                lastVisitEndTimeUtc = utcTimestamp,
            )
        }
    )

    @Synchronized
    fun enterSlide(
        context: Context,
        databaseFilename: String,
        lessonId: Int,
        onVisitEnded: ((String) -> Unit)? = null,
    ): String? {
        appContext = context.applicationContext
        return coordinator.enterSlide(
            databaseFilename = databaseFilename,
            lessonId = lessonId,
            onVisitEnded = onVisitEnded,
        )
    }

    @Synchronized
    fun exitCurrentSlide(context: Context): String? {
        appContext = context.applicationContext
        return coordinator.exitCurrentSlide()
    }
}
