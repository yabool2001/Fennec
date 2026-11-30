package school.fennec

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.ceil

private const val STATS_FILE_NAME = "statystyki.json"
private const val SETTINGS_FILE_NAME = "ustawienia.json"
private const val DEFAULT_MIN_SESSION_DURATION_SECONDS = 10

private val SESSION_TIME_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

data class SessionKey(
    val podrecznikId: Int,
    val przedmiot: String,
    val klasa: Int,
    val rozdzial: String,
    val poziom: String,
    val tryb: String,
)

data class SessionStatEntry(
    val sesjaId: Int,
    val time: String,
    val podrecznikId: Int,
    val przedmiot: String,
    val klasa: Int,
    val rozdzial: String,
    val poziom: String,
    val tryb: String,
    val czas: Int,
    val progres: Int,
    val zmiana: Int,
)

data class ChapterStatsSummary(
    val key: SessionKey,
    val sessionCount: Int,
    val totalMinutes: Int,
    val latestProgress: Int,
    val totalProgressDelta: Int,
    val sessions: List<SessionStatEntry>,
)

fun formatChapterName(chapter: Chapter): String {
    val nr = chapter.chapterNum.ifEmpty { chapter.id.toString() }.trim()
    val title = chapter.title.trim()
    return when {
        nr.isNotEmpty() && title.isNotEmpty() -> "$nr. $title"
        nr.isNotEmpty() -> nr
        else -> title
    }
}

fun normalizeSessionLevel(level: String): String =
    if (level.equals("Rozszerzenie", ignoreCase = true)) "rozszerzenie" else "podstawy"

fun normalizeSessionMode(mode: String): String =
    if (mode.equals("Test", ignoreCase = true)) "test" else "nauka"

fun calculateRoundedUpMinutes(durationMs: Long, minDurationSeconds: Int): Int? {
    val thresholdMs = minDurationSeconds.coerceAtLeast(0) * 1000L
    if (durationMs <= 0L || durationMs < thresholdMs) return null
    return ceil(durationMs / 60_000.0).toInt().coerceAtLeast(1)
}

fun Context.findActivity(): Activity? {
    var current: Context? = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return null
}

object SessionStatsRepository {
    private val fileLock = Any()

    fun loadMinSessionDurationSeconds(context: Context): Int {
        return try {
            val jsonString = context.assets.open(SETTINGS_FILE_NAME)
                .bufferedReader()
                .use { it.readText() }
            val root = JSONObject(jsonString)
            val statsObj = root.optJSONObject("stats")
            val threshold = statsObj?.optInt(
                "min_session_dur_ths",
                DEFAULT_MIN_SESSION_DURATION_SECONDS,
            ) ?: DEFAULT_MIN_SESSION_DURATION_SECONDS
            threshold.coerceAtLeast(0)
        } catch (_: Exception) {
            DEFAULT_MIN_SESSION_DURATION_SECONDS
        }
    }

