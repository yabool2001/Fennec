package school.fennec

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionStatsTest {

    @Test
    fun calculateRoundedUpMinutes_respectsThresholdAndRoundsUp() {
        assertNull(calculateRoundedUpMinutes(durationMs = 0L, minDurationSeconds = 10))
        assertNull(calculateRoundedUpMinutes(durationMs = 9_999L, minDurationSeconds = 10))
        assertEquals(1, calculateRoundedUpMinutes(durationMs = 10_000L, minDurationSeconds = 10))
        assertEquals(1, calculateRoundedUpMinutes(durationMs = 60_000L, minDurationSeconds = 10))
        assertEquals(2, calculateRoundedUpMinutes(durationMs = 60_001L, minDurationSeconds = 10))
        assertEquals(3, calculateRoundedUpMinutes(durationMs = 125_000L, minDurationSeconds = 10))
    }

    @Test
    fun formatChapterName_combinesNumberAndTitle() {
        val chapter = Chapter(
            id = 1,
            chapterNum = "I",
            title = "Świat zwierząt",
            resFilename = null,
            imageResId = null,
        )
        assertEquals("I. Świat zwierząt", formatChapterName(chapter))
    }

    @Test
    fun normalizeLevelAndMode_returnExpectedLowercaseValues() {
        assertEquals("podstawy", normalizeSessionLevel("Podstawy"))
        assertEquals("rozszerzenie", normalizeSessionLevel("Rozszerzenie"))
        assertEquals("nauka", normalizeSessionMode("Nauka"))
        assertEquals("test", normalizeSessionMode("Test"))
    }

    @Test
    fun summarizeByChapter_groupsByChapterLevelAndMode() {
        val sessions = listOf(
            SessionStatEntry(
                sesjaId = 1,
                time = "2026-11-30 20:00",
                podrecznikId = 1,
                przedmiot = "Biologia",
                klasa = 6,
                rozdzial = "I. Świat zwierząt",
                poziom = "podstawy",
                tryb = "nauka",
                czas = 5,
                progres = 30,
                zmiana = 30,
            ),
            SessionStatEntry(
                sesjaId = 2,
                time = "2026-11-30 20:30",
                podrecznikId = 1,
                przedmiot = "Biologia",
                klasa = 6,
                rozdzial = "I. Świat zwierząt",
                poziom = "podstawy",
                tryb = "nauka",
                czas = 4,
                progres = 55,
                zmiana = 25,
            ),
            SessionStatEntry(
                sesjaId = 3,
                time = "2026-11-30 20:45",
                podrecznikId = 1,
                przedmiot = "Biologia",
                klasa = 6,
                rozdzial = "I. Świat zwierząt",
                poziom = "rozszerzenie",
                tryb = "test",
                czas = 2,
                progres = 10,
                zmiana = 10,
            ),
        )

        val summaries = SessionStatsRepository.summarizeByChapter(sessions)
        assertEquals(2, summaries.size)

        val podstawyNauka = summaries.first { it.key.poziom == "podstawy" && it.key.tryb == "nauka" }
        assertEquals(2, podstawyNauka.sessionCount)
        assertEquals(9, podstawyNauka.totalMinutes)
        assertEquals(55, podstawyNauka.latestProgress)
        assertEquals(55, podstawyNauka.totalProgressDelta)

        val report = SessionStatsRepository.formatWhatsAppReport(sessions)
        assertTrue(report.contains("I. Świat zwierząt"))
        assertTrue(report.contains("Sesje: 2 | Łączny czas: 9 min"))
    }
}
