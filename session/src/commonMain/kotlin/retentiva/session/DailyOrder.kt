/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.session

import retentiva.plan.CourseView

/** How many other things go between showing an item and asking about it. */
private const val THINGS_IN_BETWEEN = 5

/** How many other questions go between a failure and its repetition. */
private const val QUESTIONS_IN_BETWEEN = 20

/** How many times an item is asked in a session. */
private const val MOST_TIMES = 3

/**
 * What comes next in a daily session. It only looks at the state of the session and at what is known now, so it gives
 * the same however many times it is asked.
 */
internal class DailyOrder(private val viewOf: (String) -> CourseView) {
    /** The same session with what goes on the screen now, or with nothing if it is over. */
    fun advance(state: SessionState): SessionState {
        if (state.isEnded) return state.copy(current = null)
        var now = clean(state).copy(current = null)
        // What was on the screen goes on there, if it is still to be done.
        val current = state.current?.let { clean(state.copy(pending = listOf(it))).pending.singleOrNull() }
        if (current is Pending.Ask) chosen(now, current)?.let { return now.copy(current = current.copy(exercise = it)) }
        else if (current != null) return now.copy(current = current)
        while (true) {
            val next = next(now) ?: return now.copy(current = null)
            val rest = now.pending - next
            // What fills the time in between is taken from its own list.
            val others = if (next.isLeftover) now.others.filter { it != next } else now.others
            now = now.copy(pending = rest, others = others)
            when (next) {
                is Pending.Show -> {
                    val pieces = piecesOf(now, next)
                    if (pieces != null) {
                        now = now.copy(pending = pieces + now.pending)
                        continue
                    }
                    return now.copy(current = next)
                }
                is Pending.Ask -> {
                    val chosen = chosen(now, next) ?: continue
                    return now.copy(current = next.copy(exercise = chosen))
                }
                else -> return now.copy(current = next)
            }
        }
    }

    /** What is still to be done, with what is on the screen. */
    fun left(state: SessionState): List<Pending> =
        clean(state.copy(pending = listOfNotNull(state.current) + state.pending)).pending

    private fun chosen(state: SessionState, ask: Pending.Ask): String? {
        val view = viewOf(ask.course)
        ask.exercise?.takeIf(view::canBeUsed)?.let { return it }
        return view.choose(ask.item, state.askedOf(ask.course, ask.item)?.exercises.orEmpty())?.id
    }

    /** Without what no longer has to be done: it was answered elsewhere, set aside, or is not in the course. */
    private fun clean(state: SessionState): SessionState {
        fun isLeft(item: String, course: String) = canBeAsked(state, item, course)
        val pending = ArrayList<Pending>()
        for (one in state.pending) when (one) {
            is Pending.Ask -> if (isToBeAsked(state, one)) pending += one
            is Pending.Show -> {
                val view = viewOf(one.course)
                if (one.reading != null) {
                    // What was answered stays in the list, so that it is known later that it was.
                    val items = one.items.filter { isLeft(it, one.course) || view.isAnswered(it) }
                    val isThere = view.reading(one.reading) != null
                    if (isThere && isWanted(state, one, items)) pending += one.copy(items = items)
                } else if (one.items.any { isLeft(it, one.course) && !view.isAnswered(it) }) pending += one
            }
            is Pending.Do -> if (!viewOf(one.course).isOverOn(one.activity, state.day)) pending += one
            is Pending.Compare -> {
                if (isLeft(one.item, one.course) && viewOf(one.course).item(one.other) != null) pending += one
            }
        }
        // What was shown in the meantime, here or on another device, is only waiting for its questions.
        val shown = pending.map { one ->
            val isShown = one is Pending.Show && !one.isNow && one.from == 0 && !isToBeShown(one, state.day)
            if (isShown) null else one
        }
        return state.copy(pending = shown.filterNotNull())
    }

    /** A reading of which no item is left is not given to read, unless it is already under way. */
    private fun isWanted(state: SessionState, show: Pending.Show, left: List<String>): Boolean {
        if (show.items.isEmpty() || left.isNotEmpty()) return true
        if (show.items.any { state.askedOf(show.course, it) != null }) return true
        // It has been begun if its first piece is no longer to come.
        return (state.pending + listOfNotNull(state.current)).none {
            it is Pending.Show && it.course == show.course && it.reading == show.reading && it.from == 0
        }
    }

    // Whoever practices chooses the items, also what was set aside or has already been answered today.
    private fun canBeAsked(state: SessionState, item: String, course: String): Boolean {
        val view = viewOf(course)
        val isChosen = state.type == SessionType.PRACTICE
        return view.item(item) != null && (isChosen || !view.isExcluded(item)) && view.choose(item) != null
    }

