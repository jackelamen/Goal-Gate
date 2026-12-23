package com.goalgate.app

import com.goalgate.app.detection.Pass
import com.goalgate.app.detection.PassBook
import com.goalgate.app.detection.PassKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** The one timing rule: is time running for this app? */
class PassBookTest {

    private val minute = 60_000L
    private val t0 = 1_800_000_000_000L
    private val book = PassBook()

    private fun app(pkg: String, minutes: Int, at: Long = t0, goal: Long? = null) =
        Pass(PassKind.APP, pkg, minutes, at + minutes * minute, goal)

    private fun rest(minutes: Int, at: Long = t0) = Pass(PassKind.BREAK, null, minutes, at + minutes * minute)

    @Test
    fun aPass_coversItsOwnApp_untilTheMinuteItEnds() {
        book.start(app("youtube", 15))
        assertNotNull(book.covering("youtube", t0))
        assertNotNull(book.covering("youtube", t0 + 15 * minute - 1))
        assertNull(book.covering("youtube", t0 + 15 * minute))
        assertNull(book.covering("instagram", t0))
    }

    @Test
    fun aRest_coversEveryApp_andTheLaterEndWins() {
        book.start(app("youtube", 15))
        book.start(rest(30))
        assertEquals(PassKind.BREAK, book.covering("youtube", t0)?.kind)
        assertEquals(PassKind.BREAK, book.covering("instagram", t0 + 29 * minute)?.kind)
        // A long pass outlasts a short rest.
        book.start(app("youtube", 60))
        assertEquals(PassKind.APP, book.covering("youtube", t0)?.kind)
    }

    @Test
    fun justEnded_lastsTwoMinutes_andIsGoneOnceAnswered() {
        book.start(app("youtube", 5, goal = 7))
        val end = t0 + 5 * minute
        assertNull(book.justEnded("youtube", end - 1))
        assertEquals(7L, book.justEnded("youtube", end)?.goalId)
        assertNotNull(book.justEnded("youtube", end + 2 * minute - 1))
        assertNull(book.justEnded("youtube", end + 2 * minute))
        book.settle("youtube", end)
        assertNull(book.justEnded("youtube", end))
    }

    @Test
    fun settle_neverStopsTimeThatIsStillRunning() {
        book.start(app("youtube", 5))
        book.settle("youtube", t0 + minute)
        assertNotNull(book.covering("youtube", t0 + minute))
    }

    @Test
    fun movingThePhoneClockBack_doesNotGiveExtraTime() {
        book.start(app("youtube", 5))
        assertNull(book.covering("youtube", t0 - 60 * minute))
    }

    @Test
    fun saveAndRestore_keepsEverythingThatStillMatters() {
        book.start(app("youtube", 15, goal = 3))
        book.start(rest(30))
        book.start(app("old", 5, at = t0 - 60 * minute))
        val copy = PassBook().apply { restore(book.toJson(t0)) }
        assertEquals(book.covering("youtube", t0), copy.covering("youtube", t0))
        assertEquals(3L, copy.running(t0).first { it.packageName == "youtube" }.goalId)
        assertEquals(2, copy.running(t0).size)
        assertEquals(t0 + 15 * minute, copy.nextEnd(t0))
        // Nonsense on disk means "no time running", never a crash.
        copy.restore("{not json")
        assertEquals(emptyList<Pass>(), copy.running(t0))
        copy.restore("[{\"kind\":\"APP\"},{\"kind\":\"WHAT\",\"minutes\":5}]")
        assertEquals(emptyList<Pass>(), copy.running(t0))
        copy.restore(null)
    }
}
