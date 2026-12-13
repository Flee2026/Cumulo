package cumulo.ui.pages

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntOffset
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import cumulo.core.model.Dimension
import cumulo.ui.bubble.BubbleCard
import cumulo.ui.theme.LocalAppPalette
import cumulo.ui.theme.Radius
import cumulo.ui.theme.Space
import cumulo.ui.theme.TypeScale
import cumulo.ui.theme.ensureContrast
import cumulo.ui.theme.taskRowHeight
import java.time.LocalDate
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlin.math.abs
import kotlin.math.roundToInt

internal data class DragSession(
    val row: ItemRow,
    val date: LocalDate,
    val startPointerY: Float,
    val pointerY: Float = startPointerY,
    val targetSlot: Int? = null,
    val moved: Boolean = false,
)

internal sealed interface DropPlan {
    data object NoOp : DropPlan
    data class Place(val row: ItemRow, val date: LocalDate, val minute: Int) : DropPlan
}

internal fun planDrop(session: DragSession?): DropPlan {
    val drag = session ?: return DropPlan.NoOp
    val slot = drag.targetSlot ?: return DropPlan.NoOp
    if (!drag.moved || slot !in 0..287) return DropPlan.NoOp
    val originalMinute = drag.row.scheduledMinute
    if (originalMinute == slot * 5) return DropPlan.NoOp
    return DropPlan.Place(drag.row, drag.date, slot * 5)
}

internal fun minuteSlotAt(contentY: Float, hourHeight: Float): Int? {
    if (!contentY.isFinite() || hourHeight <= 0f || !hourHeight.isFinite()) return null
    return (contentY / hourHeight * 12f).roundToInt().coerceIn(0, 287)
}

internal fun visibleDragViewportHeight(
    overlayHeight: Float,
    overlayTopRoot: Float,
    visibleBottomRoot: Float,
): Float {
    if (!overlayHeight.isFinite() || overlayHeight <= 0f) return 0f
    if (!overlayTopRoot.isFinite() || visibleBottomRoot == Float.POSITIVE_INFINITY || visibleBottomRoot.isNaN()) {
        return overlayHeight
    }
    if (visibleBottomRoot == Float.NEGATIVE_INFINITY) return 0f
    return minOf(overlayHeight, (visibleBottomRoot - overlayTopRoot).coerceAtLeast(0f))
}

internal class AllDayDragCoordinator {
    var session by mutableStateOf<DragSession?>(null)
        private set
    private var viewportTop = 0f
    private var viewportHeight = 0f
    private var scrollOffset = 0f
    private var hourHeight = 0f
    private var viewportWidth = 0f
    private var viewportLeft = 0f
    private var pointerX: Float? = null
    private var rowSnapshot: List<ItemRow>? = null
    private var layout: AllDayTimeLayout? = null
    private var scrolling = DragScrollController()
    private var stopScroll: (() -> Unit)? = null
    private var movementSlop = DragScrollTuning.INITIAL_SLOP
    var feedback by mutableStateOf(DragScrollFeedback.MANUAL)
        private set
    var sessionId: Long = 0L
        private set
    val scrollVelocity: Float get() = scrolling.velocity

