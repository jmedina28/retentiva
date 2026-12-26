/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.course

/*
 * A text as it is compared with what a learner writes. Here accents, hyphens and apostrophes stay, because whether they
 * matter is decided later. What goes away is what nobody would call a mistake: capital letters, spaces, how each
 * program writes the same character and, except where it is what is asked for, punctuation.
 *
 * Nothing is asked of the platform that could have another answer on another device.
 */

/** How a text is read. */
@CourseInternal
enum class ReadAs {
    /** Punctuation does not count, and numbers are compared by their value. */
    WORDS,

    /** Numbers are compared by their value, and punctuation counts: `5!` is not 5. */
    NUMBERS,

    /** Everything counts, except capital letters and spaces. */
    EXACTLY,
}

@CourseInternal
enum class PieceKind { WORD, NUMBER, SYMBOL }

/** What there is between a piece and the one before it. */
@CourseInternal
enum class Joint { SPACE, HYPHEN, APOSTROPHE }

/** A stretch of a text: letters in a row, a number or a sign. */
@CourseInternal
class Piece internal constructor(
    val kind: PieceKind,
    val joint: Joint,
    /** In lowercase, with the accents of each letter after it. It is the same for all the ways of writing it. */
    val text: String,
    val number: WrittenNumber?,
    /** Where it is in the original text. The last place is not included. */
    val from: Int,
    val to: Int,
    /** Whether it starts with a capital letter there. */
    val isCapital: Boolean,
) {
    // There can be very many pieces, and a `lazy` for each of these would take more room than all the rest.
    private var ownLetters: List<String>? = null
    private var ownPlain: String? = null

    /** Each letter with its accents. */
    val letters: List<String> get() = ownLetters ?: lettersOf(text).also { ownLetters = it }

    /** Without accents, and without the letters that most keyboards lack: `œ` is `oe`. */
    val plain: String get() = ownPlain ?: plainOf(text).also { ownPlain = it }

    private fun plainOf(text: String) =
        if (text.all { it in ' '..'~' }) text else letters.joinToString("", transform = ::plainLetter)

    /** With its accents, but without the letters that are two: `œ` is `oe`. */
    val withoutJoinedLetters: String get() = letters.joinToString("") { IN_TWO_LETTERS[it] ?: it }

    /** Whether it is in a script that does not separate the words, or in which a single character is a whole one. */
    val isWithoutSpaces: Boolean get() = text.any { isWithoutSpaces(it) || it in KOREAN_LETTERS }

    /** How many letters it has, without what is raised, as in `b²`. */
    val size: Int get() = if (kind == PieceKind.WORD) letters.count { !isRaised(it[0]) } else 0

    /** Whether they say the same, whatever goes before them. */
    fun isSameAs(other: Piece, decimalSign: () -> Char?): Boolean =
        kind == other.kind && (text == other.text || valueOf(true, decimalSign) == other.valueOf(true, decimalSign))

    internal fun valueOf(areZerosKept: Boolean, decimalSign: () -> Char?): String =
        number?.key(areZerosKept, decimalSign) ?: text

    internal val isCurrency: Boolean get() = kind == PieceKind.SYMBOL && isCurrency(text[0])
}

/** What cannot go after the number of a section or of a version. */
internal fun isSignOfUnit(piece: Piece?) =
    piece != null && (piece.isCurrency || piece.text == "%" || piece.text == "°")

/** A text that is compared with others. Each way of reading it is computed only once, and only if it is needed. */
@CourseInternal
class WrittenText(val text: String) {
    val words: List<Piece> get() = read(Way(ReadAs.WORDS)).pieces
    private val exact: List<Piece> get() = read(Way(ReadAs.EXACTLY)).pieces
    private val numbers by lazy(LazyThreadSafetyMode.NONE) { withoutPunctuation(read(Way(ReadAs.NUMBERS)).pieces) }

    private class Reading(val pieces: List<Piece>, val hasAbbreviation: Boolean, val hasCharge: Boolean)

