package school.fennec

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.time.Instant
import java.util.UUID
import java.util.concurrent.TimeUnit

const val PROGRESS_SYNC_TAG = "FennecProgressSync"

/**
 * W tabeli `user_progress` wartość `question_id = 0` reprezentuje czas ostatniego opuszczenia slajdu
 * (`last_visit_end_time`) dla danej pary `(database_id, lesson_id)`:
 * - `status = 1`: `last_visit_end_time` jest ustawiony na `Instant.ofEpochMilli(updated_at)` (ISO-8601 UTC),
 * - `status = 0`: `last_visit_end_time` został wyczyszczony (np. przez „Resetuj progres”) w chwili `updated_at`.
 */
const val SLIDE_LAST_VISIT_QUESTION_ID = 0
const val SLIDE_LAST_VISIT_PRESENT_STATUS = 1
const val SLIDE_LAST_VISIT_CLEARED_STATUS = 0

private const val PROGRESS_META_FILE_NAME = "user_progress_sync_meta.json"
private const val PROGRESS_SYNC_WORK_NAME = "fennec_user_progress_sync"
private const val PROGRESS_HTTP_TIMEOUT_SECONDS = 12L
private const val PROGRESS_WORK_BACKOFF_SECONDS = 15L

private val CURRENT_PROCESS_RUN_ID: String = UUID.randomUUID().toString()

data class ProgressItemKey(
    val databaseId: Int,
    val lessonId: Int,
    val questionId: Int,
)

data class ProgressMetaEntry(
    val status: Int,
    val updatedAtMs: Long,
    val dirty: Boolean,
    val mutationSeq: Long,
    val processRunId: String = "",
    val changedElapsedMs: Long = -1L,
)

data class RemoteProgressItem(
    val databaseId: Int,
    val lessonId: Int,
    val questionId: Int,
    val status: Int,
    val updatedAtMs: Long,
)

data class TimestampMergeOutcome(
    val mergedEntries: Map<ProgressItemKey, ProgressMetaEntry>,
    val itemsToApplyLocally: List<RemoteProgressItem>,
    val hasRemainingDirtyItems: Boolean,
)

/**
 * Oblicza wiek lokalnej zmiany (`age_ms`) na podstawie zegara monotonicznego (`elapsedRealtime`),
 * wyłącznie jeśli zmiana powstała w bieżącym uruchomieniu procesu [currentProcessRunId].
 * Dzięki temu serwer wylicza `effective_ts = server_now_ms - age_ms`, eliminując błędy źle
 * ustawionego zegara systemowego na jednym z urządzeń.
 */
fun computeMonotonicAgeMs(
    entry: ProgressMetaEntry,
    currentProcessRunId: String,
    nowElapsedMs: Long,
): Long? {
    if (entry.processRunId.isEmpty() || entry.processRunId != currentProcessRunId) return null
    if (entry.changedElapsedMs < 0L || nowElapsedMs < entry.changedElapsedMs) return null
    return (nowElapsedMs - entry.changedElapsedMs).coerceAtLeast(0L)
}

/**
 * Scala odpowiedź serwera z lokalnymi metadanymi z bezwzględnym priorytetem czasu (`updatedAtMs`),
 * niezależnie od tego, czy nowsza wartość `status` jest większa czy mniejsza (np. reset `5 -> 0`).
 */