    private fun isToBeAsked(state: SessionState, ask: Pending.Ask): Boolean {
        val isChosen = state.type == SessionType.PRACTICE
        val isDone = !ask.isRepeat && viewOf(ask.course).isAnsweredOn(ask.item, state.day)
        return (isChosen || !isDone) && canBeAsked(state, ask.item, ask.course)
    }

    private fun isToBeShown(show: Pending.Show, day: Int): Boolean {
        val view = viewOf(show.course)
        return if (show.reading != null) !view.wasReadOn(show.reading, day)
        else show.items.any { view.hasToBeShown(it, day) }
    }

    private fun next(state: SessionState): Pending? {
        val now = state.pending.firstOrNull { it.isNow }
        if (now?.isBegun == true) return now
        if (state.isTimeOver) return null
        (state.pending.firstOrNull { it.isBack } ?: now)?.let { return it }
        val asks = state.pending.filterIsInstance<Pending.Ask>()
        val ready = asks.filter { it.isRepeat && it.isReady(state) }
        ready.firstOrNull { !isRelated(state, it) }?.let { return it }
        val planned = plannedOf(state)
        if (planned != null && (planned !is Pending.Ask || !isRelated(state, planned))) return planned
        // Better related than waiting.
        (ready.firstOrNull() ?: planned)?.let { return it }
        val waiting = asks.filter { !it.isLeftover }
        // There can be thousands of the others, and nearly always one of the first is enough.
        val others = if (waiting.isEmpty() || state.limit == null) emptySequence() else state.others.asSequence()
        val leftover = asks.asSequence().filter { it.isLeftover && it.isReady(state) } +
            others.filter { it.isReady(state) && isToBeAsked(state, it) }
        val filler = leftover.firstOrNull { !isRelated(state, it) } ?: leftover.firstOrNull()
        if (filler != null && (waiting.isEmpty() || fits(state, filler, waiting))) return filler
        // Nothing of the plan is left unasked, although it has not waited enough.
        val left = waiting.ifEmpty { asks }
        val first = left.filter { !isRelated(state, it) }.minByOrNull { it.isWaitingFor(state) }
        return first ?: left.minByOrNull { it.isWaitingFor(state) }
    }

    /** Whether there is time for a question of those that fill the time, and for all that has yet to come back. */
    private fun fits(state: SessionState, filler: Pending.Ask, waiting: List<Pending.Ask>): Boolean {
        val limit = state.limit ?: return true
        return state.used + filler.milliseconds + waiting.sumOf { timeOf(state, it) } <= limit
    }

    /** With what is known now, since an answer can change the exercise. */
    private fun timeOf(state: SessionState, ask: Pending.Ask): Long {
        val asked = state.askedOf(ask.course, ask.item)?.exercises.orEmpty()
        val view = viewOf(ask.course)
        return when {
            ask.isRepeat -> view.timeOfRepetition(ask.item, asked)
            ask.isReview -> ask.milliseconds
            else -> view.timeOfFirstQuestion(ask.item, asked)
        }
    }

    /** What the plan has and can be done now, in its order. */
    private fun plannedOf(state: SessionState): Pending? {
        val planned = state.pending.filter { it !is Pending.Ask || !it.isRepeat && !it.isLeftover }
        val place = planned.indexOfFirst { it is Pending.Show }
        val before = if (place < 0) planned else planned.subList(0, place)
        // What has not been shown yet cannot be asked, although nothing else can.
        val shows = planned.filterIsInstance<Pending.Show>()
        fun isShown(ask: Pending.Ask) = shows.none { it.course == ask.course && ask.item in it.items }
        val questions = before.filterIsInstance<Pending.Ask>()
        val isAnyActivity = before.any { it is Pending.Do }
        val isItsTurn = questions.size <= THINGS_IN_BETWEEN || questions.none { it.isReady(state) }
        if (place >= 0 && !isAnyActivity && isItsTurn) return planned[place]
        val possible = planned.filter { it is Pending.Do || it is Pending.Ask && it.isReady(state) && isShown(it) }
        return possible.firstOrNull { it !is Pending.Ask || !isRelated(state, it) } ?: possible.firstOrNull()
    }

    private fun Pending.Ask.isReady(state: SessionState) =
        state.things >= afterThings && state.questions >= (afterQuestions ?: 0)

    /** How far it is from being ready. */
    private fun Pending.Ask.isWaitingFor(state: SessionState) =
        maxOf(afterThings - state.things, (afterQuestions ?: 0) - state.questions)

