/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.course

/** One of the ways in which a text can be read. What is written is right if one of them gives what is accepted. */
internal data class Way(
    val how: ReadAs,
    val formula: Formula = Formula.NONE,
    /** Whether `beau -elle` is `beau, -elle`. */
    val hasEndings: Boolean = false,
    val abbreviations: Abbreviations = Abbreviations.AS_WRITTEN,
    /** Whether `14,15` is a list of two numbers. */
    val isListApart: Boolean = false,
    /** Whether `Plan B - 3 steps` has a dash, and not the minus sign of `x - 3`. */
    val hasNames: Boolean = false,
    /** Whether the charge of `SO₄²⁻` is apart, as in `SO4 2-`, and not as in `SO42-`. */
    val areChargesApart: Boolean = false,
    /** Whether `25 m²` is `25 m2`, as it comes out of most keyboards. */
    val arePowersPlain: Boolean = false,
    /** Whether the product of two letters, as in `m·a` or `m × a`, is a space. Only in a formula. */
    val areProductsSpaces: Boolean = false,
    /** Whether an `x` with a space on each side can be that sign too. */
    val isXSign: Boolean = false,
)

/** Whether brackets and hyphens are signs, as in `y = 2(x - 1)`. */
internal enum class Formula {
    NONE,

    /** Except next to a long word, as in `ex-president = former president`. */
    USUAL,

    /** It has a real minus sign, and then all the hyphens are one: `income − expenses`. */
    WITH_MINUS,
}

/** `J. K.` has two words and `J.K.` has one, but each of them can also be written as `JK` and as `J K`. */
internal enum class Abbreviations { AS_WRITTEN, JOINED, APART }

/** Goes through a text and gives its pieces. */
internal class PieceReader(private val original: String, private val way: Way) {
    private val how = way.how
    private val everythingCounts = how != ReadAs.WORDS
    private val isFormula = way.formula != Formula.NONE && how == ReadAs.WORDS
    private val characters = StringBuilder(original.length)

    /** Where each of those characters was in the original text, and where it ended. */
    private var places = IntArray(original.length + 1)
    private var ends = IntArray(original.length + 1)
    private val pieces = mutableListOf<Piece>()
    private val open = StringBuilder()
    private var openFrom = 0
    private var joint = Joint.SPACE

    /** Where the open word ended, if what follows can still be part of it. */
    private var pausedAt: Int? = null

    /** How many quotations are open, and where the last apostrophe is that neither joins two words nor quotes. */
    private var quotations = 0
    private var lastApostrophe: Int? = null

    /** Whether the last letter of the open word is of a script that does not need spaces, and whether it is raised. */
    private var isOpenWithoutSpaces = false
    private var isOpenRaised = false

    /** The pieces of the brackets of a formula that are open, those of its signs, and the brackets that say nothing. */
    private val brackets = mutableListOf<Int>()
    private val signs = mutableListOf<Int>()
    private val leftOut = mutableSetOf<Int>()

    /** Where the last sign is that was read as a space. */
    private var lastProduct = -1

    /** Whether it has something that can also be read [Abbreviations.JOINED] and [Abbreviations.APART]. */
    var hasAbbreviation = false
        private set

    /** Whether it has a charge after another number, which can also be read with [Way.areChargesApart]. */
    var hasCharge = false
        private set

    fun read(): List<Piece> {
        prepare()
        val text = characters.toString()
        var n = 0
        while (n < text.length) n = step(text, n)
        close(text.length)
        // `l'` is not `l`: the word that it goes with is missing, and here it has nothing in it.
        val end = pieces.lastOrNull()?.to
        lastApostrophe?.takeIf { end != null && end <= places[it] }?.let { place ->
            joint = Joint.APOSTROPHE
            add(PieceKind.WORD, "", place, place + 1)
        }
        return if (leftOut.isEmpty()) pieces else pieces.filterIndexed { n, _ -> n !in leftOut }
    }

    // First, a single way of writing each character.

