package cumulo.ui.pages

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Job

/** Positive input reveals the calendar; negative input hides it before the list consumes it. */
internal fun calendarScrollConsumption(
    available: Float,
    visibleHeight: Float,
    fullHeight: Float,
    listAtTop: Boolean,
    draggingTask: Boolean,
): Float {
    if (draggingTask || !available.isFinite() || fullHeight <= 0f) return 0f
    return when {
        available < 0f -> -minOf(-available, visibleHeight.coerceIn(0f, fullHeight))
        available > 0f && listAtTop -> minOf(available, (fullHeight - visibleHeight).coerceAtLeast(0f))
        else -> 0f
    }
}

internal fun calendarSettleExpanded(
    fraction: Float,
    velocityDp: Float,
    gestureActivated: Boolean,
): Boolean = when {
    gestureActivated && velocityDp >= CalendarCollapseState.FLING_THRESHOLD_DP_PER_SECOND -> true
    gestureActivated && velocityDp <= -CalendarCollapseState.FLING_THRESHOLD_DP_PER_SECOND -> false
    else -> fraction >= .5f
}

internal fun calendarFingerDeltaFromScroll(scrollDelta: Float): Float = scrollDelta
internal fun calendarFingerVelocityFromScroll(scrollVelocity: Float): Float = scrollVelocity

internal class CalendarCollapseState(expanded: Boolean) {
    var fraction by mutableFloatStateOf(if (expanded) 1f else 0f)
        private set
    var fullHeight by mutableFloatStateOf(0f)
    var listAtTop by mutableStateOf(true)
    var draggingTask by mutableStateOf(false)
    var animation: Job? = null
    var gestureThresholdPx: Float = GESTURE_THRESHOLD_DP
    private var accumulatedGesture = 0f
    private var gestureDirection = 0
    var gestureActivated: Boolean = false
        private set
    val downwardPullActivated: Boolean get() = gestureActivated
    val visibleHeight: Float get() = fraction * fullHeight

    /** Applies the same resisted threshold in either direction; downward expansion requires list top. */
    fun gestureDelta(available: Float, atTop: Boolean = listAtTop): Float {
        if (!available.isFinite() || draggingTask || available == 0f ||
            !gestureThresholdPx.isFinite() || gestureThresholdPx < 0f ||
            (available > 0f && !atTop)
        ) {
            resetDownwardPull()
            return 0f
        }
        val direction = if (available > 0f) 1 else -1
        if (direction != gestureDirection) {
            accumulatedGesture = 0f
            gestureActivated = false
            gestureDirection = direction
        }
        val total = accumulatedGesture + kotlin.math.abs(available)
        if (total <= gestureThresholdPx) {
            accumulatedGesture = total
            return 0f
        }
        accumulatedGesture = gestureThresholdPx
        gestureActivated = true
        val excess = total - gestureThresholdPx
        return direction * excess * DRAG_RESISTANCE
    }

    fun consume(available: Float, atTop: Boolean = listAtTop): Float {
        val consumed = calendarScrollConsumption(available, visibleHeight, fullHeight, atTop, draggingTask)
        if (consumed != 0f) {
            animation?.cancel()
            fraction = ((visibleHeight + consumed) / fullHeight).coerceIn(0f, 1f)
        }
        return consumed
    }

    fun downwardPullDelta(available: Float, atTop: Boolean = listAtTop): Float =
        if (available > 0f) gestureDelta(available, atTop) else 0f

    fun resetDownwardPull() {
        accumulatedGesture = 0f
        gestureDirection = 0
        gestureActivated = false
    }

    fun freeze() {
        animation?.cancel()
        draggingTask = true
    }

    suspend fun settle(expanded: Boolean) {
        if (draggingTask) return
        val target = if (expanded) 1f else 0f
        if (fraction != target) animate(fraction, target, animationSpec = tween(SETTLE_DURATION_MS)) { value, _ ->
            if (!draggingTask) fraction = value
        }
    }

    companion object {
        const val GESTURE_THRESHOLD_DP = 120f
        const val DRAG_RESISTANCE = .35f
        const val FLING_THRESHOLD_DP_PER_SECOND = 1600f
        const val SETTLE_DURATION_MS = 280
    }
}
