package cumulo.ui.pages

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size as DrawSize
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import cumulo.ui.theme.AccentPreset
import cumulo.ui.components.DialogActions
import cumulo.ui.theme.controlBorderOn
import cumulo.ui.theme.LocalAppPalette
import cumulo.ui.theme.PaletteCategory
import cumulo.ui.theme.Radius
import cumulo.ui.theme.RgbColorInputState
import cumulo.ui.theme.SavedTheme
import cumulo.ui.theme.Space
import cumulo.ui.theme.ThemeCustomization
import cumulo.ui.theme.ThemeMode
import cumulo.ui.theme.TypeScale
import cumulo.ui.theme.colorValue
import cumulo.ui.theme.parseColorInput
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

@Composable
internal fun AppearanceSettings(theme: ThemeCustomization) {
    val state = theme.state
    val systemDark = isSystemInDarkTheme()
    val editingDark = state.isDark(systemDark)
    var expandedCategory by rememberSaveable { mutableStateOf<PaletteCategory?>(null) }
    var themeName by rememberSaveable { mutableStateOf("") }
    var nameError by rememberSaveable { mutableStateOf(false) }
    var confirmation by remember { mutableStateOf<Pair<SavedTheme, Boolean>?>(null) }

    SettingGroup("显示模式") {
        ThemeOptionGrid(ThemeMode.entries, { it.label }, { state.mode == it }, { theme.setMode(it) })
    }
    SettingGroup("主题色") {
        ThemeOptionGrid(
            AccentPreset.entries,
            { it.label },
            { preset ->
                state.accent == preset
            },
            { theme.applyAccent(it) },
            swatch = { Color(theme.accentColor(it, state.isDark(systemDark))) },
        )
    }
    SettingGroup("自定义颜色") {
        PalettePreview()
        val colors = theme.colorsForDisplay(editingDark)
        PaletteCategory.entries.forEachIndexed { index, category ->
            if (index > 0) SettingDivider()
            PaletteColorRow(
                category = category,
                currentColor = colors.colorValue(category),
                editingDark = editingDark,
                expanded = expandedCategory == category,
                onExpandedChange = { expandedCategory = if (it) category else null },
                onChange = { theme.setColor(category, it, editingDark) },
            )
        }
        SettingDivider()
        TextButton(onClick = { theme.resetCurrent(editingDark) }, modifier = Modifier.padding(horizontal = Space.S)) {
            Text(if (editingDark) "重置夜间配色" else "重置日间配色")
        }
    }
    SettingGroup("保存主题") {
        Column(Modifier.padding(Space.L), verticalArrangement = Arrangement.spacedBy(Space.S)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.S)) {
                OutlinedTextField(
                    value = themeName,
                    onValueChange = { themeName = it.take(24); nameError = false },
                    label = { Text("主题名称") },
                    singleLine = true,
                    isError = nameError,
                    modifier = Modifier.weight(1f),
                )
                OutlinedButton(onClick = {
                    if (theme.saveTheme(themeName)) { themeName = ""; nameError = false } else nameError = true
                }, enabled = themeName.isNotBlank(), colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                )) { Text("保存") }
            }
            Text(
                if (nameError) "名称已存在，请换一个名称。" else "保存两套配色与显示模式，后续调整不会覆盖已保存主题。",
                style = MaterialTheme.typography.bodySmall,
                color = if (nameError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            state.savedThemes.forEach { saved ->
                SettingDivider()
                Text(saved.name, fontSize = TypeScale.BODY, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Start)
                ThemeOptionGrid(listOf("应用", "覆盖", "删除"), { it }, { false }, {
                    when (it) {
                        "应用" -> theme.applyTheme(saved.id)
                        "覆盖" -> confirmation = saved to false
                        else -> confirmation = saved to true
                    }
                }, padded = false, selectionEnabled = false)
            }
        }
    }
    confirmation?.let { (saved, deleting) ->
        AlertDialog(
            onDismissRequest = { confirmation = null },
            title = { Text(if (deleting) "删除主题" else "覆盖主题") },
            text = { Text(if (deleting) "删除“${saved.name}”？当前配色会保留。" else "用当前配色与显示模式覆盖“${saved.name}”？") },
            confirmButton = {
                DialogActions(
                    onDismiss = { confirmation = null },
                    onConfirm = {
                        if (deleting) theme.deleteTheme(saved.id) else theme.overwriteTheme(saved.id)
                        confirmation = null
                    },
                    confirmLabel = if (deleting) "删除" else "覆盖",
                    destructive = deleting,
                )
            },
        )
    }
}

