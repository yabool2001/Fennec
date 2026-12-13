package school.fennec

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.SystemClock
import android.util.Log
import org.json.JSONObject
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.ceil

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
    val sessionId: Long,
    val userNickname: String,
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
) {
    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("session_id", sessionId)
        put("UserNickname", userNickname)
        put("time", time)
        put("podrecznik_id", podrecznikId)
        put("przedmiot", przedmiot)
        put("klasa", klasa)
        put("rozdzial", rozdzial)
        put("poziom", poziom)
        put("tryb", tryb)
        put("czas", czas)
        put("progres", progres)
        put("zmiana", zmiana)
    }
}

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
}

object SessionStatsTracker {
    private data class ActiveSession(
        val sessionId: Long,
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
            sessionId = System.currentTimeMillis(),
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
        val durationMinutes = calculateRoundedUpMinutes(elapsedMs, minDurationSeconds)
        if (durationMinutes == null) {
            Log.d(
                REPORT_SYNC_TAG,
                "Sesja session_id=${session.sessionId} krótsza niż próg ${minDurationSeconds}s (${elapsedMs / 1000}s) — pomijam wysyłkę."
            )
            return null
        }

        val endProgress = session.progressProvider()
        val progressDelta = endProgress - session.startProgress
        val userNickname = loadUserNickname(appContext)
        if (userNickname.isBlank() || !UserAccountKeyStore.hasUserKey(appContext)) {
            Log.d(
                REPORT_SYNC_TAG,
                "Brak ustawionej ksywki lub klucza konta (tryb lokalny) dla session_id=${session.sessionId} — pomijam wysyłkę raportu.",
            )
            return null
        }

        val entry = SessionStatEntry(
            sessionId = session.sessionId,
            userNickname = userNickname,
            time = session.startTimeFormatted,
            podrecznikId = session.key.podrecznikId,
            przedmiot = session.key.przedmiot,
            klasa = session.key.klasa,
            rozdzial = session.key.rozdzial,
            poziom = session.key.poziom,
            tryb = session.key.tryb,
            czas = durationMinutes,
            progres = endProgress,
            zmiana = progressDelta,
        )

        SessionReportScheduler.enqueueReport(appContext, entry)
        return entry
    }
}
