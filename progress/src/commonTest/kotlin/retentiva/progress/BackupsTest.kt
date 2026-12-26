/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.progress

import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val DAY = 86_400_000L
private const val HOUR = 3_600_000L

class BackupsTest {
    private fun answer(
        time: Long,
        item: String = "p",
        device: String? = "a",
        origin: List<String> = emptyList(),
    ): Event {
        val fact = Fact.Answer(item, "e", (time / DAY).toInt(), AnswerResult.CORRECT)
        return Event(time, fact, device = device, origin = origin)
    }

    private fun file(study: String, vararg logs: Pair<String?, List<Event>>) =
        readProgress(writeProgress(logs.map { (course, events) -> EventLog(LogHeader(study, course), events) }))

    @Test
    fun aFileSaysWhatItHasBeforeBeingAdded() {
        val history = History("s").apply { add("c", listOf(answer(DAY), answer(2 * DAY, "q"))) }
        val events = listOf(
            answer(DAY), answer(3 * DAY), answer(4 * DAY), answer(4 * DAY),
            Event(9 * DAY, Fact.Introduction("r", 9), device = "a"),
        )
        val contents = history.contentsOf(file("s", null to emptyList(), "c" to events, "new" to listOf(answer(5))))
        assertEquals(true, contents.isOfThisStudy)
        assertTrue(contents.isWhole && !contents.needsUpdate)
        assertEquals(listOf(null, "c", "new"), contents.logs.map { it.course })
        assertEquals(listOf(0, 3, 1), contents.logs.map { it.newEvents })
        with(contents.logs[1]) {
            assertEquals(mapOf("answer" to 4, "introduction" to 1), this.events)
            assertEquals(listOf(1, 1, 4), listOf(items, firstDay, lastDay))
        }
        assertNull(contents.logs[0].firstDay)
        assertEquals(2, history.log("c").size, "Nothing was added")
    }

    @Test
    fun aFileOfAnotherStudyIsNoticed() {
        val history = History("s")
        val other = file("t", "c" to listOf(answer(1)))
        assertEquals(false, history.contentsOf(other).isOfThisStudy)
        assertFailsWith<IllegalArgumentException> { history.add(other) }
        val newer = file("s", "c" to listOf(readEvent("""{"kind":"speech","time":5,"device":"a"}""").event!!))
        assertTrue(history.contentsOf(newer).needsUpdate)
    }

    /** Of a file that cannot be read nobody knows the study, and bringing in nothing is not bringing it in. */
    @Test
    fun aFileOfWhichNothingCanBeReadIsNotOfAnotherStudy() {
        val history = History("s").apply { add("c", listOf(answer(1))) }
        val text = writeProgress(EventLog(LogHeader("s", "c"), listOf(answer(2))))
        val newer = readProgress(text.replace("\"format\":1", "\"format\":2"))
        val headless = readProgress(text.lines().drop(1).joinToString("\n"))
        for ((file, needsUpdate) in listOf(newer to true, headless to false, readProgress("nothing") to false)) {
            val contents = history.contentsOf(file)
            assertEquals(listOf(null, needsUpdate, false), contents.run { listOf(isOfThisStudy, needsUpdate, isWhole) })
            val refusals = listOf(
                assertFailsWith<IllegalArgumentException> { history.missingFrom(file) },
                assertFailsWith<IllegalArgumentException> { history.importOf(file, null, 1, DAY, "a") },
                assertFailsWith<IllegalArgumentException> { history.add(file) },
            )
            for (refusal in refusals) assertEquals(needsUpdate, "Update the program" in refusal.message!!)
        }
        assertEquals(1, history.log("c").size)
        // If one of its logs can be read, it is known.
        val half = readProgress(text + text.replaceFirst("\"study\"", "\"studi\""))
        assertEquals(true, history.contentsOf(half).isOfThisStudy)
        assertEquals(1, history.missingFrom(half).single().events.size)
    }