    fun loadAllSessions(context: Context): List<SessionStatEntry> {
        synchronized(fileLock) {
            val file = File(context.filesDir, STATS_FILE_NAME)
            if (!file.exists()) return emptyList()
            return try {
                val array = JSONArray(file.readText())
                val result = mutableListOf<SessionStatEntry>()
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    result.add(
                        SessionStatEntry(
                            sesjaId = obj.optInt("sesja_id", i + 1),
                            time = obj.optString("time", ""),
                            podrecznikId = obj.optInt("podrecznik_id", 0),
                            przedmiot = obj.optString("przedmiot", ""),
                            klasa = obj.optInt("klasa", 0),
                            rozdzial = obj.optString("rozdzial", ""),
                            poziom = obj.optString("poziom", "podstawy"),
                            tryb = obj.optString("tryb", "nauka"),
                            czas = obj.optInt("czas", 0),
                            progres = obj.optInt("progres", 0),
                            zmiana = obj.optInt("zmiana", 0),
                        )
                    )
                }
                result
            } catch (_: Exception) {
                emptyList()
            }
        }
    }

    fun appendSession(
        context: Context,
        key: SessionKey,
        startTimeFormatted: String,
        durationMinutes: Int,
        endProgress: Int,
        progressDelta: Int,
    ): SessionStatEntry? {
        synchronized(fileLock) {
            val file = File(context.filesDir, STATS_FILE_NAME)
            val jsonArray = if (file.exists()) {
                try {
                    JSONArray(file.readText())
                } catch (_: Exception) {
                    JSONArray()
                }
            } else {
                JSONArray()
            }

            var maxSessionId = 0
            for (i in 0 until jsonArray.length()) {
                val existingId = jsonArray.optJSONObject(i)?.optInt("sesja_id", 0) ?: 0
                if (existingId > maxSessionId) {
                    maxSessionId = existingId
                }
            }
            val nextSessionId = maxSessionId + 1

            val entry = SessionStatEntry(
                sesjaId = nextSessionId,
                time = startTimeFormatted,
                podrecznikId = key.podrecznikId,
                przedmiot = key.przedmiot,
                klasa = key.klasa,
                rozdzial = key.rozdzial,
                poziom = key.poziom,
                tryb = key.tryb,
                czas = durationMinutes,
                progres = endProgress,
                zmiana = progressDelta,
            )

            val jsonObj = JSONObject().apply {
                put("sesja_id", entry.sesjaId)
                put("time", entry.time)
                put("podrecznik_id", entry.podrecznikId)
                put("przedmiot", entry.przedmiot)
                put("klasa", entry.klasa)
                put("rozdzial", entry.rozdzial)
                put("poziom", entry.poziom)
                put("tryb", entry.tryb)
                put("czas", entry.czas)
                put("progres", entry.progres)
                put("zmiana", entry.zmiana)
            }
            jsonArray.put(jsonObj)

            return try {
                val formattedJson = jsonArray.toString(2)
                val tempFile = File(context.filesDir, "$STATS_FILE_NAME.tmp")
                tempFile.writeText(formattedJson)
                if (!tempFile.renameTo(file)) {
                    file.writeText(formattedJson)
                    tempFile.delete()
                }
                entry
            } catch (e: Exception) {
                e.printStackTrace()
                null
            }
        }
    }

    fun summarizeByChapter(sessions: List<SessionStatEntry>): List<ChapterStatsSummary> {
        return sessions
            .groupBy { entry ->
                SessionKey(
                    podrecznikId = entry.podrecznikId,
                    przedmiot = entry.przedmiot,
                    klasa = entry.klasa,
                    rozdzial = entry.rozdzial,
                    poziom = entry.poziom,
                    tryb = entry.tryb,
                )
            }
            .map { (key, groupSessions) ->
                val sorted = groupSessions.sortedBy { it.sesjaId }
                ChapterStatsSummary(
                    key = key,
                    sessionCount = sorted.size,
                    totalMinutes = sorted.sumOf { it.czas },
                    latestProgress = sorted.lastOrNull()?.progres ?: 0,
                    totalProgressDelta = sorted.sumOf { it.zmiana },
                    sessions = sorted,
                )
            }
    }

    fun formatWhatsAppReport(sessions: List<SessionStatEntry>): String {
        val summaries = summarizeByChapter(sessions)
        if (summaries.isEmpty()) {
            return "Fenek — brak zapisanych sesji nauki."
        }
        return buildString {
            appendLine("Fenek — raport nauki:")
            for (summary in summaries) {
                val k = summary.key
                appendLine()
                appendLine("${k.przedmiot} (klasa ${k.klasa}) — ${k.rozdzial}")
                appendLine("Poziom: ${k.poziom} | Tryb: ${k.tryb}")
                appendLine(
                    "Sesje: ${summary.sessionCount} | Łączny czas: ${summary.totalMinutes} min | Progres: ${summary.latestProgress}%"
                )
                for (session in summary.sessions) {
                    val deltaSign = if (session.zmiana >= 0) "+" else ""
                    appendLine(
                        "  • ${session.time}: ${session.czas} min (progres: ${session.progres}%, zmiana: $deltaSign${session.zmiana}%)"
                    )
                }
            }
        }.trimEnd()
    }
}

object SessionStatsTracker {
    private data class ActiveSession(
        val key: SessionKey,
        val startElapsedMs: Long,
        val startTimeFormatted: String,
        val startProgress: Int,
        var progressProvider: () -> Int,
    )

    private var activeSession: ActiveSession? = null

    @Synchronized
    fun startOrContinueSession(
        context: Context,
        key: SessionKey,
        progressProvider: () -> Int,
    ) {
        val current = activeSession
        if (current != null) {
            if (current.key == key) {
                current.progressProvider = progressProvider
                return
            }
            finishActiveSessionLocked(context.applicationContext, current)
            activeSession = null
        }

        val initialProgress = progressProvider()
        activeSession = ActiveSession(
            key = key,
            startElapsedMs = SystemClock.elapsedRealtime(),
            startTimeFormatted = LocalDateTime.now().format(SESSION_TIME_FORMATTER),
            startProgress = initialProgress,
            progressProvider = progressProvider,
        )
    }

    @Synchronized
    fun updateProgressProvider(
        key: SessionKey,
        progressProvider: () -> Int,
    ) {
        val current = activeSession
        if (current != null && current.key == key) {
            current.progressProvider = progressProvider
        }
    }

    @Synchronized
    fun endSession(context: Context): SessionStatEntry? {
        val current = activeSession ?: return null
        activeSession = null
        return finishActiveSessionLocked(context.applicationContext, current)
    }

    private fun finishActiveSessionLocked(
        appContext: Context,
        session: ActiveSession,
    ): SessionStatEntry? {
        val elapsedMs = SystemClock.elapsedRealtime() - session.startElapsedMs
        val minDurationSeconds = SessionStatsRepository.loadMinSessionDurationSeconds(appContext)
        val durationMinutes = calculateRoundedUpMinutes(elapsedMs, minDurationSeconds) ?: return null
        val endProgress = session.progressProvider()
        val progressDelta = endProgress - session.startProgress

        return SessionStatsRepository.appendSession(
            context = appContext,
            key = session.key,
            startTimeFormatted = session.startTimeFormatted,
            durationMinutes = durationMinutes,
            endProgress = endProgress,
            progressDelta = progressDelta,
        )
    }
}
