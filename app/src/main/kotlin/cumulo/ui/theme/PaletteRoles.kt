package cumulo.ui.theme

import cumulo.core.theme.ColorMath

/** Daylight selected controls keep their exact fill color; the existing dark outline is retained. */
internal fun AppPalette.controlBorderOn(background: Int): Int =
    if (darkTheme) ensureContrast(selectionControlBorder, background, 3.0) else selectionColor

internal fun AppPalette.bottomNavigationSelectedColor(): Int =
    if (darkTheme) ensureContrast(primary, chrome) else selectionColor

internal fun AppPalette.bottomNavigationUnselectedColor(): Int =
    if (darkTheme) ensureContrast(blendColor(chrome, onChrome, 0.55f), chrome, 3.0) else 0xFFFFFFFF.toInt()

internal fun sharedControlBorder(preferred: Int, bubble: Int, card: Int, chrome: Int): Int =
    selectionRole(preferred, bubble, card, chrome)

private fun selectionRole(preferred: Int, bubble: Int, card: Int, chrome: Int): Int {
    var best = preferred
    var bestCardRatio = 0.0
    var bestAllRatio = 0.0
    var hasReadableCards = false
    val targets = intArrayOf(0xFF000000.toInt(), 0xFFFFFFFF.toInt())
    for (step in 0..100) {
        for (target in targets) {
            val candidate = blendColor(preferred, target, step / 100f)
            val cardRatio = minOf(ColorMath.contrastRatio(candidate, bubble), ColorMath.contrastRatio(candidate, card))
            val allRatio = minOf(cardRatio, ColorMath.contrastRatio(candidate, chrome))
            if (allRatio >= 3.0) return candidate
            val readableCards = cardRatio >= 3.0
            if ((readableCards && !hasReadableCards) ||
                (readableCards == hasReadableCards &&
                    if (readableCards) allRatio > bestAllRatio else cardRatio > bestCardRatio)) {
                best = candidate
                bestCardRatio = cardRatio
                bestAllRatio = allRatio
                hasReadableCards = readableCards
            }
        }
    }
    return best
}