    private fun prepare() {
        var n = 0
        while (n < original.length) {
            val character = original[n]
            val low = original.getOrNull(n + 1)?.takeIf { character.isHighSurrogate() && it.isLowSurrogate() }
            when {
                isInvisible(character, low) || character == STRETCH -> Unit
                low != null -> { put(character, n); put(low, n + 1) }
                how != ReadAs.EXACTLY && isWrittenInAnotherWay(character, n) -> n += putAsTyped(n)
                // Half a character is saved like this.
                character.isSurrogate() -> put('\uFFFD', n)
                isSpace(character) -> if (characters.lastOrNull() != ' ') put(' ', n)
                character <= '~' -> put(if (character == '`') '\'' else lowercase(character), n)
                character == '…' -> repeat(3) { put('.', n) }
                // Each system writes one of them for the same key of a Japanese keyboard.
                character == '\uFF5E' -> put('\u301C', n)
                character in KOREAN_SYLLABLES -> for (letter in koreanLetters(character)) put(letter, n)
                // The dot that goes over `İ` says nothing over an `i`, which has one.
                character == 'İ' -> put('i', n)
                character == '\u0307' && characters.lastOrNull() == 'i' -> Unit
                // `1914—1918` is a range too.
                character == '\u2014' && isBetweenDigits(n) -> put('-', n)
                character in IN_SEVERAL -> for (letter in IN_SEVERAL.getValue(character)) put(letter, n)
                else -> for (letter in withCommonDigits(character).toLowercase()) {
                    for (one in IN_PIECES[letter] ?: letter.toString()) put(asUsual(one), n)
                }
            }
            n += if (low == null) 1 else 2
        }
    }

    /** The Romanian `ș` and `ț` were written for years with the cedilla of the Turkish `ş`. */
    private fun asUsual(character: Char): Char {
        val isComma = character == '\u0326' && characters.lastOrNull().let { it == 's' || it == 't' }
        return if (isComma) '\u0327' else SAME_AS[character] ?: character
    }

    private fun isBetweenDigits(n: Int) = original.getOrNull(n - 1).isDigit && original.getOrNull(n + 1).isDigit

    private fun isBetweenNumbers(n: Int): Boolean {
        if (original.getOrNull(n - 1) != ' ' || original.getOrNull(n + 1) != ' ') return isBetweenDigits(n)
        return original.getOrNull(n - 2).isDigit && original.getOrNull(n + 2).isDigit
    }

    /** Where what goes up after a `^` ends, or [n] if it is not a number, such as in `a^m`. */
    private fun endOfExponent(n: Int): Int {
        val isInBrackets = original.getOrNull(n + 1) == '('
        var end = if (isInBrackets) n + 2 else n + 1
        if (original.getOrNull(end).isPlusOrMinus) end++
        val digits = end
        while (original.getOrNull(end).isDigit) end++
        return when {
            end == digits -> n
            !isInBrackets -> end
            original.getOrNull(end) == ')' -> end + 1
            else -> n
        }
    }

    /** Whether the sign at a place is that of a charge, as in `Ca2+`: a letter goes before it, and nothing after it. */
    private fun isCharge(n: Int, before: Int): Boolean {
        if (!original.getOrNull(n).isPlusOrMinus) return false
        val (next, previous) = original.getOrNull(n + 1) to original.getOrNull(before)
        val isLast = next == null || next in PUNCTUATION || isSpace(next) && !original.getOrNull(n + 2).isDigit
        if (!isLast || previous != ']' && !isPartOfWord(previous)) return false
        // The elements have a capital letter, and the variable of `a^2+ b^2` does not.
        var from = before
        while (from > before - 5 && from > 0 && isPartOfWord(original[from]) && !isCapital(from)) from--
        return previous == ']' || isCapital(from)
    }

    // What a keyboard lacks, and what people type instead.

    private fun isWrittenInAnotherWay(character: Char, n: Int): Boolean = when (character) {
        '^' -> endOfExponent(n) > n || isCharge(n + 1, n - 1)
        '!' -> original.getOrNull(n + 1) == '='
        '\u00B7' -> isBetweenNumbers(n)
        // In a measure they are seconds or inches.
        '\u2033' -> how == ReadAs.WORDS
        in TYPED, in RAISED_LETTERS -> true
        // `10⁻⁵` has an exponent, and `Cl⁻` and `Ca²⁺` have a charge.
        in RAISED_SIGNS -> original.getOrNull(n + 1)?.let { it in RAISED_DIGITS } != true
        in RAISED_DIGITS -> isPlainPower(n) || isRaisedMass(n) || run {
            var end = n
            // No charge has more digits, and looking for its end from each of them would take forever.
            while (end - n < 3 && original.getOrNull(end)?.let { it in RAISED_DIGITS } == true) end++
            original.getOrNull(end)?.let { it in RAISED_SIGNS } == true || isCharge(end, n - 1)
        }
        else -> false
    }

