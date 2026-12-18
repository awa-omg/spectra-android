package org.spectra.app.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.navArgument
import androidx.navigation.compose.rememberNavController
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.spectra.app.R
import org.spectra.app.core.Node
import org.spectra.app.core.SpectraErrors
import org.spectra.app.core.Status
import org.spectra.app.ui.discover.DiscoverScreen
import org.spectra.app.ui.library.BoardScreen
import org.spectra.app.ui.library.ImageScreen
import org.spectra.app.ui.library.LibraryScreen
import org.spectra.app.ui.network.NetworkScreen
import org.spectra.app.ui.pin.PinScreen
import org.spectra.app.ui.settings.SettingsScreen
import org.spectra.app.ui.setup.SetupScreen
import org.spectra.app.ui.setup.UnlockScreen
import org.spectra.app.ui.upload.UploadScreen

class AppViewModel : ViewModel() {
    private val current = MutableStateFlow<Status?>(null)
    val status: StateFlow<Status?> = current.asStateFlow()

    init {
        viewModelScope.launch {
            while (true) {
                refresh()
                delay(POLL_MS)
            }
        }
    }

    fun refresh() {
        viewModelScope.launch {
            current.value = try {
                Node.status()
            } catch (e: Throwable) {
                Status(error = SpectraErrors.localize(e.message))
            }
        }
    }

    private companion object {
        const val POLL_MS = 4_000L
    }
}

@Composable
fun SpectraApp() {
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    val appModel: AppViewModel = viewModel()
    val status by appModel.status.collectAsStateWithLifecycle()
    val now = status
    when {
        now == null || (!now.started && now.error.isEmpty()) -> Launching()
        !now.started -> StartFailed(SpectraErrors.localize(now.error), onRetry = appModel::refresh)
        now.locked -> UnlockScreen(onUnlocked = appModel::refresh)
        !now.setupDone -> SetupScreen(onDone = appModel::refresh)
        else -> MainShell(status = now, onChanged = appModel::refresh)
    }
}

@Composable
private fun Launching() {
    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        SpectraLogo(72.dp)
        Spacer(Modifier.height(20.dp))
        CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 3.dp)
    }
}

@Composable
private fun StartFailed(message: String, onRetry: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().statusBarsPadding().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        SpectraLogo(64.dp)
        Spacer(Modifier.height(16.dp))
        Text(stringResource(R.string.start_failed_title), style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(8.dp))
        Text(
            message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(24.dp))
        Button(onClick = onRetry) { Text(stringResource(R.string.retry)) }
    }
}

@Composable
private fun MainShell(status: Status, onChanged: () -> Unit) {
    val nav = rememberNavController()
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route ?: Routes.DISCOVER
    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            if (route in Routes.tabs) {
                BottomBar(
                    current = route,
                    onTab = { nav.navigateTab(it) },
                    onCreate = { nav.navigate(Routes.upload()) },
                )
            }
        },
    ) { padding ->
        NavHost(
            navController = nav,
            startDestination = Routes.DISCOVER,
            modifier = Modifier.padding(padding),
        ) {
            composable(Routes.DISCOVER) {
                DiscoverScreen(
                    status = status,
                    onOpenPin = { persona, hash -> nav.navigate(Routes.pin(persona, hash)) },
                )
            }
            composable(Routes.LIBRARY) {
                LibraryScreen(
                    onOpenImage = { hash -> nav.navigate(Routes.image(hash)) },
                    onOpenBoard = { id -> nav.navigate(Routes.board(id)) },
                )
            }
            composable(Routes.NETWORK) {
                NetworkScreen()
            }
            composable(Routes.SETTINGS) {
                SettingsScreen(status = status, onChanged = onChanged)
            }
            composable(
                route = Routes.UPLOAD,
                arguments = listOf(navArgument("board") {
                    type = NavType.StringType
                    defaultValue = ""
                }),
            ) { back ->
                UploadScreen(
                    board = back.arguments?.getString("board").orEmpty(),
                    onBack = { nav.popBackStack() },
                )
            }
            composable(
                route = Routes.PIN,
                arguments = listOf(
                    navArgument("persona") { type = NavType.StringType },
                    navArgument("hash") { type = NavType.StringType },
                ),
            ) { back ->
                PinScreen(
                    persona = back.arguments?.getString("persona").orEmpty(),
                    hash = back.arguments?.getString("hash").orEmpty(),
                    onBack = { nav.popBackStack() },
                    onOpenImage = { hash -> nav.navigate(Routes.image(hash)) },
                )
            }
            composable(
                route = Routes.IMAGE,
                arguments = listOf(navArgument("hash") { type = NavType.StringType }),
            ) { back ->
                ImageScreen(
                    hash = back.arguments?.getString("hash").orEmpty(),
                    onBack = { nav.popBackStack() },
                    onDeleted = { nav.popBackStack() },
                )
            }
            composable(
                route = Routes.BOARD,
                arguments = listOf(navArgument("id") { type = NavType.StringType }),
            ) { back ->
                BoardScreen(
                    id = back.arguments?.getString("id").orEmpty(),
                    onBack = { nav.popBackStack() },
                    onOpenImage = { hash -> nav.navigate(Routes.image(hash)) },
                    onUpload = { id -> nav.navigate(Routes.upload(id)) },
                    onDeleted = { nav.popBackStack() },
                )
            }
        }
    }
}

private fun NavHostController.navigateTab(route: String) {
    navigate(route) {
        popUpTo(graph.startDestinationId) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

@Composable
private fun BottomBar(current: String, onTab: (String) -> Unit, onCreate: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surface) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .height(72.dp)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TabButton(Routes.DISCOVER, current, Icons.Outlined.Home, stringResource(R.string.tab_home), onTab, Modifier.weight(1f))
            TabButton(Routes.LIBRARY, current, Icons.Outlined.PhotoLibrary, stringResource(R.string.tab_library), onTab, Modifier.weight(1f))
            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                Box(
                    modifier = Modifier
                        .size(50.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary)
                        .clickable(onClick = onCreate),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Filled.Add,
                        contentDescription = stringResource(R.string.upload_title),
                        tint = MaterialTheme.colorScheme.onPrimary,
                    )
                }
            }
            TabButton(Routes.NETWORK, current, Icons.Outlined.Groups, stringResource(R.string.tab_network), onTab, Modifier.weight(1f))
            TabButton(Routes.SETTINGS, current, Icons.Outlined.Settings, stringResource(R.string.tab_settings), onTab, Modifier.weight(1f))
        }
    }
}

@Composable
private fun TabButton(
    route: String,
    current: String,
    icon: ImageVector,
    label: String,
    onTab: (String) -> Unit,
    modifier: Modifier,
) {
    val selected = route == current
    val tint = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        modifier = modifier.fillMaxHeight().clickable { onTab(route) },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, contentDescription = null, tint = tint)
        Text(label, style = MaterialTheme.typography.labelSmall, color = tint)
    }
}
