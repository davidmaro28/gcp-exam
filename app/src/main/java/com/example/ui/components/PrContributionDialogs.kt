package com.example.ui.components

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.data.remote.GitHubExamContributor
import com.example.ui.viewmodel.PrSubmissionState

@Composable
fun PrInlineSection(
    sendPr: Boolean,
    onSendPrChange: (Boolean) -> Unit,
    branchName: String,
    onBranchNameChange: (String) -> Unit,
    defaultBranchSource: String,
    githubToken: String,
    onGithubTokenChange: (String) -> Unit,
    isSubmitting: Boolean,
    localOnlyNotice: String,
    modifier: Modifier = Modifier,
) {
    var showToken by remember { mutableStateOf(false) }
    val sanitizedPreview = GitHubExamContributor.sanitizeBranchName(
        branchName.ifBlank { defaultBranchSource.ifBlank { "nuevo-examen" } }
    )

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Surface(
            shape = MaterialTheme.shapes.small,
            color = if (sendPr) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
            } else {
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
            },
            border = BorderStroke(
                1.dp,
                if (sendPr) {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)
                } else {
                    MaterialTheme.colorScheme.outlineVariant
                },
            ),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable(enabled = !isSubmitting) { onSendPrChange(!sendPr) }
                .testTag("toggle_send_pr_row"),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Checkbox(
                    checked = sendPr,
                    onCheckedChange = if (isSubmitting) null else onSendPrChange,
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Enviar también como Pull Request",
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        text = "Se creará una rama hacia main pendiente de validación para compartirlo.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        if (!sendPr) {
            Surface(
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.55f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.35f)),
            ) {
                Row(
                    modifier = Modifier.padding(10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Info,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = localOnlyNotice,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                    )
                }
            }
        } else {
            OutlinedTextField(
                value = branchName,
                onValueChange = { if (it.length <= 60) onBranchNameChange(it) },
                label = { Text("Nombre de la rama *") },
                supportingText = { Text("Rama final: $sanitizedPreview → main") },
                singleLine = true,
                enabled = !isSubmitting,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("pr_branch_input"),
            )

            OutlinedTextField(
                value = githubToken,
                onValueChange = onGithubTokenChange,
                label = { Text("Token personal GitHub (PAT) *") },
                placeholder = { Text("github_pat_... o ghp_...") },
                supportingText = {
                    Text("Permisos: Contents y Pull requests (lectura y escritura). Solo se usa en memoria y nunca se guarda.")
                },
                singleLine = true,
                enabled = !isSubmitting,
                visualTransformation = if (showToken) {
                    VisualTransformation.None
                } else {
                    PasswordVisualTransformation()
                },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                trailingIcon = {
                    IconButton(onClick = { showToken = !showToken }) {
                        Icon(
                            imageVector = if (showToken) {
                                Icons.Outlined.VisibilityOff
                            } else {
                                Icons.Outlined.Visibility
                            },
                            contentDescription = if (showToken) "Ocultar token" else "Mostrar token",
                        )
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("pr_token_input"),
            )
        }
    }
}