fun mergeRemoteItemsByTimestamp(
    currentEntries: Map<ProgressItemKey, ProgressMetaEntry>,
    sentMutationSeqByKey: Map<ProgressItemKey, Long>,
    remoteItems: List<RemoteProgressItem>,
): TimestampMergeOutcome {
    val resultEntries = currentEntries.toMutableMap()
    val toApply = mutableListOf<RemoteProgressItem>()

    // Jeśli serwer zwrócił wiele rekordów dla tego samego klucza, bierzemy najpóźniejszy czasowo
    val latestRemoteByKey = LinkedHashMap<ProgressItemKey, RemoteProgressItem>()
    for (item in remoteItems) {
        val key = ProgressItemKey(item.databaseId, item.lessonId, item.questionId)
        val prev = latestRemoteByKey[key]
        if (prev == null || item.updatedAtMs >= prev.updatedAtMs) {
            latestRemoteByKey[key] = item
        }
    }

    for ((key, remote) in latestRemoteByKey) {
        val local = resultEntries[key]
        val sentSeq = sentMutationSeqByKey[key]

        if (local != null && local.dirty) {
            if (sentSeq != null && local.mutationSeq == sentSeq) {
                // Element został wysłany w tym żądaniu i nie był edytowany w trakcie lotu HTTP:
                // serwer rozstrzygnął już konflikt po czasie `updated_at` i zwrócił zwycięzcę.
                val nextSeq = maxOf(local.mutationSeq, 1L)
                resultEntries[key] = ProgressMetaEntry(
                    status = remote.status,
                    updatedAtMs = remote.updatedAtMs,
                    dirty = false,
                    mutationSeq = nextSeq,
                )
                toApply.add(remote)
            } else {
                // W trakcie trwania żądania HTTP użytkownik dokonał kolejnej lokalnej zmiany
                // (`local.mutationSeq > sentSeq`) — zachowujemy lokalną zmianę jako `dirty`,
                // chyba że zdalny rekord ma jeszcze nowszy znacznik czasu niż lokalny.
                if (remote.updatedAtMs > local.updatedAtMs) {
                    resultEntries[key] = ProgressMetaEntry(
                        status = remote.status,
                        updatedAtMs = remote.updatedAtMs,
                        dirty = false,
                        mutationSeq = local.mutationSeq + 1L,
                    )
                    toApply.add(remote)
                }
            }
        } else {
            // Brak oczekującej lokalnej zmiany: priorytet ma zawsze nowszy czas `updatedAtMs`
            // (również gdy `remote.status < local.status`, np. po resecie na drugim urządzeniu),
            // a także każdy rekord jeszcze nieobecny lokalnie (`local == null`, np. zbootstrapowany
            // później z drugiego urządzenia ze starszym czasem modyfikacji pliku JSON).
            val shouldApplyRemote = when {
                local == null -> true
                remote.updatedAtMs > local.updatedAtMs -> true
                remote.updatedAtMs == local.updatedAtMs && remote.status != local.status -> true
                else -> false
            }
            if (shouldApplyRemote) {
                val nextSeq = (local?.mutationSeq ?: 0L) + 1L
                resultEntries[key] = ProgressMetaEntry(
                    status = remote.status,
                    updatedAtMs = remote.updatedAtMs,
                    dirty = false,
                    mutationSeq = nextSeq,
                )
                toApply.add(remote)
            }
        }
    }

    val remainingDirty = resultEntries.values.any { it.dirty }
    return TimestampMergeOutcome(
        mergedEntries = resultEntries,
        itemsToApplyLocally = toApply,
        hasRemainingDirtyItems = remainingDirty,
    )
}

internal object UserProgressSyncStore {
    private val lock = Any()

    data class Snapshot(
        val bootstrapped: Boolean,
        val lastServerSyncMs: Long,
        val nextMutationSeq: Long,
        val entries: MutableMap<ProgressItemKey, ProgressMetaEntry>,
    )

    fun ensureBootstrapped(context: Context) {
        val appContext = context.applicationContext
        val allDbMappings = LessonDatabaseCatalog.getAllDatabaseMappings(appContext)

        synchronized(lock) {
            val current = loadSnapshotLocked(appContext)
            if (current.bootstrapped) return

            var seq = current.nextMutationSeq.coerceAtLeast(1L)
            for ((databaseId, assetFilename) in allDbMappings) {
                val savedFile = File(appContext.filesDir, assetFilename)
                if (!savedFile.exists()) continue

                val fallbackModifiedMs = savedFile.lastModified()
                    .takeIf { it > 0L }
                    ?: System.currentTimeMillis()

                val (savedStatuses, savedLastVisits) = synchronized(lessonFileLock) {
                    readSavedLessonProgress(savedFile, expectedDatabaseId = databaseId)
                }

                for ((lessonQuestion, status) in savedStatuses) {
                    if (status <= 0) continue
                    val key = ProgressItemKey(
                        databaseId = databaseId,
                        lessonId = lessonQuestion.first,
                        questionId = lessonQuestion.second,
                    )
                    if (key !in current.entries) {
                        current.entries[key] = ProgressMetaEntry(
                            status = status,
                            updatedAtMs = fallbackModifiedMs,
                            dirty = true,
                            mutationSeq = seq++,
                        )
                    }
                }

                for ((lessonId, endTimeIso) in savedLastVisits) {
                    val visitMs = parseUtcTimestamp(endTimeIso)?.toEpochMilli() ?: fallbackModifiedMs
                    val key = ProgressItemKey(
                        databaseId = databaseId,
                        lessonId = lessonId,
                        questionId = SLIDE_LAST_VISIT_QUESTION_ID,
                    )
                    if (key !in current.entries) {
                        current.entries[key] = ProgressMetaEntry(
                            status = SLIDE_LAST_VISIT_PRESENT_STATUS,
                            updatedAtMs = visitMs,
                            dirty = true,
                            mutationSeq = seq++,
                        )
                    }
                }
            }

            saveSnapshotLocked(
                context = appContext,
                snapshot = current.copy(
                    bootstrapped = true,
                    nextMutationSeq = seq,
                ),
            )
        }
    }