    /** Of a damaged file, what is left can be used, and it says what is missing. */
    @Test
    fun aDamagedFileSaysWhatIsLeft() {
        val text = writeProgress(EventLog(LogHeader("s", "c"), listOf(answer(1), answer(2))))
        val damaged = readProgress(text.replaceFirst("\"kind\"", "\"k"))
        val contents = History("s").contentsOf(damaged)
        assertFalse(contents.isWhole)
        assertEquals(listOf(1, 1), contents.logs.single().run { listOf(newEvents, damagedEvents) })
        val headless = readProgress(text.lines().drop(1).joinToString("\n"))
        assertEquals(listOf(null, 0), History("s").contentsOf(headless).logs.single().run { listOf(study, newEvents) })
    }

    /** Restoring adds, and an old backup does not take away what came later. */
    @Test
    fun restoringAnOldBackupOnlyAdds() {
        val events = (1L..10).map { answer(it) }
        val history = History("s").apply { add("c", events.drop(3)) }
        val void = history.log("c").eventFor(Fact.Void(VoidTarget.OneEvent(events[5].reference)), 20, "a")
        history.add("c", listOf(void))
        assertEquals(3, history.add(file("s", "c" to events.take(8))).added)
        assertEquals((events + void).toSet(), history.log("c").events.toSet())
        assertFalse(events[5] in history.log("c").valid, "What was undone comes back undone")
    }

    @Test
    fun aNewBackupHasToHaveEverythingThatTheOneBeforeHad() {
        val old = file("s", null to listOf(answer(1)), "c" to listOf(answer(2), answer(3, origin = listOf("i"))))
        assertEquals(0, countMissing(old, old))
        // An event that was known from an import is there too if it was recorded here.
        val ofTheStudy = null to listOf(answer(1))
        val new = file("s", ofTheStudy, "c" to listOf(answer(2), answer(3), answer(4)), "d" to emptyList())
        assertEquals(0, countMissing(old, new))
        assertEquals(2, countMissing(new, old), "One is new, and another one was only known from an import")
        assertEquals(1, countMissing(old, file("s", "c" to listOf(answer(2), answer(3)))))
        assertEquals(2, countMissing(old, file("s", ofTheStudy, "d" to listOf(answer(2), answer(3)))))
        assertEquals(3, countMissing(old, file("t", ofTheStudy, "c" to listOf(answer(2), answer(3)))))
        val fromAnother = answer(3, origin = listOf("j"))
        assertEquals(1, countMissing(old, file("s", ofTheStudy, "c" to listOf(answer(2), fromAnother))))
        assertEquals(3, countMissing(old, readProgress("")))
    }

    /** If part of the earlier one cannot be read, nobody knows what it had, and it must not be written over. */
    @Test
    fun aBackupThatCannotBeReadIsNotTakenAsEmpty() {
        val later = file("s", "c" to listOf(answer(2)))
        val text = writeProgress(EventLog(LogHeader("s", "c"), listOf(answer(2), answer(9))))
        for (unreadable in listOf(
            "", "nothing", text.replaceFirst("\"format\":1", "\"format\":2"), text.replaceFirst("\"kind\"", "\"k"),
            text.lines().drop(1).joinToString("\n"), text.lines().dropLast(2).joinToString("\n"),
        )) assertNull(countMissing(readProgress(unreadable), later))
        assertEquals(1, countMissing(readProgress(text), later))
    }

    /** With a clock that was ahead, the last backup would say that everything is fine for as long as it was. */
    @Test
    fun aBackupOfTheFutureDoesNotCount() {
        val history = History("s").apply { add("c", listOf(answer(10 * DAY))) }
        assertTrue(history.isBackupOverdue(400 * DAY, 30 * DAY))
        assertFalse(history.isBackupOverdue(30 * DAY, 30 * DAY))
    }

    private fun backups(days: IntRange) = days.map { Backup("$it", it * DAY, it) }

