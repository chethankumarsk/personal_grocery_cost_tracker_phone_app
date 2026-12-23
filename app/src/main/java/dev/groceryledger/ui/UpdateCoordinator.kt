package dev.groceryledger.ui

import dev.groceryledger.BuildConfig
import dev.groceryledger.R
import dev.groceryledger.data.update.ApkDownloadFailure
import dev.groceryledger.data.update.ApkDownloadResult
import dev.groceryledger.data.update.ApkDownloader
import dev.groceryledger.data.update.ApkInstaller
import dev.groceryledger.data.update.ApkVerification
import dev.groceryledger.data.update.ApkVerificationFailure
import dev.groceryledger.data.update.ApkVerifier
import dev.groceryledger.data.update.ReleaseInfo
import dev.groceryledger.data.update.UpdateCheckResult
import dev.groceryledger.data.update.UpdateChecker
import dev.groceryledger.data.update.UpdateFailureReason
import dev.groceryledger.data.update.UpdateInstallFailure
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class UpdateCoordinator(
    private val updateChecker: UpdateChecker,
    private val apkDownloader: ApkDownloader,
    private val apkVerifier: ApkVerifier,
    private val apkInstaller: ApkInstaller,
    private val scope: CoroutineScope,
    private val onEvent: (UiEvent) -> Unit,
) {
    private val _updateState = MutableStateFlow<UpdateUiState>(UpdateUiState.Idle)
    val updateState: StateFlow<UpdateUiState> = _updateState.asStateFlow()

    /** Kept between attempts so cancelling Android's installer does not force a re-download. */
    private var downloadedApk: File? = null
    private var downloadedReleaseTag: String? = null
    private var pendingRelease: ReleaseInfo? = null
    private var downloadJob: Job? = null

    fun checkForUpdates() {
        val current = _updateState.value
        if (current == UpdateUiState.Checking || current is UpdateUiState.Downloading) return

        _updateState.value = UpdateUiState.Checking
        scope.launch {
            val result = try {
                updateChecker.checkForUpdates()
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                UpdateCheckResult.Failure(UpdateFailureReason.NETWORK)
            }

            _updateState.value = when (result) {
                is UpdateCheckResult.UpdateAvailable -> UpdateUiState.UpdateAvailable(
                    currentVersion = BuildConfig.VERSION_NAME,
                    release = result.release,
                )
                UpdateCheckResult.UpToDate -> UpdateUiState.UpToDate(
                    currentVersion = BuildConfig.VERSION_NAME,
                )
                UpdateCheckResult.NoReleases -> UpdateUiState.NoReleases
                is UpdateCheckResult.Failure -> UpdateUiState.Failed(result.reason)
            }
        }
    }

    /**
     * Downloads the release APK and, when it is verified, hands it to Android's installer.
     *
     * A verified file is kept until a different release is offered, so returning from a
     * cancelled system-installer screen and tapping again does not download it twice.
     */
    fun downloadAndInstallUpdate() {
        val release = (_updateState.value as? UpdateUiState.UpdateAvailable)?.release
            ?: pendingRelease
            ?: return
        if (release.apkUrl.isNullOrBlank()) {
            onEvent(UiEvent(uiText(R.string.update_no_apk_asset)))
            return
        }
        if (downloadJob?.isActive == true) return

        pendingRelease = release
        val cached = downloadedApk
        if (cached != null && cached.isFile && downloadedReleaseTag == release.tag) {
            downloadJob = scope.launch {
                when (val verification = verify(cached)) {
                    ApkVerification.Valid -> beginInstall()
                    is ApkVerification.Invalid -> {
                        cached.delete()
                        downloadedApk = null
                        downloadedReleaseTag = null
                        _updateState.value = UpdateUiState.InstallFailed(
                            release,
                            verification.reason.toInstallFailure(),
                        )
                    }
                }
            }
            return
        }

        downloadJob = scope.launch { downloadFresh(release) }
    }

    /** Retries after the user grants "install unknown apps" and returns to the app. */
    fun installDownloadedUpdate() {
        beginInstall()
    }

    fun cancelUpdateDownload() {
        downloadJob?.cancel()
        downloadJob = null
        _updateState.value = UpdateUiState.Idle
    }

    fun dismissUpdateState() {
        downloadJob?.cancel()
        downloadJob = null
        _updateState.value = UpdateUiState.Idle
    }

    private suspend fun downloadFresh(release: ReleaseInfo) {
        val url = release.apkUrl ?: return
        _updateState.value = UpdateUiState.Downloading(release.versionName, 0)

        val result = try {
            apkDownloader.download(
                url = url,
                expectedSha256 = release.apkSha256,
                expectedSizeBytes = release.apkSizeBytes,
            ) { percent ->
                if (_updateState.value is UpdateUiState.Downloading) {
                    _updateState.value = UpdateUiState.Downloading(release.versionName, percent)
                }
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            ApkDownloadResult.Failure(ApkDownloadFailure.NETWORK)
        }

        currentCoroutineContext().ensureActive()

        when (result) {
            is ApkDownloadResult.Failure -> {
                downloadedApk = null
                downloadedReleaseTag = null
                _updateState.value = UpdateUiState.InstallFailed(
                    release,
                    result.reason.toInstallFailure(),
                )
            }
            is ApkDownloadResult.Success -> {
                when (val verification = verify(result.file)) {
                    ApkVerification.Valid -> {
                        downloadedApk = result.file
                        downloadedReleaseTag = release.tag
                        beginInstall()
                    }
                    is ApkVerification.Invalid -> {
                        result.file.delete()
                        downloadedApk = null
                        downloadedReleaseTag = null
                        _updateState.value = UpdateUiState.InstallFailed(
                            release,
                            verification.reason.toInstallFailure(),
                        )
                    }
                }
            }
        }
    }

    private suspend fun verify(apk: File): ApkVerification =
        withContext(Dispatchers.IO) { apkVerifier.verify(apk) }

    private fun beginInstall() {
        val apk = downloadedApk
        val release = pendingRelease
        if (apk == null || release == null) {
            downloadedApk = null
            downloadedReleaseTag = null
            _updateState.value = UpdateUiState.Idle
            return
        }

        if (!apkInstaller.canInstallPackages()) {
            _updateState.value = UpdateUiState.InstallPermissionRequired(release.versionName)
            return
        }
        if (apkInstaller.promptInstall(apk)) {
            _updateState.value = UpdateUiState.Idle
        } else {
            _updateState.value = UpdateUiState.InstallFailed(
                release,
                UpdateInstallFailure.LAUNCH,
            )
        }
    }

    private fun ApkDownloadFailure.toInstallFailure(): UpdateInstallFailure = when (this) {
        ApkDownloadFailure.NO_APK,
        ApkDownloadFailure.NETWORK,
        ApkDownloadFailure.HTTP,
        -> UpdateInstallFailure.DOWNLOAD
        ApkDownloadFailure.EMPTY,
        ApkDownloadFailure.SIZE_MISMATCH,
        -> UpdateInstallFailure.INCOMPLETE
        ApkDownloadFailure.TOO_LARGE -> UpdateInstallFailure.TOO_LARGE
        ApkDownloadFailure.STORAGE -> UpdateInstallFailure.STORAGE
        ApkDownloadFailure.CHECKSUM -> UpdateInstallFailure.CHECKSUM
    }

    private fun ApkVerificationFailure.toInstallFailure(): UpdateInstallFailure = when (this) {
        ApkVerificationFailure.UNREADABLE -> UpdateInstallFailure.UNREADABLE
        ApkVerificationFailure.WRONG_PACKAGE -> UpdateInstallFailure.WRONG_PACKAGE
        ApkVerificationFailure.NOT_NEWER -> UpdateInstallFailure.NOT_NEWER
        ApkVerificationFailure.SIGNATURE_MISMATCH -> UpdateInstallFailure.SIGNATURE
    }
}
