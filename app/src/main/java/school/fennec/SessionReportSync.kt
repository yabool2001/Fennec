package school.fennec

import android.content.Context
import android.util.Log
import androidx.core.content.edit
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

const val REPORT_SYNC_TAG = "FennecReportSync"
const val API_KEY_REQUIRED_LENGTH = 25

private const val DEFAULT_API_URL = "https://fennec.school/api/raport"
private const val HTTP_TIMEOUT_SECONDS = 15L
private const val MAX_RETRY_ATTEMPTS = 5
private const val BACKOFF_DELAY_SECONDS = 15L

private const val KEY_REPORT_JSON = "report_json"
private const val KEY_SESSION_ID = "session_id"

private const val API_PREFS_NAME = "fennec_api_prefs"
private const val PREF_API_KEY = "api_key"

enum class ReportHttpOutcome {
    SUCCESS,
    PERMANENT_ERROR,
    TEMPORARY_ERROR,
}

fun classifyHttpStatusCode(statusCode: Int): ReportHttpOutcome = when {
    statusCode in 200..299 -> ReportHttpOutcome.SUCCESS
    statusCode == 400 || statusCode == 401 -> ReportHttpOutcome.PERMANENT_ERROR
    statusCode == 408 || statusCode == 429 || statusCode >= 500 -> ReportHttpOutcome.TEMPORARY_ERROR
    statusCode in 400..499 -> ReportHttpOutcome.PERMANENT_ERROR
    else -> ReportHttpOutcome.TEMPORARY_ERROR
}

fun validateApiKey(rawInput: String): String? {
    val cleaned = rawInput.trim()
    return when {
        cleaned.isEmpty() -> "Wpisz klucz API."
        cleaned.any { it.isWhitespace() } -> "Klucz API nie może zawierać białych znaków."
        cleaned.length != API_KEY_REQUIRED_LENGTH ->
            "Klucz API musi mieć dokładnie $API_KEY_REQUIRED_LENGTH znaków (obecnie: ${cleaned.length})."
        else -> null
    }
}

fun maskApiKey(length: Int = API_KEY_REQUIRED_LENGTH): String =
    "*".repeat(length.coerceAtLeast(1))

fun loadSavedMenuApiKey(context: Context): String {
    return try {
        val prefs = context.applicationContext.getSharedPreferences(API_PREFS_NAME, Context.MODE_PRIVATE)
        prefs.getString(PREF_API_KEY, "")?.trim().orEmpty()
    } catch (_: Exception) {
        ""
    }
}

