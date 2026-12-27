/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.progress

/** What the learner says after seeing the answer. If the learner did not know it, the effort is not asked. */
data class SelfAssessment(val knewIt: Boolean, val effort: Effort = Effort.NORMAL)

/** How hard it was to recall. */
enum class Effort { NONE, NORMAL, HARD }
