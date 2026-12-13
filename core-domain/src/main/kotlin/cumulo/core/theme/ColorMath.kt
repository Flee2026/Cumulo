package cumulo.core.theme

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * 主题推导用的纯数学：亮度、对比度、混合与"保证可读"。
 *
 * 放在 core-domain 而不是 Compose 层，是因为这些是**规则**而不是视觉：
 * 同一个背景色推导出的 on 色必须与主题是否渲染无关，也必须能单测。
 * 颜色一律用不透明 ARGB `Int`，不依赖 Android `Color`。
 */
object ColorMath {

    private const val BLACK = 0xFF000000.toInt()
    private const val WHITE = 0xFFFFFFFF.toInt()

    /** WCAG 相对亮度。 */
    fun luminance(color: Int): Double {
        fun channel(shift: Int): Double {
            val s = ((color ushr shift) and 0xFF) / 255.0
            return if (s <= 0.03928) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * channel(16) + 0.7152 * channel(8) + 0.0722 * channel(0)
    }

    /** WCAG 对比度，1.0–21.0。 */
    fun contrastRatio(a: Int, b: Int): Double {
        val la = luminance(a)
        val lb = luminance(b)
        return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
    }

    /** 背景偏亮还是偏暗：取黑/白中对比度更高的一侧。 */
    fun isLight(color: Int): Boolean =
        contrastRatio(color, BLACK) >= contrastRatio(color, WHITE)

    /** 给定背景，取可读的 on 色：在深墨与近白之间选对比度更高的一个。 */
    fun contrastOn(background: Int, dark: Int = BLACK, light: Int = WHITE): Int =
        if (contrastRatio(background, dark) >= contrastRatio(background, light)) dark else light

    /** 把 [overlay] 按 [fraction]（0–1）叠到 [base] 上，用于生成分层表面。 */
    fun blend(base: Int, overlay: Int, fraction: Float): Int {
        val f = fraction.coerceIn(0f, 1f)
        fun channel(shift: Int): Int {
            val b = (base ushr shift) and 0xFF
            val o = (overlay ushr shift) and 0xFF
            return (b + (o - b) * f).roundToInt().coerceIn(0, 255)
        }
        return (0xFF shl 24) or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
    }

    /**
     * 把 [foreground] 往黑或白推，直到它对 [background] 达到 [minContrast]。
     *
     * 已经达标时原样返回——主题色不该为了"保证"而被无谓改掉。
     * 两个方向都达不到（例如极窄亮度带）时返回对比度较高的那个。
     */
    fun ensureContrast(foreground: Int, background: Int, minContrast: Double = 4.5): Int {
        if (contrastRatio(foreground, background) >= minContrast) return foreground
        var best = foreground
        var bestRatio = contrastRatio(foreground, background)
        for (target in intArrayOf(BLACK, WHITE)) {
            for (step in 1..10) {
                val candidate = blend(foreground, target, step / 10f)
                val ratio = contrastRatio(candidate, background)
                if (ratio > bestRatio) {
                    best = candidate
                    bestRatio = ratio
                }
                if (ratio >= minContrast) return candidate
            }
        }
        return best
    }
}
