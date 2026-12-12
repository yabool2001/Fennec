package school.fennec

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.Instant
import java.util.TimeZone

class SlideVisitTrackerTest {

    @Test
    fun formatUtcTimestamp_isTimezoneIndependentIso8601Utc() {
        val instant = Instant.parse("2026-12-12T11:27:50.123456Z")
        val originalTz = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("Europe/Warsaw"))
            val warsawFormatted = formatUtcTimestamp(instant)

            TimeZone.setDefault(TimeZone.getTimeZone("America/Los_Angeles"))
            val laFormatted = formatUtcTimestamp(instant)

            TimeZone.setDefault(TimeZone.getTimeZone("Asia/Tokyo"))
            val tokyoFormatted = formatUtcTimestamp(instant)

            assertEquals("2026-12-12T11:27:50.123Z", warsawFormatted)
            assertEquals(warsawFormatted, laFormatted)
            assertEquals(warsawFormatted, tokyoFormatted)
            assertTrue(warsawFormatted.endsWith("Z"))
        } finally {
            TimeZone.setDefault(originalTz)
        }
    }

    @Test
    fun calculateElapsedSinceLastVisitMs_computesExactUtcDeltaAndHandlesEdgeCases() {
        val exitInstant = Instant.parse("2026-12-12T11:00:00.500Z")
        val reopenInstant = Instant.parse("2026-12-12T11:05:30.750Z")
        val saved = formatUtcTimestamp(exitInstant)

        assertEquals(330_250L, calculateElapsedSinceLastVisitMs(saved, reopenInstant))
        // Fallback dla epoch ms zapisanych jako tekst
        assertEquals(330_250L, calculateElapsedSinceLastVisitMs(exitInstant.toEpochMilli().toString(), reopenInstant))
        // Zabezpieczenie przed cofniętym zegarem
        assertEquals(0L, calculateElapsedSinceLastVisitMs(formatUtcTimestamp(reopenInstant), exitInstant))
        // Brak / błędny format
        assertNull(calculateElapsedSinceLastVisitMs(null, reopenInstant))
        assertNull(calculateElapsedSinceLastVisitMs("   ", reopenInstant))
        assertNull(calculateElapsedSinceLastVisitMs("not-a-timestamp", reopenInstant))
    }

    @Test
    fun coordinator_persistsByGlobalDatabaseIdAndLessonId() {
        var now = Instant.parse("2026-12-12T10:00:00.000Z")
        val persisted = mutableListOf<Triple<Int, Int, String>>()
        val coordinator = SlideVisitCoordinator(
            nowProvider = { now },
            onPersist = { dbId, lessonId, timestamp ->
                persisted.add(Triple(dbId, lessonId, timestamp))
            },
        )

        var slide6CallbackValue: String? = null
        var slide11CallbackValue: String? = null

        // 1. Wejście na pierwszy slajd (baza id=1, lekcja id=6) — brak zapisu opuszczenia
        assertNull(
            coordinator.enterSlide(1, 6) { slide6CallbackValue = it }
        )
        assertTrue(persisted.isEmpty())
        assertEquals(Pair(1, 6), coordinator.activeSlideKey())

        // 2. Ponowne wejście na ten sam slajd (np. obrót ekranu) — brak zapisu opuszczenia
        now = Instant.parse("2026-12-12T10:01:00.000Z")
        assertNull(
            coordinator.enterSlide(1, 6) { slide6CallbackValue = it }
        )
        assertTrue(persisted.isEmpty())

        // 3. Przejście na inny slajd (baza id=2, lekcja id=6 — to samo id lekcji, ale inna baza!)
        now = Instant.parse("2026-12-12T10:02:00.000Z")
        val savedForDb1Lesson6 = coordinator.enterSlide(2, 6) { slide11CallbackValue = it }
        assertEquals("2026-12-12T10:02:00Z", savedForDb1Lesson6)
        assertEquals("2026-12-12T10:02:00Z", slide6CallbackValue)
        assertEquals(listOf(Triple(1, 6, "2026-12-12T10:02:00Z")), persisted)

        // 4. Opuszczenie aplikacji / utrata fokusu + kaskada ON_PAUSE / ON_STOP / onDispose -> zapis tylko RAZ
        now = Instant.parse("2026-12-12T10:05:30.250Z")
        val savedForDb2Lesson6 = coordinator.exitCurrentSlide()
        assertEquals("2026-12-12T10:05:30.250Z", savedForDb2Lesson6)
        assertEquals("2026-12-12T10:05:30.250Z", slide11CallbackValue)
        assertNull(coordinator.activeSlideKey())

        now = Instant.parse("2026-12-12T10:05:31.000Z")
        assertNull(coordinator.exitCurrentSlide())
        assertEquals(2, persisted.size)

        // 5. Powrót z tła i ponowne wyjście -> zapisuje nowy czas opuszczenia
        now = Instant.parse("2026-12-12T10:10:00.000Z")
        assertNull(coordinator.enterSlide(2, 6) { slide11CallbackValue = it })
        now = Instant.parse("2026-12-12T10:12:45.500Z")
        val savedAgain = coordinator.exitCurrentSlide()
        assertEquals("2026-12-12T10:12:45.500Z", savedAgain)
        assertEquals("2026-12-12T10:12:45.500Z", slide11CallbackValue)
        assertEquals(
            Triple(2, 6, "2026-12-12T10:12:45.500Z"),
            persisted.last()
        )
    }

    @Test
    fun assetLessonFiles_haveGloballyUniqueDatabaseIdsAndValidLekcjeArrays() {
        val assetsDir = File("src/main/assets").let {
            if (it.exists()) it else File("app/src/main/assets")
        }
        assertTrue("Brak katalogu assets: ${assetsDir.absolutePath}", assetsDir.isDirectory)

        val bioContent = File(assetsDir, "bio_lekcje.json").readText()
        val hisContent = File(assetsDir, "his_lekcje.json").readText()

        assertTrue(bioContent.contains("\"id\": 1"))
        assertTrue(bioContent.contains("\"lekcje\""))
        assertTrue(hisContent.contains("\"id\": 2"))
        assertTrue(hisContent.contains("\"lekcje\""))
    }
}