    private val readings = mutableMapOf<Way, Reading>()

    private fun read(way: Way): Reading = readings.getOrPut(way) {
        val reader = PieceReader(text, way)
        Reading(reader.read(), reader.hasAbbreviation, reader.hasCharge)
    }

    /** What an accepted answer says about how to read those that are compared with it. */
    internal data class Mode(
        val formula: Formula = Formula.NONE,
        val hasEndings: Boolean = false,
        /** Whether it can have numbers one after another, as in `14, 15`. */
        val hasList: Boolean = false,
        val hasNames: Boolean = false,
        val arePowersPlain: Boolean = false,
        /** Whether it is for what is written in capital letters, as `STRASSE`. */
        val isOfCapitals: Boolean = false,
    )

    private val mode: Mode by lazy(LazyThreadSafetyMode.NONE) {
        fun has(isThere: (Int) -> Boolean) = text.indices.any(isThere)
        val formula = when {
            '\u2212' in text -> Formula.WITH_MINUS
            has(::isSignOfOperation) -> Formula.USUAL
            // `50 m² - 3 bedrooms` has no operation.
            isFormulaWithoutOperation() || has { text[it] in RAISED_DIGITS } && !hasLongWord() -> Formula.USUAL
            else -> Formula.NONE
        }
        val hasEndings = has { text[it] == ',' && text.getOrNull(it + 1) == ' ' && text.getOrNull(it + 2) == '-' }
        val hasPower = has { text[it] in RAISED_DIGITS }
        val isOperation = formula == Formula.WITH_MINUS || has(::isSignOfOperation)
        val hasList = has { text[it] == ',' && text.getOrNull(it - 1).isDigit }
        Mode(formula, hasEndings, hasList, has(::isAfterName), arePowersPlain = hasPower && !isOperation)
    }

    private fun isSignOfOperation(n: Int) = text[n] in OPERATIONS || text[n] in RAISED_SIGNS || isSum(n)

    private fun hasLongWord(): Boolean {
        var letters = 0
        return text.any { one ->
            val isLetter = isPartOfWord(one) && !isSpace(one) && !one.isDigit && one !in RAISED_DIGITS
            letters = if (isLetter) letters + 1 else 0
            letters == 4
        }
    }

    /** The dash of `Plan B - 3 steps`. */
    private fun isAfterName(n: Int): Boolean {
        val isApart = text[n] in DASHES && text.getOrNull(n - 1) == ' ' && text.getOrNull(n + 1) == ' '
        if (!isApart || n < 5 || !text.getOrNull(n + 2).isDigit || text[n - 3] != ' ') return false
        return text[n - 2].let { it.toLowercase() != "$it" } && isPartOfWord(text[n - 4]) && isPartOfWord(text[n - 5])
    }

    /** `a + b`, but not `C++`, `18+`, `+34`, `(+ VAT)` or `Google+ (web)`. */
    private fun isSum(n: Int): Boolean {
        if (text[n] != '+' || text.getOrNull(n - 1) != ' ' && text.getOrNull(n + 1) == ' ') return false
        val before = text.getOrNull(if (text.getOrNull(n - 1) == ' ') n - 2 else n - 1)
        val after = text.getOrNull(if (text.getOrNull(n + 1) == ' ') n + 2 else n + 1)
        if (before == null || after == null || isSpace(before) || isSpace(after)) return false
        return before !in "+(" && after !in "+)-"
    }

    private fun isFormulaWithoutOperation() = startsWithFunction() || hasBracketOfFormula()

