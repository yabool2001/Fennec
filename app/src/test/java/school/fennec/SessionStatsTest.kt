package school.fennec

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
    fun classifyHttpStatusCode_handlesSuccessPermanentAndTemporary() {
        assertEquals(ReportHttpOutcome.SUCCESS, classifyHttpStatusCode(200))
        assertEquals(ReportHttpOutcome.SUCCESS, classifyHttpStatusCode(201))
        assertEquals(ReportHttpOutcome.PERMANENT_ERROR, classifyHttpStatusCode(400))
        assertEquals(ReportHttpOutcome.PERMANENT_ERROR, classifyHttpStatusCode(401))
        assertEquals(ReportHttpOutcome.TEMPORARY_ERROR, classifyHttpStatusCode(408))
        assertEquals(ReportHttpOutcome.TEMPORARY_ERROR, classifyHttpStatusCode(429))
        assertEquals(ReportHttpOutcome.TEMPORARY_ERROR, classifyHttpStatusCode(500))
        assertEquals(ReportHttpOutcome.TEMPORARY_ERROR, classifyHttpStatusCode(502))
        assertEquals(ReportHttpOutcome.TEMPORARY_ERROR, classifyHttpStatusCode(503))
    }
}
