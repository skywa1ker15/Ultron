package com.ultron.capture

import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.layout.Box
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.ultron.capture.ui.UltronViewModel
import com.ultron.capture.ui.components.UltronCore
import com.ultron.capture.ui.screens.AssistantScreen
import com.ultron.capture.ui.screens.CategoryScreen
import com.ultron.capture.ui.screens.ConnectionsScreen
import com.ultron.capture.ui.screens.EntryListScreen
import com.ultron.capture.ui.screens.EntryScreen
import com.ultron.capture.ui.screens.HomeScreen
import com.ultron.capture.ui.screens.InboxScreen
import com.ultron.capture.ui.screens.SearchScreen
import com.ultron.capture.ui.screens.SettingsScreen
import com.ultron.capture.ui.screens.StatsScreen
import com.ultron.capture.ui.screens.TrashScreen
import com.ultron.capture.ui.screens.VaultScreen
import com.ultron.capture.ui.screens.ActivityScreen
import com.ultron.capture.ui.screens.ExportScreen
import com.ultron.capture.ui.screens.KnowledgeScreen
import com.ultron.capture.ui.screens.VisualsScreen
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult
import com.ultron.capture.ui.theme.UltronColors
import com.ultron.capture.ui.theme.UltronTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val container = (application as UltronApp).container
        setContent {
            val vm: UltronViewModel = viewModel(factory = viewModelFactory { initializer { UltronViewModel(container) } })
            val st by vm.settings.collectAsState()
            UltronTheme(st.theme, st.accent, st.motion) { UltronRoot(vm) }
        }
    }
}

private data class Tab(val route: String, val label: String, val icon: ImageVector, val selectedIcon: ImageVector)

private val tabs = listOf(
    Tab("home", "Home", Icons.Outlined.Home, Icons.Filled.Home),
    Tab("knowledge", "Knowledge", Icons.Outlined.Inventory2, Icons.Filled.Inventory2),
    Tab("activity", "Activity", Icons.Outlined.History, Icons.Filled.History),
    Tab("visuals", "Visuals", Icons.Outlined.Hub, Icons.Filled.Hub),
    Tab("settings", "Settings", Icons.Outlined.Settings, Icons.Filled.Settings),
)