    fun begin(row: ItemRow, date: LocalDate, rootY: Float, rows: List<ItemRow>? = null, rootX: Float? = null, density: Float = 1f) {
        cancel()
        movementSlop = DragScrollTuning.INITIAL_SLOP * density
        scrolling = DragScrollController(
            DragScrollTuning.BASE_SPEED * density, DragScrollTuning.MAXIMUM_SPEED * density,
            DragScrollTuning.EDGE * density, movementSlop, DragScrollTuning.REVERSE_SLOP * density,
        )
        sessionId++
        rowSnapshot = rows?.toList()
        viewportTop = 0f
        viewportHeight = 0f
        viewportWidth = 0f
        viewportLeft = 0f
        pointerX = rootX
        scrollOffset = 0f
        hourHeight = 0f
        session = DragSession(row, date, rootY)
        refreshFeedback()
    }
    fun move(totalDy: Float) {
        if (!totalDy.isFinite()) return
        session = session?.let {
            val pointer = it.startPointerY + totalDy
            val moved = it.moved || abs(totalDy) >= movementSlop
            scrolling.pointerDelta(pointer - it.pointerY)
            it.copy(pointerY = pointer, moved = moved)
        }
        refreshTarget()
        refreshFeedback()
    }
    fun pointer(rootX: Float, rootY: Float) {
        val current = session ?: return
        pointerX = rootX
        if (rootY.isFinite()) move(rootY - current.startPointerY) else target(null)
        refreshFeedback()
    }
    fun freezeLayout(rows: List<ItemRow>, hour: Float, bubble: Float, gap: Float, density: Float): AllDayTimeLayout {
        return layout ?: AllDayTimeLayout(rowSnapshot ?: rows.toList(),
            requireNotNull(session).row.key, hour, bubble, gap).also {
            layout = it
            movementSlop = DragScrollTuning.INITIAL_SLOP * density
            scrolling = DragScrollController(
                DragScrollTuning.BASE_SPEED * density, DragScrollTuning.MAXIMUM_SPEED * density,
                DragScrollTuning.EDGE * density, movementSlop, DragScrollTuning.REVERSE_SLOP * density,
            ).also { controller ->
                session?.let { controller.pointerDelta(it.pointerY - it.startPointerY) }
            }
        }
    }
    fun geometry(top: Float, height: Float, scroll: Float, hour: Float, width: Float = 0f, left: Float = 0f) {
        if (session == null || height <= 0f) return
        if (viewportHeight > 0f && (abs(top - viewportTop) > 1f || abs(height - viewportHeight) > 1f ||
                (width > 0f && viewportWidth > 0f && (abs(width - viewportWidth) > 1f || abs(left - viewportLeft) > 1f)))) {
            cancel() // Coordinate systems never change underneath a captured pointer.
            return
        }
        viewportTop = top
        viewportHeight = height
        viewportWidth = width
        viewportLeft = left
        scrollOffset = scroll
        hourHeight = hour
        refreshTarget()
        refreshFeedback()
    }
    private fun refreshTarget() {
        val current = session ?: return
        val pointer = current.pointerY - viewportTop
        val insideX = pointerX?.let { it.isFinite() && (viewportWidth <= 0f || it in viewportLeft..viewportLeft + viewportWidth) } ?: true
        target(if (current.moved && insideX && pointer in 0f..viewportHeight)
            layout?.slotAt(scrollOffset + pointer) ?: minuteSlotAt(scrollOffset + pointer, hourHeight) else null)
    }
    fun target(slot: Int?) {
        session = session?.let { if (it.targetSlot == slot) it else it.copy(targetSlot = slot) }
    }
    private fun refreshFeedback() {
        val current = session
        feedback = if (current == null) DragScrollFeedback.MANUAL else dragScrollFeedback(
            pointerX, viewportLeft, viewportWidth, current.pointerY - viewportTop,
            viewportHeight, scrolling.direction,
        )
    }
    fun scrollStep(seconds: Float, backward: Boolean, forward: Boolean): Float {
        val current = session ?: return 0f
        if (!current.moved) return 0f
        val speed = scrolling.step(
            seconds, current.pointerY - viewportTop, viewportHeight, backward, forward,
            pointerX, viewportLeft, viewportWidth,
        )
        refreshFeedback()
        return speed
    }
    fun consumedScroll(requested: Float, actual: Float) = scrolling.consumed(requested, actual)
    fun attachScrollStop(id: Long, stop: () -> Unit) {
        if (session != null && id == sessionId) stopScroll = stop else stop()
    }
    fun detachScrollStop(id: Long) { if (id == sessionId) stopScroll = null }
    fun finish(): DropPlan {
        val finished = session
        stop()
        return planDrop(finished)
    }
    fun cancel() = stop()
    private fun stop() {
        // This runs inside pointer-up/cancel, before recomposition or a database command.
        scrolling.stop()
        val cancel = stopScroll
        stopScroll = null
        session = null
        rowSnapshot = null
        layout = null
        pointerX = null
        feedback = DragScrollFeedback.MANUAL
        cancel?.invoke()
    }
}

