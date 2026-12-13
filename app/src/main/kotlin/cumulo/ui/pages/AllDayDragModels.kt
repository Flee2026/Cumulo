package cumulo.ui.pages

import kotlin.math.abs
import kotlin.math.roundToInt

internal data class AllDayPlacedRow(val row: ItemRow, val top: Float, val height: Float)

/** Time keeps its full height. Cards add space instead of covering or compressing time. */
internal class AllDayTimeLayout(
    rows: List<ItemRow>,
    draggedKey: String,
    val hourHeight: Float,
    val bubbleHeight: Float,
    val rowGap: Float,
) {
    private val rowExtent = bubbleHeight + rowGap
    private val cardsBeforeMinute = IntArray(1441)
    val entries: List<AllDayPlacedRow>
    val height: Float

    init {
        require(hourHeight.isFinite() && hourHeight > 0f)
        require(bubbleHeight.isFinite() && bubbleHeight > 0f)
        require(rowGap.isFinite() && rowGap >= 0f)
        val ordered = rows.filter { it.key != draggedKey && it.scheduledMinute?.let { m -> m in 0..1439 } == true }
            .sortedWith(compareBy<ItemRow>({ it.minuteOfDay }, { it.item.createdAt }, { it.key }))
        for (row in ordered) cardsBeforeMinute[row.minuteOfDay + 1]++
        for (minute in 1..1440) cardsBeforeMinute[minute] += cardsBeforeMinute[minute - 1]
        entries = ordered.mapIndexed { index, row ->
            AllDayPlacedRow(row, row.minuteOfDay * hourHeight / 60f + index * rowExtent, bubbleHeight)
        }
        height = 24f * hourHeight + entries.size * rowExtent
    }

    /** The start of a minute, before cards at that minute. Also used to draw the time grid. */
    fun yAtMinute(minute: Int): Float {
        val safeMinute = minute.coerceIn(0, 1440)
        return safeMinute * hourHeight / 60f + cardsBeforeMinute[safeMinute] * rowExtent
    }

    /** A card's whole band maps back to its time; blank time subtracts all earlier card heights. */
    fun slotAt(contentY: Float): Int? {
        if (!contentY.isFinite()) return null
        var low = 0
        var high = entries.size
        while (low < high) {
            val middle = (low + high) / 2
            if (entries[middle].top <= contentY) low = middle + 1 else high = middle
        }
        val previous = entries.getOrNull(low - 1)
        if (previous != null && contentY < previous.top + rowExtent) {
            return (previous.row.minuteOfDay / 5f).roundToInt().coerceIn(0, 287)
        }
        return minuteSlotAt(contentY - low * rowExtent, hourHeight)
    }

    /** Same-minute previews use the persisted timeline comparator, never a temporary manual order. */
    fun insertionY(row: ItemRow, minute: Int): Float = minute * hourHeight / 60f + entries.count {
        it.row.minuteOfDay < minute || (it.row.minuteOfDay == minute &&
            (it.row.item.createdAt < row.item.createdAt ||
                (it.row.item.createdAt == row.item.createdAt && it.row.key < row.key)))
    } * rowExtent
}

internal object DragScrollTuning {
    const val BASE_SPEED = 500f
    const val MAXIMUM_SPEED = 1000f
    const val EDGE = 96f
    const val INITIAL_SLOP = 4f
    const val REVERSE_SLOP = 12f
}

internal enum class DragScrollFeedback { MANUAL, AUTO, EDGE }

internal fun dragScrollFeedback(
    pointerX: Float?,
    viewportLeft: Float,
    viewportWidth: Float,
    pointerY: Float,
    viewportHeight: Float,
    direction: Int,
    edge: Float = DragScrollTuning.EDGE,
): DragScrollFeedback {
    if (pointerX != null && pointerX.isFinite() && viewportWidth > 0f &&
        pointerX < viewportLeft + viewportWidth / 2f
    ) return DragScrollFeedback.MANUAL
    if (direction == 0 || viewportHeight <= 0f || edge <= 0f) return DragScrollFeedback.MANUAL
    val distance = if (direction < 0) pointerY else viewportHeight - pointerY
    return if (distance < minOf(edge, viewportHeight / 3f)) DragScrollFeedback.EDGE
    else DragScrollFeedback.AUTO
}