    /** `2(x - 1)` is not `2x - 1`, and `(-2)²` is not `-2²`. `(1914-1918)` is a range. */
    private fun hasBracketOfFormula(): Boolean {
        val isInWord by lazy(LazyThreadSafetyMode.NONE) { placesInWords() }
        // The last bracket that is still open, and what there is in it.
        var opening = -1
        var hasSpace = false
        var hasSubtraction = false
        for (n in text.indices) when {
            text[n] == '(' -> {
                opening = n
                hasSpace = false
                hasSubtraction = false
            }
            opening < 0 -> Unit
            text[n] == ')' -> {
                val isNegativeBase = !hasSpace && text[opening + 1] == '-' && isExponent(text.getOrNull(n + 1))
                if (hasSubtraction || isNegativeBase) return true
                opening = -1
            }
            isSpace(text[n]) -> hasSpace = true
            text[n] == '-' && isSubtraction(n, isInWord) -> hasSubtraction = true
        }
        return false
    }

    /** A hyphen between a single small letter and a digit or another single letter, as in `x - 1` or `a² - b`. */
    private fun isSubtraction(n: Int, isInWord: BooleanArray): Boolean {
        var before = if (text.getOrNull(n - 1)?.let(::isSpace) == true) n - 2 else n - 1
        while (text.getOrNull(before)?.let(::isOnALetter) == true) before--
        val after = if (text.getOrNull(n + 1)?.let(::isSpace) == true) n + 2 else n + 1
        val (left, right) = text.getOrNull(before) to text.getOrNull(after)
        if (left == null || right == null || isInWord[before] || isInWord[after]) return false
        return isSmall(left) && (isLetter(right) || right.isDigit) ||
            isSmall(right) && (isLetter(left) || left.isDigit)
    }

    /** The places of what hyphens without spaces join to a word, as everything in `a-t-il` or in `x-ray`. */
    private fun placesInWords(): BooleanArray {
        val places = BooleanArray(text.length)
        var from = 0
        var letters = 0
        var hasWord = false
        for (n in 0..text.length) {
            val one = text.getOrNull(n)
            when {
                one == '-' -> letters = 0
                one != null && isPartOfWord(one) && !isSpace(one) -> {
                    if (isLetter(one) && !isOnALetter(one)) letters++
                    if (letters > 1) hasWord = true
                }
                else -> {
                    if (hasWord) places.fill(true, from, n)
                    from = n + 1
                    letters = 0
                    hasWord = false
                }
            }
        }
        return places
    }

    /** An accent, or something raised. */
    private fun isOnALetter(one: Char) = isAccent(one) || isExponent(one) && one != '^'

    private fun isLetter(one: Char?) = isPartOfWord(one) && one?.let(::isSpace) == false && !one.isDigit

    private fun isSmall(one: Char?) = one != null && one.uppercaseChar() != one

    /** `-sin x` or `-log(x)`, which could be what somebody says, as in `-No, thanks`. */
    private fun startsWithFunction(): Boolean {
        if (text.firstOrNull() != '-') return false
        val end = (1 until text.length).firstOrNull { text[it] == ' ' || text[it] == '(' } ?: return false
        val isName = end in 3..4 && (1 until end).none { text[it] in PUNCTUATION }
        return isName && (text[end] == '(' || end == text.length - 2)
    }

    /**
     * The ways of reading its words, if they are compared with those of an [accepted] text: the usual one goes first.
     * An abbreviation can lack its periods or its spaces, and `14,15` is a list if that is what is asked for.
     */
    fun waysOf(accepted: WrittenText): List<List<Piece>> = waysIn(accepted.mode, isAccepted = accepted === this)

    private fun usualWay(mode: Mode): Way {
        // `sin x` does not say what the hyphen of `-sin x` is.
        val isOnItsOwn = mode.formula == Formula.NONE && isFormulaWithoutOperation()
        val formula = if (isOnItsOwn) Formula.USUAL else mode.formula
        return Way(ReadAs.WORDS, formula, mode.hasEndings, hasNames = mode.hasNames)
    }

    /**
     * In a formula, a product sign can also be a space. What is read so is compared only with what is read so too: its
     * brackets count in another way, and `k/a×b` is not `k/(a b)`.
     */
    private fun productKeys(mode: Mode, isAccepted: Boolean, decimalSign: () -> Char?): List<String> {
        val usual = usualWay(mode)
        if (usual.formula == Formula.NONE) return emptyList()
        // An `x` that the author wrote is the letter. In what is answered it can be the sign too.
        return listOfNotNull(false, true.takeUnless { isAccepted }).mapNotNull { isXSign ->
            val way = usual.copy(areProductsSpaces = true, isXSign = isXSign)
            wordKey(read(way).pieces, decimalSign)?.let { "*$it" }
        }
    }