@Composable
private fun PalettePreview() {
    val palette = LocalAppPalette.current
    Column(Modifier.fillMaxWidth().padding(Space.L)
        .background(Color(palette.surface), RoundedCornerShape(Radius.SM)).padding(Space.M),
        verticalArrangement = Arrangement.spacedBy(Space.S)) {
        Surface(color = Color(palette.card), contentColor = Color(palette.on(palette.card)),
            shape = RoundedCornerShape(Radius.SM), tonalElevation = 0.dp) {
            Column(Modifier.padding(Space.M), verticalArrangement = Arrangement.spacedBy(Space.S)) {
                Text("区块预览", style = MaterialTheme.typography.bodySmall)
                cumulo.ui.bubble.BubbleCard("09:30", "任务预览", cumulo.core.model.ItemStatus.PENDING,
                    emptyMap(), emptyList(), statusInteractive = false)
                Row(horizontalArrangement = Arrangement.spacedBy(Space.S)) {
                    Surface(color = Color(palette.primary), contentColor = Color(palette.on(palette.primary)),
                        shape = RoundedCornerShape(Radius.BUTTON)) { Text("强调", Modifier.padding(Space.S)) }
                    Surface(color = Color(palette.selectionColor), contentColor = Color(palette.onSelection),
                        shape = RoundedCornerShape(Radius.BUTTON)) { Text("选中", Modifier.padding(Space.S)) }
                }
            }
        }
    }
}

