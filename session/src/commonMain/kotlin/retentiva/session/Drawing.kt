/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.session

import retentiva.course.ExamPart
import retentiva.course.Exercise
import retentiva.course.Marks
import retentiva.course.MockExam
import retentiva.course.Task
import retentiva.plan.CourseView

/** What a learner can be asked without the plan: a practice or a mock exam. */
internal class Drawing(private val course: String, private val view: CourseView, private val start: Long) {
    /** A question with its item. */
    private class Drawn(val item: String, val exercise: Exercise)

    /**
     * The questions of a practice: one of each item and, if there are fewer than [count], another one of each, until
     * none is left.
     */
    fun practice(items: List<String>, count: Int): List<Pending.Ask> {
        val inOrder = items.filter { view.choose(it) != null }.shuffled("$start\nitems") { it }
        val asked = inOrder.map { ArrayList<String>() }
        val drawn = ArrayList<Drawn>()
        do {
            val before = drawn.size
            for ((n, item) in inOrder.withIndex()) {
                if (drawn.size == count) break
                val exercise = view.choose(item, asked[n])!!
                if (exercise.id in asked[n] && exercise.task !is Task.Generated) continue
                asked[n] += exercise.id
                drawn += Drawn(item, exercise)
            }
        } while (drawn.size > before && drawn.size < count)
        return separated(drawn).map { Pending.Ask(course, it.item, isReview = false, exercise = it.exercise.id) }
    }

    /** The questions of an exam. A set counts as many as it has. */
    fun exam(exam: MockExam): List<ExamQuestion> {
        val used = HashSet<String>()
        return exam.from.flatMap { part -> separated(partOf(part, used)) }
            .map { ExamQuestion(course, it.item, it.exercise.id) }
    }

    private fun partOf(part: ExamPart, used: HashSet<String>): List<Drawn> {
        val all = view.itemsWithin(listOf(part.section))
            .flatMap { item -> view.usableOf(item).filter { !it.task.isJudged }.map { Drawn(item, it) } }
            .filter { it.exercise.id !in used }
            .shuffled("$start\nexam") { it.exercise.id }
        val chosen = ArrayList<Drawn>()
        var left = part.count
        // One of each item, then another one, and so on.
        var pending = all
        while (left > 0 && pending.isNotEmpty()) {
            val seen = HashSet<String>()
            val later = ArrayList<Drawn>()
            val again = ArrayList<Drawn>()
            var isAnyIn = false
            for (one in pending) {
                val size = (one.exercise.task as? Task.QuestionSet)?.questions?.size ?: 1
                if (!seen.add(one.item)) {
                    later += one
                    continue
                }
                if (size > left) continue
                chosen += one
                left -= size
                isAnyIn = true
                used += one.exercise.id
                // It makes another question each time, but the others of its item go before.
                if (one.exercise.task is Task.Generated) again += one
            }
            if (!isAnyIn && later.isEmpty()) break
            pending = later + again
        }
        return chosen
    }

    /** The same questions, without two related ones in a row while that can be avoided. */
    private fun separated(all: List<Drawn>): List<Drawn> {
        val left = ArrayList(all)
        val order = ArrayList<Drawn>(all.size)
        while (left.isNotEmpty()) {
            val last = order.lastOrNull()
            val next = next(left, last)
            left.remove(next)
            order += next
        }
        return order
    }

    private fun next(left: List<Drawn>, last: Drawn?): Drawn {
        // If most of those that are left are related, they would end up together.
        val most = left.firstOrNull { one -> 2 * left.count { isRelated(one, it) } > left.size }
        if (most != null && (last == null || !isRelated(last, most))) return most
        return left.firstOrNull { last == null || !isRelated(last, it) } ?: left.first()
    }

    private fun isRelated(one: Drawn, other: Drawn): Boolean =
        one.item == other.item || view.kinOf(one.item).let { it != null && it == view.kinOf(other.item) }
}

/** What only the learner can judge cannot be in an exam that is corrected at the end. */
private val Task.isJudged: Boolean
    get() = this is Task.SelfAssessed || this is Task.QuestionSet && questions.any { it.task is Task.SelfAssessed }

/** How an exam went. */
class ExamMark internal constructor(
    val marks: Double,
    /** The most that could be obtained. */
    val most: Double,
    /** The marks needed to pass, or `null` if the exam does not say it. */
    val passMark: Double?,
    val right: Int,
    val wrong: Int,
    val blank: Int,
) {
    val isPassed: Boolean? get() = passMark?.let { marks >= it }
}

/** What each answer of an exam is worth, if it does not say it. */
internal val USUAL_MARKS = Marks(correct = 1.0, wrong = 0.0, blank = 0.0)