    private fun waysIn(mode: Mode, isAccepted: Boolean): List<List<Piece>> {
        val usual = usualWay(mode)
        val reading = read(usual)
        return buildList {
            add(reading.pieces)
            if (reading.hasAbbreviation) for (one in listOf(Abbreviations.JOINED, Abbreviations.APART)) {
                add(read(usual.copy(abbreviations = one)).pieces)
            }
            if (mode.arePowersPlain) add(read(usual.copy(arePowersPlain = true)).pieces)
            if (reading.hasCharge) add(read(usual.copy(areChargesApart = true)).pieces)
            if (mode.hasList && !isAccepted) add(read(usual.copy(isListApart = true)).pieces)
        }
    }

    fun piecesAs(how: ReadAs): List<Piece> = when (how) {
        ReadAs.WORDS -> words
        ReadAs.NUMBERS -> numbers
        ReadAs.EXACTLY -> exact
    }

    /** Whether there is nothing in it that can be seen. An accent without its letter is nothing. */
    val isBlank: Boolean get() = text.indices.none { n ->
        val one = text[n]
        val low = text.getOrNull(n + 1)?.takeIf { one.isHighSurrogate() && it.isLowSurrogate() }
        val isSecondHalf = one.isLowSurrogate() && text.getOrNull(n - 1)?.isHighSurrogate() == true
        !isSecondHalf && !isInvisible(one, low) && !isSpace(one) && !isAccent(one)
    }

    /**
     * Whether nobody would call the difference between the two a mistake. [decimalSign] is asked only if it matters,
     * and says which sign goes before the decimals, or `null` if nobody knows.
     */
    fun isSameAs(other: WrittenText, how: ReadAs, unit: WrittenText? = null, decimalSign: () -> Char?): Boolean {
        // What is made to take forever is far longer than what is asked for.
        if (isFarLongerThan(other) || other.isFarLongerThan(this)) return false
        if (exactKey == other.exactKey) return true
        if (how == ReadAs.WORDS && trimmedKey != "" && trimmedKey == other.trimmedKey) return true
        val accepted = other.keysIn(other.mode, true, how, unit, decimalSign)
        val isSame = keysIn(other.mode, false, how, unit, decimalSign).any { it in accepted }
        return isSame || isInCapitals && 'ß' in other.text && isSameAs(other.inCapitals, how, unit, decimalSign)
    }

    /** `STRASSE` is `Straße`: that letter is seldom written as a capital one. */
    private val isInCapitals: Boolean get() = "SS" in text && "ss" !in text
    private val inCapitals: WrittenText by lazy(LazyThreadSafetyMode.NONE) { WrittenText(text.replace("ß", "ss")) }

    /**
     * To compare it with very many: what it has in common with every text that is the same as it, if it is an accepted
     * one, in each [Mode] in which the others have to be read. With `null`, whatever the mode.
     */
    internal fun keysIfAccepted(
        how: ReadAs, unit: WrittenText?, decimalSign: () -> Char?,
    ): Map<Mode?, List<String>> = buildMap {
        put(null, listOfNotNull("=$exactKey", if (how == ReadAs.WORDS) "~$trimmedKey" else null))
        if (how != ReadAs.EXACTLY) put(mode, keysIn(mode, true, how, unit, decimalSign))
        if ('ß' in text) {
            val keys = inCapitals.keysIfAccepted(how, unit, decimalSign).values.flatten()
            put(inCapitals.mode.copy(isOfCapitals = true), keys)
        }
    }

