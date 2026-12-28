package ir.pestoo.myket.data

/**
 * Converts Persian (۰-۹) and Arabic-Indic (٠-٩) digits to ASCII 0-9.
 *
 * The secret disguise code is always compared and stored as ASCII digits, so a
 * Persian keyboard at the calculator or keypad can never lock the owner out.
 */
fun normalizeDigitsToAscii(input: String): String = buildString(input.length) {
    for (character in input) {
        when (character) {
            in '۰'..'۹' -> append('0' + (character - '۰'))
            in '٠'..'٩' -> append('0' + (character - '٠'))
            else -> append(character)
        }
    }
}