    /** The day 20,819 is a Friday: the first of January of 2027. */
    @Test
    fun sevenDaysFourWeeksAndSixMonthsAreKept() {
        fun kept(backups: List<Backup>, today: Int) = backupsToKeep(backups, today).map { it.day }
        val today = 20_819
        assertEquals(
            // The last day of August, of September, of October and of November, three Sundays, and seven days in a row.
            listOf(20_696, 20_726, 20_757, 20_787, 20_800, 20_807) + (20_813..20_819),
            kept(backups(20_000..today), today),
        )
        assertEquals((20_813..today).toList(), kept(backups(20_813..today), today))
        // Days without a backup do not take the place of others.
        val few = listOf(1, 2, 3, 100, 200, 300, today)
        assertEquals(few, kept(few.map { backups(it..it).single() }, today))
        assertEquals(emptyList(), kept(emptyList(), today))
    }

    /** Deleting the rest every day leaves the same ones as doing it once. */
    @Test
    fun deletingEveryDayLeavesTheSame() {
        var left = emptyList<Backup>()
        for (day in 20_000..20_500) {
            left = backupsToKeep(left + backups(day..day), day)
            assertEquals(backupsToKeep(backups(20_000..day), day), left, "On day $day")
        }
    }

    @Test
    fun ofSeveralBackupsOnADayTheLastOneIsKept() {
        val same = listOf(Backup("late", 9, 5), Backup("early", 3, 5), Backup("middle", 6, 5))
        assertEquals(listOf("late"), backupsToKeep(same, 5).map { it.name })
    }

    /** With a clock that was ahead, the right ones are not taken for old. */
    @Test
    fun backupsWithADayThatHasNotComeDoNotTakeAnyPlace() {
        val ahead = backups(30_000..30_019)
        assertEquals(ahead + backups(94..100), backupsToKeep(ahead + backups(94..100), 100))
    }

    @Test
    fun theLearnerIsToldAfterAWeekWithoutABackup() {
        val history = History("s").apply {
            add("c", listOf(answer(10 * DAY), answer(12 * DAY)))
            add(null, listOf(Event(3 * DAY, Fact.Setting.dailyMinutes(List(7) { 10 }), device = "a")))
        }
        assertFalse(History("s").isBackupOverdue(null, 100 * DAY))
        assertTrue(history.isBackupOverdue(null, 10 * DAY))
        assertFalse(history.isBackupOverdue(null, 10 * DAY - 1))
        assertFalse(history.isBackupOverdue(4 * DAY, 17 * DAY - 1))
        assertTrue(history.isBackupOverdue(4 * DAY, 17 * DAY))
        assertTrue(history.isBackupOverdue(10 * DAY, 19 * DAY), "What came after it is not in it")
        assertFalse(history.isBackupOverdue(12 * DAY, 90 * DAY))
    }

    @Test
    fun aClockThatDoesNotFitTheHistoryIsNoticed() {
        val history = History("s")
        assertNull(history.clockProblem(5))
        history.add("c", listOf(answer(100 * DAY), answer(200 * DAY, device = null)))
        assertNull(history.clockProblem(100 * DAY))
        assertNull(history.clockProblem(100 * DAY - 5 * 60_000))
        assertEquals(ClockProblem.BEFORE_THE_LAST_EVENT, history.clockProblem(100 * DAY - 5 * 60_000 - 1))
        assertNull(history.clockProblem(160 * DAY))
        assertEquals(ClockProblem.LONG_AFTER_THE_LAST_EVENT, history.clockProblem(160 * DAY + 1))
        // Undoing what was recorded with the wrong clock ends the warning.
        val wrong = answer(400 * DAY)
        history.add("c", listOf(wrong))
        assertEquals(ClockProblem.BEFORE_THE_LAST_EVENT, history.clockProblem(101 * DAY))
        val undo = Fact.Void(VoidTarget.OneEvent(wrong.reference))
        history.add("c", listOf(history.log("c").eventFor(undo, 101 * DAY, "a")))
        assertNull(history.clockProblem(101 * DAY + HOUR))
        history.add(null, listOf(Event(300 * DAY, Fact.Setting.dailyMinutes(List(7) { 10 }), device = "b")))
        assertEquals(ClockProblem.BEFORE_THE_LAST_EVENT, history.clockProblem(102 * DAY))
    }

