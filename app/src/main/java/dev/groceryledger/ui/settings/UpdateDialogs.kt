package dev.groceryledger.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.groceryledger.R
import dev.groceryledger.data.update.ReleaseNotes
import dev.groceryledger.data.update.UpdateFailureReason
import dev.groceryledger.data.update.UpdateInstallFailure
import dev.groceryledger.ui.UpdateUiState

@Composable
internal fun UpdateDialogs(
    updateState: UpdateUiState,
    onCheckForUpdates: () -> Unit,
    onDownloadUpdate: () -> Unit,
    onCancelUpdateDownload: () -> Unit,
    onDismissUpdate: () -> Unit,
    onOpenInstallSettings: () -> Unit,
) {
    val uriHandler = LocalUriHandler.current

    when (val state = updateState) {
        is UpdateUiState.UpdateAvailable -> {
            AlertDialog(
                onDismissRequest = onDismissUpdate,
                title = { Text(stringResource(R.string.update_available_title)) },
                text = {
                    Column(
                        modifier = Modifier
                            .heightIn(max = 360.dp)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        Text(
                            stringResource(
                                R.string.update_available_message,
                                state.release.versionName,
                                state.currentVersion,
                            ),
                        )
                        if (state.release.notes.isNotBlank()) {
                            Text(
                                text = stringResource(R.string.update_release_notes),
                                style = MaterialTheme.typography.labelLarge,
                                modifier = Modifier.padding(top = 12.dp),
                            )
                            Text(
                                text = ReleaseNotes.plainText(state.release.notes),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 4.dp),
                            )
                        }
                        Text(
                            text = stringResource(
                                if (state.release.apkUrl.isNullOrBlank()) {
                                    R.string.update_no_apk_asset
                                } else {
                                    R.string.update_verified_hint
                                },
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 12.dp),
                        )
                        if (!state.release.apkUrl.isNullOrBlank()) {
                            TextButton(
                                onClick = {
                                    runCatching { uriHandler.openUri(state.release.pageUrl) }
                                    onDismissUpdate()
                                },
                                modifier = Modifier.padding(top = 4.dp),
                            ) {
                                Text(stringResource(R.string.update_open_page))
                            }
                        }
                    }
                },
                confirmButton = {
                    if (state.release.apkUrl.isNullOrBlank()) {
                        TextButton(
                            onClick = {
                                runCatching { uriHandler.openUri(state.release.pageUrl) }
                                onDismissUpdate()
                            },
                        ) {
                            Text(stringResource(R.string.update_open_page))
                        }
                    } else {
                        Button(onClick = onDownloadUpdate) {
                            Text(stringResource(R.string.update_download_install))
                        }
                    }
                },
                dismissButton = {
                    TextButton(onClick = onDismissUpdate) {
                        Text(stringResource(R.string.update_later))
                    }
                },
            )
        }

        is UpdateUiState.Downloading -> {
            AlertDialog(
                onDismissRequest = onCancelUpdateDownload,
                title = { Text(stringResource(R.string.update_downloading_title)) },
                text = {
                    Column {
                        Text(
                            stringResource(
                                R.string.update_downloading_message,
                                state.versionName,
                            ),
                        )
                        Spacer(Modifier.height(16.dp))
                        if (state.percent in 0..100) {
                            LinearProgressIndicator(
                                progress = { state.percent / 100f },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Text(
                                text = stringResource(
                                    R.string.update_downloading_progress,
                                    state.percent,
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 6.dp),
                            )
                        } else {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                    }
                },
                confirmButton = {},
                dismissButton = {
                    TextButton(onClick = onCancelUpdateDownload) {
                        Text(stringResource(R.string.update_cancel))
                    }
                },
            )
        }

        is UpdateUiState.InstallPermissionRequired -> {
            AlertDialog(
                onDismissRequest = onDismissUpdate,
                title = { Text(stringResource(R.string.update_permission_title)) },
                text = { Text(stringResource(R.string.update_permission_message)) },
                confirmButton = {
                    TextButton(onClick = onOpenInstallSettings) {
                        Text(stringResource(R.string.update_permission_open_settings))
                    }
                },
                dismissButton = {
                    TextButton(onClick = onDismissUpdate) {
                        Text(stringResource(R.string.update_cancel))
                    }
                },
            )
        }

        is UpdateUiState.InstallFailed -> {
            AlertDialog(
                onDismissRequest = onDismissUpdate,
                title = { Text(stringResource(R.string.update_install_failed_title)) },
                text = { Text(stringResource(state.reason.messageRes())) },
                confirmButton = {
                    if (state.reason.isRetryable()) {
                        TextButton(onClick = onDownloadUpdate) {
                            Text(stringResource(R.string.update_retry))
                        }
                    } else {
                        TextButton(
                            onClick = {
                                runCatching { uriHandler.openUri(state.release.pageUrl) }
                                onDismissUpdate()
                            },
                        ) {
                            Text(stringResource(R.string.update_open_page))
                        }
                    }
                },
                dismissButton = {
                    TextButton(onClick = onDismissUpdate) {
                        Text(stringResource(R.string.close))
                    }
                },
            )
        }

        is UpdateUiState.UpToDate -> {
            AlertDialog(
                onDismissRequest = onDismissUpdate,
                title = { Text(stringResource(R.string.update_up_to_date_title)) },
                text = {
                    Text(
                        stringResource(
                            R.string.update_up_to_date_message,
                            state.currentVersion,
                        ),
                    )
                },
                confirmButton = {
                    TextButton(onClick = onDismissUpdate) {
                        Text(stringResource(R.string.close))
                    }
                },
            )
        }

        UpdateUiState.NoReleases -> {
            AlertDialog(
                onDismissRequest = onDismissUpdate,
                title = { Text(stringResource(R.string.update_no_releases_title)) },
                text = { Text(stringResource(R.string.update_no_releases_message)) },
                confirmButton = {
                    TextButton(onClick = onDismissUpdate) {
                        Text(stringResource(R.string.close))
                    }
                },
            )
        }

        is UpdateUiState.Failed -> {
            AlertDialog(
                onDismissRequest = onDismissUpdate,
                title = { Text(stringResource(R.string.update_failed_title)) },
                text = {
                    Text(
                        stringResource(
                            when (state.reason) {
                                UpdateFailureReason.NETWORK -> R.string.update_failed_network
                                UpdateFailureReason.RATE_LIMITED -> R.string.update_failed_rate_limited
                                UpdateFailureReason.SERVER,
                                UpdateFailureReason.PARSE -> R.string.update_failed_server
                            },
                        ),
                    )
                },
                confirmButton = {
                    TextButton(onClick = onCheckForUpdates) {
                        Text(stringResource(R.string.update_try_again))
                    }
                },
                dismissButton = {
                    TextButton(onClick = onDismissUpdate) {
                        Text(stringResource(R.string.close))
                    }
                },
            )
        }

        UpdateUiState.Idle,
        UpdateUiState.Checking -> Unit
    }
}

private fun UpdateInstallFailure.messageRes(): Int = when (this) {
    UpdateInstallFailure.DOWNLOAD -> R.string.update_install_failed_download
    UpdateInstallFailure.CHECKSUM -> R.string.update_install_failed_checksum
    UpdateInstallFailure.INCOMPLETE -> R.string.update_install_failed_incomplete
    UpdateInstallFailure.TOO_LARGE -> R.string.update_install_failed_too_large
    UpdateInstallFailure.STORAGE -> R.string.update_install_failed_storage
    UpdateInstallFailure.UNREADABLE -> R.string.update_install_failed_unreadable
    UpdateInstallFailure.WRONG_PACKAGE -> R.string.update_install_failed_package
    UpdateInstallFailure.NOT_NEWER -> R.string.update_install_failed_version
    UpdateInstallFailure.SIGNATURE -> R.string.update_install_failed_signature
    UpdateInstallFailure.LAUNCH -> R.string.update_install_failed_launch
}

private fun UpdateInstallFailure.isRetryable(): Boolean = when (this) {
    UpdateInstallFailure.DOWNLOAD,
    UpdateInstallFailure.CHECKSUM,
    UpdateInstallFailure.INCOMPLETE,
    UpdateInstallFailure.STORAGE,
    -> true
    UpdateInstallFailure.TOO_LARGE,
    UpdateInstallFailure.UNREADABLE,
    UpdateInstallFailure.WRONG_PACKAGE,
    UpdateInstallFailure.NOT_NEWER,
    UpdateInstallFailure.SIGNATURE,
    UpdateInstallFailure.LAUNCH,
    -> false
}
