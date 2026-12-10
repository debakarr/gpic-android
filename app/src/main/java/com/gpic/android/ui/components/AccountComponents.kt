package com.gpic.android.ui.components

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Warning
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.selection.toggleable
import com.gpic.android.data.albums.MediaIndex
import com.gpic.android.data.api.GooglePhotosApi
import com.gpic.android.data.auth.AppConfig
import com.gpic.android.data.auth.Credential
import com.gpic.android.data.auth.CredentialStore
import com.gpic.android.data.cache.AccountState
import com.gpic.android.data.dji.DjiFile
import com.gpic.android.data.upload.UploadTarget
import com.gpic.android.ui.theme.GpicBrandColors
import com.gpic.android.util.formatSize

@Composable
fun AccountAvatar(
    email: String,
    isActive: Boolean = false,
    size: Dp = 36.dp,
    showVerifiedDot: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val initial = email.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "?"
    val dotSize = (size * 0.30f).coerceIn(8.dp, 11.dp)
    Box(modifier = modifier.size(size), contentAlignment = Alignment.Center) {
        Surface(
            shape = CircleShape,
            color = if (isActive) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest,
            contentColor = if (isActive) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
            border = BorderStroke(
                width = 1.dp,
                color = if (isActive) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f) else GpicBrandColors.hairlineBorder(),
            ),
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    text = initial,
                    style = if (size >= 32.dp) MaterialTheme.typography.titleSmall else MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
        if (showVerifiedDot) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size(dotSize)
                    .background(GpicBrandColors.EmeraldBright, CircleShape)
                    .border(1.5.dp, MaterialTheme.colorScheme.surface, CircleShape),
            )
        }
    }
}

/** Removes [cred] from [store] and optionally deletes per-account local history, index, and rate state. */
fun performRemoveAccount(
    context: Context,
    store: CredentialStore,
    cred: Credential,
    deleteLocalHistory: Boolean,
): String {
    val removed = store.removeCredential(cred.email)
    return if (deleteLocalHistory && removed != null) {
        AccountState.from(context).deleteAccountState(removed.accountId)
        MediaIndex.evict(removed.accountId)
        GooglePhotosApi.clearRateState(removed.accountId)
        "Removed ${cred.email} and cleared local history"
    } else {
        "Removed ${cred.email} (local history kept)"
    }
}

@Composable
fun RemoveAccountDialog(
    email: String,
    onDismiss: () -> Unit,
    onConfirm: (deleteLocalHistory: Boolean) -> Unit,
) {
    var deleteLocalHistory by remember(email) { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Remove $email?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    "Removing this account deletes its stored auth token from this device. " +
                        "Local upload history and album index are kept by default so re-adding this exact account restores them.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { deleteLocalHistory = !deleteLocalHistory },
                ) {
                    Checkbox(
                        checked = deleteLocalHistory,
                        onCheckedChange = { deleteLocalHistory = it },
                    )
                    Text(
                        "Also delete local upload history and album index",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(deleteLocalHistory) }) { Text("Remove") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountModalSheet(
    config: AppConfig,
    activeEmail: String?,
    authProblem: String?,
    uploadRunning: Boolean,
    serviceProblem: (String) -> String?,
    onSelectAccount: (String) -> Unit,
    onAddAccount: () -> Unit,
    onManageAccounts: () -> Unit = onAddAccount,
    onRemoveAccount: (Credential) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Accounts",
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Default.Close, contentDescription = "Close")
                }
            }

            if (config.credentials.isEmpty()) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(Icons.Default.AccountCircle, contentDescription = null)
                            Text("No account linked yet", style = MaterialTheme.typography.titleSmall)
                        }
                        Text(
                            "Add a Google Photos account to back up media from your phone or camera.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Button(
                    onClick = {
                        onDismiss()
                        onAddAccount()
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Default.PersonAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Add account")
                }
            } else {
                val resolvedActive = activeEmail?.takeIf { it.isNotBlank() } ?: config.credentials.first().email
                Text(
                    text = "Active: $resolvedActive",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (authProblem != null) {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                Icons.Default.Warning,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = authProblem,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                            )
                        }
                    }
                }

                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                    border = BorderStroke(1.dp, GpicBrandColors.hairlineBorder()),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(vertical = 4.dp)) {
                        config.credentials.forEachIndexed { index, cred ->
                            val isActive = cred.email.equals(resolvedActive, ignoreCase = true)
                            val problem = remember(cred.authString) { serviceProblem(cred.authString) }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onSelectAccount(cred.email) }
                                    .padding(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                AccountAvatar(
                                    email = cred.email,
                                    isActive = isActive,
                                    showVerifiedDot = isActive && problem == null,
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = cred.email,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = when {
                                            problem != null -> "Needs re-link (wrong service)"
                                            isActive -> "Active · Verified session"
                                            else -> "Tap to switch"
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = when {
                                            problem != null -> MaterialTheme.colorScheme.error
                                            isActive -> GpicBrandColors.emeraldAccent()
                                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (isActive) {
                                    Icon(
                                        Icons.Default.CheckCircle,
                                        contentDescription = "Active account",
                                        tint = if (problem == null) GpicBrandColors.emeraldAccent() else MaterialTheme.colorScheme.error,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                                IconButton(
                                    onClick = { onRemoveAccount(cred) },
                                    enabled = !uploadRunning,
                                ) {
                                    Icon(
                                        Icons.Default.DeleteOutline,
                                        contentDescription = "Remove ${cred.email}",
                                        tint = if (!uploadRunning) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                                    )
                                }
                            }
                            if (index < config.credentials.lastIndex) {
                                HorizontalDivider(modifier = Modifier.padding(horizontal = 12.dp))
                            }
                        }
                    }
                }

                Button(
                    onClick = {
                        onDismiss()
                        if (authProblem != null) onManageAccounts() else onAddAccount()
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Default.PersonAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(if (authProblem != null) "Fix or add account" else "Add another account")
                }
            }
        }
    }
}

