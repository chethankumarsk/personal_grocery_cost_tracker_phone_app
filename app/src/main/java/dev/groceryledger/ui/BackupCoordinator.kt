package dev.groceryledger.ui

import android.net.Uri
import dev.groceryledger.R
import dev.groceryledger.data.backup.CsvBackupManager
import dev.groceryledger.data.csv.BadBackupException
import dev.groceryledger.data.csv.ImportAnalysis
import dev.groceryledger.data.csv.NewerBackupException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class BackupCoordinator(
    private val backupManager: CsvBackupManager,
    private val scope: CoroutineScope,
    private val onEvent: suspend (UiEvent) -> Unit,
) {
    private val _importPreview = MutableStateFlow<ImportPreviewUiState?>(null)
    private val _pendingImport = MutableStateFlow<ImportAnalysis?>(null)
    private val _importFailure = MutableStateFlow<ImportFailureReason?>(null)
    private val _isImportBusy = MutableStateFlow(false)

    val importPreview: StateFlow<ImportPreviewUiState?> = _importPreview.asStateFlow()
    val importFailure: StateFlow<ImportFailureReason?> = _importFailure.asStateFlow()
    val isImportBusy: StateFlow<Boolean> = _isImportBusy.asStateFlow()

    fun exportTo(uri: Uri) {
        scope.launch {
            try {
                val count = backupManager.export(uri)
                onEvent(
                    UiEvent(uiPlural(R.plurals.exported_entries, count, count)),
                )
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                onEvent(UiEvent(uiText(R.string.export_failed)))
            }
        }
    }

    fun analyzeImport(uri: Uri) {
        if (_isImportBusy.value) return
        scope.launch {
            _isImportBusy.value = true
            try {
                val analysis = backupManager.analyze(uri)
                _pendingImport.value = analysis
                _importPreview.value = ImportPreviewUiState(
                    newCount = analysis.entries.size,
                    duplicateCount = analysis.duplicateCount,
                    errors = analysis.errors,
                )
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: NewerBackupException) {
                _importFailure.value = ImportFailureReason.NEWER_VERSION
            } catch (_: BadBackupException) {
                _importFailure.value = ImportFailureReason.BAD_HEADER
            } catch (_: Exception) {
                _importFailure.value = ImportFailureReason.UNREADABLE
            } finally {
                _isImportBusy.value = false
            }
        }
    }

    fun confirmImport() {
        val analysis = _pendingImport.value ?: return
        if (_isImportBusy.value) return

        scope.launch {
            _isImportBusy.value = true
            try {
                val added = backupManager.import(analysis)
                _pendingImport.value = null
                _importPreview.value = null
                val message = if (added == 0) {
                    uiText(R.string.import_no_new)
                } else {
                    uiText(
                        R.string.import_summary,
                        added,
                        analysis.duplicateCount,
                        analysis.errors.size,
                    )
                }
                onEvent(UiEvent(message))
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                _importFailure.value = ImportFailureReason.UNREADABLE
            } finally {
                _isImportBusy.value = false
            }
        }
    }

    fun cancelImport() {
        _pendingImport.value = null
        _importPreview.value = null
    }

    fun clearImportFailure() {
        _importFailure.value = null
    }
}