    fun recordQuestionStatusMutation(
        context: Context,
        databaseId: Int,
        lessonId: Int,
        questionId: Int,
        newStatus: Int,
        nowWallMs: Long = System.currentTimeMillis(),
        nowElapsedMs: Long = SystemClock.elapsedRealtime(),
    ) {
        val normalizedDbId = if (databaseId > 0) databaseId else DEFAULT_LESSON_DATABASE_ID
        ensureBootstrapped(context)
        synchronized(lock) {
            val snapshot = loadSnapshotLocked(context.applicationContext)
            val seq = snapshot.nextMutationSeq.coerceAtLeast(1L)
            val key = ProgressItemKey(normalizedDbId, lessonId, questionId)
            snapshot.entries[key] = ProgressMetaEntry(
                status = newStatus,
                updatedAtMs = nowWallMs,
                dirty = true,
                mutationSeq = seq,
                processRunId = CURRENT_PROCESS_RUN_ID,
                changedElapsedMs = nowElapsedMs,
            )
            saveSnapshotLocked(
                context = context.applicationContext,
                snapshot = snapshot.copy(nextMutationSeq = seq + 1L),
            )
        }
    }

    fun recordLessonLastVisitMutation(
        context: Context,
        databaseId: Int,
        lessonId: Int,
        lastVisitEndTimeUtc: String,
        nowElapsedMs: Long = SystemClock.elapsedRealtime(),
    ) {
        val normalizedDbId = if (databaseId > 0) databaseId else DEFAULT_LESSON_DATABASE_ID
        val visitMs = parseUtcTimestamp(lastVisitEndTimeUtc)?.toEpochMilli()
            ?: System.currentTimeMillis()
        ensureBootstrapped(context)
        synchronized(lock) {
            val snapshot = loadSnapshotLocked(context.applicationContext)
            val seq = snapshot.nextMutationSeq.coerceAtLeast(1L)
            val key = ProgressItemKey(normalizedDbId, lessonId, SLIDE_LAST_VISIT_QUESTION_ID)
            snapshot.entries[key] = ProgressMetaEntry(
                status = SLIDE_LAST_VISIT_PRESENT_STATUS,
                updatedAtMs = visitMs,
                dirty = true,
                mutationSeq = seq,
                processRunId = CURRENT_PROCESS_RUN_ID,
                changedElapsedMs = nowElapsedMs,
            )
            saveSnapshotLocked(
                context = context.applicationContext,
                snapshot = snapshot.copy(nextMutationSeq = seq + 1L),
            )
        }
    }