    /** The same if it is what is written, in one of the modes of what is accepted. */
    internal fun keysIfWritten(
        mode: Mode?, how: ReadAs, unit: WrittenText?, decimalSign: () -> Char?,
    ): List<String> = when {
        mode == null && how == ReadAs.WORDS && trimmedKey != "" -> listOf("=$exactKey", "~$trimmedKey")
        mode == null -> listOf("=$exactKey")
        mode.isOfCapitals && !isInCapitals -> emptyList()
        mode.isOfCapitals ->
            keysIfWritten(null, how, unit, decimalSign) + keysIn(mode, false, how, unit, decimalSign)
        else -> keysIn(mode, false, how, unit, decimalSign)
    }

    private fun keysIn(
        mode: Mode, isAccepted: Boolean, how: ReadAs, unit: WrittenText?, decimalSign: () -> Char?,
    ): List<String> = when (how) {
        ReadAs.EXACTLY -> emptyList()
        ReadAs.NUMBERS -> listOf(numberKey(unit, decimalSign))
        ReadAs.WORDS -> waysIn(mode, isAccepted).mapNotNull { wordKey(it, decimalSign) } +
            productKeys(mode, isAccepted, decimalSign)
    }

    /**
     * What two texts have in common if nobody can see the difference between them: how their accents are stored, the
     * shape of their apostrophes and quotation marks, and how many spaces they have.
     */
    internal val look: String get() = buildString {
        for (one in text) when {
            isInvisible(one, null) -> Unit
            isSpace(one) -> if (isNotEmpty() && last() != ' ') append(' ')
            one in "\u2018\u2019" -> append('\'')
            one in "\u201C\u201D" -> append('"')
            else -> {
                val small = one.toLowercase()
                if (small != "$one") append('^')
                for (letter in small) append(IN_PIECES[letter] ?: letter)
            }
        }
    }.trimEnd()

    /** Whether nothing at all separates them, or only capital letters and spaces. */
    fun isExactly(other: WrittenText): Boolean = exactKey == other.exactKey

    /** What two texts have in common if nothing at all separates them. */
    internal val exactKey: String by lazy(LazyThreadSafetyMode.NONE) { exactKeyOf(exact) }

    /** The same without the punctuation at its two ends: `Paris - Lyon.` is `Paris-Lyon`. */
    private val trimmedKey: String by lazy(LazyThreadSafetyMode.NONE) {
        exactKeyOf(exact.dropWhile(::isMark).dropLastWhile(::isMark))
    }

    /** What two ways of reading the words of two texts have in common, or `null` if there is only punctuation. */
    private fun wordKey(pieces: List<Piece>, decimalSign: () -> Char?): String? =
        if (pieces.isEmpty()) null else keyOf(pieces, true, decimalSign)

    private fun numberKey(unit: WrittenText?, decimalSign: () -> Char?): String =
        keyOf(without(unit, numbers), false, decimalSign)

    fun isFarLongerThan(other: WrittenText) = text.length > FAR_LONGER * (other.text.length + SHORT)

    /** Its [pieces], read in one of the ways, without the unit, if it says it, and without a plus sign. */
    fun without(unit: WrittenText?, pieces: List<Piece>): List<Piece> {
        val own = pieces.let { if (it.firstOrNull()?.text == "+") it.drop(1) else it }
        if (unit == null || unit.isBlank) return own
        val name = nameOfUnit(unit.numbers)
        // It can have more pieces than when the author wrote it: the periods of `p.m.`, or three for each `s-1`.
        for (size in 1 until minOf(own.size, 3 * unit.numbers.size + 4)) {
            if (nameOfUnit(own.takeLast(size)) == name) return own.dropLast(size)
            if (nameOfUnit(own.take(size)) == name) return own.drop(size)
            // `-$5` is `-5 $`.
            val isAfterMinus = own.first().text == "-" && size + 1 < own.size
            if (isAfterMinus && nameOfUnit(own.subList(1, size + 1)) == name) return own.take(1) + own.drop(size + 1)
        }
        return own
    }