/** Direction changes only after a deliberate excursion from the farthest finger position. */
internal class DragScrollController(
    private val baseSpeed: Float = DragScrollTuning.BASE_SPEED,
    private val maximumSpeed: Float = DragScrollTuning.MAXIMUM_SPEED,
    private val edge: Float = DragScrollTuning.EDGE,
    private val directionSlop: Float = DragScrollTuning.INITIAL_SLOP,
    private val reverseSlop: Float = DragScrollTuning.REVERSE_SLOP,
) {
    var velocity: Float = 0f
        private set
    var direction: Int = 0
        private set
    private var position = 0f
    private var extreme = 0f
    private var turnFrom = 0f
    private var turnElapsed = TURN_SECONDS

    fun pointerDelta(delta: Float) {
        if (!delta.isFinite() || delta == 0f) return
        position += delta
        val next = when (direction) {
            0 -> if (abs(position) >= directionSlop) if (position > 0f) 1 else -1 else 0
            1 -> {
                extreme = maxOf(extreme, position)
                if (extreme - position >= reverseSlop) -1 else 1
            }
            else -> {
                extreme = minOf(extreme, position)
                if (position - extreme >= reverseSlop) 1 else -1
            }
        }
        if (next != direction) {
            turnFrom = velocity
            turnElapsed = if (direction == 0 || velocity == 0f) TURN_SECONDS else 0f
            direction = next
            extreme = position
        }
    }

    fun step(seconds: Float, pointerY: Float, height: Float,
             canScrollBackward: Boolean = true, canScrollForward: Boolean = true,
             pointerX: Float? = null, viewportLeft: Float = 0f, viewportWidth: Float = 0f): Float {
        if (direction == 0 || height <= 0f || !height.isFinite() || !pointerY.isFinite()) return 0f
        if (pointerX != null && pointerX.isFinite() && viewportWidth > 0f &&
            pointerX < viewportLeft + viewportWidth / 2f
        ) {
            velocity = 0f
            turnFrom = 0f
            turnElapsed = TURN_SECONDS
            return 0f
        }
        val allowed = if (direction < 0) canScrollBackward else canScrollForward
        if (!allowed) {
            velocity = 0f
            turnFrom = 0f
            turnElapsed = TURN_SECONDS
            return 0f
        }
        // Only the edge in the requested direction accelerates, so a reverse gesture can leave it.
        val band = minOf(edge, height / 3f)
        val distance = if (direction < 0) pointerY else height - pointerY
        val proximity = (1f - distance / band).coerceIn(0f, 1f)
        val smooth = proximity * proximity * (3f - 2f * proximity)
        val target = direction * (baseSpeed + (maximumSpeed - baseSpeed) * smooth)
        val elapsed = if (seconds.isFinite()) seconds.coerceAtLeast(0f) else 0f
        turnElapsed = (turnElapsed + elapsed).coerceAtMost(TURN_SECONDS)
        velocity = turnFrom + (target - turnFrom) * (turnElapsed / TURN_SECONDS)
        if ((velocity < 0f && !canScrollBackward) || (velocity > 0f && !canScrollForward)) velocity = 0f
        return velocity
    }

    fun consumed(requested: Float, actual: Float) {
        if (abs(actual) + 0.01f < abs(requested)) {
            velocity = 0f
            turnFrom = 0f
            turnElapsed = TURN_SECONDS
        }
    }

    fun stop() {
        velocity = 0f
        direction = 0
        position = 0f
        extreme = 0f
        turnFrom = 0f
        turnElapsed = TURN_SECONDS
    }

    private companion object { const val TURN_SECONDS = 0.15f }
}
