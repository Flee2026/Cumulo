package cumulo.ui.theme

/** Keep incomplete input and its own color echo, but replace it after external color changes. */
internal data class RgbColorInputState(val text: String, private val submittedColor: Int) {
    constructor(color: Int) : this(colorToRgb(color), color)

    fun edit(text: String) = copy(text = text, submittedColor = parseColorInput(text) ?: submittedColor)

    fun reconcile(color: Int) = if (color == submittedColor) this else RgbColorInputState(color)
}