    /** In `10²` it stays: that is not 102. */
    private fun isPlainPower(n: Int): Boolean {
        val before = original.getOrNull(n - 1)
        return way.arePowersPlain && original[n] in "²³" && isPartOfWord(before) && !before.isDigit
    }

    /** The `¹⁴` of `¹⁴C`, which is typed `14C`. A mass number has at most three digits. */
    private fun isRaisedMass(n: Int): Boolean {
        fun isRaisedDigit(place: Int) = original.getOrNull(place)?.let { it in RAISED_DIGITS } == true
        var from = n
        while (n - from < 3 && isRaisedDigit(from - 1)) from--
        var end = n
        while (end - n < 3 && isRaisedDigit(end)) end++
        return isMassNumber(from, end, from - 1)
    }

    /** Whether the digits between two places, after what is at [before], go with the element that follows. */
    private fun isMassNumber(from: Int, end: Int, before: Int): Boolean {
        val previous = original.getOrNull(before)
        // `x²A` and `(a+b)²A` have a power.
        val isJoined = isPartOfWord(previous) || previous != null && previous in ")]}|"
        return end - from in 1..3 && !isJoined && end < original.length && isCapital(end)
    }

    /** Gives how many characters more it has taken. */
    private fun putAsTyped(n: Int): Int {
        when (val character = original[n]) {
            '^' -> {
                val end = endOfExponent(n)
                // `Ca^2+` and `Na^+`: the sign that follows is put on its own.
                val isCharge = isCharge(end, n - 1) || end == n
                // `^14C` is `14C` too.
                val isMass = original.getOrNull(n + 1).isDigit && isMassNumber(n + 1, end, n - 1)
                var isFirst = true
                for (place in n + 1 until end) {
                    val one = original[place]
                    if (one in "()") continue
                    val raised = if (one.isDigit) RAISED_DIGITS[one - '0'] else RAISED_SIGNS[if (one == '+') 0 else 1]
                    put(if (isCharge || isMass) one else raised, if (isFirst) n else place, place + 1)
                    isFirst = false
                }
                return maxOf(end - n - 1, 0)
            }
            '!' -> { put('=', n); put(LONG_STROKE, n + 1); return 1 }
            '\u00B7' -> put('×', n)
            in RAISED_SIGNS -> put(if (character == '\u207A') '+' else '-', n)
            in RAISED_DIGITS -> {
                if (characters.lastOrNull().isDigit && !isRaisedMass(n)) {
                    hasCharge = true
                    if (way.areChargesApart) put(' ', n)
                }
                put('0' + RAISED_DIGITS.indexOf(character), n)
            }
            in RAISED_LETTERS -> {
                // `XIXᵉ` and `1ᵉʳ` are an abbreviation, and `aᵐ` is `a^m`.
                val before = original.getOrNull(n - 1)
                val isGoingOn = before != null && before in RAISED_LETTERS
                val isPlain = before.isDigit || before != null && before.toLowercase() != "$before"
                if (!isGoingOn && (!isPlain || character in "ⁿˣ")) put('^', n)
                put(RAISED_LETTERS.getValue(character), n)
            }
            else -> {
                // Two and a half is not 21/2.
                if (character in FRACTIONS && characters.lastOrNull().isDigit) put(' ', n)
                for (one in TYPED.getValue(character)) put(one, n)
            }
        }
        return 0
    }

    private fun lowercase(character: Char) = if (character in 'A'..'Z') character + ('a' - 'A') else character

    private fun put(character: Char, place: Int, end: Int = place + 1) {
        if (characters.length == places.size) {
            places = places.copyOf(places.size * 2)
            ends = ends.copyOf(ends.size * 2)
        }
        places[characters.length] = place
        ends[characters.length] = end
        characters.append(character)
    }

    // Then, the pieces.

