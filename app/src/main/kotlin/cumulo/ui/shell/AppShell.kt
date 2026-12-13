package cumulo.ui.shell

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.zIndex
import androidx.compose.ui.Alignment
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import app.cumulo.mobile.R
import cumulo.ui.Destination
import cumulo.ui.theme.LocalAppPalette
import cumulo.ui.theme.Size
import cumulo.ui.theme.bottomNavigationSelectedColor
import cumulo.ui.theme.bottomNavigationUnselectedColor

/** Shared app bars; pages own their actions and navigation state. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppShell(
    title: String,
    current: Destination,
    onSelectDestination: (Destination) -> Unit,
    onBack: (() -> Unit)? = null,
    /** 当前页提供「新建」时为非空；null = 顶栏不显示 ＋。 */
    onCreate: (() -> Unit)? = null,
    createLabel: String = "",
    /** Page actions appear immediately before creation. */
    extraAction: (@Composable () -> Unit)? = null,
    topBarContent: (@Composable () -> Unit)? = null,
    snackbarHost: @Composable () -> Unit = {},
    content: @Composable (Modifier) -> Unit,
) {
    val palette = LocalAppPalette.current
    val dialogViewport = cumulo.ui.components.LocalDialogViewport.current
    val activeIcon = Color(palette.bottomNavigationSelectedColor())
    val inactiveIcon = Color(palette.bottomNavigationUnselectedColor())
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = snackbarHost,
        topBar = {
            Column {
              TopAppBar(
                title = { Text(title) },
                navigationIcon = {
                    if (onBack != null) {
                        IconButton(onClick = onBack) {
                            Icon(
                                painter = painterResource(R.drawable.ic_back),
                                contentDescription = "返回",
                            )
                        }
                    }
                },
                actions = {
                    extraAction?.invoke()
                    if (onCreate != null) {
                        IconButton(onClick = onCreate) {
                            Icon(
                                painter = painterResource(R.drawable.ic_add),
                                contentDescription = createLabel.ifBlank { "新建" },
                            )
                        }
                    }
                },
                windowInsets = TopAppBarDefaults.windowInsets,
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color(palette.chrome),
                    scrolledContainerColor = Color(palette.chrome),
                    titleContentColor = Color(palette.onChrome),
                    navigationIconContentColor = Color(palette.onChrome),
                    actionIconContentColor = Color(palette.onChrome),
                ),
              )
            }
        },
        bottomBar = {
            NavigationBar(
                modifier = Modifier.onGloballyPositioned { dialogViewport.bottomPx = it.boundsInWindow().top },
                // 显式消费导航栏高度：手势条不该盖住最后一项。
                windowInsets = WindowInsets.navigationBars,
                containerColor = Color(palette.chrome),
                tonalElevation = androidx.compose.ui.unit.Dp(0f),
            ) {
                for (dest in Destination.entries) {
                    NavigationBarItem(
                        selected = dest == current,
                        onClick = { onSelectDestination(dest) },
                        icon = {
                            Icon(
                                painter = painterResource(dest.icon),
                                // 底栏不显示文字；无障碍仍需要可读名称。
                                contentDescription = dest.label,
                            )
                        },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = activeIcon,
                            selectedTextColor = activeIcon,
                            indicatorColor = Color.Transparent,
                            unselectedIconColor = inactiveIcon,
                            unselectedTextColor = inactiveIcon,
                        ),
                    )
                }
            }
        },
    ) { padding ->
        Box(modifier = Modifier.padding(padding).fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            content(Modifier.widthIn(max = Size.CONTENT_MAX).fillMaxSize())
            if (topBarContent != null) {
                Box(
                    modifier = Modifier.align(Alignment.TopCenter)
                        .widthIn(max = Size.CONTENT_MAX).fillMaxWidth().zIndex(1f),
                ) {
                    topBarContent()
                }
            }
        }
    }
}