    private fun isRelated(state: SessionState, ask: Pending.Ask): Boolean {
        val last = state.last ?: return false
        if (last.course != ask.course) return false
        val view = viewOf(ask.course)
        return view.kinOf(ask.item)?.let { it == view.kinOf(last.item) } == true
    }

    /**
     * A reading in several pieces, if some question comes in the middle of it: what is read before each one, the
     * question, and so on. `null` if it is read in one go.
     */
    private fun piecesOf(state: SessionState, show: Pending.Show): List<Pending>? {
        if (show.reading == null || show.isPiece) return null
        val view = viewOf(show.course)
        val passages = view.reading(show.reading)!!.passages
        val inside = show.items.filter { !view.isAnswered(it) }.mapNotNull { item ->
            val exercise = view.inReading(item).firstOrNull() ?: return@mapNotNull null
            Triple(passages.indexOfFirst { it.id == exercise.afterPassage }, item, exercise.id)
        }.sortedBy { it.first }
        if (inside.isEmpty()) return null
        fun piece(from: Int, to: Int) =
            show.copy(from = from, to = to.takeIf { it < passages.size }, isNow = true, isPiece = true)
        return buildList {
            var from = 0
            for ((passage, item, exercise) in inside) {
                if (passage >= from) add(piece(from, passage + 1))
                from = maxOf(from, passage + 1)
                add(Pending.Ask(show.course, item, show.activity, isReview = false, isNow = true, exercise = exercise))
            }
            if (from < passages.size) add(piece(from, passages.size))
        }
    }

    /** What comes after answering. [isRight] says that it does not have to come back. */
    fun answered(state: SessionState, ask: Pending.Ask, isRight: Boolean): SessionState {
        val asked = state.askedOf(ask.course, ask.item)!!
        val rest = when {
            // It has already been learned, so it is neither shown nor asked again.
            ask.isTry && isRight -> state.pending.filterNot { one ->
                one is Pending.Ask && !one.isRepeat && one.course == ask.course && one.item == ask.item ||
                    one is Pending.Show && one.reading == null && one.course == ask.course && ask.item in one.items
            }
            // In the middle of a reading, its first question has already come.
            ask.isNow && !ask.isTry -> state.pending.filterNot { one ->
                one is Pending.Ask && !one.isRepeat && one.course == ask.course && one.item == ask.item
            }
            else -> state.pending
        }
        val next = state.copy(
            pending = rest, current = null, things = state.things + 1, questions = state.questions + 1,
            last = ItemOf(ask.course, ask.item),
        )
        if (isRight || ask.isTry || asked.failures >= MOST_TIMES) return next
        val again = Pending.Ask(
            ask.course, ask.item, isReview = ask.isReview, afterQuestions = next.questions + QUESTIONS_IN_BETWEEN,
        )
        return next.copy(pending = next.pending + again)
    }

    /**
     * What is still to be done about an item after some of its answers were undone or corrected: it was [before], and
     * it is [now].
     */
    fun corrected(state: SessionState, before: AskedItem, now: AskedItem): SessionState {
        val asked = state.asked.mapNotNull {
            if (it.course != now.course || it.item != now.item) it else now.takeIf { own -> own.given.isNotEmpty() }
        }
        val next = state.copy(asked = asked)
        val first = before.ask ?: return next
        if (state.type == SessionType.PRACTICE) {
            // What was not asked for left its question on the screen, so there is nothing to bring back.
            val undone = before.given.filter { old ->
                old.isAsked && now.given.none(old::isSame)
            }
            if (undone.isEmpty()) return next
            val waiting = withoutIt(next, first)
            val back = undone.map { first.copy(exercise = it.exercise, isBack = true) }
            return waiting.copy(pending = back + waiting.pending)
        }
        if (now.given.any { it.settles }) return repeating(next, before, now, first)
        return if (before.given.any { it.settles }) backToThePlan(next, first) else next
    }

    /** There is a repetition if, and only if, the last answer calls for one. */
    private fun repeating(
        state: SessionState, before: AskedItem, asked: AskedItem, first: Pending.Ask,
    ): SessionState {
        fun isIts(one: Pending?) =
            one is Pending.Ask && one.isRepeat && one.course == asked.course && one.item == asked.item
        val last = asked.given.last { it.isAsked && !it.isFailedTry }
        if (!last.isWrong || asked.failures >= MOST_TIMES) {
            val current = state.current?.takeUnless(::isIts)
            return state.copy(current = current, pending = state.pending.filterNot(::isIts))
        }
        val again = Pending.Ask(asked.course, asked.item, isReview = first.isReview, afterQuestions = state.questions)
        // If its last answer was undone, that is the question that the learner wants to answer now.
        if (before.given.lastOrNull { it.isAsked }?.let { asked.given.none(it::isSame) } == true) {
            val waiting = withoutIt(state, first)
            return waiting.copy(pending = listOf(again.copy(isBack = true)) + waiting.pending.filterNot(::isIts))
        }
        val there = state.pending.filter(::isIts)
        // An answer that the text lacked can have added a second one. The older one leaves.
        if (there.size > 1) return state.copy(pending = state.pending - there.first())
        if (isIts(state.current) || there.isNotEmpty()) return state
        return state.copy(pending = state.pending + again)
    }

