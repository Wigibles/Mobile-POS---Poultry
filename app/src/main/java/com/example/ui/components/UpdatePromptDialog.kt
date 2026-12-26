package com.example.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.data.AppRelease
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.theme.StatusPill
import com.example.ui.theme.tabularNumbers
import com.example.viewmodel.AppUpdateState
import java.util.Locale

private fun formatFileSize(bytes: Long?): String {
    if (bytes == null || bytes <= 0L) return ""
    val mb = bytes / (1024.0 * 1024.0)
    return if (mb >= 1.0) String.format(Locale.US, "%.1f MB", mb) else "${bytes / 1024L} KB"
}

@Composable
fun UpdatePromptDialog(
    release: AppRelease,
    updateState: AppUpdateState,
    pendingSyncCount: Int,
    onUpdateNow: () -> Unit,
    onSyncFirst: () -> Unit,
    onOpenPermissionSettings: () -> Unit,
    onInstallReady: () -> Unit,
    onDismiss: () -> Unit
) {
    val isMandatory = release.isMandatory || BuildConfig.VERSION_CODE < release.minSupportedVersionCode
    val isDownloading = updateState is AppUpdateState.Downloading
    val sizeText = formatFileSize(release.fileSizeBytes)

    AlertDialog(
        onDismissRequest = {
            if (!isMandatory && !isDownloading) onDismiss()
        },
        shape = MaterialTheme.shapes.large,
        containerColor = MaterialTheme.colorScheme.surface,
        icon = {
            Icon(
                imageVector = Icons.Default.SystemUpdate,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(32.dp)
            )
        },
        title = {
            Text(
                text = if (isMandatory) "Required App Update" else "Update Available",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                StatusPill(
                    text = buildString {
                        append("v${BuildConfig.VERSION_NAME} → v${release.versionName}")
                        append(" (build ${release.versionCode})")
                        if (sizeText.isNotBlank()) append(" · $sizeText")
                    },
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    showDot = false,
                    maxLines = 2
                )

                Text(
                    text = release.releaseNotes.ifBlank {
                        "A newer version of Alyn's Poultry Supply POS is ready to install."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (release.releaseNotes.isNotBlank()) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )

                if (pendingSyncCount > 0) {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = MaterialTheme.shapes.small
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.CloudSync,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "$pendingSyncCount unsynced record(s) found. Sync them first before updating.",
                                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                    }
                }

                when (updateState) {
                    is AppUpdateState.Downloading -> {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            LinearProgressIndicator(
                                progress = { updateState.progress },
                                modifier = Modifier.fillMaxWidth(),
                                color = MaterialTheme.colorScheme.primary,
                                trackColor = MaterialTheme.colorScheme.surfaceContainerHigh
                            )
                            Text(
                                text = "Downloading & verifying… ${(updateState.progress * 100).toInt()}%",
                                style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    is AppUpdateState.NeedsPermission -> {
                        Text(
                            text = "Tap 'Allow Installs' below to permit app updates on this device, then tap 'Install'.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    is AppUpdateState.Error -> {
                        Text(
                            text = updateState.message,
                            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    else -> Unit
                }
            }
        },
        confirmButton = {
            when {
                pendingSyncCount > 0 && !isDownloading -> {
                    Button(
                        onClick = onSyncFirst,
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Text("Sync Now")
                    }
                }
                updateState is AppUpdateState.NeedsPermission -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(
                            onClick = onOpenPermissionSettings,
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Text("Allow Installs")
                        }
                        Button(
                            onClick = onInstallReady,
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Text("Install")
                        }
                    }
                }
                updateState is AppUpdateState.ReadyToInstall -> {
                    Button(
                        onClick = onInstallReady,
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Text("Install Update")
                    }
                }
                isDownloading -> {
                    Button(
                        enabled = false,
                        onClick = {},
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Text("Downloading…")
                    }
                }
                else -> {
                    Button(
                        onClick = onUpdateNow,
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Text(if (updateState is AppUpdateState.Error) "Retry Update" else "Update Now")
                    }
                }
            }
        },
        dismissButton = {
            if (!isMandatory && !isDownloading) {
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("Later", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    )
}

@Preview(name = "Update Dialog — Light")
@Composable
private fun UpdatePromptDialogLightPreview() {
    MyApplicationTheme(darkTheme = false) {
        UpdatePromptDialog(
            release = AppRelease(
                id = 1,
                versionCode = 7,
                versionName = "1.6",
                storagePath = "alynpos-v1.6.apk",
                fileSizeBytes = 24_500_000L,
                sha256 = "abc123",
                releaseNotes = "Harvest Counter UI overhaul, faster checkout, and dark mode support."
            ),
            updateState = AppUpdateState.Idle,
            pendingSyncCount = 0,
            onUpdateNow = {},
            onSyncFirst = {},
            onOpenPermissionSettings = {},
            onInstallReady = {},
            onDismiss = {}
        )
    }
}

@Preview(name = "Update Dialog — Downloading Dark")
@Composable
private fun UpdatePromptDialogDarkPreview() {
    MyApplicationTheme(darkTheme = true) {
        UpdatePromptDialog(
            release = AppRelease(
                id = 1,
                versionCode = 7,
                versionName = "1.6",
                storagePath = "alynpos-v1.6.apk",
                fileSizeBytes = 24_500_000L,
                sha256 = "abc123",
                releaseNotes = "Mandatory security and stability update.",
                isMandatory = true
            ),
            updateState = AppUpdateState.Downloading(0.62f),
            pendingSyncCount = 0,
            onUpdateNow = {},
            onSyncFirst = {},
            onOpenPermissionSettings = {},
            onInstallReady = {},
            onDismiss = {}
        )
    }
}