    /** Bringing the same file again adds nothing, and the app can say so. */
    @Test
    fun whatCameInAnotherFileIsNotNew() {
        val history = History("s")
        val other = file("t", "c" to listOf(answer(1), answer(2)))
        assertEquals(listOf(2), history.contentsOf(other).logs.map { it.newEvents })
        for (one in history.importOf(other, "a", 1, 5, "a")) history.add(one.course, one.events)
        assertEquals(listOf(0), history.contentsOf(other).logs.map { it.newEvents })
    }

    /** What an app saves before adding a file: only what it lacks. */
    @Test
    fun onlyWhatIsMissingIsSaved() {
        val history = History("s").apply { add("c", listOf(answer(1), answer(2, origin = listOf("i")))) }
        val setting = Event(3, Fact.Setting.dailyMinutes(List(7) { 10 }), device = "a")
        val events = listOf(answer(1), answer(2), answer(4), answer(4))
        val file = file("s", null to listOf(setting), "c" to events, "d" to emptyList())
        // The second one was only known from an import.
        val missing = history.missingFrom(file).map { it.course to it.events }
        assertEquals(listOf(null to listOf(setting), "c" to listOf(answer(2), answer(4))), missing)
        assertEquals(2, history.log("c").size, "Nothing was added")
        assertEquals(3, history.add(file).added)
        assertEquals(emptyList(), history.missingFrom(file))
        assertFailsWith<IllegalArgumentException> { history.missingFrom(file("t", "c" to listOf(answer(1)))) }
    }

    @Test
    fun savedLinesAreReadEvenIfOneIsHalfWritten() {
        val (one, other) = writeEvent(answer(1)) to writeEvent(answer(2))
        val text = "\n$one\n\n${other.dropLast(9)}\n$other\r\n \t\n"
        val saved = readSavedLines(text)
        assertEquals(listOf(answer(1), answer(2)), saved.events)
        assertEquals(listOf(4), saved.damagedLines)
        assertEquals(emptyList(), readSavedLines("").events + readSavedLines("\n\n").events)
    }

    @Test
    fun theStudyDayIsThatOfThePlaceAndEndsAtItsHour() {
        val midnight = 20_000 * DAY
        assertEquals(20_000, studyDay(midnight, 0))
        assertEquals(19_999, studyDay(midnight - 1, 0))
        assertEquals(20_000, studyDay(midnight - HOUR, 60))
        assertEquals(19_999, studyDay(midnight, -1))
        assertEquals(19_999, studyDay(midnight + 4 * HOUR - 1, 0, endsAt = 4))
        assertEquals(20_000, studyDay(midnight + 4 * HOUR, 0, endsAt = 4))
        assertEquals(-1, studyDay(-1, 0))
    }

    /** What would have no effect in a log is not prepared for it. */
    @Test
    fun eachEventGoesInItsLog() {
        val history = History("s")
        val minutes = Fact.Setting.dailyMinutes(List(7) { 10 })
        val target = Fact.Setting.targetRetention(0.9)
        val answer = answer(1).fact
        for (fact in listOf(minutes, Fact.Import("i", 1))) {
            history.whole.eventFor(fact, 1, "a")
            assertFailsWith<IllegalArgumentException> { history.log("c").eventFor(fact, 1, "a") }
        }
        for (fact in listOf(target, answer, Fact.Reset(listOf("p")), Fact.Withdrawal("e"))) {
            history.log("c").eventFor(fact, 1, "a")
            assertFailsWith<IllegalArgumentException> { history.whole.eventFor(fact, 1, "a") }
        }
        val app = Fact.Setting("myapp.voice", JsonPrimitive(true))
        for (log in listOf(history.whole, history.log("c"))) {
            for (fact in listOf(app, Fact.Activity("a", 1), Fact.Summary(1, 2))) log.eventFor(fact, 1, "a")
        }
    }
}