    /** Takes what there is at [n], and gives the place of what follows. */
    private fun step(text: String, n: Int): Int {
        val character = text[n]
        when {
            isAccent(character) ->
                if (open.isNotEmpty() && pausedAt == null) open.append(character)
                else { close(n); addToSymbol(character) }
            character == ' ' -> pause(n)
            isStartOfNumber(text, n) -> return number(text, n)
            character == '\'' -> apostrophe(text, n)
            character == '-' -> hyphen(text, n)
            // `x := 5` has a sign, and `they say: yes` does not.
            character == ':' && text.getOrNull(n + 1) == '=' -> symbol(character, n)
            character == '.' && !everythingCounts && isBetweenInitials(text, n) -> {
                hasAbbreviation = true
                if (way.abbreviations == Abbreviations.JOINED) return n + 2
                pause(n)
                // `J.-P.` can be `J P` too.
                if (way.abbreviations == Abbreviations.APART) return n + 2
            }
            character in "()" && isFormula -> bracket(character, n)
            way.areProductsSpaces && isProduct(text, n) -> {
                lastProduct = n
                pause(n)
            }
            character == '\u00B7' && isFormula && isBetweenFactors(text, n) -> symbol('×', n)
            character == 'x' && how != ReadAs.EXACTLY && isTimesSign(text, n) -> symbol('×', n)
            isInsideWord(text, n) -> { close(n); joint = Joint.HYPHEN }
            character in PUNCTUATION || character in DASHES || character == '*' && !isTimes(text, n) ->
                punctuation(text, n)
            character == '*' && how != ReadAs.EXACTLY -> symbol('×', n)
            isSign(character) -> symbol(character, n)
            else -> letter(character, n)
        }
        return n + 1
    }

    private fun letter(character: Char, n: Int) {
        val isWithoutSpaces = isWrittenWithoutSpaces(character)
        // Some leave a space between the two scripts of `X光`, and some do not.
        if (open.isNotEmpty() && isWithoutSpaces != isOpenWithoutSpaces) close(n)
        // `10⁸m` is `10⁸ m`.
        val isRaised = isRaised(character)
        if (open.isNotEmpty() && isOpenRaised && !isRaised) close(n)
        isOpenRaised = isRaised
        isOpenWithoutSpaces = isWithoutSpaces
        pausedAt = null
        if (open.isEmpty()) openFrom = n
        open.append(character)
    }

    /** A space, or punctuation. In Chinese or in Thai, some write spaces between the words and some do not. */
    private fun pause(n: Int) {
        if (open.isEmpty()) return
        if (isOpenWithoutSpaces) { if (pausedAt == null) pausedAt = n } else close(n)
    }

    private fun add(kind: PieceKind, text: String, from: Int, to: Int, number: WrittenNumber? = null) {
        pieces += Piece(kind, joint, text, number, places[from], ends[to - 1], isCapital(places[from]))
        joint = Joint.SPACE
    }

    private fun close(n: Int) {
        if (open.isEmpty()) return
        val word = withSortedAccents(open)
        add(PieceKind.WORD, if (how != ReadAs.EXACTLY) inLatinIfNumeral(word) else word, openFrom, pausedAt ?: n)
        pausedAt = null
        open.clear()
    }

    private fun symbol(character: Char, n: Int) {
        close(n)
        if (isFormula) signs += pieces.size
        add(PieceKind.SYMBOL, character.toString(), n, n + 1)
    }

    /**
     * `2(x + 1)` is not `2x + 1`, but `cos(x)` is `cos x` and `5 € (+ VAT)` is `5 € + VAT`: a bracket counts if there
     * is a sign between two things inside it. That of `(-2)²` counts too: it is not `-2²`.
     */
    private fun bracket(character: Char, n: Int) {
        close(n)
        if (character == '(') {
            brackets += pieces.size
            add(PieceKind.SYMBOL, "(", n, n + 1)
            return
        }
        val start = brackets.removeLastOrNull() ?: return
        val last = signs.lastOrNull { it < pieces.lastIndex } ?: -1
        val isBaseWithSign = last == start + 1 && isExponent(characters.getOrNull(n + 1))
        // With no sign left in `(a × b)²`, its brackets still say something.
        val hasSeveral = way.areProductsSpaces && pieces.lastIndex > start + 1
        val counts = last > start + 1 || isBaseWithSign || hasSeveral
        if (counts) add(PieceKind.SYMBOL, ")", n, n + 1) else leftOut += start
    }