    fun recordChapterResetMutations(
        context: Context,
        databaseId: Int,
        resetLessonQuestions: Map<Int, List<Int>>,
        nowWallMs: Long = System.currentTimeMillis(),
        nowElapsedMs: Long = SystemClock.elapsedRealtime(),
    ) {
        if (resetLessonQuestions.isEmpty()) return
        val normalizedDbId = if (databaseId > 0) databaseId else DEFAULT_LESSON_DATABASE_ID
        ensureBootstrapped(context)
        synchronized(lock) {
            val snapshot = loadSnapshotLocked(context.applicationContext)
            var seq = snapshot.nextMutationSeq.coerceAtLeast(1L)

            for ((lessonId, questionIds) in resetLessonQuestions) {
                val slideKey = ProgressItemKey(normalizedDbId, lessonId, SLIDE_LAST_VISIT_QUESTION_ID)
                snapshot.entries[slideKey] = ProgressMetaEntry(
                    status = SLIDE_LAST_VISIT_CLEARED_STATUS,
                    updatedAtMs = nowWallMs,
                    dirty = true,
                    mutationSeq = seq++,
                    processRunId = CURRENT_PROCESS_RUN_ID,
                    changedElapsedMs = nowElapsedMs,
                )

                for (questionId in questionIds) {
                    val qKey = ProgressItemKey(normalizedDbId, lessonId, questionId)
                    snapshot.entries[qKey] = ProgressMetaEntry(
                        status = 0,
                        updatedAtMs = nowWallMs,
                        dirty = true,
                        mutationSeq = seq++,
                        processRunId = CURRENT_PROCESS_RUN_ID,
                        changedElapsedMs = nowElapsedMs,
                    )
                }
            }

            saveSnapshotLocked(
                context = context.applicationContext,
                snapshot = snapshot.copy(nextMutationSeq = seq),
            )
        }
    }

    /**
     * Wywoływane przy podłączeniu urządzenia do istniejącego konta lub po usunięciu konta:
     * zeruje kursor `lastServerSyncMs`, aby kolejna synchronizacja pobrała pełny stan z serwera.
     */
    fun resetServerSyncCursor(
        context: Context,
        markExistingNonDefaultAsDirty: Boolean,
    ) {
        ensureBootstrapped(context)
        synchronized(lock) {
            val snapshot = loadSnapshotLocked(context.applicationContext)
            var seq = snapshot.nextMutationSeq.coerceAtLeast(1L)
            if (markExistingNonDefaultAsDirty) {
                val updated = snapshot.entries.mapValues { (_, entry) ->
                    if (entry.status > 0) {
                        entry.copy(dirty = true, mutationSeq = seq++)
                    } else {
                        entry
                    }
                }
                snapshot.entries.clear()
                snapshot.entries.putAll(updated)
            }
            saveSnapshotLocked(
                context = context.applicationContext,
                snapshot = snapshot.copy(
                    lastServerSyncMs = 0L,
                    nextMutationSeq = seq,
                ),
            )
        }
    }

    fun readForSync(context: Context): Snapshot {
        ensureBootstrapped(context)
        synchronized(lock) {
            val snap = loadSnapshotLocked(context.applicationContext)
            return snap.copy(entries = snap.entries.toMutableMap())
        }
    }

    fun applySyncResponse(
        context: Context,
        sentMutationSeqByKey: Map<ProgressItemKey, Long>,
        remoteItems: List<RemoteProgressItem>,
        serverNowMs: Long,
    ): TimestampMergeOutcome {
        synchronized(lock) {
            val current = loadSnapshotLocked(context.applicationContext)
            val outcome = mergeRemoteItemsByTimestamp(
                currentEntries = current.entries,
                sentMutationSeqByKey = sentMutationSeqByKey,
                remoteItems = remoteItems,
            )
            val maxSeq = outcome.mergedEntries.values.maxOfOrNull { it.mutationSeq } ?: 0L
            val nextSeq = maxOf(current.nextMutationSeq, maxSeq + 1L)
            val nextServerSyncMs = maxOf(current.lastServerSyncMs, serverNowMs)

            saveSnapshotLocked(
                context = context.applicationContext,
                snapshot = Snapshot(
                    bootstrapped = true,
                    lastServerSyncMs = nextServerSyncMs,
                    nextMutationSeq = nextSeq,
                    entries = outcome.mergedEntries.toMutableMap(),
                ),
            )
            return outcome
        }
    }