@Composable
fun PrSubmissionFeedbackSection(
    prSubmissionState: PrSubmissionState,
    onOpenPrUrl: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    when (prSubmissionState) {
        is PrSubmissionState.Submitting -> {
            Row(
                modifier = modifier,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                Text(
                    text = "Creando rama y abriendo Pull Request hacia main…",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }

        is PrSubmissionState.Error -> {
            Surface(
                modifier = modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.errorContainer,
            ) {
                Text(
                    text = prSubmissionState.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.padding(10.dp),
                )
            }
        }

        is PrSubmissionState.Success -> {
            val res = prSubmissionState.result
            Surface(
                modifier = modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.secondaryContainer,
                border = BorderStroke(
                    1.dp,
                    MaterialTheme.colorScheme.secondary.copy(alpha = 0.4f),
                ),
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "PR #${res.pullRequestNumber} lista en rama '${res.branchName}'",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                    Text(
                        text = if (res.usedFork) {
                            "Se creó un fork automático y la Pull Request quedó abierta hacia main pendiente de validación."
                        } else {
                            "Pull Request abierta hacia main pendiente de validación."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                    Button(
                        onClick = { onOpenPrUrl(res.pullRequestUrl) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp),
                    ) {
                        Text("Abrir PR #${res.pullRequestNumber}")
                        Spacer(Modifier.width(6.dp))
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.OpenInNew,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
        }

        PrSubmissionState.Idle -> Unit
    }
}

@Composable
fun ImportCommentsWithPrDialog(
    examTitle: String,
    defaultBranchSeed: String,
    alreadyHasComments: Boolean,
    existingWarningDetail: String?,
    prSubmissionState: PrSubmissionState,
    isBusy: Boolean,
    onSubmit: (uri: Uri, sendPr: Boolean, branchName: String, token: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var selectedUri by remember(examTitle) { mutableStateOf<Uri?>(null) }
    var sendPr by remember(examTitle) { mutableStateOf(false) }
    var branchName by remember(examTitle, defaultBranchSeed) {
        mutableStateOf(GitHubExamContributor.sanitizeBranchName(defaultBranchSeed))
    }
    var branchEdited by remember(examTitle) { mutableStateOf(false) }
    var githubToken by remember(examTitle) { mutableStateOf("") }

    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri -> if (uri != null) selectedUri = uri }

    val isSubmitting = prSubmissionState is PrSubmissionState.Submitting
    val isSuccess = prSubmissionState is PrSubmissionState.Success
    val cleanBranch = GitHubExamContributor.sanitizeBranchName(
        branchName.ifBlank { defaultBranchSeed }
    )
    val canConfirm = !isBusy &&
        !isSubmitting &&
        selectedUri != null &&
        (!sendPr || (cleanBranch.isNotBlank() && githubToken.isNotBlank()))

    AlertDialog(
        onDismissRequest = { if (!isSubmitting) onDismiss() },
        title = { Text("Añadir comentarios (JSON)") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "Selecciona el archivo comments.json para '$examTitle'.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                if (alreadyHasComments) {
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.55f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.35f)),
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.WarningAmber,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.tertiary,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = existingWarningDetail
                                    ?: "Ya existen comentarios cargados. Si no envías una PR, se guardarán únicamente en local para evitar conflictos.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                            )
                        }
                    }
                }

                OutlinedButton(
                    onClick = { picker.launch(arrayOf("application/json", "text/plain", "*/*")) },
                    enabled = !isSubmitting && !isSuccess,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("pick_comments_json_button"),
                ) {
                    Icon(Icons.Outlined.Forum, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (selectedUri != null) {
                            "comments.json seleccionado ✓"
                        } else {
                            "Seleccionar comments.json *"
                        },
                        modifier = Modifier.weight(1f),
                    )
                }

                PrInlineSection(
                    sendPr = sendPr,
                    onSendPrChange = { sendPr = it },
                    branchName = if (branchEdited) branchName else GitHubExamContributor.sanitizeBranchName(defaultBranchSeed),
                    onBranchNameChange = {
                        branchEdited = true
                        branchName = it
                    },
                    defaultBranchSource = defaultBranchSeed,
                    githubToken = githubToken,
                    onGithubTokenChange = { githubToken = it },
                    isSubmitting = isSubmitting || isSuccess,
                    localOnlyNotice = "Solo local: si no envías la PR, los comentarios que subas solo se verán en local en este dispositivo.",
                )

                PrSubmissionFeedbackSection(
                    prSubmissionState = prSubmissionState,
                    onOpenPrUrl = { url ->
                        runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                        }
                    },
                )
            }
        },
        confirmButton = {
            if (isSuccess) {
                Button(
                    onClick = onDismiss,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text("Listo")
                }
            } else {
                Button(
                    onClick = {
                        selectedUri?.let { uri ->
                            onSubmit(uri, sendPr, cleanBranch, githubToken)
                        }
                    },
                    enabled = canConfirm,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("confirm_import_comments_button"),
                ) {
                    Text(if (sendPr) "Añadir y enviar PR" else "Añadir solo en local")
                }
            }
        },
        dismissButton = {
            if (!isSuccess) {
                TextButton(
                    onClick = onDismiss,
                    enabled = !isSubmitting,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text("Cancelar")
                }
            }
        },
    )
}