    /**
     * Whether there is a product sign at [n] that says no more than a space, as in `m·a` or `2 × π`: not between two
     * numbers. An `x` can be one, but not the `x` that follows: `a x x b` has a letter in the middle.
     */
    private fun isProduct(text: String, n: Int): Boolean {
        val isSpaced = text.getOrNull(n - 1) == ' ' && text.getOrNull(n + 1) == ' '
        // Many type `m.a`: the period is only here, and it is no sign anywhere else.
        if (text[n] !in "×*\u00B7." && !(way.isXSign && text[n] == 'x' && isSpaced)) return false
        val (before, after) = sidesOf(text, n)
        val areNumbers = text.getOrNull(before).isDigit && text.getOrNull(after).isDigit
        return before != lastProduct && !areNumbers && isBetweenFactors(text, n)
    }

    /** Where what is on each side of the sign at [n] is, with a space or without it. */
    private fun sidesOf(text: String, n: Int): Pair<Int, Int> {
        val before = baseFrom(text, if (text.getOrNull(n - 1) == ' ') n - 2 else n - 1, -1)
        return before to if (text.getOrNull(n + 1) == ' ') n + 2 else n + 1
    }

    /**
     * Whether there is something to multiply on each side: a number, a letter on its own or a bracket on one, and on
     * the other one of those, a word or a root sign. `col·legi` and `ΔH·ΔS` have a word on both.
     */
    private fun isBetweenFactors(text: String, n: Int): Boolean {
        val (before, after) = sidesOf(text, n)
        val isTermBefore = isTerm(text, before, ")]")
        val isTermAfter = isTerm(text, after, "([")
        val isRoot = text.getOrNull(after).let { it != null && it in "√∛∜" }
        return isTermBefore && (isTermAfter || isLetter(text, after) || isRoot) || isTermAfter && isLetter(text, before)
    }

    private fun isTerm(text: String, n: Int, brackets: String): Boolean {
        val one = text.getOrNull(n) ?: return false
        return one.isDigit || one in brackets || isSingleLetter(text, n)
    }

    private fun isSingleLetter(text: String, n: Int) = isLetter(text, n) &&
        !isLetter(text, baseFrom(text, n - 1, -1)) && !isLetter(text, baseFrom(text, n + 1, 1))

    private fun isLetter(text: String, n: Int): Boolean {
        val one = text.getOrNull(n) ?: return false
        return isPartOfWord(one) && !one.isDigit && !isRaised(one)
    }

    /** The first place, going by [step], that is not that of an accent or of something raised. */
    private fun baseFrom(text: String, place: Int, step: Int): Int {
        var found = place
        while (text.getOrNull(found)?.let { isAccent(it) || isRaised(it) } == true) found += step
        return found
    }

    /** The letter of `2 x 3`, which is on the keyboard, and the sign is not. */
    private fun isTimesSign(text: String, n: Int): Boolean {
        val isApart = text.getOrNull(n - 1) == ' ' && text.getOrNull(n + 1) == ' '
        val (before, after) = if (isApart) n - 2 to n + 2 else n - 1 to n + 1
        val left = text.getOrNull(before) ?: return false
        return (left.isDigit || isRaised(left)) && text.getOrNull(after).isDigit
    }

    private fun punctuation(text: String, n: Int) {
        val character = text[n]
        if (everythingCounts) return symbol(character, n)
        if (!isInsideAbbreviation(text, n)) return pause(n)
        hasAbbreviation = true
        if (way.abbreviations == Abbreviations.APART) close(n)
    }

    /** The period of `J. K.`, of `EE. UU.` or of `J.-C.`, if it goes on: at most two letters and another period. */
    private fun isBetweenInitials(text: String, n: Int): Boolean {
        val next = text.getOrNull(n + 1)
        if (pausedAt != null || next != ' ' && next != '-') return false
        var from = n
        while (from > 0 && n - from < 7 && isPartOfWord(text[from - 1])) from--
        var end = n + 2
        while (end < text.length && end < n + 9 && isPartOfWord(text[end])) end++
        val (one, other) = lettersIn(text, from, n) to lettersIn(text, n + 2, end)
        if (one !in 1..2 || other !in 1..2 || text.getOrNull(end) != '.') return false
        // `Ph. D.` is one, and `av. J.-C.` has another word before it.
        return one == other || isCapital(places[from]) && isCapital(places[n + 2])
    }