@Composable
private fun <T> ThemeOptionGrid(
    options: List<T>,
    label: (T) -> String,
    selected: (T) -> Boolean,
    onSelect: (T) -> Unit,
    swatch: ((T) -> Color)? = null,
    padded: Boolean = true,
    selectionEnabled: Boolean = true,
    compact: Boolean = false,
) {
    val palette = LocalAppPalette.current
    val selection = Color(palette.selectionColor)
    val density = LocalDensity.current
    val fontScale = density.fontScale
    BoxWithConstraints(Modifier.fillMaxWidth().then(if (padded) Modifier.padding(Space.L) else Modifier)) {
        val minimumWidth = if (compact) with(density) {
            maxOf(48.dp, TypeScale.CAPTION.toDp() * options.maxOf { label(it).length } + Space.S * 2)
        } else if (fontScale > 1.4f) 128.dp else if (swatch == null) 88.dp else 72.dp
        val columns = ((maxWidth + Space.S) / (minimumWidth + Space.S)).toInt()
            .coerceIn(1, if (compact) 5 else 4).coerceAtMost(options.size)
        Column(
            modifier = if (selectionEnabled) Modifier.selectableGroup() else Modifier,
            verticalArrangement = Arrangement.spacedBy(Space.S),
        ) {
            options.chunked(columns).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.S)) {
                    row.forEach { item ->
                        val active = selected(item)
                        OutlinedButton(
                            onClick = { onSelect(item) },
                            modifier = Modifier.weight(1f).then(if (selectionEnabled) Modifier.semantics {
                                this.selected = active
                                role = Role.RadioButton
                            } else Modifier),
                            border = BorderStroke(if (active) 2.dp else 1.dp,
                                if (active) Color(palette.controlBorderOn(palette.card)) else MaterialTheme.colorScheme.outline),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = if (active) selection else MaterialTheme.colorScheme.surfaceContainerHigh,
                                contentColor = if (active) Color(palette.onSelection) else MaterialTheme.colorScheme.onSurface,
                            ),
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = Space.S, vertical = Space.S),
                        ) {
                            swatch?.let {
                                Box(Modifier.padding(end = Space.XS).size(12.dp)
                                    .background(it(item), RoundedCornerShape(4.dp)))
                            }
                            Text(label(item), textAlign = TextAlign.Center,
                                fontSize = if (compact) TypeScale.CAPTION else TypeScale.BODY)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PaletteColorRow(
    category: PaletteCategory,
    currentColor: Int,
    editingDark: Boolean,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onChange: (Int) -> Unit,
) {
    var input by remember(category, editingDark) { mutableStateOf(RgbColorInputState(currentColor)) }
    var hsv by remember(category, editingDark) { mutableStateOf(rgbToHsv(currentColor)) }
    LaunchedEffect(currentColor, editingDark) {
        input = input.reconcile(currentColor)
        hsv = rgbToHsv(currentColor)
    }
    val currentOnColorChange by rememberUpdatedState(onChange)
    fun updateHsv(next: HsvColor) {
        val normalized = next.normalized()
        hsv = normalized
        currentOnColorChange(hsvToColor(normalized))
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = Space.M, vertical = Space.XS)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.S),
        ) {
            Text(
                text = "${category.label} RGB",
                fontSize = TypeScale.CAPTION,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.widthIn(min = 40.dp),
            )
            Surface(
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(Radius.SM),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(
                    1.dp,
                    if (parseColorInput(input.text) == null) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.outline,
                ),
            ) {
                BasicTextField(
                    value = input.text,
                    onValueChange = { text ->
                        input = input.edit(text)
                        parseColorInput(text)?.let(onChange)
                    },
                    singleLine = true,
                    textStyle = TextStyle(
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = TypeScale.CAPTION,
                        textAlign = TextAlign.Center,
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    modifier = Modifier.fillMaxWidth()
                        .padding(horizontal = Space.S, vertical = Space.M)
                        .onFocusChanged { if (!it.isFocused) input = RgbColorInputState(currentColor) }
                        .semantics { contentDescription = "${category.label} RGB" },
                )
            }
            Surface(
                modifier = Modifier.size(48.dp)
                    .clickable(role = Role.Button) { onExpandedChange(true) }
                    .semantics {
                        contentDescription = "${category.label}颜色"
                        stateDescription = if (expanded) "颜色选择器已打开" else "打开颜色选择器"
                    },
                shape = RoundedCornerShape(Radius.SM),
                color = Color(currentColor),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            ) {}
        }
        if (expanded) {
            cumulo.ui.components.BoundedDialog(onDismissRequest = { onExpandedChange(false) }) {
                Surface(
                    modifier = Modifier.widthIn(max = 280.dp).fillMaxWidth(),
                    shape = RoundedCornerShape(Radius.MD),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Column(Modifier.padding(Space.M)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "${category.label}颜色",
                                fontSize = TypeScale.SECTION,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(
                                onClick = { onExpandedChange(false) },
                                modifier = Modifier.size(40.dp),
                            ) {
                                Icon(
                                    painter = androidx.compose.ui.res.painterResource(app.cumulo.mobile.R.drawable.ic_close),
                                    contentDescription = "关闭颜色选择器",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        HsvPicker(
                            category = category,
                            hsv = hsv,
                            onChange = ::updateHsv,
                            modifier = Modifier.align(Alignment.CenterHorizontally).widthIn(max = 256.dp),
                        )
                    }
                }
            }
        }
    }
}

internal enum class HsvPickerTarget { HUE, SATURATION_VALUE }

@Composable
private fun HsvPicker(category: PaletteCategory, hsv: HsvColor, onChange: (HsvColor) -> Unit, modifier: Modifier = Modifier) {
    var activeTarget by remember(category) { mutableStateOf<HsvPickerTarget?>(null) }
    val currentHsv by rememberUpdatedState(hsv)
    val currentOnChange by rememberUpdatedState(onChange)
    fun apply(target: HsvPickerTarget, point: Offset, canvasSize: DrawSize) {
        val next = updateHsvAtPoint(
            target = target,
            x = point.x,
            y = point.y,
            width = canvasSize.width,
            height = canvasSize.height,
            current = currentHsv,
        )
        if (next != currentHsv) currentOnChange(next)
    }
    fun hitTarget(point: Offset, canvasSize: DrawSize) = hsvPickerTargetAt(
        x = point.x,
        y = point.y,
        width = canvasSize.width,
        height = canvasSize.height,
    )

    Canvas(
        modifier = modifier.fillMaxWidth().widthIn(max = 320.dp).aspectRatio(1f)
            .pointerInput(category) {
                val canvasSize = DrawSize(size.width.toFloat(), size.height.toFloat())
                detectTapGestures { point ->
                    hitTarget(point, canvasSize)?.let { apply(it, point, canvasSize) }
                }
            }
            .pointerInput(category) {
                val canvasSize = DrawSize(size.width.toFloat(), size.height.toFloat())
                detectDragGestures(
                    onDragStart = { point ->
                        activeTarget = hitTarget(point, canvasSize)
                        activeTarget?.let { apply(it, point, canvasSize) }
                    },
                    onDragEnd = { activeTarget = null },
                    onDragCancel = { activeTarget = null },
                    onDrag = { change, _ ->
                        activeTarget?.let { target ->
                            apply(target, change.position, canvasSize)
                            change.consume()
                        }
                    },
                )
            }
            .semantics {
                contentDescription = "${category.label}色环和饱和度明度面板"
                stateDescription = "色相 ${hsv.hue.roundToInt()}，饱和度 ${(hsv.saturation * 100).roundToInt()}%，明度 ${(hsv.value * 100).roundToInt()}%"
                customActions = listOf(
                    CustomAccessibilityAction("色相增加") { currentOnChange(currentHsv.copy(hue = currentHsv.hue + 1f).normalized()); true },
                    CustomAccessibilityAction("色相减少") { currentOnChange(currentHsv.copy(hue = currentHsv.hue - 1f).normalized()); true },
                    CustomAccessibilityAction("饱和度增加") { currentOnChange(currentHsv.copy(saturation = currentHsv.saturation + .05f).normalized()); true },
                    CustomAccessibilityAction("饱和度减少") { currentOnChange(currentHsv.copy(saturation = currentHsv.saturation - .05f).normalized()); true },
                    CustomAccessibilityAction("明度增加") { currentOnChange(currentHsv.copy(value = currentHsv.value + .05f).normalized()); true },
                    CustomAccessibilityAction("明度减少") { currentOnChange(currentHsv.copy(value = currentHsv.value - .05f).normalized()); true },
                )
            },
    ) {
        val side = size.minDimension
        val center = Offset(size.width / 2f, size.height / 2f)
        val geometry = hsvPickerGeometry(side)
        val ringWidth = geometry.ringWidth
        val ringRadius = geometry.ringRadius
        val ringTopLeft = Offset(center.x - ringRadius, center.y - ringRadius)
        val ringSize = DrawSize(ringRadius * 2f, ringRadius * 2f)
        val segmentCount = 180
        val degreesPerSegment = 360f / segmentCount
        repeat(segmentCount) { index ->
            val start = index * degreesPerSegment
            drawArc(
                color = Color.hsv(start, 1f, 1f),
                startAngle = start - 90f,
                sweepAngle = degreesPerSegment + .35f,
                useCenter = false,
                topLeft = ringTopLeft,
                size = ringSize,
                style = Stroke(width = ringWidth, cap = StrokeCap.Butt),
            )
        }

        val squareSize = geometry.squareSize
        val squareTopLeft = Offset(center.x - squareSize / 2f, center.y - squareSize / 2f)
        val squareDrawSize = DrawSize(squareSize, squareSize)
        val hueColor = Color.hsv(hsv.hue, 1f, 1f)
        drawRect(
            brush = Brush.horizontalGradient(listOf(Color.White, hueColor), squareTopLeft.x, squareTopLeft.x + squareSize),
            topLeft = squareTopLeft,
            size = squareDrawSize,
        )
        drawRect(
            brush = Brush.verticalGradient(
                listOf(Color.Transparent, Color.Black), squareTopLeft.y, squareTopLeft.y + squareSize,
            ),
            topLeft = squareTopLeft,
            size = squareDrawSize,
        )
        drawRect(
            color = Color.Black.copy(alpha = .28f),
            topLeft = squareTopLeft,
            size = squareDrawSize,
            style = Stroke(width = 1.dp.toPx()),
        )

        val hueAngle = (hsv.hue - 90f) * (PI.toFloat() / 180f)
        val huePoint = Offset(center.x + cos(hueAngle) * ringRadius, center.y + sin(hueAngle) * ringRadius)
        drawCircle(Color.White, radius = ringWidth * .58f, center = huePoint)
        drawCircle(Color.Black, radius = ringWidth * .58f, center = huePoint, style = Stroke(width = 2.dp.toPx()))

        val svPoint = Offset(
            squareTopLeft.x + hsv.saturation * squareSize,
            squareTopLeft.y + (1f - hsv.value) * squareSize,
        )
        drawCircle(Color.White, radius = 7.dp.toPx(), center = svPoint)
        drawCircle(Color.Black, radius = 7.dp.toPx(), center = svPoint, style = Stroke(width = 2.dp.toPx()))
    }
}

internal data class HsvColor(val hue: Float, val saturation: Float, val value: Float) {
    fun normalized() = copy(
        hue = ((hue % 360f) + 360f) % 360f,
        saturation = saturation.coerceIn(0f, 1f),
        value = value.coerceIn(0f, 1f),
    )
}

internal data class HsvPickerGeometry(
    val ringWidth: Float,
    val ringRadius: Float,
    val squareSize: Float,
) {
    val innerRingRadius: Float get() = ringRadius - ringWidth / 2f
    val squareCornerRadius: Float get() = squareSize / kotlin.math.sqrt(2f)
}

internal fun hsvPickerGeometry(side: Float): HsvPickerGeometry {
    require(side > 0f)
    val ringWidth = side * .085f
    val ringRadius = side / 2f - ringWidth / 2f
    val innerRingRadius = ringRadius - ringWidth / 2f
    return HsvPickerGeometry(ringWidth, ringRadius, innerRingRadius * kotlin.math.sqrt(2f))
}

internal fun rgbToHsv(color: Int): HsvColor {
    val red = (color ushr 16 and 0xFF) / 255f
    val green = (color ushr 8 and 0xFF) / 255f
    val blue = (color and 0xFF) / 255f
    val max = maxOf(red, green, blue)
    val min = minOf(red, green, blue)
    val range = max - min
    val hue = when {
        range == 0f -> 0f
        max == red -> 60f * (((green - blue) / range) % 6f)
        max == green -> 60f * ((blue - red) / range + 2f)
        else -> 60f * ((red - green) / range + 4f)
    }
    return HsvColor(if (hue < 0f) hue + 360f else hue, if (max == 0f) 0f else range / max, max)
}

internal fun hsvToColor(color: HsvColor): Int {
    val normalized = color.normalized()
    val chroma = normalized.value * normalized.saturation
    val secondary = chroma * (1f - abs(normalized.hue / 60f % 2f - 1f))
    val match = normalized.value - chroma
    val (red, green, blue) = when {
        normalized.hue < 60f -> Triple(chroma, secondary, 0f)
        normalized.hue < 120f -> Triple(secondary, chroma, 0f)
        normalized.hue < 180f -> Triple(0f, chroma, secondary)
        normalized.hue < 240f -> Triple(0f, secondary, chroma)
        normalized.hue < 300f -> Triple(secondary, 0f, chroma)
        else -> Triple(chroma, 0f, secondary)
    }
    fun byte(component: Float) = ((component + match) * 255f).roundToInt().coerceIn(0, 255)
    return (0xFF shl 24) or (byte(red) shl 16) or (byte(green) shl 8) or byte(blue)
}

internal fun hueAtPoint(x: Float, y: Float, centerX: Float, centerY: Float): Float {
    val degrees = Math.toDegrees(atan2((y - centerY).toDouble(), (x - centerX).toDouble())).toFloat()
    return ((degrees + 90f) % 360f + 360f) % 360f
}

internal fun saturationValueAtPoint(
    x: Float,
    y: Float,
    left: Float,
    top: Float,
    side: Float,
    hue: Float,
): HsvColor {
    require(side > 0f)
    return HsvColor(
        hue = hue,
        saturation = ((x - left) / side).coerceIn(0f, 1f),
        value = (1f - (y - top) / side).coerceIn(0f, 1f),
    )
}

internal fun hsvPickerTargetAt(x: Float, y: Float, width: Float, height: Float): HsvPickerTarget? {
    val side = minOf(width, height)
    if (side <= 0f || x !in 0f..width || y !in 0f..height) return null
    val centerX = width / 2f
    val centerY = height / 2f
    val geometry = hsvPickerGeometry(side)
    val squareSide = geometry.squareSize
    if (abs(x - centerX) <= squareSide / 2f && abs(y - centerY) <= squareSide / 2f) {
        return HsvPickerTarget.SATURATION_VALUE
    }
    val distance = kotlin.math.hypot(x - centerX, y - centerY)
    return HsvPickerTarget.HUE.takeIf { abs(distance - geometry.ringRadius) <= geometry.ringWidth * 1.5f }
}

internal fun updateHsvAtPoint(
    target: HsvPickerTarget,
    x: Float,
    y: Float,
    width: Float,
    height: Float,
    current: HsvColor,
): HsvColor {
    val side = minOf(width, height)
    return when (target) {
        HsvPickerTarget.HUE -> current.copy(hue = hueAtPoint(x, y, width / 2f, height / 2f)).normalized()
        HsvPickerTarget.SATURATION_VALUE -> {
            val squareSide = hsvPickerGeometry(side).squareSize
            saturationValueAtPoint(
                x = x,
                y = y,
                left = (width - squareSide) / 2f,
                top = (height - squareSide) / 2f,
                side = squareSide,
                hue = current.hue,
            )
        }
    }
}
