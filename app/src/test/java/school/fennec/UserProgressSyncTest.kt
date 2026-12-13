package school.fennec

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class UserProgressSyncTest {

    @Test
    fun mergeRemoteItemsByTimestamp_prefersNewerTimestampEvenWhenRemoteStatusIsLower() {
        val qKey = ProgressItemKey(databaseId = 1, lessonId = 6, questionId = 2)
        val current = mapOf(
            qKey to ProgressMetaEntry(
                status = 5,
                updatedAtMs = 1_000_000L,
                dirty = false,
                mutationSeq = 3L,
            )
        )

        // Na drugim urządzeniu zresetowano lub obniżono progres później (t = 2_000_000 > 1_000_000)
        val remote = listOf(
            RemoteProgressItem(
                databaseId = 1,
                lessonId = 6,
                questionId = 2,
                status = 0,
                updatedAtMs = 2_000_000L,
            )
        )

        val outcome = mergeRemoteItemsByTimestamp(
            currentEntries = current,
            sentMutationSeqByKey = emptyMap(),
            remoteItems = remote,
        )

        assertEquals(0, outcome.mergedEntries.getValue(qKey).status)
        assertEquals(2_000_000L, outcome.mergedEntries.getValue(qKey).updatedAtMs)
        assertFalse(outcome.mergedEntries.getValue(qKey).dirty)
        assertEquals(1, outcome.itemsToApplyLocally.size)
        assertEquals(0, outcome.itemsToApplyLocally.single().status)
        assertFalse(outcome.hasRemainingDirtyItems)
    }

    @Test
    fun mergeRemoteItemsByTimestamp_ignoresOlderRemoteRecordEvenWhenRemoteStatusIsHigher() {
        val qKey = ProgressItemKey(databaseId = 2, lessonId = 3, questionId = 1)
        // Lokalnie zresetowano progres później (status = 0 w chwili 5_000_000)
        val current = mapOf(
            qKey to ProgressMetaEntry(
                status = 0,
                updatedAtMs = 5_000_000L,
                dirty = false,
                mutationSeq = 4L,
            )
        )

        // Starszy rekord z serwera ma wyższy status = 5, ale wcześniejszy czas 4_000_000
        val remote = listOf(
            RemoteProgressItem(
                databaseId = 2,
                lessonId = 3,
                questionId = 1,
                status = 5,
                updatedAtMs = 4_000_000L,
            )
        )

        val outcome = mergeRemoteItemsByTimestamp(
            currentEntries = current,
            sentMutationSeqByKey = emptyMap(),
            remoteItems = remote,
        )

        assertEquals(0, outcome.mergedEntries.getValue(qKey).status)
        assertEquals(5_000_000L, outcome.mergedEntries.getValue(qKey).updatedAtMs)
        assertTrue(outcome.itemsToApplyLocally.isEmpty())
    }

    @Test
    fun mergeRemoteItemsByTimestamp_preservesNewerInFlightLocalEdit() {
        val qKey = ProgressItemKey(databaseId = 1, lessonId = 1, questionId = 1)
        // Wysłano seq=10, ale w trakcie trwania HTTP użytkownik wbił seq=11 (status=4, t=9_000)
        val current = mapOf(
            qKey to ProgressMetaEntry(
                status = 4,
                updatedAtMs = 9_000L,
                dirty = true,
                mutationSeq = 11L,
            )
        )

        val outcome = mergeRemoteItemsByTimestamp(
            currentEntries = current,
            sentMutationSeqByKey = mapOf(qKey to 10L),
            remoteItems = listOf(
                RemoteProgressItem(
                    databaseId = 1,
                    lessonId = 1,
                    questionId = 1,
                    status = 3,
                    updatedAtMs = 8_500L,
                )
            ),
        )

        val entry = outcome.mergedEntries.getValue(qKey)
        assertEquals(4, entry.status)
        assertTrue(entry.dirty)
        assertTrue(outcome.hasRemainingDirtyItems)
        assertTrue(outcome.itemsToApplyLocally.isEmpty())
    }

    @Test
    fun slideLastVisitQuestionZero_roundTripsIsoUtcTimestampAndReset() {
        val originalIso = "2026-12-13T16:28:12.345Z"
        val epochMs = parseUtcTimestamp(originalIso)!!.toEpochMilli()
        assertEquals(originalIso, formatUtcTimestamp(Instant.ofEpochMilli(epochMs)))

        val slideKey = ProgressItemKey(
            databaseId = 1,
            lessonId = 11,
            questionId = SLIDE_LAST_VISIT_QUESTION_ID,
        )
        val visitedOutcome = mergeRemoteItemsByTimestamp(
            currentEntries = emptyMap(),
            sentMutationSeqByKey = emptyMap(),
            remoteItems = listOf(
                RemoteProgressItem(
                    databaseId = 1,
                    lessonId = 11,
                    questionId = SLIDE_LAST_VISIT_QUESTION_ID,
                    status = SLIDE_LAST_VISIT_PRESENT_STATUS,
                    updatedAtMs = epochMs,
                )
            ),
        )
        assertEquals(SLIDE_LAST_VISIT_PRESENT_STATUS, visitedOutcome.mergedEntries.getValue(slideKey).status)
        assertEquals(epochMs, visitedOutcome.mergedEntries.getValue(slideKey).updatedAtMs)

        // Późniejszy reset na innym urządzeniu czyści last_visit_end_time (status = 0, nowszy czas)
        val resetOutcome = mergeRemoteItemsByTimestamp(
            currentEntries = visitedOutcome.mergedEntries,
            sentMutationSeqByKey = emptyMap(),
            remoteItems = listOf(
                RemoteProgressItem(
                    databaseId = 1,
                    lessonId = 11,
                    questionId = SLIDE_LAST_VISIT_QUESTION_ID,
                    status = SLIDE_LAST_VISIT_CLEARED_STATUS,
                    updatedAtMs = epochMs + 60_000L,
                )
            ),
        )
        assertEquals(SLIDE_LAST_VISIT_CLEARED_STATUS, resetOutcome.mergedEntries.getValue(slideKey).status)
    }

    @Test
    fun computeMonotonicAgeMs_usesElapsedTimeOnlyWithinSameProcessRun() {
        val entry = ProgressMetaEntry(
            status = 3,
            updatedAtMs = 1_000_000L,
            dirty = true,
            mutationSeq = 1L,
            processRunId = "run-abc",
            changedElapsedMs = 50_000L,
        )

        assertEquals(2_500L, computeMonotonicAgeMs(entry, currentProcessRunId = "run-abc", nowElapsedMs = 52_500L))
        assertNull(computeMonotonicAgeMs(entry, currentProcessRunId = "run-xyz", nowElapsedMs = 52_500L))
        assertNull(computeMonotonicAgeMs(entry, currentProcessRunId = "run-abc", nowElapsedMs = 40_000L))
    }

    @Test
    fun mergeRemoteItemsByTimestamp_appliesMissingOlderBootstrappedKeysAndSkipsUnchangedOnes() {
        val existingKey = ProgressItemKey(databaseId = 1, lessonId = 13, questionId = 2)
        val bootstrappedFromOtherDeviceKey = ProgressItemKey(databaseId = 1, lessonId = 6, questionId = 1)
        val current = mapOf(
            existingKey to ProgressMetaEntry(
                status = 5,
                updatedAtMs = 2_000_000L,
                dirty = false,
                mutationSeq = 3L,
            )
        )

        val outcome = mergeRemoteItemsByTimestamp(
            currentEntries = current,
            sentMutationSeqByKey = emptyMap(),
            remoteItems = listOf(
                // Już zsynchronizowany, identyczny rekord -> brak ponownego zapisu pliku JSON
                RemoteProgressItem(
                    databaseId = 1,
                    lessonId = 13,
                    questionId = 2,
                    status = 5,
                    updatedAtMs = 2_000_000L,
                ),
                // Rekord z drugiego urządzenia ze starszą datą modyfikacji pliku (local == null) -> musi wejść lokalnie
                RemoteProgressItem(
                    databaseId = 1,
                    lessonId = 6,
                    questionId = 1,
                    status = 5,
                    updatedAtMs = 1_500_000L,
                ),
            ),
        )

        assertEquals(1, outcome.itemsToApplyLocally.size)
        assertEquals(6, outcome.itemsToApplyLocally.single().lessonId)
        assertEquals(3L, outcome.mergedEntries.getValue(existingKey).mutationSeq)
        assertEquals(5, outcome.mergedEntries.getValue(bootstrappedFromOtherDeviceKey).status)
    }
}