    /** It is 0 if there is any digit. */
    private fun lettersIn(text: String, from: Int, to: Int): Int =
        if ((from until to).any { text[it].isDigit }) 0 else (from until to).count { !isAccent(text[it]) }

    private fun isCapital(place: Int): Boolean = original[place].let { it.toLowercase() != "$it" }

    /** The dot of `col·legi`, which is not that of `a·b`. */
    private fun isInsideWord(text: String, n: Int) = text[n] == '\u00B7' && !everythingCounts &&
        sideOf(text, n, -1) >= Side.SHORT && sideOf(text, n, 1) >= Side.SHORT &&
        text[n - 1] != ' ' && text[n + 1] != ' '

    /** The stroke that turns `=` into `≠`. An accent that is on nothing says nothing. */
    private fun addToSymbol(accent: Char) {
        val last = pieces.lastOrNull()?.takeIf { it.kind == PieceKind.SYMBOL && it.text.last() != accent } ?: return
        if (accent != LONG_STROKE) return
        pieces[pieces.lastIndex] = Piece(last.kind, last.joint, last.text + accent, null, last.from, last.to, false)
    }

    /** It joins two words even if there is a space after it. After a space, it opens a quotation. */
    private fun apostrophe(text: String, n: Int) {
        if (everythingCounts) return symbol('\'', n)
        val before = text.getOrNull(n - 1)
        val isApart = text.getOrNull(n + 1) == ' '
        close(n)
        // `'yes' or no` closes a quotation, and `the dogs' tails` does not.
        val joins = isPartOfWord(before) && isPartOfWord(text.getOrNull(if (isApart) n + 2 else n + 1))
        when {
            joins && !(isApart && quotations > 0) -> joint = Joint.APOSTROPHE
            isPrime(text, n) -> symbol('\'', n)
            else -> quoteOrEnd(n, isOpening = !isPartOfWord(before))
        }
    }

    /** That of `f'(x)`, `y''` or `y' = y`. */
    private fun isPrime(text: String, n: Int): Boolean {
        if (text.getOrNull(n - 1) == '\'') return pieces.lastOrNull()?.text == "'"
        if (quotations > 0 || text.getOrNull(n - 1) == ' ' || sideOf(text, n, -1) != Side.LETTER) return false
        return isFormula || text.getOrNull(n + 1) == '\'' || sideOf(text, n, 1) == Side.SIGN
    }

    /** What there is on one side of a hyphen, whether there is a space between them or not. */
    private enum class Side {
        /** The end of the text, or punctuation. */
        NOTHING,

        /** A bracket that opens before the hyphen. */
        OPENING,

        /** The sign of an operation, a bracket that closes before the hyphen or one that opens after it. */
        SIGN,

        DIGIT,

        /** A single letter, as those of formulas. It can have an exponent. */
        LETTER,

        /** A word of two letters. */
        SHORT,

        /** One of three, which can still be an ending. */
        MEDIUM,

        LONG,
    }

    private fun sideOf(text: String, n: Int, step: Int): Side {
        var place = if (text.getOrNull(n + step) == ' ') n + 2 * step else n + step
        // The period of `J.-C.` or of `a. m. - 5` is that of the letter, which then is not that of a formula.
        val isInitial = step < 0 && text.getOrNull(place) == '.' && isAfterInitial(text, place, place == n - 1)
        if (isInitial) place--
        val character = text.getOrNull(place) ?: return Side.NOTHING
        val isHalf = step > 0 && character in ".," && text.getOrNull(place + 1).isDigit
        return when {
            character.isDigit || isHalf -> Side.DIGIT
            isPartOfWord(character) -> {
                var letters = 0
                while (letters < 4 && isPartOfWord(text.getOrNull(place)) && !text[place].isDigit) {
                    if (isWrittenWithoutSpaces(text[place])) return Side.LONG
                    if (!isAccent(text[place]) && !isRaised(text[place])) letters++
                    place += step
                }
                Side.entries[Side.LETTER.ordinal + maxOf(letters - 1, if (isInitial) 1 else 0)]
            }
            character in "([{" -> if (step < 0) Side.OPENING else Side.SIGN
            character in ")]}" && step < 0 || isSign(character) && character !in PUNCTUATION -> Side.SIGN
            else -> Side.NOTHING
        }
    }