    private fun loadSnapshotLocked(context: Context): Snapshot {
        val file = File(context.filesDir, PROGRESS_META_FILE_NAME)
        if (!file.exists()) {
            return Snapshot(
                bootstrapped = false,
                lastServerSyncMs = 0L,
                nextMutationSeq = 1L,
                entries = mutableMapOf(),
            )
        }
        return try {
            val root = JSONObject(file.readText(Charsets.UTF_8))
            val bootstrapped = root.optBoolean("bootstrapped", false)
            val lastServerSyncMs = root.optLong("last_server_sync_ms", 0L)
            val nextMutationSeq = root.optLong("next_mutation_seq", 1L).coerceAtLeast(1L)
            val entriesMap = mutableMapOf<ProgressItemKey, ProgressMetaEntry>()
            val itemsArr = root.optJSONArray("entries")
            if (itemsArr != null) {
                for (i in 0 until itemsArr.length()) {
                    val obj = itemsArr.optJSONObject(i) ?: continue
                    val db = obj.optInt("db", -1)
                    val l = obj.optInt("l", -1)
                    val q = obj.optInt("q", -1)
                    if (db <= 0 || l <= 0 || q < 0) continue

                    entriesMap[ProgressItemKey(db, l, q)] = ProgressMetaEntry(
                        status = obj.optInt("s", 0),
                        updatedAtMs = obj.optLong("t", 0L),
                        dirty = obj.optBoolean("d", false),
                        mutationSeq = obj.optLong("seq", 1L),
                        processRunId = obj.optString("run", ""),
                        changedElapsedMs = obj.optLong("el", -1L),
                    )
                }
            }
            Snapshot(
                bootstrapped = bootstrapped,
                lastServerSyncMs = lastServerSyncMs,
                nextMutationSeq = nextMutationSeq,
                entries = entriesMap,
            )
        } catch (e: Exception) {
            Log.e(PROGRESS_SYNC_TAG, "Nie udało się odczytać metadanych synchronizacji: ${e.message}")
            Snapshot(
                bootstrapped = false,
                lastServerSyncMs = 0L,
                nextMutationSeq = 1L,
                entries = mutableMapOf(),
            )
        }
    }

    private fun saveSnapshotLocked(context: Context, snapshot: Snapshot) {
        try {
            val file = File(context.filesDir, PROGRESS_META_FILE_NAME)
            val arr = JSONArray()
            for ((key, entry) in snapshot.entries) {
                arr.put(
                    JSONObject().apply {
                        put("db", key.databaseId)
                        put("l", key.lessonId)
                        put("q", key.questionId)
                        put("s", entry.status)
                        put("t", entry.updatedAtMs)
                        put("d", entry.dirty)
                        put("seq", entry.mutationSeq)
                        if (entry.dirty && entry.processRunId.isNotEmpty() && entry.changedElapsedMs >= 0L) {
                            put("run", entry.processRunId)
                            put("el", entry.changedElapsedMs)
                        }
                    }
                )
            }
            val root = JSONObject().apply {
                put("bootstrapped", snapshot.bootstrapped)
                put("last_server_sync_ms", snapshot.lastServerSyncMs)
                put("next_mutation_seq", snapshot.nextMutationSeq)
                put("entries", arr)
            }
            writeLessonFileAtomically(file, root.toString())
        } catch (e: Exception) {
            Log.e(PROGRESS_SYNC_TAG, "Nie udało się zapisać metadanych synchronizacji: ${e.message}")
        }
    }
}

