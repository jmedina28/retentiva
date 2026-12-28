/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.simulator

import retentiva.course.Course
import retentiva.memory.ReviewCalendar
import retentiva.textmap.textMap

/** What is done next. */
sealed interface Choice {
    /**
     * An item that was already seen. It need not be due.
     *
     * Assumed: who is asked it again on the same day always recalls it, because no time has gone by. Whoever compares
     * plans that repeat has to know it. If it had been failed on that day, it is recorded as a repetition.
     */
    data class Review(val item: String) : Choice

    /** One that was not. */
    data class New(val item: String) : Choice
}

/**
 * What an app knows when it has to decide what comes next. How the person really forgets is not here.
 *
 * The calendar already has the last answer. A plan only looks at it: who studies is who records something.
 */
class Today internal constructor(
    /** The study day, as the engine counts them: from 1970. */
    val day: Int,
    val secondsLeft: Double,
    val calendar: ReviewCalendar,
    /** The items not seen yet, in the order of the course. It gets shorter as they are. */
    val unseen: List<String>,
    /** What each thing costs this person. A plan that takes it from the answers does not have to look. */
    val costs: Costs,
)

/**
 * What to do each day. It is asked again and again, after each answer, until it says that there is nothing else or the
 * time is up. A plan can keep something from one time to the next, such as the list of the day, because each person has
 * one of their own. When [Today.day] changes, it is another day.
 */
fun interface DailyPlan {
    fun next(today: Today): Choice?
}

/**
 * What is due and what fits. First, what has been due for longer, by its place in the course if they tie. If
 * everything due was done, as many new items as fit.
 *
 * It is the simplest plan that works, and serves to check the simulator. No app should study like this.
 */
class DueAndFits(course: Course) : DailyPlan {
    private val places = textMap<Int>().also { all -> course.items.forEachIndexed { n, item -> all[item.id] = n } }
    private var day: Int? = null
    private var due = ArrayDeque<String>()

    override fun next(today: Today): Choice? {
        if (day != today.day) {
            day = today.day
            val byDate = compareBy<Pair<Int, String>>({ it.first }, { places[it.second] })
            val all = today.calendar.dueOn(today.day).map { it.due to it.item }
            due = all.sortedWith(byDate).mapTo(ArrayDeque()) { it.second }
        }
        due.removeFirstOrNull()?.let { return Choice.Review(it) }
        val fits = today.secondsLeft >= today.costs.reading + today.costs.asking
        return if (fits) today.unseen.firstOrNull()?.let(Choice::New) else null
    }
}
