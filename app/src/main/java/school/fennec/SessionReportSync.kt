package school.fennec

import android.content.Context
import android.util.Log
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

private const val DEFAULT_API_URL = "https://fennec.school/api/raport"
private const val HTTP_TIMEOUT_SECONDS = 15L
private const val MAX_RETRY_ATTEMPTS = 5
private const val BACKOFF_DELAY_SECONDS = 15L

private const val KEY_REPORT_JSON = "report_json"
private const val KEY_SESSION_ID = "session_id"

private const val LEGACY_API_PREFS_NAME = "fennec_api_prefs"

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

/**
 * Usuwa pozostałości wycofanego klucza raportowego API_KEY z lokalnych SharedPreferences.
 */
fun purgeLegacyApiKeyPrefs(context: Context) {
    try {
        context.applicationContext.deleteSharedPreferences(LEGACY_API_PREFS_NAME)
    } catch (_: Exception) {
        // Brak pliku lub starsze środowisko testowe — bezpiecznie ignorujemy.
    }
}

fun resolveEffectiveApiUrl(): String =
    BuildConfig.FENNEC_API_URL.trim().ifEmpty { DEFAULT_API_URL }

object SessionReportScheduler {
    fun enqueueReport(context: Context, entry: SessionStatEntry) {
        try {
            val appContext = context.applicationContext
            purgeLegacyApiKeyPrefs(appContext)

            if (
                entry.userNickname.isBlank() ||
                loadUserNickname(appContext).isBlank() ||
                !UserAccountKeyStore.hasUserKey(appContext)
            ) {
                Log.d(
                    REPORT_SYNC_TAG,
                    "Tryb lokalny (brak zarejestrowanej ksywki lub user_key) — nie kolejkuję raportu session_id=${entry.sessionId}.",
                )
                return
            }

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
                "Zakolejkowano raport session_id=${entry.sessionId} (czas=${entry.czas} min, progres=${entry.progres}%, zmiana=${entry.zmiana}%) -> ${resolveEffectiveApiUrl()}",
            )
        } catch (e: Exception) {
            Log.e(
                REPORT_SYNC_TAG,
                "Nie udało się zakolejkować raportu session_id=${entry.sessionId}: ${e.message}",
            )
        }
    }

    fun cancelPendingReports(context: Context) {
        try {
            WorkManager.getInstance(context.applicationContext).cancelAllWorkByTag(REPORT_SYNC_TAG)
        } catch (e: Exception) {
            Log.e(REPORT_SYNC_TAG, "Nie udało się anulować oczekujących raportów: ${e.message}")
        }
    }
}

class SessionReportWorker(
    appContext: Context,
    workerParams: WorkerParameters,
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        purgeLegacyApiKeyPrefs(applicationContext)

        val sessionId = inputData.getLong(KEY_SESSION_ID, -1L)
        val jsonPayload = inputData.getString(KEY_REPORT_JSON)

        if (jsonPayload.isNullOrBlank()) {
            Log.e(
                REPORT_SYNC_TAG,
                "Brak danych JSON w InputData dla session_id=$sessionId — anuluję zadanie.",
            )
            return@withContext Result.failure()
        }

        if (loadUserNickname(applicationContext).isBlank()) {
            Log.i(
                REPORT_SYNC_TAG,
                "Brak ustawionej ksywki na urządzeniu (tryb lokalny) — pomijam wysyłkę session_id=$sessionId.",
            )
            return@withContext Result.failure()
        }

        val userKey = UserAccountKeyStore.loadUserKey(applicationContext)
        if (userKey.isNullOrBlank()) {
            Log.w(
                REPORT_SYNC_TAG,
                "Brak klucza konta user_key w Android Keystore dla session_id=$sessionId — pomijam wysyłkę.",
            )
            return@withContext Result.failure()
        }

        val endpointUrl = resolveEffectiveApiUrl()
        val attemptNumber = runAttemptCount + 1

        Log.i(
            REPORT_SYNC_TAG,
            "Wysyłanie raportu session_id=$sessionId (próba $attemptNumber/$MAX_RETRY_ATTEMPTS) na $endpointUrl",
        )

        val requestBody = jsonPayload
            .toByteArray(Charsets.UTF_8)
            .toRequestBody(JSON_UTF8_MEDIA_TYPE)

        val request = Request.Builder()
            .url(endpointUrl)
            .header("Content-Type", "application/json; charset=UTF-8")
            .header(HEADER_USER_KEY, userKey)
            .header("Authorization", "Bearer $userKey")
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
                            "Sukces wysyłki session_id=$sessionId (HTTP $statusCode): $responseBody",
                        )
                        Result.success()
                    }
                    ReportHttpOutcome.PERMANENT_ERROR -> {
                        Log.e(
                            REPORT_SYNC_TAG,
                            "Błąd trwały przy wysyłce session_id=$sessionId (HTTP $statusCode) — nie ponawiam. Odpowiedź serwera: $responseBody",
                        )
                        Result.failure()
                    }
                    ReportHttpOutcome.TEMPORARY_ERROR -> {
                        if (runAttemptCount < MAX_RETRY_ATTEMPTS) {
                            Log.w(
                                REPORT_SYNC_TAG,
                                "Błąd tymczasowy serwera dla session_id=$sessionId (HTTP $statusCode, próba $attemptNumber/$MAX_RETRY_ATTEMPTS) — ponowię. Odpowiedź: $responseBody",
                            )
                            Result.retry()
                        } else {
                            Log.e(
                                REPORT_SYNC_TAG,
                                "Przekroczono limit prób ($MAX_RETRY_ATTEMPTS) dla session_id=$sessionId (HTTP $statusCode). Odpowiedź: $responseBody",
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
                    "Błąd sieciowy/timeout dla session_id=$sessionId (próba $attemptNumber/$MAX_RETRY_ATTEMPTS): ${e.message} — ponowię automatycznie.",
                )
                Result.retry()
            } else {
                Log.e(
                    REPORT_SYNC_TAG,
                    "Przekroczono limit prób ($MAX_RETRY_ATTEMPTS) po błędzie sieciowym dla session_id=$sessionId: ${e.message}",
                )
                Result.failure()
            }
        } catch (e: Exception) {
            Log.e(
                REPORT_SYNC_TAG,
                "Nieoczekiwany błąd wysyłki session_id=$sessionId: ${e.message}",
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