fun saveMenuApiKey(context: Context, apiKey: String) {
    try {
        val prefs = context.applicationContext.getSharedPreferences(API_PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit {
            putString(PREF_API_KEY, apiKey.trim())
        }
    } catch (e: Exception) {
        Log.e(REPORT_SYNC_TAG, "Nie udało się zapisać klucza API: ${e.message}")
    }
}

fun clearMenuApiKey(context: Context) {
    try {
        val prefs = context.applicationContext.getSharedPreferences(API_PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit {
            remove(PREF_API_KEY)
        }
    } catch (e: Exception) {
        Log.e(REPORT_SYNC_TAG, "Nie udało się usunąć klucza API: ${e.message}")
    }
}

fun resolveEffectiveApiKey(context: Context): String {
    val menuKey = loadSavedMenuApiKey(context)
    if (menuKey.length == API_KEY_REQUIRED_LENGTH) {
        return menuKey
    }
    return BuildConfig.FENNEC_API_KEY.trim()
}

fun resolveEffectiveApiUrl(): String =
    BuildConfig.FENNEC_API_URL.trim().ifEmpty { DEFAULT_API_URL }

object SessionReportScheduler {
    fun enqueueReport(context: Context, entry: SessionStatEntry) {
        try {
            val appContext = context.applicationContext
            val jsonPayload = entry.toJsonObject().toString()
            val uniqueWorkName = "fennec_report_${entry.sessionId}"

            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val workRequest = OneTimeWorkRequestBuilder<SessionReportWorker>()
                .setConstraints(constraints)
                .setInputData(
                    workDataOf(
                        KEY_REPORT_JSON to jsonPayload,
                        KEY_SESSION_ID to entry.sessionId,
                    )
                )
                .setBackoffCriteria(
                    BackoffPolicy.EXPONENTIAL,
                    BACKOFF_DELAY_SECONDS,
                    TimeUnit.SECONDS,
                )
                .addTag(REPORT_SYNC_TAG)
                .build()

            WorkManager.getInstance(appContext).enqueueUniqueWork(
                uniqueWorkName,
                ExistingWorkPolicy.KEEP,
                workRequest,
            )

            Log.i(
                REPORT_SYNC_TAG,
                "Zakolejkowano raport session_id=${entry.sessionId} (czas=${entry.czas} min, progres=${entry.progres}%, zmiana=${entry.zmiana}%) -> ${resolveEffectiveApiUrl()}"
            )
        } catch (e: Exception) {
            Log.e(REPORT_SYNC_TAG, "Nie udało się zakolejkować raportu session_id=${entry.sessionId}: ${e.message}")
        }
    }
}

class SessionReportWorker(
    appContext: Context,
    workerParams: WorkerParameters,
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val sessionId = inputData.getLong(KEY_SESSION_ID, -1L)
        val jsonPayload = inputData.getString(KEY_REPORT_JSON)

        if (jsonPayload.isNullOrBlank()) {
            Log.e(REPORT_SYNC_TAG, "Brak danych JSON w InputData dla session_id=$sessionId — anuluję zadanie.")
            return@withContext Result.failure()
        }

        val apiKey = resolveEffectiveApiKey(applicationContext)
        if (apiKey.isBlank()) {
            Log.e(
                REPORT_SYNC_TAG,
                "Brak skonfigurowanego API_KEY (ani w Menu, ani w local.properties) dla session_id=$sessionId — nie wysyłam."
            )
            return@withContext Result.failure()
        }

        val endpointUrl = resolveEffectiveApiUrl()
        val attemptNumber = runAttemptCount + 1

        Log.i(
            REPORT_SYNC_TAG,
            "Wysyłanie raportu session_id=$sessionId (próba $attemptNumber/$MAX_RETRY_ATTEMPTS) na $endpointUrl"
        )

        val requestBody = jsonPayload
            .toByteArray(Charsets.UTF_8)
            .toRequestBody(JSON_UTF8_MEDIA_TYPE)

        val request = Request.Builder()
            .url(endpointUrl)
            .header("Content-Type", "application/json; charset=UTF-8")
            .header("Authorization", "Bearer $apiKey")
            .post(requestBody)
            .build()

        try {
            httpClient.newCall(request).execute().use { response ->
                val statusCode = response.code
                val responseBody = response.body.string()

                when (classifyHttpStatusCode(statusCode)) {
                    ReportHttpOutcome.SUCCESS -> {
                        Log.i(
                            REPORT_SYNC_TAG,
                            "Sukces wysyłki session_id=$sessionId (HTTP $statusCode): $responseBody"
                        )
                        Result.success()
                    }
                    ReportHttpOutcome.PERMANENT_ERROR -> {
                        Log.e(
                            REPORT_SYNC_TAG,
                            "Błąd trwały przy wysyłce session_id=$sessionId (HTTP $statusCode) — nie ponawiam. Odpowiedź serwera: $responseBody"
                        )
                        Result.failure()
                    }
                    ReportHttpOutcome.TEMPORARY_ERROR -> {
                        if (runAttemptCount < MAX_RETRY_ATTEMPTS) {
                            Log.w(
                                REPORT_SYNC_TAG,
                                "Błąd tymczasowy serwera dla session_id=$sessionId (HTTP $statusCode, próba $attemptNumber/$MAX_RETRY_ATTEMPTS) — ponowię. Odpowiedź: $responseBody"
                            )
                            Result.retry()
                        } else {
                            Log.e(
                                REPORT_SYNC_TAG,
                                "Przekroczono limit prób ($MAX_RETRY_ATTEMPTS) dla session_id=$sessionId (HTTP $statusCode). Odpowiedź: $responseBody"
                            )
                            Result.failure()
                        }
                    }
                }
            }
        } catch (e: IOException) {
            if (runAttemptCount < MAX_RETRY_ATTEMPTS) {
                Log.w(
                    REPORT_SYNC_TAG,
                    "Błąd sieciowy/timeout dla session_id=$sessionId (próba $attemptNumber/$MAX_RETRY_ATTEMPTS): ${e.message} — ponowię automatycznie."
                )
                Result.retry()
            } else {
                Log.e(
                    REPORT_SYNC_TAG,
                    "Przekroczono limit prób ($MAX_RETRY_ATTEMPTS) po błędzie sieciowym dla session_id=$sessionId: ${e.message}"
                )
                Result.failure()
            }
        } catch (e: Exception) {
            Log.e(
                REPORT_SYNC_TAG,
                "Nieoczekiwany błąd wysyłki session_id=$sessionId: ${e.message}"
            )
            Result.failure()
        }
    }

    companion object {
        private val JSON_UTF8_MEDIA_TYPE = "application/json; charset=UTF-8".toMediaType()

        private val httpClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(HTTP_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .readTimeout(HTTP_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .writeTimeout(HTTP_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .build()
        }
    }
}