/** The source row owns the gesture; this overlay only draws and scrolls a 24-hour canvas. */
@Composable
internal fun AllDayScheduleOverlay(
    coordinator: AllDayDragCoordinator,
    dimensions: List<Dimension>,
    modifier: Modifier = Modifier,
    rows: List<ItemRow> = emptyList(),
    visibleBottomRoot: Float = Float.POSITIVE_INFINITY,
) {
    val drag = coordinator.session ?: return
    val id = coordinator.sessionId
    val scroll = rememberScrollState()
    val density = LocalDensity.current
    val hourHeight = 144.dp
    val hourPx = with(density) { hourHeight.toPx() }
    val bubblePx = with(density) { taskRowHeight().toPx() }
    val gapPx = with(density) { (Space.XS * 2).toPx() }
    val layout = coordinator.freezeLayout(rows, hourPx, bubblePx, gapPx, density.density)
    var topInRoot by remember { mutableStateOf(0f) }
    var viewportHeight by remember { mutableStateOf(0f) }
    var viewportWidth by remember { mutableStateOf(0f) }
    var leftInRoot by remember { mutableStateOf(0f) }
    val visibleViewportHeight = visibleDragViewportHeight(viewportHeight, topInRoot, visibleBottomRoot)
    val colors = MaterialTheme.colorScheme
    val palette = LocalAppPalette.current
    val backgroundSecondary = Color(ensureContrast(colors.onSurfaceVariant.toArgb(), palette.card))
    val backgroundOutline = Color(ensureContrast(colors.outline.toArgb(), palette.card, 3.0))
    val lifecycle = LocalLifecycleOwner.current.lifecycle

    BackHandler { coordinator.cancel() }
    DisposableEffect(lifecycle, id) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP ||
                event == Lifecycle.Event.ON_DESTROY) coordinator.cancel()
        }
        lifecycle.addObserver(observer)
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) coordinator.cancel()
        onDispose {
            lifecycle.removeObserver(observer)
            if (coordinator.sessionId == id) coordinator.cancel()
        }
    }
    fun updateTarget() {
        coordinator.geometry(topInRoot, viewportHeight, scroll.value.toFloat(), layout.hourHeight, viewportWidth, leftInRoot)
    }
    LaunchedEffect(hourPx, bubblePx, gapPx) {
        if (hourPx != layout.hourHeight || bubblePx != layout.bubbleHeight || gapPx != layout.rowGap) coordinator.cancel()
    }
    LaunchedEffect(id, viewportHeight) {
        if (viewportHeight <= 0f) return@LaunchedEffect
        val job = requireNotNull(currentCoroutineContext()[Job])
        coordinator.attachScrollStop(id) { job.cancel() }
        try {
            val initial = drag.row.scheduledMinute ?: (if (drag.date == LocalDate.now()) java.time.LocalTime.now().let {
                it.hour * 60 + it.minute
            } else 8 * 60)
            val pointer = (drag.startPointerY - topInRoot).coerceIn(0f, viewportHeight)
            scroll.scrollTo((layout.yAtMinute(initial) - pointer).roundToInt().coerceAtLeast(0))
            updateTarget()
            var previous = withFrameNanos { it }
            while (coordinator.session != null && coordinator.sessionId == id) {
                val frame = withFrameNanos { it }
                val elapsed = ((frame - previous) / 1_000_000_000f).coerceIn(0f, 1f / 30f)
                previous = frame
                val velocity = coordinator.scrollStep(elapsed, scroll.canScrollBackward, scroll.canScrollForward)
                if (velocity != 0f) {
                    val requested = velocity * elapsed
                    val consumed = scroll.scrollBy(requested)
                    coordinator.consumedScroll(requested, consumed)
                }
                updateTarget()
            }
        } finally {
            coordinator.detachScrollStop(id)
        }
    }
    LaunchedEffect(drag.pointerY, drag.moved) { updateTarget() }

    val viewportModifier = if (viewportHeight <= 0f) modifier.fillMaxSize()
        else modifier.fillMaxWidth().height(with(density) { visibleViewportHeight.toDp() })
    Box(viewportModifier.clipToBounds().background(colors.surfaceContainer)
        .onGloballyPositioned {
            val position = it.positionInRoot()
            topInRoot = position.y
            leftInRoot = it.positionInRoot().x
            viewportHeight = visibleDragViewportHeight(
                it.size.height.toFloat(), position.y, visibleBottomRoot,
            )
            viewportWidth = it.size.width.toFloat()
            updateTarget()
        }
        .clearAndSetSemantics {}) {
        Box(Modifier.fillMaxSize().verticalScroll(scroll, enabled = false)) {
            Box(Modifier.fillMaxWidth().height(with(density) { layout.height.toDp() })) {
                Canvas(Modifier.fillMaxSize().padding(start = 62.dp, end = Space.L)) {
                    repeat(24 * 12) { slot ->
                        val y = layout.yAtMinute(slot * 5)
                        val major = slot % 12 == 0
                        drawLine(if (major) backgroundOutline else backgroundOutline.copy(alpha = 0.5f),
                            Offset(if (major) 0f else size.width - 12.dp.toPx(), y),
                            Offset(size.width, y), if (major) 1.dp.toPx() else 0.5.dp.toPx())
                    }
                }
                repeat(24) { hour ->
                    Text("%02d:00".format(hour), fontSize = TypeScale.CAPTION,
                        color = backgroundSecondary, modifier = Modifier
                            .offset { IntOffset(0, layout.yAtMinute(hour * 60).roundToInt()) }
                            .padding(start = Space.S, top = Space.XS))
                }
                // Only cards near the viewport need Compose nodes; all heights stay in the pure map.
                for (entry in layout.entries) {
                    if (entry.top + entry.height >= scroll.value - bubblePx &&
                        entry.top <= scroll.value + viewportHeight + bubblePx) {
                        androidx.compose.runtime.key(entry.row.key) {
                            BubbleCard(entry.row.timeLabel, entry.row.item.title, entry.row.displayStatus,
                                entry.row.values, dimensions, statusInteractive = false,
                                modifier = Modifier.fillMaxWidth().offset { IntOffset(0, entry.top.roundToInt()) }
                                    .padding(start = 62.dp, end = Space.L))
                        }
                    }
                }
                drag.targetSlot?.let { slot ->
                    val y = layout.insertionY(drag.row, slot * 5)
                    Canvas(Modifier.fillMaxWidth().height(2.dp).offset { IntOffset(0, y.roundToInt()) }
                        .padding(start = 62.dp, end = Space.L)) {
                        drawLine(Color(palette.selectionColor), Offset.Zero, Offset(size.width, 0f), 2.dp.toPx())
                    }
                }
            }
        }
        val localY = (drag.pointerY - topInRoot).coerceIn(bubblePx / 2f,
            maxOf(bubblePx / 2f, viewportHeight - bubblePx / 2f))
        val minute = drag.targetSlot?.times(5)
        val glow = when (coordinator.feedback) {
            DragScrollFeedback.MANUAL -> Color.White
            DragScrollFeedback.AUTO -> Color(0xFF4C9AFF)
            DragScrollFeedback.EDGE -> Color(0xFF38C978)
        }
        val glowShape = RoundedCornerShape(Radius.SM)
        BubbleCard(
            timeLabel = minute?.let { "%02d:%02d".format(it / 60, it % 60) } ?: "选择时刻",
            title = drag.row.item.title,
            status = drag.row.displayStatus,
            values = drag.row.values,
            dimensions = dimensions,
            statusInteractive = false,
            selected = false,
            modifier = Modifier.fillMaxWidth().padding(start = 62.dp, end = Space.L)
                .graphicsLayer { translationY = localY - bubblePx / 2f; alpha = 0.96f }
                .shadow(
                    elevation = 12.dp,
                    shape = glowShape,
                    clip = false,
                    ambientColor = glow.copy(alpha = 0.82f),
                    spotColor = glow.copy(alpha = 0.82f),
                )
                .border(2.dp, glow, glowShape),
        )
    }
}