    private companion object {
        const val FAR_LONGER = 8
        const val SHORT = 100
        const val OPERATIONS = "=^×÷√≤≥≠"

        fun StringBuilder.add(piece: Piece, value: String) {
            append(piece.kind.ordinal).append(piece.joint.ordinal).append(value).append('\n')
        }

        fun isMark(piece: Piece) = piece.kind == PieceKind.SYMBOL && piece.text[0] in PUNCTUATION

        fun exactKeyOf(pieces: List<Piece>) = buildString { for (piece in pieces) add(piece, piece.text) }

        fun keyOf(pieces: List<Piece>, areZerosKept: Boolean, decimalSign: () -> Char?) = buildString {
            var n = 0
            // Whether the last piece is a number that can still have its currency.
            var isAmount = false
            while (n < pieces.size) {
                val (piece, next) = pieces[n] to pieces.getOrNull(n + 1)
                if (next != null && piece.isCurrency && next.kind == PieceKind.NUMBER && !isAmount) {
                    // `€5` is `5 €`.
                    add(next, next.valueOf(false, decimalSign))
                    add(piece, piece.text)
                    isAmount = false
                    n += 2
                } else {
                    // `5,00 €` is `5 €`, and `50.0 %` is `50 %`, but section 5.10 is not section 5.1.
                    add(piece, piece.valueOf(areZerosKept && !isSignOfUnit(next), decimalSign))
                    isAmount = piece.kind == PieceKind.NUMBER
                    n++
                }
            }
        }

        /** `7.` is 7, `(7)` is too, and `7 years!` is 7 years. But `5!` is another number, and `5"` are inches. */
        fun withoutPunctuation(pieces: List<Piece>): List<Piece> {
            if (pieces.lastOrNull()?.text == "\"" && (pieces.size == 1 || pieces.first().text != "\"")) return pieces
            var end = pieces.size
            while (end > 1 && isMark(pieces[end - 1])) {
                if (pieces[end - 1].text != "!" || pieces[end - 2].kind != PieceKind.NUMBER) end-- else break
            }
            return pieces.subList(0, end).dropWhile { isMark(it) && it.text != "." && it.text != "," }
        }

        /** What is asked is not the unit, so it can lack accents and periods: `m2` is `m²`, and `pm` is `p.m.` */
        fun nameOfUnit(pieces: List<Piece>) = pieces.filter { it.text != "." }.joinToString("") { it.plain }
            .map { typedInUnit(it) }.joinToString("")

        /** `ug` is `µg` and `s-2` is `s⁻²`: most keyboards have neither `µ` nor what is raised. */
        fun typedInUnit(character: Char) = when (character) {
            'μ' -> 'u'
            '⁻' -> '-'
            in RAISED_DIGITS -> '0' + RAISED_DIGITS.indexOf(character)
            else -> character
        }
    }
}

/** Each letter of a word with what is written on it. Some characters take two places. */
private fun lettersOf(text: String): List<String> = buildList {
    var from = 0
    for (n in 1..text.length) {
        val goesOn = n < text.length && (isAccent(text[n]) || text[n].isLowSurrogate())
        if (goesOn) continue
        if (n > from) add(text.substring(from, n))
        from = n
    }
}

/** Whether a letter has an accent, or is one such as `ø`. The mark of `й` makes another letter. */
@CourseInternal
fun hasAccent(letter: String): Boolean = letter !in IN_TWO_LETTERS && plainLetter(letter) != composed(letter)

private fun plainLetter(letter: String): String {
    if (letter.length > 1) LETTERS_IN_TWO_PIECES[letter.substring(0, 2)]?.let { return it.toString() }
    val base = if (letter[0].isHighSurrogate()) letter.substring(0, minOf(2, letter.length)) else letter.substring(0, 1)
    return IN_TWO_LETTERS[base] ?: WITHOUT_ACCENT[base[0]]?.toString() ?: base
}

/** Letters that many keyboards lack, and that are then written with two. */
private val IN_TWO_LETTERS = mapOf("æ" to "ae", "œ" to "oe", "ß" to "ss")
