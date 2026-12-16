package top.mo3ta.recover

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import top.mo3ta.recover.data.permission.PermissionHelper
import top.mo3ta.recover.data.model.ScannedFile
import top.mo3ta.recover.ui.RecoveryViewModel
import top.mo3ta.recover.ui.screens.CarveScreen
import top.mo3ta.recover.ui.screens.HistoryScreen
import top.mo3ta.recover.ui.screens.HomeScreen
import top.mo3ta.recover.ui.screens.PreviewScreen
import top.mo3ta.recover.ui.screens.ResultsScreen
import top.mo3ta.recover.ui.screens.ScanScreen
import top.mo3ta.recover.ui.screens.SettingsScreen
import top.mo3ta.recover.ui.theme.Mo3taRecoverTheme

private object Routes {
    const val HOME = "home"
    const val SCAN = "scan"
    const val RESULTS = "results"
    const val PREVIEW = "preview"
    const val HISTORY = "history"
    const val SETTINGS = "settings"
    const val CARVE = "carve"
}

class MainActivity : ComponentActivity() {

    private val viewModel: RecoveryViewModel by viewModels {
        RecoveryViewModel.factory(application as Mo3taRecoverApp)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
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

    Scaffold(snackbarHost = { SnackbarHost(snackbarHostState) }) { padding ->
        NavHost(
            navController = navController,
            startDestination = Routes.HOME,
            modifier = Modifier.padding(padding),
        ) {
            composable(Routes.HOME) {
                HomeScreen(
                    viewModel = viewModel,
                    onRequestPermissions = {
                        permissionLauncher.launch(PermissionHelper.permissionsToRequest())
                    },
                    onPickScanFolder = { scanFolderLauncher.launch(null) },
                    onQuickPickFolder = { docPath ->
                        quickPickLauncher.launch(buildTreePickIntent(docPath))
                    },
                    onOpenCarve = { navController.navigate(Routes.CARVE) },
                    onStartScan = { navController.navigate(Routes.SCAN) },
                    onOpenResults = { navController.navigate(Routes.RESULTS) },
                    onOpenHistory = { navController.navigate(Routes.HISTORY) },
                    onOpenSettings = { navController.navigate(Routes.SETTINGS) },
                )
            }
            composable(Routes.SCAN) {
                ScanScreen(
                    viewModel = viewModel,
                    onDone = {
                        navController.navigate(Routes.RESULTS) {
                            popUpTo(Routes.HOME)
                        }
                    },
                    onBack = { navController.popBackStack() },
                )
            }
            composable(Routes.RESULTS) {
                ResultsScreen(
                    viewModel = viewModel,
                    onBack = { navController.popBackStack() },
                    onPreview = { file -> openFilePreview(file) },
                    onPickDestination = { destinationLauncher.launch(null) },
                    onOpenRecoveryFolder = { openRecoveryFolder() },
                )
            }
            composable(Routes.PREVIEW) {
                PreviewScreen(
                    viewModel = viewModel,
                    onBack = { navController.popBackStack() },
                    onPickDestination = { destinationLauncher.launch(null) },
                )
            }
            composable(Routes.HISTORY) {
                HistoryScreen(viewModel = viewModel, onBack = { navController.popBackStack() })
            }
            composable(Routes.SETTINGS) {
                SettingsScreen(
                    viewModel = viewModel,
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
                    onBack = { navController.popBackStack() },
                    onPickImageFile = { imageFileLauncher.launch(arrayOf("*/*")) },
                    onOpenResults = { navController.navigate(Routes.RESULTS) },
                )
            }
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
    // Access through the app context via the Activity's content resolver is
    // handled in MainActivity; here we delegate to a helper using the VM's app.
    val context = viewModel.getApplication<Mo3taRecoverApp>()
    val flags = (if (read) Intent.FLAG_GRANT_READ_URI_PERMISSION else 0) or
        (if (write) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0)
    try {
        context.contentResolver.takePersistableUriPermission(uri, flags)
    } catch (e: Exception) {
        viewModel.showMessage("Could not keep access to that folder: ${e.message}")
    }
}
