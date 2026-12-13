package cumulo.ui.bubble

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventPass
import kotlin.math.abs
import kotlinx.coroutines.withTimeoutOrNull

/** The initial hit path retains the primary pointer outside this row and list until up/cancel. */
fun Modifier.bubbleGestures(
    enabledDrag: Boolean = true,
    onGestureStart: () -> Unit = {},
    onSwipeOffset: (Float) -> Unit,
    onSwipeCommit: (Float) -> Unit,
    onLongPressDragStart: (Float) -> Unit = {},
    onLongPressDrag: (Float) -> Unit = {},
    onLongPressDragEnd: (Float) -> Unit = {},
    onLongPressDragCancel: () -> Unit = {},
    onLongPressDragPointer: (Float, Float) -> Unit = { _, _ -> },
): Modifier = composed {
    val callbacks by rememberUpdatedState(
        GestureCallbacks(onGestureStart, onSwipeOffset, onSwipeCommit,
            onLongPressDragStart, onLongPressDrag, onLongPressDragEnd, onLongPressDragCancel, onLongPressDragPointer),
    )
    pointerInput(enabledDrag) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            callbacks.start()
            val start = down.position
            var totalDx = 0f
            var totalDy = 0f
            val slop = viewConfiguration.touchSlop
            val mode = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                var result: GestureMode? = null
                while (result == null) {
                    val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
                        ?: return@withTimeoutOrNull GestureMode.DONE
                    if (!change.pressed || change.isConsumed) return@withTimeoutOrNull GestureMode.DONE
                    totalDx = change.position.x - start.x
                    totalDy = change.position.y - start.y
                    if (abs(totalDx) > slop || abs(totalDy) > slop) {
                        result = if (abs(totalDx) > abs(totalDy)) GestureMode.SWIPE else GestureMode.SCROLL
                    }
                }
                result
            } ?: if (enabledDrag) GestureMode.DRAG else GestureMode.SCROLL
            if (mode == GestureMode.DONE || mode == GestureMode.SCROLL) return@awaitEachGesture
            var released = false
            try {
                if (mode == GestureMode.DRAG) {
                    callbacks.dragStart(start.y)
                    callbacks.dragPointer(start.x, start.y)
                }
                else callbacks.swipeOffset(totalDx)
                while (true) {
                    // A drag owns this pointer before descendants/scroll containers can consume it.
                    // Keep local coordinates outside the bounds; clamping here loses edge motion.
                    val pass = if (mode == GestureMode.DRAG) PointerEventPass.Initial else PointerEventPass.Main
                    val change = awaitPointerEvent(pass).changes.firstOrNull { it.id == down.id } ?: break
                    totalDx = change.position.x - start.x
                    totalDy = change.position.y - start.y
                    if (mode == GestureMode.DRAG) {
                        callbacks.drag(totalDy)
                        callbacks.dragPointer(change.position.x, change.position.y)
                    }
                    else callbacks.swipeOffset(totalDx)
                    change.consume()
                    if (!change.pressed) {
                        released = true
                        // End synchronously. The coordinator stops its frame job before any save.
                        if (mode == GestureMode.DRAG) callbacks.dragEnd(totalDy)
                        else callbacks.swipeCommit(totalDx)
                        break
                    }
                }
            } finally {
                if (!released) {
                    if (mode == GestureMode.DRAG) callbacks.dragCancel()
                    else callbacks.swipeOffset(0f)
                }
            }
        }
    }
}

private data class GestureCallbacks(
    val start: () -> Unit,
    val swipeOffset: (Float) -> Unit,
    val swipeCommit: (Float) -> Unit,
    val dragStart: (Float) -> Unit,
    val drag: (Float) -> Unit,
    val dragEnd: (Float) -> Unit,
    val dragCancel: () -> Unit,
    val dragPointer: (Float, Float) -> Unit,
)
private enum class GestureMode { SWIPE, DRAG, SCROLL, DONE }