fun NavHostController.openEntry(id: Long) = navigate("entry/$id")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UltronRoot(vm: UltronViewModel) {
    val nav = rememberNavController()
    val snackbar = remember { SnackbarHostState() }
    var showCapture by rememberSaveable { mutableStateOf(false) }
    val backStack by nav.currentBackStackEntryAsState()
    val route = backStack?.destination?.route ?: "home"
    val isTab = tabs.any { it.route == route }

    LaunchedEffect(Unit) { vm.messages.collect { snackbar.showSnackbar(it) } }
    LaunchedEffect(Unit) {
        vm.undoEvents.collect { ev ->
            snackbar.currentSnackbarData?.dismiss()
            if (snackbar.showSnackbar(ev.text, ev.label, duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed) ev.action()
        }
    }

    Box(Modifier.fillMaxSize()) {
    com.ultron.capture.ui.components.AuraBackground()
    Scaffold(
        containerColor = androidx.compose.ui.graphics.Color.Transparent,
        snackbarHost = { SnackbarHost(snackbar) },
        floatingActionButton = {
            if (route != "assistant" && route != "settings" && route != "export/{scope}") {
                FloatingActionButton(
                    onClick = { showCapture = true },
                    containerColor = UltronColors.Red,
                    contentColor = UltronColors.Text,
                    modifier = Modifier.testTag("fab_capture"),
                ) { Icon(Icons.Filled.Add, "Quick capture") }
            }
        },
        bottomBar = {
            if (isTab) {
                NavigationBar(containerColor = UltronColors.Surface.copy(alpha = 0.78f), tonalElevation = 0.dp, modifier = Modifier.drawBehind { drawLine(UltronColors.Steel.copy(alpha = 0.5f), androidx.compose.ui.geometry.Offset(0f, 0f), androidx.compose.ui.geometry.Offset(size.width, 0f), 1f) }) {
                    tabs.forEach { t ->
                        val selected = route == t.route
                        NavigationBarItem(
                            selected = selected,
                            onClick = {
                                nav.navigate(t.route) {
                                    popUpTo("home") { saveState = true }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            icon = { Icon(if (selected) t.selectedIcon else t.icon, t.label) },
                            label = { Text(t.label, maxLines = 1) },
                            modifier = Modifier.testTag("tab_${t.route}"),
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = UltronColors.RedBright, selectedTextColor = UltronColors.RedBright,
                                indicatorColor = UltronColors.RedDeep.copy(alpha = 0.45f),
                                unselectedIconColor = UltronColors.SilverDim, unselectedTextColor = UltronColors.SilverDim,
                            ),
                        )
                    }
                }
            }
        },
    ) { padding ->
        NavHost(
            nav, startDestination = "home", modifier = Modifier.padding(padding),
            enterTransition = { fadeIn() + slideInHorizontally { it / 12 } },
            exitTransition = { fadeOut() },
            popEnterTransition = { fadeIn() },
            popExitTransition = { fadeOut() + slideOutHorizontally { it / 12 } },
        ) {
            composable("home") { HomeScreen(vm, nav) }
            composable("knowledge") { KnowledgeScreen(vm, nav) }
            composable("activity") { ActivityScreen(vm, nav) }
            composable("visuals") { VisualsScreen(vm, nav) }
            composable("export/{scope}", arguments = listOf(navArgument("scope") { type = NavType.StringType })) {
                ExportScreen(vm, nav, it.arguments?.getString("scope") ?: "all")
            }
            composable("vault") { VaultScreen(vm, nav) }
            composable("search") { SearchScreen(vm, nav) }
            composable("connections") { ConnectionsScreen(vm, nav) }
            composable("assistant") { AssistantScreen(vm, nav) }
            composable("inbox") { InboxScreen(vm, nav) }
            composable("trash") { TrashScreen(vm, nav) }
            composable("settings") { SettingsScreen(vm, nav) }
            composable("stats") { StatsScreen(vm, nav) }
            composable("list/{kind}", arguments = listOf(navArgument("kind") { type = NavType.StringType })) {
                EntryListScreen(vm, nav, it.arguments?.getString("kind") ?: "history")
            }
            composable("entry/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) {
                EntryScreen(vm, nav, it.arguments?.getLong("id") ?: 0)
            }
            composable("category/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) {
                CategoryScreen(vm, nav, it.arguments?.getLong("id") ?: 0)
            }
        }
    }

    }

    if (showCapture) {
        val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(onDismissRequest = { showCapture = false }, sheetState = state, containerColor = UltronColors.SurfaceHigh) {
            QuickCaptureSheet(vm) { id ->
                showCapture = false
                if (id != null) nav.openEntry(id)
            }
        }
    }
}

@Composable
fun QuickCaptureSheet(vm: UltronViewModel, onDone: (Long?) -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    var title by rememberSaveable { mutableStateOf("") }
    val capturing by vm.capturing.collectAsState()
    val clipboard = LocalClipboardManager.current
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).navigationBarsPadding().imePadding()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            UltronCore(36.dp, busy = capturing)
            Spacer(Modifier.size(10.dp))
            Text("Quick capture", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            IconButton(onClick = { clipboard.getText()?.text?.let { text = if (text.isBlank()) it else "$text\n$it" } }) {
                Icon(Icons.Outlined.ContentPaste, "Paste")
            }
        }
        OutlinedTextField(
            text, { text = it }, placeholder = { Text("Dump anything — Ultron will organise it") },
            modifier = Modifier.fillMaxWidth().heightIn(min = 160.dp).testTag("quick_capture_text"), minLines = 6, maxLines = 12,
        )
        OutlinedTextField(title, { title = it.take(200) }, label = { Text("Title (optional — generated automatically)") }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
        Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { onDone(null) }) { Text("Cancel") }
            Spacer(Modifier.size(8.dp))
            Button(
                onClick = { vm.capture(text, title.ifBlank { null }) { onDone(it) } },
                enabled = text.isNotBlank() && !capturing,
                colors = ButtonDefaults.buttonColors(containerColor = UltronColors.Red),
                modifier = Modifier.testTag("quick_capture_submit"),
            ) {
                if (capturing) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else Text("Capture")
            }
        }
    }
}

@Composable
fun FullScreenBox(content: @Composable () -> Unit) {
    androidx.compose.foundation.layout.Box(Modifier.fillMaxSize()) { content() }
}