object UserProgressSyncManager {
    private val JSON_UTF8_MEDIA_TYPE = "application/json; charset=UTF-8".toMediaType()
    private val backgroundScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val syncMutex = Mutex()

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(PROGRESS_HTTP_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(PROGRESS_HTTP_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .writeTimeout(PROGRESS_HTTP_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .build()
    }

    /**
     * Licznik zmian obserwowalny w Jetpack Compose — inkrementowany zawsze, gdy synchronizacja
     * z serwerem zaktualizuje lokalne pliki lekcji (`status` lub `last_visit_end_time`).
     */
    var localDataVersion by mutableIntStateOf(0)
        private set

    fun notifyLocalProgressMutated(context: Context) {
        val appContext = context.applicationContext
        if (loadUserNickname(appContext).isBlank() || !UserAccountKeyStore.hasUserKey(appContext)) {
            return
        }
        enqueueOfflineRetryWork(appContext)
        triggerBackgroundSync(appContext)
    }

    fun triggerBackgroundSync(
        context: Context,
        forceFullPull: Boolean = false,
    ) {
        val appContext = context.applicationContext
        backgroundScope.launch {
            syncNow(appContext, forceFullPull = forceFullPull)
        }
    }

    fun cancelPendingSyncWork(context: Context) {
        try {
            WorkManager.getInstance(context.applicationContext)
                .cancelUniqueWork(PROGRESS_SYNC_WORK_NAME)
        } catch (_: Exception) {
        }
    }

    private fun enqueueOfflineRetryWork(context: Context) {
        try {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val request = OneTimeWorkRequestBuilder<UserProgressSyncWorker>()
                .setConstraints(constraints)
                .setBackoffCriteria(
                    BackoffPolicy.EXPONENTIAL,
                    PROGRESS_WORK_BACKOFF_SECONDS,
                    TimeUnit.SECONDS,
                )
                .addTag(PROGRESS_SYNC_TAG)
                .build()

            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                PROGRESS_SYNC_WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                request,
            )
        } catch (e: Exception) {
            Log.w(PROGRESS_SYNC_TAG, "Nie udało się zakolejkować Workera synchronizacji: ${e.message}")
        }
    }

    /**
     * Wykonuje pełną dwukierunkową synchronizację z `POST /api/user/progress/sync`
     * (wysyła lokalne zmiany `dirty` i pobiera nowsze zmiany z serwera wg priorytetu czasu).
     * Zwraca `true`, jeśli żądanie z serwerem zakończyło się powodzeniem.
     */
    suspend fun syncNow(
        context: Context,
        forceFullPull: Boolean = false,
    ): Boolean = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        if (loadUserNickname(appContext).isBlank()) return@withContext false
        val userKey = UserAccountKeyStore.loadUserKey(appContext) ?: return@withContext false

        syncMutex.withLock {
            performSingleSyncPass(
                appContext = appContext,
                userKey = userKey,
                forceFullPull = forceFullPull,
            )
        }
    }

