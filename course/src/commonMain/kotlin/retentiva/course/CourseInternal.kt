/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.course

/** What only the modules of the engine use of this one. It can change without notice. */
@RequiresOptIn("It is only for the modules of the engine, and can change without notice")
@Retention(AnnotationRetention.BINARY)
annotation class CourseInternal
