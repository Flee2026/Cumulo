package cumulo.ui.pages

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier
import cumulo.ui.theme.BorderWidth
import cumulo.ui.theme.LocalIsDarkTheme
import cumulo.ui.theme.Radius
import cumulo.ui.theme.Size
import cumulo.ui.theme.Space
import cumulo.ui.theme.TypeScale

@Composable
internal fun SectionCard(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = Space.M, vertical = Space.XS),
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(Radius.SM),
        border = BorderStroke(
            BorderWidth.THIN,
            MaterialTheme.colorScheme.outlineVariant,
        ),
    ) {
        content()
    }
}

@Composable
internal fun PlanSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = Size.TOUCH_TARGET_MIN)
                .padding(start = Space.L, end = Space.XS),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                fontSize = TypeScale.SECTION,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            trailing()
        }
        HorizontalDivider(
            modifier = Modifier.padding(horizontal = Space.L),
            color = MaterialTheme.colorScheme.outlineVariant,
        )
    }
}

@Composable
internal fun PlanEmptyState(text: String) {
    Text(
        text = text,
        fontSize = TypeScale.CAPTION,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(Space.L),
    )
}
