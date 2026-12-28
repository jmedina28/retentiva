/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.plan

import retentiva.course.Action
import retentiva.course.Activity
import retentiva.memory.KnownItem
import kotlin.math.max
import kotlin.math.min

/** One of the courses that share the minutes of a day. */
internal class PlannedCourse(val state: CourseState, val order: LearningOrder, val activities: Activities) {
    val material get() = state.material
    val id: String get() = material.course.id
}

/** What was already done on the day that is planned, before the plan is made. */
internal class DoneToday(
    /** How long everything took. */
    val milliseconds: Long,
    /** By course, how long what is new took. */
    val onNew: LongArray,
    /** How long what the engine does not grade took. */
    val onActivities: Long,
    /** Whether something that was already known was asked. */
    val isAnyReview: Boolean,
    /** By course, how long each item and each reading took. */
    val ofItems: List<LongArray>,
    val ofReadings: List<LongArray>,
    /** Every day but the first one of a rehearsal starts like this, and nothing has to be looked for. */
    val isNothing: Boolean = false,
)

/** Fills the minutes of a day. `docs/plan-and-session.md` has every rule, in the same order. */
internal class DayPlanner(
    /** Sorted by their identifiers. */
    private val courses: List<PlannedCourse>,
    private val study: StudyChoices,
    private val numbers: PlanNumbers,
) {
    /** An item that is due, or that could be asked. */
    private class Candidate(
        val course: Int,
        val item: Int,
        val priority: Int,
        val recall: Int,
        val exercise: Int,
        val milliseconds: Long,
        /** How long it takes if it is recalled. */
        val leastMilliseconds: Long,
        val due: Int,
        val isLong: Boolean,
    ) {
        fun asLong() =
            Candidate(course, item, priority, recall, exercise, milliseconds, leastMilliseconds, due, isLong = true)
    }

    /** Then nobody puts anything in between, and what could be is not looked for. */
    private var isRehearsal = false

    /** What goes in, while the day is being filled. */
    private inner class Filling(val day: Int, val wholeDay: Long, var left: Long, val done: DoneToday?) {
        val entries = ArrayList<PlanEntry>()
        val isTaken = Array(courses.size) { BooleanArray(courses[it].material.items.size) }
        val isRead = Array(courses.size) { BooleanArray(courses[it].material.readings.size) }

        /** By course, how long what is new takes, and how many new things there are. */
        val onNew = LongArray(courses.size)
        val newThings = IntArray(courses.size)

        /** The same for the turns, without what had been seen lately, which already counts. */
        val forTurns = IntArray(courses.size)
        var isAnyLong = false

        /** The minutes of the day without what is not graded and has its place, or was already done. */
        var forReviews = wholeDay

        /** Whether what is fixed takes more than there is, and then nothing else fits. */
        var isOver = false

        fun copy() = Filling(day, wholeDay, left, done).also { other ->
            other.entries += entries
            for (n in courses.indices) {
                isTaken[n].copyInto(other.isTaken[n])
                isRead[n].copyInto(other.isRead[n])
            }
            onNew.copyInto(other.onNew)
            newThings.copyInto(other.newThings)
            forTurns.copyInto(other.forTurns)
            other.isAnyLong = isAnyLong
            other.forReviews = forReviews
            other.isOver = isOver
        }

        fun add(one: Candidate, part: PlanPart, activity: String? = null) {
            entries += planned(one, part, activity)
            isTaken[one.course][one.item] = true
            isAnyLong = isAnyLong || one.isLong
            left -= one.milliseconds
        }

        fun add(n: Int, unit: Offered, part: PlanPart, activity: String? = null) {
            val material = courses[n].material
            val reading = unit.of.reading
            entries += PlannedUnit(
                courses[n].id, part, activity, unit.milliseconds,
                if (reading == NONE) null else material.readings[reading].id,
                unit.items.map { material.items[it].id }, !unit.hasToBeShown,
            )
            for (item in unit.items) isTaken[n][item] = true
            if (reading != NONE) isRead[n][reading] = true
            newThings[n] += max(1, unit.items.size)
            val state = courses[n].state
            forTurns[n] += if (unit.items.isEmpty()) 1 else unit.items.count { !wasSeenLately(state, it, day) }
            onNew[n] += unit.milliseconds
            left -= unit.milliseconds
        }
    }

    private fun planned(one: Candidate, part: PlanPart, activity: String? = null): PlannedReview {
        val course = courses[one.course]
        val exercise = course.material.exercises[one.exercise].id
        return PlannedReview(course.id, part, activity, one.milliseconds, course.material.items[one.item].id, exercise)
    }

    /** A unit with what is left of it to learn. */
    private class Offered(
        val of: NewUnit,
        val items: List<Int>,
        val hasToBeShown: Boolean,
        val milliseconds: Long,
        /** Something of it was done today, so what is left goes in whatever was asked for. */
        val isBegun: Boolean = false,
    )

    /**
     * The plan of a day. [minutes] are those that there are from now on, if they are not the ones that the learner
     * chose for that day.
     */
    fun plan(day: Int, done: DoneToday, minutes: Int? = null, isRehearsal: Boolean = false): DayPlan {
        this.isRehearsal = isRehearsal
        val wholeDay = if (minutes == null) study.minutesOn(day) * MILLISECONDS_OF_A_MINUTE
        else done.milliseconds + minutes * MILLISECONDS_OF_A_MINUTE
        val left = max(0, wholeDay - done.milliseconds)
        val all = oldestLongFirst(dueOn(day, wholeDay))
        val start = Filling(day, wholeDay, left, done)
        if (left == 0L) return planOf(start, done, left, all, ReviewsWait.NO_TIME, whyNew(start, NewWaits.NO_TIME))
        addFixed(start, all)
        start.isOver = start.left < 0
        // One that does not fit in what a day leaves for reviews would wait for ever, and keep new material out.
        val onActivities = done.onActivities + start.entries.sumOf { if (it is PlannedActivity) it.milliseconds else 0 }
        start.forReviews = wholeDay - onActivities
        val due = oldestLongFirst(all.map { if (it.milliseconds > start.forReviews) it.asLong() else it })
        val isNothingNew = courses.indices.all { lastNewDay(it, day) != day && start.newThings[it] == 0 }
        val isAnyReview = due.isNotEmpty() || done.isAnyReview
        val usual = filled(start.copy(), due, done)
        val room = if (usual.isAnyWaiting) null
        else roomFor(start, usual, canAnyGoIn = !isAnyReview && isNothingNew)
        if (room == null) {
            return planOf(usual.filling, done, left, due, ReviewsWait.DO_NOT_FIT, usual.whyNew)
        }
        val filling = start.copy()
        filling.add(room.course, room.unit, PlanPart.ROOM, room.activity)
        filling.left = max(0, filling.left)
        addReviews(filling, due, canLongGoFirst = false)
        val isWaiting = due.any { !filling.isTaken[it.course][it.item] && !it.isLong }
        if (!isWaiting) {
            addActivities(filling, due)
            addLeftover(filling)
        }
        return planOf(filling, done, left, due, ReviewsWait.ROOM_FOR_SOMETHING_LONG, null)
    }

    private class Filled(val filling: Filling, val whyNew: NewWaits?, val turns: Turns?) {
        val isAnyWaiting: Boolean get() = turns == null
    }

    /** What goes after the fixed activities, on a day in which no room has to be made for anything. */
    private fun filled(filling: Filling, due: List<Candidate>, done: DoneToday): Filled {
        addReviews(filling, due)
        val isWaiting = due.any { !filling.isTaken[it.course][it.item] && !it.isLong }
        if (isWaiting) return Filled(filling, whyNew(filling, NewWaits.REVIEWS_WAIT), turns = null)
        addActivities(filling, due)
        val turns = Turns(filling)
        val why = addNew(filling, done, turns)
        addLeftover(filling)
        return Filled(filling, why, turns)
    }

    fun isStudied(n: Int, item: Int): Boolean = isInPlan(courses[n], item, courses[n].state.known(item))

    /** Whether a course has something new for any day, although it may not be its turn today, nor in this phase. */
    fun isAnyNew(n: Int, day: Int): Boolean {
        val filling = Filling(day, 0, 0, done = null)
        return courses[n].activities.everOn(day).any { all ->
            isAnyNew(n, filling, all) { it.perWeek != 0 } ||
                all.any { it.action == Action.PRACTICE && it.perWeek != 0 && newOf(n, filling, it, all).any() }
        }
    }

    private fun isAnyNew(n: Int, filling: Filling, isOpen: (Activity) -> Boolean): Boolean =
        isAnyNew(n, filling, courses[n].activities.on(filling.day), isOpen)

    /** Whether something new is left that some of these activities has, if any of them learns. */
    private fun isAnyNew(n: Int, filling: Filling, all: List<Activity>, isOpen: (Activity) -> Boolean): Boolean {
        val learn = all.filter { it.action == Action.LEARN }
        val open = learn.filter(isOpen).map { sectionsOf(n, it, filling) }
        return unitsOf(n, filling).any { unit -> learn.isEmpty() || open.any { it(unit) } }
    }

    /** What is not to be learned: only activities that are never done have it, or none that learns is ever done. */
    private fun stopped(n: Int, all: List<Activity>, filling: Filling): (Offered) -> Boolean {
        val (never, others) = all.filter { it.action == Action.LEARN }.partition { it.perWeek == 0 }
        if (never.isEmpty()) return { false }
        val isStopped = never.map { sectionsOf(n, it, filling) }
        val isOpen = others.map { sectionsOf(n, it, filling) }
        return { unit -> isOpen.none { it(unit) } && (isOpen.isEmpty() || isStopped.any { it(unit) }) }
    }

    /** The new items that a practice can ask, each with its unit: nothing that has yet to be read, or is stopped. */
    private fun newOf(n: Int, filling: Filling, activity: Activity, all: List<Activity>): Sequence<Pair<Offered, Int>> {
        val isInside = courses[n].material.itemsWithin(activity.from)
        val isStopped = stopped(n, all, filling)
        return unitsOf(n, filling)
            .filter { it.of.reading == NONE || courses[n].state.dayRead[it.of.reading] != LONG_AGO }
            .filterNot(isStopped)
            .flatMap { unit -> unit.items.filter { isInside[it] }.map { unit to it } }
    }

    /** How many reviews of a course are due on a day, according to what is [known] of each item. */
    fun countDue(n: Int, day: Int, known: (Int) -> KnownItem? = courses[n].state::known): Int =
        courses[n].material.items.indices.count { item ->
            val own = known(item)
            own != null && own.isAnswered && own.due <= day && isInPlan(courses[n], item, own)
        }

    /** What is due, in the order in which it is reviewed. */
    private fun dueOn(day: Int, wholeDay: Long): List<Candidate> {
        val all = ArrayList<Candidate>()
        for (n in courses.indices) {
            val course = courses[n]
            for (item in course.material.items.indices) {
                val known = course.state.known(item) ?: continue
                if (!known.isAnswered || known.due > day || !isInPlan(course, item, known)) continue
                all += candidate(n, item, known, day, wholeDay)
            }
        }
        all.sortWith(ReviewOrder)
        return all
    }

    /**
     * Of the long ones, the one that has waited longest takes the place of the first of them, and so on. Often only one
     * fits in a day, and otherwise the one that is worst remembered, or matters less, could wait for ever.
     */
    private fun oldestLongFirst(due: List<Candidate>): List<Candidate> {
        val long = due.filter { it.isLong }.sortedBy { it.due }.iterator()
        return due.map { if (it.isLong) long.next() else it }
    }

    private fun isInPlan(course: PlannedCourse, item: Int, known: KnownItem?): Boolean =
        course.order.isStudied[item] && known?.isExcluded != true && course.state.canBeAsked(item)

    private fun candidate(n: Int, item: Int, known: KnownItem, day: Int, wholeDay: Long): Candidate {
        val course = courses[n]
        val recall = course.state.recall(known, day)
        val exercise = course.state.choose(item, numbers.earlyApply)
        val milliseconds = course.state.times.toAsk(exercise, recall / MILLIONTHS)
        return Candidate(
            n, item, course.material.priorityOf[item], recall, exercise, milliseconds,
            course.state.times.toAsk(exercise, 1.0), known.due,
            isLong(course, exercise, wholeDay),
        )
    }

    private fun isLong(course: PlannedCourse, exercise: Int, wholeDay: Long): Boolean {
        val milliseconds = course.state.times.toAsk(exercise, 1.0)
        return milliseconds > wholeDay || milliseconds > wholeDay * numbers.longReview &&
            milliseconds > numbers.minutesOfLongReview * MILLISECONDS_OF_A_MINUTE
    }

    /** By priority, and then the best remembered first. */
    private val ReviewOrder = Comparator<Candidate> { one, other ->
        when {
            one.priority != other.priority -> other.priority.compareTo(one.priority)
            one.recall != other.recall -> other.recall.compareTo(one.recall)
            else -> byName(one, other)
        }
    }

    /** The worst remembered first. */
    private val LeftoverOrder = Comparator<Candidate> { one, other ->
        if (one.recall != other.recall) one.recall.compareTo(other.recall) else byName(one, other)
    }

    private fun byName(one: Candidate, other: Candidate): Int {
        if (one.course != other.course) return one.course.compareTo(other.course)
        val items = courses[one.course].material.items
        return items[one.item].id.compareTo(items[other.item].id)
    }

    // Reviews

    private fun addReviews(filling: Filling, due: List<Candidate>, canLongGoFirst: Boolean = true) {
        val pending = due.filter { !filling.isTaken[it.course][it.item] }
        val before = filling.left
        var left = filling.left
        val fits = BooleanArray(pending.size)
        var isAnyLongIn = filling.isAnyLong
        for (n in pending.indices) {
            val one = pending[n]
            // The only long one is given what it takes if it is recalled. With the rest, it might never fit.
            if (one.milliseconds > left && !(one.isLong && !isAnyLongIn && one.leastMilliseconds <= left)) continue
            fits[n] = true
            left -= one.milliseconds
            isAnyLongIn = isAnyLongIn || one.isLong
        }
        val long = pending.indices.firstOrNull { pending[it].isLong }
        if (long != null && canLongGoFirst && !isAnyLongIn && before > 0 && !wasAnyLongDone(filling)) {
            filling.add(pending[long], PlanPart.REVIEWS)
            for (n in pending.indices) if (n != long && pending[n].milliseconds <= filling.left) {
                filling.add(pending[n], PlanPart.REVIEWS)
            }
            return
        }
        for (n in pending.indices) if (fits[n]) filling.add(pending[n], PlanPart.REVIEWS)
    }

    private fun wasAnyLongDone(filling: Filling): Boolean = courses.any { course ->
        course.material.exercises.indices.any {
            course.state.dayAsked[it] in filling.day - numbers.daysBetweenLongReviews..filling.day &&
                (isLong(course, it, filling.wholeDay) || course.state.times.toAsk(it, 1.0) > filling.forReviews)
        }
    }

    // Activities

    private fun addFixed(filling: Filling, due: List<Candidate>) {
        for (n in courses.indices) for (activity in courses[n].activities.dueOn(filling.day)) {
            if (activity.fixed != true) continue
            // It has its place although another one has taken all the time.
            val limit = Limit(activity, filling.left, doneOf(n, activity, filling))
            when (activity.action) {
                Action.EXTERNAL -> addExternal(filling, n, activity)
                Action.PRACTICE -> addPractice(filling, n, activity, due)
                Action.REVIEW -> {
                    val isInside = courses[n].material.itemsWithin(activity.from)
                    for (one in due) {
                        if (one.course != n || !isInside[one.item] || filling.isTaken[n][one.item]) continue
                        if (limit.takes(one.milliseconds, 1)) filling.add(one, PlanPart.FIXED, activity.id)
                    }
                }
                Action.LEARN -> {
                    val isInside = sectionsOf(n, activity, filling)
                    val others = learningBefore(n, activity, filling.day).map { sectionsOf(n, it, filling) }
                    for (unit in unitsOf(n, filling)) {
                        if (!isInside(unit) || others.any { it(unit) }) continue
                        if (!limit.takes(unit.milliseconds, max(1, unit.items.size), unit.isBegun)) break
                        filling.add(n, unit, PlanPart.FIXED, activity.id)
                    }
                }
            }
        }
    }

    /** What was already done today of what an activity asks, or is before it in the plan. */
    private class DoneOf(val things: Int, val milliseconds: Long)

    private fun doneOf(n: Int, activity: Activity, filling: Filling): DoneOf {
        val done = filling.done!!
        val own = filling.entries.filter { it.course == courses[n].id && it !is PlannedActivity }
        if (done.isNothing && own.isEmpty()) return DoneOf(0, 0)
        val reach = reachOf(n, activity, filling.day)
        val before = plannedOf(n, activity, own, reach, filling.day)
        if (done.isNothing) return before
        val state = courses[n].state
        val material = state.material
        var things = before.things
        var milliseconds = before.milliseconds
        for (item in material.items.indices) if (reach.items[item]) {
            val isLearnedToday = state.dayLearned[item] == filling.day
            val isAnswered = isAnsweredOn(state, item, filling.day)
            val isCounted = when (activity.action) {
                Action.LEARN -> isLearnedToday
                Action.REVIEW -> isAnswered && !isLearnedToday
                else -> isAnswered
            }
            if (isCounted) things++
            // What was shown and has not been asked has taken its time, and is still to be asked.
            val isOnlyShown = activity.action != Action.REVIEW && !state.isAnswered(item)
            if (isCounted || isOnlyShown) milliseconds += done.ofItems[n][item]
        }
        for (reading in material.readings.indices) if (reach.readings[reading]) {
            if (material.isOnlyRead[reading] && state.dayRead[reading] == filling.day) things++
            milliseconds += done.ofReadings[n][reading]
        }
        return DoneOf(things, milliseconds)
    }

    /** What counts for an activity. Only to learn does it matter how long a reading takes. */
    private class Reach(val items: BooleanArray, val readings: BooleanArray)

    /** What is of an earlier activity that also learns is not of this one: each thing is of the first that has it. */
    private fun reachOf(n: Int, activity: Activity, day: Int): Reach {
        val material = courses[n].material
        val own = allThatHas(n, activity, day)
        if (activity.action != Action.LEARN) return own
        for (other in learningBefore(n, activity, day)) {
            val taken = allThatHas(n, other, day)
            for (item in material.items.indices) if (taken.items[item]) own.items[item] = false
            for (reading in material.readings.indices) if (taken.readings[reading]) own.readings[reading] = false
        }
        return own
    }

    /** The others of today that learn and go before. Those that are fixed are apart. */
    private fun learningBefore(n: Int, activity: Activity, day: Int): List<Activity> =
        courses[n].activities.turnsOn(day).takeWhile { it.id != activity.id }
            .filter { it.action == Action.LEARN && (it.fixed == true) == (activity.fixed == true) }

    private fun allThatHas(n: Int, activity: Activity, day: Int): Reach {
        val state = courses[n].state
        val material = state.material
        val items = material.itemsWithin(activity.from).copyOf()
        val readings = BooleanArray(material.readings.size)
        if (activity.action != Action.LEARN) return Reach(items, readings)
        val chosen = activity.from?.let(material::within)
        for (reading in readings.indices) {
            readings[reading] = chosen == null || isWithin(chosen, material.sectionOfReading[reading]) ||
                material.itemsOfReading[reading].any {
                    items[it] && (state.dayLearned[it] == day ||
                        !state.isAnswered(it) && isInPlan(courses[n], it, state.known(it)))
                }
            // A reading is learned whole, so with one of its new items inside, the others are too.
            if (readings[reading]) for (item in material.itemsOfReading[reading]) items[item] = true
        }
        return Reach(items, readings)
    }

    private fun isWithin(chosen: BooleanArray, section: Int) = section != NONE && chosen[section]

    /** What is planned counts as done: if the plan is made again in the middle of the day, the same has to come out. */
    private fun plannedOf(n: Int, activity: Activity, own: List<PlanEntry>, reach: Reach, day: Int): DoneOf {
        val material = courses[n].material
        var things = 0
        var milliseconds = 0L
        for (entry in own) when (entry) {
            is PlannedReview -> if (activity.action != Action.LEARN && reach.items[material.item(entry.item)]) {
                things++
                milliseconds += entry.milliseconds
            }
            is PlannedUnit -> {
                val inside = entry.items.map(material::item).filter { reach.items[it] }
                val reading = entry.reading?.let(material::reading) ?: NONE
                val isIts = inside.isNotEmpty() || reading != NONE && reach.readings[reading]
                if (activity.action == Action.LEARN && isIts) {
                    things += max(1, inside.size)
                    milliseconds += entry.milliseconds
                }
                // A practice only asks, so it does not matter to it how long the reading takes.
                if (activity.action == Action.PRACTICE) {
                    things += inside.size
                    milliseconds += timeOf(courses[n], inside, reading, day, isReadToo = false)
                }
            }
            is PlannedActivity -> Unit
        }
        return DoneOf(things, milliseconds)
    }

    /** How much of a fixed activity goes in: what it says, what fits and, in any case, the first thing. */
    private class Limit(activity: Activity, private var left: Long, done: DoneOf) {
        private var things =
            (activity.count ?: if (activity.minutes == null && activity.action == Action.LEARN) 1 else null)
                ?.minus(done.things)
        private var time = activity.minutes?.let { it * MILLISECONDS_OF_A_MINUTE - done.milliseconds }
        private var isFirst = done.things == 0

        /** The rest of what was begun today went in whole, so it is not measured again. */
        fun takes(milliseconds: Long, count: Int, isBegun: Boolean = false): Boolean {
            if (!isBegun && things?.let { it <= 0 } == true) return false
            val fits = milliseconds <= left && (isBegun || time?.let { milliseconds <= it } ?: true)
            if (!fits && !isFirst) return false
            isFirst = false
            left -= milliseconds
            time = time?.minus(milliseconds)
            things = things?.minus(count)
            return true
        }
    }

    private fun addActivities(filling: Filling, due: List<Candidate>) {
        for (n in courses.indices) for (activity in courses[n].activities.dueOn(filling.day)) {
            if (activity.fixed == true || filling.left <= 0) continue
            when (activity.action) {
                Action.EXTERNAL -> addExternal(filling, n, activity)
                Action.PRACTICE -> addPractice(filling, n, activity, due)
                else -> Unit
            }
        }
    }

    private fun addExternal(filling: Filling, n: Int, activity: Activity) {
        if (!courses[n].order.isAnyStudied(activity.from?.let(courses[n].material::within))) return
        val exercise = if (activity.from == null) NONE else externalOf(courses[n], activity)
        val own = if (exercise == NONE) null else courses[n].material.exercises[exercise]
        val minutes = activity.minutes ?: (own?.task as? retentiva.course.Task.External)?.minutes
            ?: numbers.minutesOfExternal
        val milliseconds = minutes * MILLISECONDS_OF_A_MINUTE
        val missing = courses[n].activities.missingThisWeek(activity, filling.day)
        val canWait = activity.fixed != true || longDaysLeft(filling.day, milliseconds) >= missing
        if (milliseconds > filling.left && canWait) return
        filling.entries += PlannedActivity(
            courses[n].id, if (activity.fixed == true) PlanPart.FIXED else PlanPart.ACTIVITIES, activity.id,
            milliseconds, own?.id,
        )
        filling.left -= milliseconds
    }

    /** On how many of the later days of the week something that long fits. */
    private fun longDaysLeft(day: Int, milliseconds: Long): Int =
        (dayOfWeek(day) + 1 until DAYS_OF_A_WEEK).count { study.minutes[it] * MILLISECONDS_OF_A_MINUTE >= milliseconds }

    /** What the engine does not grade, of the sections of an activity: what has gone longest without being done. */
    private fun externalOf(course: PlannedCourse, activity: Activity): Int {
        val material = course.material
        val isInside = material.itemsWithin(activity.from)
        val last = HashMap<Int, Double>()
        for (one in course.state.activities) if (one.exercise != NONE) last[one.exercise] = one.place
        return material.exercises.indices.filter { exercise ->
            val item = material.itemOf[exercise]
            val own = material.exercises[exercise]
            // What the learner has set aside is not proposed either.
            item != NONE && isInside[item] && own.task is retentiva.course.Task.External && own.retired != true &&
                material.items[item].retired != true && !course.state.isWithdrawn[exercise] &&
                course.order.isStudied[item] && course.state.known(item)?.isExcluded != true
        }.minByOrNull { last[it] ?: NEVER_ASKED } ?: NONE
    }

    private fun addPractice(filling: Filling, n: Int, activity: Activity, due: List<Candidate>) {
        val course = courses[n]
        val state = course.state
        val isInside = course.material.itemsWithin(activity.from)
        val part = if (activity.fixed == true) PlanPart.FIXED else PlanPart.ACTIVITIES
        val count = activity.count ?: if (activity.minutes == null) numbers.questionsOfPractice else Int.MAX_VALUE
        val done = doneOf(n, activity, filling)
        var things = count - done.things
        var time = activity.minutes?.let { it * MILLISECONDS_OF_A_MINUTE - done.milliseconds } ?: Long.MAX_VALUE
        var isFirst = done.things == 0

        /** Whether it takes its time. Without room for one more, nothing else goes in. */
        fun takes(milliseconds: Long): Boolean {
            val fits = milliseconds <= min(filling.left, time)
            // What is fixed has at least its first question.
            if (things <= 0 || !fits && !(isFirst && part == PlanPart.FIXED)) return false
            isFirst = false
            things--
            if (time != Long.MAX_VALUE) time -= milliseconds
            return true
        }
        for (one in due) {
            if (one.course != n || !isInside[one.item] || filling.isTaken[n][one.item]) continue
            if (takes(one.milliseconds)) filling.add(one, part, activity.id)
        }
        for ((unit, item) in newOf(n, filling, activity, course.activities.on(filling.day))) {
            if (filling.isTaken[n][item]) continue
            val one = Offered(
                NewUnit(NONE, intArrayOf(item), unit.of.section, unit.of.priority), listOf(item),
                state.material.isIntroduced[item] && !state.wasJustShown(item, filling.day),
                timeOf(course, listOf(item), NONE, filling.day),
            )
            if (takes(one.milliseconds)) filling.add(n, one, part, activity.id)
        }
        if (things <= 0) return
        for (one in known(n, filling, isInside)) if (takes(one.milliseconds)) filling.add(one, part, activity.id)
    }

    private fun isAnsweredOn(state: CourseState, item: Int, day: Int) =
        state.known(item)?.let { it.isAnswered && it.lastDay == day } == true

    // New material

    private fun lastNewDay(n: Int, day: Int): Int {
        val state = courses[n].state
        var last = LONG_AGO
        for (item in state.material.items.indices) {
            val seen = state.known(item)?.takeIf { it.isKnown }?.firstSeen ?: continue
            if (seen in last + 1..day) last = seen
        }
        for (read in state.dayRead) if (read in last + 1..day) last = read
        return last
    }

    /**
     * What is left to learn of a course, in its order, and first what was already shown. It is looked for little by
     * little, because a day only needs the first ones.
     */
    private fun unitsOf(n: Int, filling: Filling): Sequence<Offered> = sequence {
        val course = courses[n]
        for (wasShown in listOf(true, false)) for (unit in course.order.units) {
            if (wasShown(course, unit, filling.day) == wasShown && isLeft(course, n, unit, filling)) {
                yield(offered(course, n, unit, filling, wasShown))
            }
        }
    }

    /** Whether it was given to read, or its introduction was shown, today or the day before. */
    private fun wasShown(course: PlannedCourse, unit: NewUnit, day: Int): Boolean =
        course.state.isLately(lastShown(course.state, unit), day)

    private fun lastShown(state: CourseState, unit: NewUnit): Int =
        if (unit.reading != NONE) state.dayRead[unit.reading] else state.dayShown[unit.items[0]]

    /** Whether there is something to ask of it or, if it is only read or was left halfway, it has yet to be read. */
    private fun isLeft(course: PlannedCourse, n: Int, unit: NewUnit, filling: Filling): Boolean {
        if (unit.reading != NONE && filling.isRead[n][unit.reading]) return false
        if (unit.items.any { isNew(course, n, it, filling) }) return true
        return unit.reading != NONE && course.order.isReadingStudied[unit.reading] &&
            course.state.dayRead[unit.reading] == LONG_AGO &&
            (course.material.isOnlyRead[unit.reading] || course.state.isHalfRead(unit.reading))
    }

    /** Whether it was asked today for the first time, or that is before in the plan. */
    private fun isNewToday(n: Int, asked: Int, filling: Filling): Boolean {
        val state = courses[n].state
        return state.dayLearned[asked] == filling.day || filling.isTaken[n][asked] && !state.isAnswered(asked)
    }

    private fun isNew(course: PlannedCourse, n: Int, item: Int, filling: Filling): Boolean {
        if (filling.isTaken[n][item]) return false
        val known = course.state.known(item)
        return known?.isAnswered != true && isInPlan(course, item, known)
    }

    private fun offered(course: PlannedCourse, n: Int, unit: NewUnit, filling: Filling, wasShown: Boolean): Offered {
        val items = unit.items.filter { isNew(course, n, it, filling) }
        val hasToBeShown = !wasShown && (unit.reading != NONE || course.material.isIntroduced[unit.items[0]])
        val isBegun = lastShown(course.state, unit) == filling.day || unit.items.any { isNewToday(n, it, filling) }
        return Offered(unit, items, hasToBeShown, timeOf(course, items, unit.reading, filling.day), isBegun)
    }

    /** To show what is new, if it has to be, and to ask it for the first time. */
    private fun timeOf(
        course: PlannedCourse, items: List<Int>, reading: Int, day: Int, isReadToo: Boolean = true,
    ): Long {
        val state = course.state
        var sum = 0L
        val isRead = reading != NONE && !state.isLately(state.dayRead[reading], day)
        if (isRead && isReadToo) sum += state.times.toRead[reading]
        for (item in items) {
            val isShownAlone = reading == NONE && course.material.isIntroduced[item]
            if (isShownAlone && !state.wasJustShown(item, day)) sum += state.times.toIntroduce[item]
            sum += state.times.first[state.chooseFirst(item, isRead, numbers.earlyApply)]
        }
        return sum
    }

    /** How much new material a course has had lately. The turns go to the one with the least. */
    private fun newThingsBefore(n: Int, day: Int): Int {
        val state = courses[n].state
        val lately = day - numbers.daysOfTurns + 1..day
        return state.material.items.indices.count { wasSeenLately(state, it, day) } +
            state.dayRead.indices.count { state.material.isOnlyRead[it] && state.dayRead[it] in lately }
    }

    private fun wasSeenLately(state: CourseState, item: Int, day: Int): Boolean {
        val known = state.known(item)
        return known != null && known.isKnown && known.firstSeen in day - numbers.daysOfTurns + 1..day
    }

    /** Whose turn it is: the course that has had the least, and then the one that has gone longest without any. */
    private inner class Turns(filling: Filling) {
        private val before = IntArray(courses.size) { newThingsBefore(it, filling.day) }
        val last = IntArray(courses.size) { n ->
            if (filling.newThings[n] > 0) filling.day else lastNewDay(n, filling.day)
        }
        val order = compareBy<Int>({ before[it] + filling.forTurns[it] }, { last[it] })

        /** Once the activities are in, and before anything else that is new. */
        val atFirst: List<Int> = courses.indices.sortedWith(order)
    }

    /**
     * How far each course goes with new material: all of the time, or less if the learner is failing more than the
     * target allows.
     */
    private fun shareOf(n: Int): Double {
        // Those of what is no longer studied would hold it back for ever.
        val reviews = courses[n].state.reviews.filter { isStudied(n, it.item) }
        if (!study.limitsNewMaterial || reviews.size < numbers.fewestReviews) return 1.0
        val last = reviews.subList(max(0, reviews.size - numbers.lastReviews), reviews.size)
        val target = last.sumOf { it.target } / last.size
        val shortfall = target - last.count { it.isRecalled }.toDouble() / last.size
        return (1 - shortfall / numbers.shortfall).coerceIn(0.0, 1.0)
    }

    /** Which units a `learn` activity has: those with something in its sections that was new when the day began. */
    private fun sectionsOf(n: Int, activity: Activity, filling: Filling): (Offered) -> Boolean {
        val from = activity.from ?: return { true }
        val material = courses[n].material
        val chosen = material.within(from)
        val isInside = material.itemsWithin(from)
        return { unit ->
            isWithin(chosen, unit.of.section) || unit.items.any { isInside[it] } ||
                unit.of.items.any { isInside[it] && isNewToday(n, it, filling) }
        }
    }

    /** What a `learn` activity still admits today. */
    private inner class Learning(
        n: Int, activity: Activity, filling: Filling,
        /** What comes after something that does not go in would lose its order. */
        private var isOver: Boolean,
    ) {
        val isInside = sectionsOf(n, activity, filling)
        private val done = doneOf(n, activity, filling)
        private var things = activity.count?.minus(done.things)
        private var time = activity.minutes?.let { it * MILLISECONDS_OF_A_MINUTE - done.milliseconds }
        private var isFirst = done.things == 0

        fun admits(unit: Offered): Boolean {
            val isAny = things?.let { it > 0 } ?: true
            val fits = isFirst || time?.let { unit.milliseconds <= it } ?: true
            // The rest of what was begun today went in whole, so it is not measured again.
            if (!unit.isBegun && !(isAny && fits)) isOver = true
            return !isOver
        }

        fun take(unit: Offered) {
            things = things?.minus(max(1, unit.items.size))
            time = time?.minus(unit.milliseconds)
            isFirst = false
        }
    }

    /** The next unit of a course that some activity of today admits. */
    private inner class NextUnits(private val n: Int, private val filling: Filling) {
        private val learn = courses[n].activities.on(filling.day).filter { it.action == Action.LEARN }
        private val due = courses[n].activities.dueOn(filling.day).map { it.id }
        private val turns = courses[n].activities.turnsOn(filling.day)
            .filter { it.action == Action.LEARN && it.fixed != true }

        // What is of one that was already done does not pass to the next one.
        private val open = turns.map { it to Learning(n, it, filling, isOver = it.id !in due) }
        private val units = unitsOf(n, filling).iterator()
        private var next: Offered? = null

        /** Only if it has to be known how many times it was done. */
        fun activityOf(unit: Offered): String? =
            open.firstOrNull { it.second.isInside(unit) }?.first?.takeIf { it.perWeek != null }?.id

        fun peek(): Offered? {
            while (next == null && units.hasNext()) {
                val unit = units.next()
                val own = open.firstOrNull { it.second.isInside(unit) }?.second
                if (learn.isEmpty() || own != null && own.admits(unit)) next = unit
            }
            return next
        }

        fun take() {
            val unit = next ?: return
            open.firstOrNull { it.second.isInside(unit) }?.second?.take(unit)
            next = null
        }
    }

    private fun addNew(filling: Filling, done: DoneToday, turns: Turns): NewWaits? {
        val next = courses.indices.map { NextUnits(it, filling) }
        val isOpen = BooleanArray(courses.size) { true }
        val excess = excessOf(filling)
        val available = filling.left + done.onNew.sum()
        val used = done.onNew.copyOf()
        val isFirst = BooleanArray(courses.size) {
            lastNewDay(it, filling.day) != filling.day && filling.newThings[it] == 0
        }
        val shares = DoubleArray(courses.size, ::shareOf)
        var why = NewWaits.NOT_ITS_TURN
        while (true) {
            val n = courses.indices.filter { isOpen[it] }.minWithOrNull(turns.order) ?: break
            val unit = next[n].peek()
            if (unit == null) {
                isOpen[n] = false
                continue
            }
            val fits = unit.milliseconds <= filling.left + excess
            val isWithinShare = shares[n] == 1.0 || isFirst[n] || unit.isBegun ||
                used[n] + unit.milliseconds <= shares[n] * available
            if (!fits || !isWithinShare) {
                if (why == NewWaits.NOT_ITS_TURN) {
                    why = if (fits) NewWaits.TOO_MANY_FAILURES else NewWaits.TOO_LONG
                }
                isOpen[n] = false
                continue
            }
            filling.add(n, unit, PlanPart.NEW, next[n].activityOf(unit))
            next[n].take()
            used[n] += unit.milliseconds
            isFirst[n] = false
            turns.last[n] = filling.day
        }
        return whyNew(filling, why)
    }

    private fun excessOf(filling: Filling): Long =
        if (filling.isOver) 0 else (filling.wholeDay * numbers.excess).toLong()

    /** Why nothing new goes in, if there is something. What only goes in 0 times a week is never waiting for a turn. */
    private fun whyNew(filling: Filling, reason: NewWaits): NewWaits? = when {
        filling.newThings.any { it > 0 } -> null
        courses.indices.any { n -> isAnyNew(n, filling) { it.perWeek != 0 } } -> reason
        courses.indices.any { n -> isAnyNew(n, filling) { true } } -> NewWaits.NOT_ITS_TURN
        else -> null
    }

    private class Room(val course: Int, val unit: Offered, val activity: String?)

    /** Something new that would never go in after the reviews, and for which room is made. */
    private fun roomFor(start: Filling, filled: Filled, canAnyGoIn: Boolean): Room? {
        val usual = filled.filling
        val inTurn = filled.turns!!.atFirst
        val day = start.day
        val excess = excessOf(start)
        if (canAnyGoIn && usual.newThings.all { it == 0 }) for (n in inTurn) {
            val next = NextUnits(n, start)
            next.peek()?.let { return Room(n, it, next.activityOf(it)) }
        }
        for (n in inTurn) {
            val last = lastNewDay(n, day)
            // It would take the place of what goes in for a course whose turn is before, which might never start.
            if (last == day || usual.newThings[n] > 0) return null
            val next = NextUnits(n, start)
            val unit = next.peek() ?: continue
            if (unit.milliseconds <= usual.left + excess) continue
            val waited = if (last == LONG_AGO) Int.MAX_VALUE else day - last
            val fitsAnotherDay = study.minutes.any { it * MILLISECONDS_OF_A_MINUTE >= unit.milliseconds }
            val isTime = wasShown(courses[n], unit.of, day) || waited >= numbers.daysToWaitForALongerDay ||
                waited >= numbers.daysToWait && (unit.milliseconds <= start.wholeDay || !fitsAnotherDay)
            if (isTime) return Room(n, unit, next.activityOf(unit))
        }
        return null
    }

    // Leftover minutes

    /** What is known and is not due, the worst remembered first. */
    private fun known(n: Int, filling: Filling, isInside: BooleanArray?): List<Candidate> {
        val all = ArrayList<Candidate>()
        forEachKnown(n, filling, isInside) { item, known ->
            all += candidate(n, item, known, filling.day, filling.wholeDay)
        }
        all.sortWith(LeftoverOrder)
        return all
    }

    /** Without [isInside], everywhere. A fixed schedule would move on if it were asked early. */
    private inline fun forEachKnown(n: Int, filling: Filling, isInside: BooleanArray?, use: (Int, KnownItem) -> Unit) {
        val course = courses[n]
        for (item in course.material.items.indices) {
            if (filling.isTaken[n][item] || isInside != null && !isInside[item]) continue
            val known = course.state.known(item) ?: continue
            if (!known.isAnswered || known.due <= filling.day || known.lastDay == filling.day) continue
            if (course.state.isInFixedSchedule(item)) continue
            if (isInPlan(course, item, known)) use(item, known)
        }
    }

    private fun addLeftover(filling: Filling) {
        val least = courses.minOf { it.state.times.least }
        for (one in worstRemembered(filling)) {
            if (one.milliseconds <= filling.left) filling.add(one, PlanPart.LEFTOVER)
            // Not even the shortest question fits.
            if (filling.left < least) return
        }
    }

    /**
     * What is known and is not due in every course, the worst remembered first. Nearly always a few of them are enough,
     * so the others are not put in order: a year of rehearsals would take much longer.
     */
    private fun worstRemembered(filling: Filling): Sequence<Candidate> = sequence {
        val first = Farthest(FEW)
        for (n in courses.indices) {
            forEachKnown(n, filling, null) { item, known -> first.add(n, item, timesPassed(known, filling.day)) }
        }
        val chosen = first.all { n, item ->
            candidate(n, item, courses[n].state.known(item)!!, filling.day, filling.wholeDay)
        }.sortedWith(LeftoverOrder)
        if (first.count <= FEW) return@sequence yieldAll(chosen)
        // The last of these can be tied with one that was left out.
        val limit = chosen.last().recall
        yieldAll(chosen.filter { it.recall < limit })
        val others = courses.indices.flatMap { known(it, filling, null) }.filter { it.recall >= limit }
        yieldAll(others.sortedWith(LeftoverOrder))
    }

    /** How many times what an item lasts has gone by. The more, the worse it is remembered. */
    private fun timesPassed(known: KnownItem, day: Int): Double = known.daysSince(day) / known.lasts

    /** The few items for which more time has gone by, among many. */
    private class Farthest(private val size: Int) {
        private val times = DoubleArray(size)
        private val courses = IntArray(size)
        private val items = IntArray(size)
        private var used = 0
        var count = 0
            private set

        /** The one with the least time is always the first, and each one has less than the two that hang from it. */
        fun add(course: Int, item: Int, time: Double) {
            count++
            var n: Int
            if (used < size) {
                n = used++
                while (n > 0 && times[(n - 1) / 2] > time) {
                    move((n - 1) / 2, n)
                    n = (n - 1) / 2
                }
            } else {
                if (time <= times[0]) return
                n = 0
                while (true) {
                    var next = 2 * n + 1
                    if (next >= size) break
                    if (next + 1 < size && times[next + 1] < times[next]) next++
                    if (times[next] >= time) break
                    move(next, n)
                    n = next
                }
            }
            times[n] = time
            courses[n] = course
            items[n] = item
        }

        private fun move(from: Int, to: Int) {
            times[to] = times[from]
            courses[to] = courses[from]
            items[to] = items[from]
        }

        fun all(use: (Int, Int) -> Candidate): List<Candidate> = List(used) { use(courses[it], items[it]) }
    }

    private fun planOf(
        filling: Filling, done: DoneToday, left: Long, due: List<Candidate>, whyReviews: ReviewsWait, whyNew: NewWaits?,
    ): DayPlan {
        val waiting = due.filter { !filling.isTaken[it.course][it.item] }
        val others = if (isRehearsal) emptyList()
        else worstRemembered(filling).take(MOST_OTHERS).toList()
        return DayPlan(
            filling.day, filling.wholeDay, done.milliseconds, left, filling.entries,
            Waiting(
                waiting.size, waiting.sumOf { it.milliseconds }, whyReviews.takeIf { waiting.isNotEmpty() }, whyNew,
            ),
            others.map { planned(it, PlanPart.LEFTOVER) },
        )
    }

    private companion object {
        const val MILLIONTHS = 1_000_000.0

        /** More than what goes between a failure and its repetition, for several of them. */
        const val MOST_OTHERS = 60

        /** More than what fits in nearly any day. */
        const val FEW = 256
    }
}