    /** As if an item had not been asked. What is on the screen goes back to its place, so that this goes before it. */
    private fun withoutIt(state: SessionState, first: Pending.Ask): SessionState {
        fun isIts(one: Pending) = one is Pending.Compare && one.course == first.course && one.item == first.item
        return state.copy(
            current = null,
            pending = (listOfNotNull(state.current) + state.pending).filterNot(::isIts),
            compared = state.compared.filterNot(::isIts),
            last = state.last?.takeUnless { it.course == first.course && it.item == first.item },
        )
    }

    /** Nothing answers for the item any more, so it is asked as if it had not been, and at once. */
    private fun backToThePlan(asked: SessionState, first: Pending.Ask): SessionState {
        val state = withoutIt(asked, first)
        val again = first.copy(exercise = null, isNow = false, isTry = false)
        var pending = state.pending
            .filterNot { it is Pending.Ask && it.course == first.course && it.item == first.item }
        val view = viewOf(first.course)
        if (canBeAsked(state, first.item, first.course) && view.hasToBeShown(first.item, state.day)) {
            val reading = view.item(first.item)!!.reading?.takeIf { view.reading(it) != null }
            val isComing = pending.any {
                it is Pending.Show && it.course == first.course &&
                    (first.item in it.items || reading != null && it.reading == reading)
            }
            pending = listOf(again) + pending
            if (!isComing) {
                val show = Pending.Show(first.course, first.activity, reading, listOf(first.item), isBack = true)
                pending = listOf(show) + pending
            }
        } else pending = listOf(again.copy(isBack = true)) + pending
        return state.copy(pending = pending)
    }

    /** What comes after showing something. */
    fun shown(state: SessionState, show: Pending.Show): SessionState {
        if (!show.isLast) return state.copy(current = null)
        val things = state.things + 1
        val view = viewOf(show.course)
        // An introduction delays its item. A reading, whatever is asked about what comes from it.
        fun waiting(ask: Pending.Ask): Pending.Ask {
            val isOfIt = ask.course == show.course &&
                if (show.reading == null) !ask.isRepeat && ask.item in show.items
                else view.item(ask.item)?.reading == show.reading
            return if (isOfIt) ask.copy(afterThings = things + THINGS_IN_BETWEEN) else ask
        }
        val pending = state.pending.map { if (it is Pending.Ask) waiting(it) else it }
        val others = state.others.map(::waiting)
        return state.copy(current = null, things = things, pending = pending, others = others, reading = 0)
    }

    /** The learner wants to try before something is shown: its items are asked first. */
    fun trying(state: SessionState, show: Pending.Show): SessionState {
        val view = viewOf(show.course)
        val tries = show.items.filter { !view.isAnswered(it) && view.choose(it) != null }
            .map { Pending.Ask(show.course, it, show.activity, isReview = false, isNow = true, isTry = true) }
        val again = Pending.Show(show.course, show.activity, show.reading, show.items,
            isNow = true, milliseconds = show.milliseconds)
        val rest = state.pending.filterNot { it is Pending.Show && it.isNow && it.reading == show.reading }
        return state.copy(current = null, pending = tries + again + rest)
    }
}

private val Pending.isLeftover: Boolean get() = (this as? Pending.Ask)?.isLeftover == true

/** Whether it is part of what was on the screen, and is finished although the time is over. */
private val Pending.isBegun: Boolean
    get() = when (this) {
        is Pending.Ask -> !isTry
        is Pending.Show -> from > 0
        is Pending.Compare -> true
        is Pending.Do -> false
    }

private val Pending.isBack: Boolean
    get() = this is Pending.Ask && isBack || this is Pending.Show && isBack

internal val Pending.isNow: Boolean
    get() = when (this) {
        is Pending.Ask -> isNow
        is Pending.Show -> isNow
        is Pending.Compare -> true
        is Pending.Do -> false
    }

internal val SessionState.isTimeOver: Boolean get() = limit != null && used >= limit

internal fun SessionState.askedOf(course: String, item: String): AskedItem? =
    asked.firstOrNull { it.course == course && it.item == item }
