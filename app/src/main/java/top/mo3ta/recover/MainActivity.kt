package top.mo3ta.recover

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import top.mo3ta.recover.data.model.ScannedFile
import top.mo3ta.recover.data.permission.PermissionHelper
import top.mo3ta.recover.ui.RecoveryViewModel
import top.mo3ta.recover.ui.screens.CarveScreen
import top.mo3ta.recover.ui.screens.HistoryScreen
import top.mo3ta.recover.ui.screens.HomeScreen
import top.mo3ta.recover.ui.screens.PreviewScreen
import top.mo3ta.recover.ui.screens.ResultFilter
import top.mo3ta.recover.ui.screens.ResultsScreen
import top.mo3ta.recover.ui.screens.ScanScreen
import top.mo3ta.recover.ui.screens.SettingsScreen
import top.mo3ta.recover.ui.theme.Mo3taRecoverTheme

private object Routes {
    const val HOME = "home"
    const val SCAN = "scan"
    const val RESULTS_BASE = "results"
    const val RESULTS = "results?filter={filter}"
    const val PREVIEW = "preview"
    const val HISTORY = "history"
    const val SETTINGS = "settings"
    const val CARVE = "carve"

    fun results(filter: ResultFilter = ResultFilter.ALL): String =
        "$RESULTS_BASE?filter=${filter.name}"
}

class MainActivity : ComponentActivity() {

    private val viewModel: RecoveryViewModel by viewModels {
        RecoveryViewModel.factory(application as Mo3taRecoverApp)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            Mo3taRecoverTheme {
                Mo3taRecoverRoot(viewModel)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshAccess()
    }
}

@Composable
private fun Mo3taRecoverRoot(viewModel: RecoveryViewModel) {
    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }
    val message by viewModel.message.collectAsState()
    val context = LocalContext.current

    LaunchedEffect(message) {
        val text = message
        if (text != null) {
            snackbarHostState.showSnackbar(text)
            viewModel.showMessage(null)
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        viewModel.refreshAccess()
    }

    val scanFolderLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri: Uri? ->
        if (uri != null) {
            takePersistable(viewModel, uri, read = true, write = true)
            viewModel.addScanFolder(uri)
            viewModel.showMessage("Folder added to scan list.")
        }
    }

