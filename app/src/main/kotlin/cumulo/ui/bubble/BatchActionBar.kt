package cumulo.ui.bubble

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import app.cumulo.mobile.R
import cumulo.ui.components.SelectionAction
import cumulo.ui.components.SelectionSemanticTone
import cumulo.ui.components.SelectionActionBar

/** Separate selection state from actions so both remain usable with large text. */
@Composable
fun BatchActionBar(
    count: Int,
    onComplete: () -> Unit,
    onDelete: () -> Unit,
    onCancel: () -> Unit,
    onInvert: () -> Unit,
    completionIsUndo: Boolean,
    completionEnabled: Boolean = true,
    modifier: Modifier = Modifier,
) {
    SelectionActionBar(
        count = count,
        onInvert = onInvert,
        actions = buildList {
            add(SelectionAction(R.drawable.ic_close, "取消选择", onCancel))
            add(SelectionAction(
                icon = if (completionIsUndo) R.drawable.ic_status_pending else R.drawable.ic_status_done,
                label = if (completionIsUndo) "未完成" else "完成",
                onClick = onComplete,
                enabled = completionEnabled,
                semanticTone = if (completionIsUndo) SelectionSemanticTone.DANGER else SelectionSemanticTone.SUCCESS,
            ))
            add(SelectionAction(R.drawable.ic_trash, "删除", onDelete, semanticTone = SelectionSemanticTone.DANGER))
        },
        modifier = modifier,
    )
}