    private fun isAfterInitial(text: String, n: Int, isNear: Boolean): Boolean =
        isPartOfWord(text.getOrNull(n - 1)) && (isNear || !isPartOfWord(text.getOrNull(n - 2)))

    /**
     * A hyphen, a minus sign or a dash, which keyboards write with the same key. It joins two words even if there is a
     * space on one of its sides, and two numbers or variables even if there is one on both. In `f(-x)` it is a sign. In
     * `Paris - Lyon` it only separates, and so it does at the start of what somebody says. In `-s` or in `AB-`, nobody
     * knows, and there it joins a word that is missing.
     */
    private fun hyphen(text: String, n: Int) {
        if (everythingCounts) return symbol('-', n)
        val (before, after) = sideOf(text, n, -1) to sideOf(text, n, 1)
        val spaceBefore = text.getOrNull(n - 1) == ' '
        val spaceAfter = text.getOrNull(n + 1) == ' '
        val isApart = spaceBefore && spaceAfter
        close(n)
        val areWords = before >= Side.SHORT && after >= Side.SHORT
        if (way.formula == Formula.WITH_MINUS || isFormula && before != Side.LONG && after != Side.LONG) {
            // Nobody knows what it is in `Wi-Fi + Bluetooth` or in `ab - cd = 0`.
            if (areWords && way.formula == Formula.USUAL) joint = Joint.HYPHEN
            else if (before != Side.NOTHING || after != Side.NOTHING) symbol('-', n)
            return
        }
        // `der Hund -e` is `der Hund, -e`.
        val longest = if (way.hasEndings) Side.LONG else Side.MEDIUM
        val isEnding = spaceBefore && !spaceAfter && before >= Side.SHORT && after in Side.LETTER..longest
        if (before >= Side.DIGIT && after >= Side.DIGIT && !isEnding) {
            val isOperation = before <= Side.LETTER && after <= Side.LETTER && !(isApart && way.hasNames)
            val isNegative = after == Side.DIGIT && spaceBefore && !spaceAfter
            if (isOperation || !isApart && !isNegative) joint = Joint.HYPHEN
            else if (isNegative) symbol('-', n)
            return
        }
        val isSign = when {
            after == Side.NOTHING || isEnding -> false
            before == Side.NOTHING -> after == Side.DIGIT || after == Side.SIGN && !spaceAfter
            before == Side.OPENING -> after <= Side.DIGIT || after == Side.LETTER && isCall(text, n)
            before == Side.SIGN -> after < Side.MEDIUM || !isApart
            else -> before < Side.MEDIUM || !isApart
        }
        val isAlone = when {
            // `HCOO-` is an ion, however long it is.
            after == Side.NOTHING -> !spaceBefore && before in Side.DIGIT..Side.SHORT || isAfterCapital(n)
            spaceAfter || after !in Side.LETTER..Side.SHORT -> false
            else -> isEnding || before <= Side.OPENING && (!isStartOfSentence(text, n) || isWordAlone(text, n))
        }
        when {
            isSign -> symbol('-', n)
            !isAlone -> Unit
            after == Side.NOTHING -> { joint = Joint.HYPHEN; add(PieceKind.WORD, "", n, n + 1) }
            else -> { add(PieceKind.WORD, "", n, n + 1); joint = Joint.HYPHEN }
        }
    }

    private fun isAfterCapital(n: Int): Boolean {
        var before = n - 1
        while (before >= 0 && isAccent(characters[before])) before--
        return before >= 0 && isCapital(places[before])
    }

    /** Whether the bracket before a place is that of `f(` and not that of `the dog (`. */
    private fun isCall(text: String, n: Int): Boolean = n > 1 && text[n - 1] in "([{" && text[n - 2] != ' '