@Composable
fun UploadToSection(
    credentials: List<Credential>,
    activeEmail: String?,
    selectedIds: Set<String>,
    onToggle: (Credential) -> Unit,
    serviceProblem: (String) -> String?,
    isCamera: Boolean = false,
    cameraStream: Boolean = false,
    deleteAfterUpload: Boolean = false,
    onFixAccount: (() -> Unit)? = null,
) {
    if (credentials.isEmpty()) return
    val resolvedActive = activeEmail?.takeIf { it.isNotBlank() } ?: credentials.first().email
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Upload to", style = MaterialTheme.typography.titleSmall)
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
            border = BorderStroke(1.dp, GpicBrandColors.hairlineBorder()),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(vertical = 4.dp)) {
                credentials.forEach { cred ->
                    val problem = remember(cred.authString) { serviceProblem(cred.authString) }
                    val valid = problem == null
                    val checked = valid && cred.accountId in selectedIds
                    val isActive = cred.email.equals(resolvedActive, ignoreCase = true)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = valid) { onToggle(cred) }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Checkbox(
                            checked = checked,
                            onCheckedChange = if (valid) {
                                { onToggle(cred) }
                            } else null,
                            enabled = valid,
                        )
                        AccountAvatar(
                            email = cred.email,
                            isActive = isActive && valid,
                            size = 28.dp,
                            showVerifiedDot = isActive && valid,
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = cred.email,
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (valid) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (!valid) {
                                Surface(
                                    color = MaterialTheme.colorScheme.errorContainer,
                                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                                    shape = RoundedCornerShape(4.dp),
                                    modifier = Modifier.padding(top = 2.dp),
                                ) {
                                    Text(
                                        text = "Needs re-link",
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    )
                                }
                            } else if (isActive) {
                                Text(
                                    text = "Active account",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        if (!valid && onFixAccount != null) {
                            TextButton(onClick = onFixAccount) {
                                Text("Fix")
                            }
                        }
                    }
                }
            }
        }
        if (selectedIds.isEmpty()) {
            Text(
                text = "Select at least one account.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        if (isCamera && (selectedIds.size > 1 || (cameraStream && credentials.size > 1))) {
            Text(
                text = if (cameraStream && selectedIds.size > 1) {
                    "Stream mode only supports one account at a time. Multi-account camera runs download once to this phone, then upload sequentially."
                } else {
                    "Multi-account camera runs download once to this phone before uploading to each account."
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (cameraStream && selectedIds.size > 1) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (deleteAfterUpload && selectedIds.size > 1) {
            Text(
                text = "Originals are deleted only after every selected account confirms backup.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UploadConfirmSheet(
    title: String,
    subtitle: String,
    credentials: List<Credential>,
    activeEmail: String?,
    serviceProblem: (String) -> String?,
    isCamera: Boolean = false,
    cameraStream: Boolean = false,
    deleteAfterUpload: Boolean = false,
    onFixAccount: (() -> Unit)? = null,
    onConfirm: (targets: List<UploadTarget>, deleteAfter: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val validCredentials = remember(credentials) {
        credentials.filter { serviceProblem(it.authString) == null }
    }
    val activeCred = remember(validCredentials, activeEmail) {
        validCredentials.firstOrNull { it.email.equals(activeEmail, ignoreCase = true) } ?: validCredentials.firstOrNull()
    }
    var selectedIds by remember(validCredentials, activeCred?.accountId) {
        mutableStateOf(setOfNotNull(activeCred?.accountId))
    }
    var deleteAfter by remember(deleteAfterUpload) { mutableStateOf(deleteAfterUpload) }
    val selectedTargets = remember(validCredentials, selectedIds) {
        validCredentials.filter { it.accountId in selectedIds }.map { UploadTarget(it) }
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleLarge)
                    Text(
                        subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Default.Close, contentDescription = "Close")
                }
            }

            if (activeCred != null) {
                Text(
                    text = "Active: ${activeCred.email}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            UploadToSection(
                credentials = credentials,
                activeEmail = activeEmail,
                selectedIds = selectedIds,
                onToggle = { cred ->
                    if (serviceProblem(cred.authString) == null) {
                        selectedIds = if (cred.accountId in selectedIds) selectedIds - cred.accountId else selectedIds + cred.accountId
                    }
                },
                serviceProblem = serviceProblem,
                isCamera = isCamera,
                cameraStream = cameraStream,
                deleteAfterUpload = deleteAfter,
                onFixAccount = onFixAccount,
            )

            Card(
                colors = CardDefaults.cardColors(
                    containerColor = if (deleteAfter) {
                        MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f)
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                ),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .toggleable(
                            value = deleteAfter,
                            role = Role.Switch,
                            onValueChange = { deleteAfter = it },
                        )
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (isCamera) {
                                "Delete from camera after verified upload"
                            } else {
                                "Delete originals after verified upload"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            text = if (isCamera) {
                                "Permanently deletes each file from the camera only after Google Photos confirms backup. Cannot be undone."
                            } else {
                                "Permanently deletes each file from camera or phone storage only after Google Photos confirms backup. Cannot be undone."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (deleteAfter) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = deleteAfter, onCheckedChange = null)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(onClick = onDismiss, modifier = Modifier.weight(1f)) {
                    Text("Cancel")
                }
                Button(
                    onClick = { onConfirm(selectedTargets, deleteAfter) },
                    enabled = selectedTargets.isNotEmpty(),
                    colors = if (deleteAfter) {
                        ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError,
                        )
                    } else {
                        ButtonDefaults.buttonColors()
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        if (deleteAfter) Icons.Default.DeleteForever else Icons.Default.CloudUpload,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    val action = if (deleteAfter) "Upload & delete" else "Upload"
                    Text(if (selectedTargets.size <= 1) action else "$action (${selectedTargets.size})")
                }
            }
        }
    }
}

/**
 * Destructive confirmation shown right before a delete-enabled upload starts.
 * Displays file count, total size, affected folder names, and an irreversible warning.
 */
@Composable
fun DeleteAfterUploadConfirmDialog(
    files: List<DjiFile>,
    targetCount: Int,
    sourceLabel: String,
    extraNote: String? = null,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val totalBytes = remember(files) { files.sumOf { it.sizeBytes } }
    val folderSummary = remember(files) {
        files.groupBy { file ->
            file.group?.takeIf { it.isNotBlank() }
                ?: file.cameraPath?.substringBeforeLast('/', "")?.takeIf { it.isNotBlank() }
                ?: "Selected files"
        }.entries.map { (folder, list) ->
            Triple(folder, list.size, list.sumOf { it.sizeBytes })
        }
    }
    val countLabel = if (files.size == 1) "1 file" else "${files.size} files"

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.DeleteForever, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
        title = { Text("Upload and delete from $sourceLabel?") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "GPic will upload $countLabel (${formatSize(totalBytes)}) and permanently delete each verified original from $sourceLabel.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (folderSummary.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = if (folderSummary.size == 1) "Folder" else "Folders",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        folderSummary.forEach { (folder, count, bytes) ->
                            val itemWord = if (count == 1) "file" else "files"
                            Text(
                                text = "• $folder ($count $itemWord, ${formatSize(bytes)})",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
                if (targetCount > 1) {
                    Text(
                        text = "Multi-account run: each original is kept until all $targetCount selected accounts confirm backup.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (!extraNote.isNullOrBlank()) {
                    Text(
                        text = extraNote,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.tertiary,
                    )
                }
                Text(
                    text = "This cannot be undone. Files that fail, are cancelled, or cannot be verified are kept.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    fontWeight = FontWeight.Medium,
                )
            }
        },
        confirmButton = {
            Button(
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
                onClick = onConfirm,
            ) {
                Text("Upload & delete")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

/** Callout banner surfaced when files are loaded without a valid Google Photos account. */
@Composable
fun AuthRequiredBanner(
    hasAuth: Boolean,
    authProblem: String?,
    fileCount: Int,
    onFixAuth: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (hasAuth && authProblem == null) return
    val message = when {
        !hasAuth -> "Sign in to Google Photos to upload ${if (fileCount == 1) "1 file" else "$fileCount files"}."
        else -> "Account needs re-link: $authProblem"
    }
    val actionLabel = if (!hasAuth) "Sign in" else "Re-link"
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.35f)),
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                Icons.Default.Warning,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                onClick = onFixAuth,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onErrorContainer),
            ) {
                Text(actionLabel)
            }
        }
    }
}