    val destinationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri: Uri? ->
        if (uri != null) {
            takePersistable(viewModel, uri, read = true, write = true)
            viewModel.setDestination(uri)
            viewModel.showMessage("Recovery folder set. Files will be copied to its Mo3ta-Recover subfolder.")
        }
    }

    val quickPickLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val uri = result.data?.data
        if (result.resultCode == android.app.Activity.RESULT_OK && uri != null) {
            takePersistable(viewModel, uri, read = true, write = true)
            viewModel.addScanFolder(uri)
            viewModel.showMessage("Folder added to scan list.")
        }
    }

    val imageFileLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) {
            takePersistable(viewModel, uri, read = true, write = false)
            viewModel.setCarveSource(uri)
        }
    }

    fun openFilePreview(file: ScannedFile) {
        viewModel.setPreview(file)
        navController.navigate(Routes.PREVIEW)
    }

    fun openRecoveryFolder() {
        val destination = viewModel.settings.value.destination
        if (destination == null) {
            viewModel.showMessage("Choose a recovery folder first (Settings → Recovery folder).")
            return
        }
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(Uri.parse(destination), "vnd.android.document/directory")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            context.startActivity(intent)
        } catch (e: Exception) {
            viewModel.showMessage("No file manager can open that folder. Change it in Settings.")
        }
    }

    NavHost(
        navController = navController,
        startDestination = Routes.HOME,
        enterTransition = {
            fadeIn(animationSpec = tween(220)) +
                slideIntoContainer(AnimatedContentTransitionScope.SlideDirection.Start, tween(220)) { it / 10 }
        },
        exitTransition = {
            fadeOut(animationSpec = tween(180))
        },
        popEnterTransition = {
            fadeIn(animationSpec = tween(200))
        },
        popExitTransition = {
            fadeOut(animationSpec = tween(180)) +
                slideOutOfContainer(AnimatedContentTransitionScope.SlideDirection.End, tween(200)) { it / 10 }
        },
    ) {
        composable(Routes.HOME) {
            HomeScreen(
                viewModel = viewModel,
                snackbarHostState = snackbarHostState,
                onRequestPermissions = {
                    permissionLauncher.launch(PermissionHelper.permissionsToRequest())
                },
                onPickScanFolder = { scanFolderLauncher.launch(null) },
                onQuickPickFolder = { docPath ->
                    quickPickLauncher.launch(buildTreePickIntent(docPath))
                },
                onOpenCarve = { navController.navigate(Routes.CARVE) },
                onStartScan = { navController.navigate(Routes.SCAN) },
                onOpenResults = { filter -> navController.navigate(Routes.results(filter)) },
                onOpenHistory = { navController.navigate(Routes.HISTORY) },
                onOpenSettings = { navController.navigate(Routes.SETTINGS) },
            )
        }
        composable(Routes.SCAN) {
            ScanScreen(
                viewModel = viewModel,
                snackbarHostState = snackbarHostState,
                onDone = {
                    navController.navigate(Routes.results(ResultFilter.ALL)) {
                        popUpTo(Routes.HOME)
                    }
                },
                onBack = { navController.popBackStack() },
            )
        }
        composable(
            route = Routes.RESULTS,
            arguments = listOf(
                navArgument("filter") {
                    type = NavType.StringType
                    defaultValue = ResultFilter.ALL.name
                },
            ),
        ) { backStackEntry ->
            val filterName = backStackEntry.arguments?.getString("filter")
            val initialFilter = runCatching {
                ResultFilter.valueOf(filterName ?: ResultFilter.ALL.name)
            }.getOrDefault(ResultFilter.ALL)
            ResultsScreen(
                viewModel = viewModel,
                snackbarHostState = snackbarHostState,
                initialFilter = initialFilter,
                onBack = { navController.popBackStack() },
                onPreview = { file -> openFilePreview(file) },
                onPickDestination = { destinationLauncher.launch(null) },
                onOpenRecoveryFolder = { openRecoveryFolder() },
            )
        }
        composable(Routes.PREVIEW) {
            PreviewScreen(
                viewModel = viewModel,
                snackbarHostState = snackbarHostState,
                onBack = { navController.popBackStack() },
                onPickDestination = { destinationLauncher.launch(null) },
            )
        }
        composable(Routes.HISTORY) {
            HistoryScreen(
                viewModel = viewModel,
                snackbarHostState = snackbarHostState,
                onBack = { navController.popBackStack() },
                onOpenRecoveryFolder = { openRecoveryFolder() },
            )
        }
        composable(Routes.SETTINGS) {
            SettingsScreen(
                viewModel = viewModel,
                snackbarHostState = snackbarHostState,
                onBack = { navController.popBackStack() },
                onPickScanFolder = { scanFolderLauncher.launch(null) },
                onPickDestination = { destinationLauncher.launch(null) },
                onQuickPickFolder = { docPath ->
                    quickPickLauncher.launch(buildTreePickIntent(docPath))
                },
                onOpenRecoveryFolder = { openRecoveryFolder() },
            )
        }
        composable(Routes.CARVE) {
            CarveScreen(
                viewModel = viewModel,
                snackbarHostState = snackbarHostState,
                onBack = { navController.popBackStack() },
                onPickImageFile = { imageFileLauncher.launch(arrayOf("*/*")) },
                onOpenResults = { navController.navigate(Routes.results(ResultFilter.CARVED)) },
            )
        }
    }
}

private fun buildTreePickIntent(documentPath: String): Intent {
    val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
        addFlags(
            Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION,
        )
        val initialUri = DocumentsContract.buildTreeDocumentUri(
            "com.android.externalstorage.documents",
            documentPath,
        )
        putExtra(DocumentsContract.EXTRA_INITIAL_URI, initialUri)
    }
    return intent
}

private fun takePersistable(viewModel: RecoveryViewModel, uri: Uri, read: Boolean, write: Boolean) {
    val context = viewModel.getApplication<Mo3taRecoverApp>()
    val flags = (if (read) Intent.FLAG_GRANT_READ_URI_PERMISSION else 0) or
        (if (write) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0)
    try {
        context.contentResolver.takePersistableUriPermission(uri, flags)
    } catch (e: Exception) {
        viewModel.showMessage("Could not keep access to that folder: ${e.message}")
    }
}
