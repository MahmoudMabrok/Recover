package top.mo3ta.recover.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import top.mo3ta.recover.Mo3taRecoverApp
import top.mo3ta.recover.data.db.toDomain
import top.mo3ta.recover.data.db.toEntity
import top.mo3ta.recover.data.model.FileStatus
import top.mo3ta.recover.data.model.RecoveryRecord
import top.mo3ta.recover.data.model.ScanProgress
import top.mo3ta.recover.data.model.ScannedFile
import top.mo3ta.recover.data.perf.PerformanceProfile
import top.mo3ta.recover.data.permission.PermissionHelper
import top.mo3ta.recover.data.recovery.RecoveryProgress

data class SettingsUi(
    val scanFolders: List<String> = emptyList(),
    val destination: String? = null,
    val computeHashes: Boolean = false,
    val includeHidden: Boolean = false,
    val deepAnalyze: Boolean = true,
)

data class CarveSourceUi(
    val uriString: String,
    val name: String,
    val sizeBytes: Long,
)

sealed interface ScanUiState {
    data object Idle : ScanUiState
    data class Running(val progress: ScanProgress) : ScanUiState
    data class Done(val found: Int) : ScanUiState
    data object Cancelled : ScanUiState
    data class Failed(val message: String) : ScanUiState
}

sealed interface RecoveryUiState {
    data object Idle : RecoveryUiState
    data class Running(val progress: RecoveryProgress) : RecoveryUiState
    data class Done(val successCount: Int, val failureCount: Int) : RecoveryUiState
    data class Failed(val message: String) : RecoveryUiState
}