    private suspend fun performSingleSyncPass(
        appContext: Context,
        userKey: String,
        forceFullPull: Boolean,
    ): Boolean {
        val baseUrl = resolveUserApiBaseUrl().toHttpUrlOrNull() ?: return false
        val syncUrl = baseUrl.newBuilder()
            .addPathSegments("user/progress/sync")
            .build()

        val snapshot = UserProgressSyncStore.readForSync(appContext)
        // Zawsze pobieramy pełny stan `user_progress` użytkownika (`since = 0L`, rzędu kilku KB).
        // Ponieważ `updated_at` na serwerze oznacza czas zdarzenia (Last-Write-Wins), a nie czas
        // odebrania paczki przez serwer, filtrowanie po `updated_at >= lastServerSyncMs` mogłoby
        // pominąć rekordy dosłane później przez drugie urządzenie (np. po pracy offline albo
        // przy pierwszym bootstrapie istniejącego pliku `bio_lekcje.json` ze starszą datą modyfikacji).
        val sinceMs = if (forceFullPull) 0L else 0L
        val nowElapsedMs = SystemClock.elapsedRealtime()

        val sentSeqByKey = mutableMapOf<ProgressItemKey, Long>()
        val changesJsonArray = JSONArray()

        for ((key, entry) in snapshot.entries) {
            if (!entry.dirty) continue
            sentSeqByKey[key] = entry.mutationSeq
            val ageMs = computeMonotonicAgeMs(
                entry = entry,
                currentProcessRunId = CURRENT_PROCESS_RUN_ID,
                nowElapsedMs = nowElapsedMs,
            )
            changesJsonArray.put(
                JSONObject().apply {
                    put("db", key.databaseId)
                    put("l", key.lessonId)
                    put("q", key.questionId)
                    put("s", entry.status)
                    put("t", entry.updatedAtMs)
                    if (ageMs != null) {
                        put("age_ms", ageMs)
                    }
                }
            )
        }

        val requestPayload = JSONObject().apply {
            put("since", sinceMs)
            put("changes", changesJsonArray)
        }.toString()

        val request = Request.Builder()
            .url(syncUrl)
            .header("Accept", "application/json")
            .header("Content-Type", "application/json; charset=UTF-8")
            .header(HEADER_USER_KEY, userKey)
            .post(requestPayload.toRequestBody(JSON_UTF8_MEDIA_TYPE))
            .build()

        val (statusCode, responseBody) = try {
            httpClient.newCall(request).execute().use { response ->
                Pair(response.code, response.body.string())
            }
        } catch (e: IOException) {
            Log.d(PROGRESS_SYNC_TAG, "Brak połączenia podczas synchronizacji progresu: ${e.message}")
            return false
        } catch (e: Exception) {
            Log.e(PROGRESS_SYNC_TAG, "Błąd podczas synchronizacji progresu: ${e.message}")
            return false
        }

        if (statusCode !in 200..299) {
            Log.w(PROGRESS_SYNC_TAG, "Serwer zwrócił HTTP $statusCode podczas synchronizacji progresu.")
            return false
        }

        val parsedJson = try {
            JSONObject(responseBody)
        } catch (e: Exception) {
            Log.e(PROGRESS_SYNC_TAG, "Nieprawidłowy JSON synchronizacji progresu: ${e.message}")
            return false
        }

        if (!parsedJson.optBoolean("ok", false)) return false

        val serverNowMs = parsedJson.optLong("server_now_ms", System.currentTimeMillis())
        val itemsArr = parsedJson.optJSONArray("items")
        val remoteItems = mutableListOf<RemoteProgressItem>()
        if (itemsArr != null) {
            for (i in 0 until itemsArr.length()) {
                val obj = itemsArr.optJSONObject(i) ?: continue
                val db = obj.optInt("db", -1)
                val l = obj.optInt("l", -1)
                val q = obj.optInt("q", -1)
                val s = obj.optInt("s", 0)
                val t = obj.optLong("t", 0L)
                if (db > 0 && l > 0 && q >= 0 && t > 0L) {
                    remoteItems.add(
                        RemoteProgressItem(
                            databaseId = db,
                            lessonId = l,
                            questionId = q,
                            status = s,
                            updatedAtMs = t,
                        )
                    )
                }
            }
        }

        val outcome = UserProgressSyncStore.applySyncResponse(
            context = appContext,
            sentMutationSeqByKey = sentSeqByKey,
            remoteItems = remoteItems,
            serverNowMs = serverNowMs,
        )

        var anyLocalJsonModified = false
        if (outcome.itemsToApplyLocally.isNotEmpty()) {
            val groupedByDb = outcome.itemsToApplyLocally.groupBy { it.databaseId }
            for ((databaseId, dbItems) in groupedByDb) {
                val questionUpdates = mutableMapOf<Pair<Int, Int>, Int>()
                val lastVisitUpdates = mutableMapOf<Int, String?>()

                for (item in dbItems) {
                    if (item.questionId == SLIDE_LAST_VISIT_QUESTION_ID) {
                        lastVisitUpdates[item.lessonId] =
                            if (item.status == SLIDE_LAST_VISIT_PRESENT_STATUS) {
                                formatUtcTimestamp(Instant.ofEpochMilli(item.updatedAtMs))
                            } else {
                                null
                            }
                    } else {
                        questionUpdates[Pair(item.lessonId, item.questionId)] = item.status
                    }
                }

                val changed = applySyncedLessonProgressToDatabaseFile(
                    context = appContext,
                    databaseId = databaseId,
                    questionStatusUpdates = questionUpdates,
                    lessonLastVisitUpdates = lastVisitUpdates,
                )
                if (changed) {
                    anyLocalJsonModified = true
                }
            }
        }

        if (anyLocalJsonModified) {
            withContext(Dispatchers.Main.immediate) {
                localDataVersion++
            }
        }

        if (!outcome.hasRemainingDirtyItems) {
            cancelPendingSyncWork(appContext)
        } else {
            enqueueOfflineRetryWork(appContext)
        }

        return true
    }
}

class UserProgressSyncWorker(
    appContext: Context,
    workerParams: WorkerParameters,
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        if (
            loadUserNickname(applicationContext).isBlank() ||
            !UserAccountKeyStore.hasUserKey(applicationContext)
        ) {
            return Result.success()
        }

        val ok = UserProgressSyncManager.syncNow(applicationContext)
        return if (ok) {
            Result.success()
        } else if (runAttemptCount < 5) {
            Result.retry()
        } else {
            Result.failure()
        }
    }
}
