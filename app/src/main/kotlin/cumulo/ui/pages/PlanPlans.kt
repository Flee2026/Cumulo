package cumulo.ui.pages

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import app.cumulo.mobile.R
import cumulo.core.plan.PlanTable
import cumulo.ui.theme.BorderWidth
import cumulo.ui.theme.LocalAppPalette
import cumulo.ui.theme.Radius
import cumulo.ui.theme.Space
import cumulo.ui.theme.TypeScale

@Composable
internal fun PlansHeader(
    hasSelection: Boolean,
    onAdd: () -> Unit,
    onEditTable: () -> Unit,
    onShowText: () -> Unit,
    onDelete: () -> Unit,
) {
    PlanSectionHeader(title = "计划表") {
        PlanActions(
            onEditTable = onEditTable,
            onShowText = onShowText,
            onDelete = onDelete,
            enabled = hasSelection,
        )
        IconButton(onClick = onAdd) {
            Icon(
                painter = painterResource(R.drawable.ic_add),
                contentDescription = "添加计划表",
                tint = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@Composable
internal fun PlanRow(
    row: ItemRow,
    table: PlanTable,
    selected: Boolean,
    onSelectPlan: () -> Unit,
) {
    val palette = LocalAppPalette.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Space.M, vertical = Space.XS)
            .then(if (selected) Modifier.border(
                BorderWidth.SELECTED,
                Color(cumulo.ui.theme.ensureContrast(palette.selectionColor, palette.card, 3.0)),
                RoundedCornerShape(Radius.SM),
            ) else Modifier)
            .semantics { this.selected = selected }
            .clickable(onClick = onSelectPlan)
            .padding(Space.S),
    ) {
        PlanTitle(
            title = row.item.title,
            modifier = Modifier.fillMaxWidth(),
        )
        PlanTableView(
            table = table,
            modifier = Modifier.padding(top = Space.XS),
        )
    }
}

@Composable
internal fun PlanTitle(title: String, modifier: Modifier) {
    Text(
        text = title,
        fontSize = TypeScale.BODY,
        color = MaterialTheme.colorScheme.onSurface,
        textAlign = TextAlign.Start,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier,
    )
}

@Composable
internal fun PlanActions(
    onEditTable: () -> Unit,
    onShowText: () -> Unit,
    onDelete: () -> Unit,
    enabled: Boolean = true,
) {
    val tint = MaterialTheme.colorScheme.onSurface.let {
        if (enabled) it else it.copy(alpha = 0.38f)
    }
    IconButton(onClick = onEditTable, enabled = enabled) {
        Icon(
            painter = painterResource(R.drawable.ic_edit),
            contentDescription = "编辑表格",
            tint = tint,
        )
    }
    IconButton(onClick = onShowText, enabled = enabled) {
        Icon(
            painter = painterResource(R.drawable.ic_text),
            contentDescription = "编辑表格文本",
            tint = tint,
        )
    }
    IconButton(onClick = onDelete, enabled = enabled) {
        Icon(
            painter = painterResource(R.drawable.ic_trash),
            contentDescription = "删除计划表",
            tint = tint,
        )
    }
}