class RecoveryViewModel(
    application: Application,
    private val app: Mo3taRecoverApp,
) : AndroidViewModel(application) {

    private val scannedDao = app.database.scannedFileDao()
    private val historyDao = app.database.recoveryHistoryDao()

    val performanceProfile: PerformanceProfile = app.performanceProfile

    val files: StateFlow<List<ScannedFile>> = scannedDao.observeAll()
        .map { entities -> entities.map { it.toDomain() } }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val history: StateFlow<List<RecoveryRecord>> = historyDao.observeAll()
        .map { entities -> entities.map { it.toDomain() } }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /**
     * Keys of files whose SHA-256 matches at least one other file. Computed off the
     * main thread so large libraries never stutter UI frames.
     */
    val duplicateKeys: StateFlow<Set<String>> = files
        .map { list ->
            val counts = HashMap<String, Int>()
            for (item in list) {
                val h = item.sha256
                if (!h.isNullOrBlank()) {
                    val norm = h.lowercase()
                    counts[norm] = (counts[norm] ?: 0) + 1
                }
            }
            if (counts.isEmpty()) return@map emptySet()
            val dupes = HashSet<String>()
            for (item in list) {
                val h = item.sha256
                if (!h.isNullOrBlank() && (counts[h.lowercase()] ?: 0) > 1) {
                    dupes += item.dedupKey
                }
            }
            dupes
        }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    private val _hasAccess = MutableStateFlow(false)
    val hasAccess: StateFlow<Boolean> = _hasAccess

    private val _settings = MutableStateFlow(SettingsUi())
    val settings: StateFlow<SettingsUi> = _settings

    private val _scanState = MutableStateFlow<ScanUiState>(ScanUiState.Idle)
    val scanState: StateFlow<ScanUiState> = _scanState

    private val _recoveryState = MutableStateFlow<RecoveryUiState>(RecoveryUiState.Idle)
    val recoveryState: StateFlow<RecoveryUiState> = _recoveryState

    private val _selection = MutableStateFlow<Set<String>>(emptySet())
    val selection: StateFlow<Set<String>> = _selection

    private val _previewFile = MutableStateFlow<ScannedFile?>(null)
    val previewFile: StateFlow<ScannedFile?> = _previewFile

    private val _carveSource = MutableStateFlow<CarveSourceUi?>(null)
    val carveSource: StateFlow<CarveSourceUi?> = _carveSource

    private val _carveState = MutableStateFlow<ScanUiState>(ScanUiState.Idle)
    val carveState: StateFlow<ScanUiState> = _carveState

    private var carveJob: Job? = null

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message

    private var scanJob: Job? = null
    private var recoveryJob: Job? = null

    init {
        refreshAccess()
        refreshSettings()
    }

    fun refreshAccess() {
        _hasAccess.value = PermissionHelper.hasAnyFolderAccess(
            getApplication<Application>().applicationContext,
            app.settings.scanFolderUris,
        )
    }

    fun refreshSettings() {
        _settings.value = SettingsUi(
            scanFolders = app.settings.scanFolderUris.toList().sorted(),
            destination = app.settings.destinationTreeUri,
            computeHashes = app.settings.computeHashes,
            includeHidden = app.settings.includeHidden,
            deepAnalyze = app.settings.deepAnalyze,
        )
    }

    fun addScanFolder(uri: Uri) {
        app.settings.scanFolderUris = app.settings.scanFolderUris + uri.toString()
        refreshSettings()
        refreshAccess()
    }

    fun removeScanFolder(uriString: String) {
        app.settings.scanFolderUris = app.settings.scanFolderUris - uriString
        refreshSettings()
        refreshAccess()
    }

    fun setDestination(uri: Uri?) {
        app.settings.destinationTreeUri = uri?.toString()
        refreshSettings()
    }

    fun setComputeHashes(value: Boolean) {
        app.settings.computeHashes = value
        refreshSettings()
    }

    fun setIncludeHidden(value: Boolean) {
        app.settings.includeHidden = value
        refreshSettings()
    }

    fun setDeepAnalyze(value: Boolean) {
        app.settings.deepAnalyze = value
        refreshSettings()
    }

    fun setCarveSource(uri: Uri) {
        val context = getApplication<Application>().applicationContext
        val doc = try {
            androidx.documentfile.provider.DocumentFile.fromSingleUri(context, uri)
        } catch (e: Exception) {
            null
        }
        _carveSource.value = CarveSourceUi(
            uriString = uri.toString(),
            name = doc?.name ?: "disk-image",
            sizeBytes = doc?.length() ?: -1L,
        )
        _carveState.value = ScanUiState.Idle
    }

    fun startCarve() {
        if (carveJob?.isActive == true) return
        val source = _carveSource.value
        if (source == null) {
            _message.value = "Pick a disk image file first."
            return
        }
        _carveState.value = ScanUiState.Running(ScanProgress(0, "Opening disk image…"))
        carveJob = viewModelScope.launch {
            try {
                val found = app.fileScanner.carveImage(source.uriString) { scanned, foundCount ->
                    val scannedLabel = if (scanned > 0) {
                        "Carved ${foundCount} file(s) in ${(scanned / 1048576)} MB scanned"
                    } else {
                        "Carving disk image…"
                    }
                    _carveState.value = ScanUiState.Running(ScanProgress(foundCount, scannedLabel))
                }
                _carveState.value = ScanUiState.Done(found)
                _message.value = "Carving complete: $found file(s) found. They are marked as carved in Results."
            } catch (e: CancellationException) {
                _carveState.value = ScanUiState.Cancelled
                throw e
            } catch (e: Exception) {
                android.util.Log.e("Mo3taRecover", "Carving failed", e)
                _carveState.value = ScanUiState.Failed(e.message ?: "Carving failed")
            }
        }
    }

    fun cancelCarve() {
        carveJob?.cancel()
    }

    fun showMessage(text: String?) {
        _message.value = text
    }

    fun setPreview(file: ScannedFile?) {
        _previewFile.value = file
    }

    fun toggleSelection(key: String) {
        val current = _selection.value
        _selection.value = if (key in current) current - key else current + key
    }

    fun selectKeys(keys: Collection<String>) {
        _selection.value = keys.toSet()
    }

    fun clearSelection() {
        _selection.value = emptySet()
    }

    fun selectTrashedAndOrphaned() {
        _selection.value = files.value
            .filter { it.status == FileStatus.TRASHED || it.status == FileStatus.ORPHANED }
            .map { it.dedupKey }
            .toSet()
    }

    fun startScan() {
        if (scanJob?.isActive == true) return
        clearSelection()
        _scanState.value = ScanUiState.Running(ScanProgress(0, "Starting…"))
        scanJob = viewModelScope.launch {
            try {
                app.fileScanner.scan(
                    folderUris = app.settings.scanFolderUris,
                    includeHidden = app.settings.includeHidden,
                    computeHashes = app.settings.computeHashes,
                    deepAnalyze = app.settings.deepAnalyze,
                ).collect { progress ->
                    _scanState.value = ScanUiState.Running(progress)
                }
                _scanState.value = ScanUiState.Done(scannedDao.count())
            } catch (e: CancellationException) {
                _scanState.value = ScanUiState.Cancelled
                throw e
            } catch (e: Exception) {
                _scanState.value = ScanUiState.Failed(e.message ?: "Scan failed")
            }
        }
    }

    fun cancelScan() {
        scanJob?.cancel()
    }

    fun startRecovery() {
        if (recoveryJob?.isActive == true) return
        val destination = app.settings.destinationTreeUri
        if (destination == null) {
            _message.value = "Choose a recovery folder first (Settings → Recovery folder)."
            _recoveryState.value = RecoveryUiState.Failed("No recovery folder chosen")
            return
        }
        val selected = files.value.filter { it.dedupKey in _selection.value }
        if (selected.isEmpty()) {
            _message.value = "Select at least one file to recover."
            return
        }
        _recoveryState.value = RecoveryUiState.Running(RecoveryProgress(0, selected.size, ""))
        recoveryJob = viewModelScope.launch {
            try {
                val records = app.recoveryEngine.recoverAll(selected, destination) { progress ->
                    _recoveryState.value = RecoveryUiState.Running(progress)
                }
                historyDao.insertAll(records.map { it.toEntity() })
                val success = records.count { it.success && it.fileName.isNotBlank() }
                val failures = records.size - success
                _recoveryState.value = RecoveryUiState.Done(success, failures)
                _message.value = if (failures == 0) {
                    "Recovered $success file(s) to the Mo3ta-Recover folder."
                } else {
                    "Recovered $success file(s), $failures failed. See History for details."
                }
                clearSelection()
            } catch (e: CancellationException) {
                _recoveryState.value = RecoveryUiState.Failed("Recovery cancelled")
                _message.value = "Recovery cancelled."
                throw e
            } catch (e: Exception) {
                _recoveryState.value = RecoveryUiState.Failed(e.message ?: "Recovery failed")
                _message.value = e.message ?: "Recovery failed"
            }
        }
    }

    /** Recovers a single file (used by Preview) without relying on a stale selection snapshot. */
    fun recoverSingle(file: ScannedFile) {
        _selection.value = setOf(file.dedupKey)
        startRecovery()
    }

    fun cancelRecovery() {
        recoveryJob?.cancel()
    }

    fun clearRecoveryState() {
        _recoveryState.value = RecoveryUiState.Idle
    }

    fun clearScanData() {
        viewModelScope.launch {
            scannedDao.clearAll()
            top.mo3ta.recover.data.recovery.CarvedPreviewCache
                .clear(getApplication<Application>().applicationContext)
            _carveSource.value = null
            _carveState.value = ScanUiState.Idle
            clearSelection()
            _scanState.value = ScanUiState.Idle
            _message.value = "Scan results cleared."
        }
    }

    companion object {
        fun factory(app: Mo3taRecoverApp): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    require(modelClass.isAssignableFrom(RecoveryViewModel::class.java)) {
                        "Unknown ViewModel class"
                    }
                    return RecoveryViewModel(app, app) as T
                }
            }
    }
}