    private fun isStartOfSentence(text: String, n: Int): Boolean =
        text.getOrNull(if (text.getOrNull(n - 1) == ' ') n - 2 else n - 1)?.let { it in ".!?:" } != false

    /** Whether the short word that starts after [n] is the only one, or the first of several endings. */
    private fun isWordAlone(text: String, n: Int): Boolean {
        var end = n + 1
        while (isPartOfWord(text.getOrNull(end))) end++
        while (end < text.length && (text[end] == ' ' || text[end] in PUNCTUATION)) end++
        return end == text.length || text[end] == '-'
    }

    private fun quoteOrEnd(n: Int, isOpening: Boolean) {
        if (isOpening) quotations++ else if (quotations > 0) quotations-- else lastApostrophe = n
    }

    private fun isSign(character: Char) = character == '*' || isSymbol(character)

    /** Also that of `.5`, which some write without its zero. */
    private fun isStartOfNumber(text: String, n: Int): Boolean {
        if (text[n].isDigit) return true
        val isFree = n == 0 || text[n - 1] in " -"
        return how != ReadAs.EXACTLY && isFree && text[n] in ".," && text.getOrNull(n + 1).isDigit
    }

    private fun number(text: String, n: Int): Int {
        close(n)
        if (how == ReadAs.EXACTLY) {
            var end = n + 1
            while (text.getOrNull(end).isDigit) end++
            add(PieceKind.NUMBER, text.substring(n, end), n, end)
            return end
        }
        endOfDate(text, n)?.let { end ->
            inParts(text.substring(n, end), n, "/.- ") { digits, place ->
                add(PieceKind.NUMBER, digits, place, place + digits.length, WrittenNumber.of(listOf(digits), ""))
                joint = Joint.HYPHEN
            }
            joint = Joint.SPACE
            return end
        }
        if (way.isListApart) {
            var end = n + 1
            while (text.getOrNull(end).isDigit || text.getOrNull(end) == '.' && text.getOrNull(end + 1).isDigit) end++
            val part = text.substring(n, end)
            add(PieceKind.NUMBER, part, n, end, DigitRun.at(part, start = 0).number)
            return end
        }
        val run = DigitRun.at(text, n)
        val whole = run.number
        if (whole != null) add(PieceKind.NUMBER, text.substring(n, run.end), n, run.end, whole)
        // They are several numbers, such as those of a list or a date. What goes between two spaces can be one.
        else inParts(text.substring(n, run.end), n, " ") { part, from ->
            val number = DigitRun.at(part, 0).number
            if (number != null) add(PieceKind.NUMBER, part, from, from + part.length, number)
            else inParts(part, from, ".,'") { digits, place ->
                val own = WrittenNumber.of(listOf(digits), "")
                add(PieceKind.NUMBER, digits, place, place + digits.length, own)
            }
        }
        return run.end
    }

    /** `12/05/1978`, `12-5-1978` and `12. 5. 1978` are the same date. One of its three numbers has to be a year. */
    private fun endOfDate(text: String, n: Int): Int? {
        val sizes = mutableListOf<Int>()
        var known: Char? = null
        var end = n
        while (true) {
            val from = end
            while (end - from < 5 && text.getOrNull(end).isDigit) end++
            sizes += end - from
            if (sizes.size == 3) break
            val separator = text.getOrNull(end)
            if (separator == null || separator !in "/.-" || sizes.size == 2 && separator != known) return null
            known = separator
            // `12. 5. 1978`
            end += if (separator == '.' && text.getOrNull(end + 1) == ' ') 2 else 1
        }
        val isYear = sizes[2] == 4 || sizes[2] == 2 && known != '.'
        val isDate = sizes[1] in 1..2 && (sizes[0] in 1..2 && isYear || sizes[0] == 4 && sizes[2] in 1..2)
        val goesOn = text.getOrNull(end)?.let { it in "/.-" } == true && text.getOrNull(end + 1).isDigit
        return end.takeIf { isDate && !goesOn }
    }

    /** Each part of a text that is not empty, with its place. */
    private inline fun inParts(text: String, place: Int, separators: String, use: (String, Int) -> Unit) {
        var from = 0
        for (n in 0..text.length) {
            if (n < text.length && text[n] !in separators) continue
            if (n > from) use(text.substring(from, n), place + from)
            from = n + 1
        }
    }
}
