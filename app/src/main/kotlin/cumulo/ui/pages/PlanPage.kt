package cumulo.ui.pages

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import cumulo.core.model.Dimension
import cumulo.core.plan.PlanTable
import cumulo.core.rules.DimensionValue
import cumulo.ui.components.DialogActions
import cumulo.ui.theme.Space
import cumulo.ui.theme.TypeScale

@Composable
fun PlanPage(
    state: PageState,
    modifier: Modifier = Modifier,
) {
    val ui = state.observe()
    val run = state.launcher()
    var addingDim by remember { mutableStateOf(false) }
    var addingPlan by rememberSaveable { mutableStateOf(false) }
    var renamingDim by remember { mutableStateOf<Dimension?>(null) }
    var settingProgressDim by remember { mutableStateOf<Dimension?>(null) }
    var settingLevelDim by remember { mutableStateOf<Dimension?>(null) }
    var editingTableId by rememberSaveable { mutableStateOf<String?>(null) }
    val editingTableOf = ui.plans.firstOrNull { it.item.id == editingTableId }
    var showingTextId by rememberSaveable { mutableStateOf<String?>(null) }
    val showingTextOf = ui.plans.firstOrNull { it.item.id == showingTextId }
    var confirmDeletePlan by remember { mutableStateOf<ItemRow?>(null) }
    var confirmDeleteDim by remember { mutableStateOf<Dimension?>(null) }
    var trimDims by rememberSaveable { mutableStateOf(false) }
    var selectedPlanId by rememberSaveable {
        mutableStateOf<String?>(null)
    }
    val listState = rememberLazyListState()
    val dimensionScrollState = rememberScrollState()
    val density = LocalDensity.current
    val nameTextMeasurer = rememberTextMeasurer()
    val dimensionNameStyle = MaterialTheme.typography.bodyMedium.copy(fontSize = TypeScale.BODY)
    val dimensionNameWidth = remember(ui.dimensions, density.density, density.fontScale, dimensionNameStyle) {
        val widestTextPx = ui.dimensions.maxOfOrNull { dim ->
            nameTextMeasurer.measure(
                text = AnnotatedString(dim.name),
                style = dimensionNameStyle,
                softWrap = false,
            ).size.width
        } ?: 0
        with(density) { widestTextPx.toDp().value } + Space.M.value
    }
    val selectedPlan = ui.plans.firstOrNull { it.item.id == selectedPlanId }
    androidx.compose.runtime.LaunchedEffect(ui.plans) {
        if (selectedPlan == null) selectedPlanId = ui.plans.firstOrNull()?.let { it.item.id }
    }

    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(top = Space.S, bottom = Space.XL),
    ) {
        item(key = "dimensions", contentType = "dimensions") {
            SectionCard {
                Column {
                    DimensionsHeader(
                        trim = trimDims,
                        hasDimensions = ui.dimensions.isNotEmpty(),
                        onToggleTrim = { trimDims = !trimDims },
                        onAdd = { addingDim = true },
                    )
                    if (ui.dimensions.isEmpty()) {
                        PlanEmptyState(text = "添加维度，记录长期积累。")
                    }
                    ui.dimensions.forEach { dim ->
                        key(dim.key) {
                            DimensionRow(
                                dim = dim,
                                total = ui.dimensionTotals[dim.key] ?: 0.0,
                                trim = trimDims,
                                scrollState = dimensionScrollState,
                                nameColumnWidth = dimensionNameWidth,
                                onRename = { renamingDim = dim },
                                onSetProgress = { settingProgressDim = dim },
                                onSetLevel = { settingLevelDim = dim },
                                onDelete = { confirmDeleteDim = dim },
                            )
                        }
                    }
                }
            }
        }
        item(key = "plans", contentType = "plans") {
            SectionCard {
                Column {
                    PlansHeader(
                        hasSelection = selectedPlan != null,
                        onAdd = { addingPlan = true },
                        onEditTable = { selectedPlan?.let { editingTableId = it.item.id } },
                        onShowText = { selectedPlan?.let { showingTextId = it.item.id } },
                        onDelete = { selectedPlan?.let { confirmDeletePlan = it } },
                    )
                    if (ui.plans.isEmpty()) {
                        PlanEmptyState(text = "添加计划表，整理目标与安排。")
                    }
                    ui.plans.forEach { row ->
                        key(row.item.id) {
                            val table = remember(row.item.id, row.item.note) { state.planTableOf(row) }
                            PlanRow(
                                row = row,
                                table = table,
                                selected = row.item.id == selectedPlanId,
                                onSelectPlan = { selectedPlanId = row.item.id },
                            )
                        }
                    }
                }
            }
        }
        item(key = "year-completion", contentType = "year-heatmap") {
            SectionCard {
                Column {
                    PlanSectionHeader(title = "年度完成度")
                    YearHeatmap(
                        completionByDate = ui.completionByDate,
                        plannedByDate = ui.plannedByDate,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }

    if (addingDim) {
        AddDimensionDialog(
            onDismiss = { addingDim = false },
            onConfirm = { name ->
                addingDim = false
                run { state.addDimension(name) }
            },
        )
    }
    if (addingPlan) {
        NewPlanEntryDialog(
            onDismiss = { addingPlan = false },
            onConfirm = { title, table ->
                run { state.createPlan(title, table ?: PlanTable.default()); addingPlan = false }
            },
        )
    }
    renamingDim?.let { dim ->
        RenameDimensionDialog(
            dim = dim,
            onDismiss = { renamingDim = null },
            onConfirm = { name ->
                renamingDim = null
                run { state.renameDimension(dim.key, name) }
            },
        )
    }
    settingProgressDim?.let { dim ->
        val total = ui.dimensionTotals[dim.key] ?: 0.0
        val level = DimensionValue.levelOf(total)
        val progress = DimensionValue.levelProgress(total)
        DimensionProgressDialog(
            level = level,
            progress = progress,
            onDismiss = { settingProgressDim = null },
            onConfirm = { value ->
                settingProgressDim = null
                run {
                    state.setDimensionTotal(
                        dim.key,
                        DimensionValue.totalStarsFor(level, value),
                    )
                }
            },
        )
    }
    settingLevelDim?.let { dim ->
        val total = ui.dimensionTotals[dim.key] ?: 0.0
        val progress = DimensionValue.levelProgress(total)
        DimensionLevelDialog(
            level = DimensionValue.levelOf(total),
            progress = progress,
            onDismiss = { settingLevelDim = null },
            onConfirm = { value ->
                settingLevelDim = null
                run {
                    state.setDimensionTotal(
                        dim.key,
                        DimensionValue.totalStarsFor(value, progress),
                    )
                }
            },
        )
    }
    editingTableOf?.let { row ->
        PlanTableEditorDialog(
            initial = state.planTableOf(row),
            onDismiss = { editingTableId = null },
            onConfirm = { table ->
                run { state.updatePlanTable(row.item.id, table); editingTableId = null }
            },
        )
    }
    showingTextOf?.let { row ->
        PlanTableTextDialog(
            title = row.item.title,
            initial = state.planTableOf(row),
            onDismiss = { showingTextId = null },
            onConfirm = { table ->
                run { state.updatePlanTable(row.item.id, table); showingTextId = null }
            },
        )
    }
    confirmDeletePlan?.let { row ->
        AlertDialog(
            onDismissRequest = { confirmDeletePlan = null },
            title = { Text("删除计划表") },
            text = { Text("「${row.item.title}」将移至回收站，3 天内可恢复。") },
            confirmButton = {
                DialogActions(
                    onDismiss = { confirmDeletePlan = null },
                    onConfirm = {
                        confirmDeletePlan = null
                        run { state.delete(row.item.id) }
                    },
                    confirmLabel = "删除",
                    destructive = true,
                )
            },
        )
    }
    confirmDeleteDim?.let { dim ->
        AlertDialog(
            onDismissRequest = { confirmDeleteDim = null },
            title = { Text("删除维度") },
            text = { Text("「${dim.name}」及其累计值将永久删除。") },
            confirmButton = {
                DialogActions(
                    onDismiss = { confirmDeleteDim = null },
                    onConfirm = {
                        confirmDeleteDim = null
                        run { state.deleteDimension(dim.key) }
                    },
                    confirmLabel = "删除",
                    destructive = true,
                )
            },
        )
    }
}
