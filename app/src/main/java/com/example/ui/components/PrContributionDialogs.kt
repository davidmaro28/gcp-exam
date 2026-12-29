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
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material.icons.outlined.UploadFile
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
fun AutoBranchPreviewCard(
    autoBranchName: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("pr_auto_branch_preview"),
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(
                text = "Rama automática",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = if (autoBranchName.isBlank()) {
                    "Selecciona al menos un archivo JSON para generar la rama"
                } else {
                    "$autoBranchName → main"
                },
                style = MaterialTheme.typography.titleSmall,
                color = if (autoBranchName.isBlank()) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
            )
            Text(
                text = "Se comprobará en GitHub si esa rama ya existe para añadir un sufijo secuencial (-2, -3…) si es necesario.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
fun PatPrivacyNoticeBanner(
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.3f)),
    ) {
        Row(
            modifier = Modifier.padding(10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Icon(
                imageVector = Icons.Outlined.Lock,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = "Tu PAT NO se almacena en ningún sitio (ni en el dispositivo, ni en base de datos ni en servidores): solo se usa en memoria ahora mismo para crear la rama y la PR automáticamente. Permisos: Contents y Pull requests (lectura y escritura).",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@Composable
fun PrInlineSection(
    sendPr: Boolean,
    onSendPrChange: (Boolean) -> Unit,
    autoBranchName: String,
    githubToken: String,
    onGithubTokenChange: (String) -> Unit,
    isSubmitting: Boolean,
    localOnlyNotice: String,
    modifier: Modifier = Modifier,
) {
    var showToken by remember { mutableStateOf(false) }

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
                        text = "Se creará una rama automática hacia main pendiente de validación para compartirlo.",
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
            AutoBranchPreviewCard(autoBranchName = autoBranchName)

            OutlinedTextField(
                value = githubToken,
                onValueChange = onGithubTokenChange,
                label = { Text("Token personal GitHub (PAT) *") },
                placeholder = { Text("github_pat_... o ghp_...") },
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

            PatPrivacyNoticeBanner()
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
    onSubmit: (
        questionsEnUri: Uri?,
        questionsEsUri: Uri?,
        commentsUri: Uri?,
        sendPr: Boolean,
        branchName: String,
        token: String,
    ) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var questionsEnUri by remember(examTitle) { mutableStateOf<Uri?>(null) }
    var questionsEsUri by remember(examTitle) { mutableStateOf<Uri?>(null) }
    var commentsUri by remember(examTitle) { mutableStateOf<Uri?>(null) }
    var sendPr by remember(examTitle) { mutableStateOf(true) }
    var githubToken by remember(examTitle) { mutableStateOf("") }

    val pickEn = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri -> if (uri != null) questionsEnUri = uri }

    val pickEs = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri -> if (uri != null) questionsEsUri = uri }

    val pickComments = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri -> if (uri != null) commentsUri = uri }

    val isSubmitting = prSubmissionState is PrSubmissionState.Submitting
    val isSuccess = prSubmissionState is PrSubmissionState.Success
    val includeEn = questionsEnUri != null
    val includeEs = questionsEsUri != null
    val includeComments = commentsUri != null
    val hasAnyFile = includeEn || includeEs || includeComments
    val autoBranch = if (hasAnyFile) {
        GitHubExamContributor.buildBranchName(
            examTitleOrId = defaultBranchSeed.ifBlank { examTitle },
            includeQuestionsEn = includeEn,
            includeQuestionsEs = includeEs,
            includeComments = includeComments,
        )
    } else {
        ""
    }
    val canConfirm = !isBusy &&
        !isSubmitting &&
        hasAnyFile &&
        (!sendPr || githubToken.isNotBlank())

    AlertDialog(
        onDismissRequest = { if (!isSubmitting) onDismiss() },
        title = { Text("Actualizar preguntas y/o comentarios") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "Sube uno, dos o los tres archivos JSON para '$examTitle'. La rama de la Pull Request se ajusta automáticamente según lo que actualices.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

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
                            text = existingWarningDetail ?: if (alreadyHasComments) {
                                "Los archivos que subas reemplazarán la versión actual. Si no envías una PR, se guardarán únicamente en local."
                            } else {
                                "Si actualizas sin enviar una PR, los cambios se guardarán únicamente en local en este dispositivo."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                        )
                    }
                }

                OptionalJsonPickerRow(
                    icon = Icons.Outlined.UploadFile,
                    defaultLabel = "1. Preguntas en inglés (questions_en.json)",
                    selectedLabel = "questions_en.json seleccionado ✓",
                    isSelected = includeEn,
                    enabled = !isSubmitting && !isSuccess,
                    buttonTag = "pick_questions_en_json_button",
                    clearTag = "clear_questions_en_json_button",
                    onPick = { pickEn.launch(arrayOf("application/json", "text/plain", "*/*")) },
                    onClear = { questionsEnUri = null },
                )

                OptionalJsonPickerRow(
                    icon = Icons.Outlined.Translate,
                    defaultLabel = "2. Preguntas en castellano (questions_es.json)",
                    selectedLabel = "questions_es.json seleccionado ✓",
                    isSelected = includeEs,
                    enabled = !isSubmitting && !isSuccess,
                    buttonTag = "pick_questions_es_json_button",
                    clearTag = "clear_questions_es_json_button",
                    onPick = { pickEs.launch(arrayOf("application/json", "text/plain", "*/*")) },
                    onClear = { questionsEsUri = null },
                )

                OptionalJsonPickerRow(
                    icon = Icons.Outlined.Forum,
                    defaultLabel = "3. Comentarios (comments.json)",
                    selectedLabel = "comments.json seleccionado ✓",
                    isSelected = includeComments,
                    enabled = !isSubmitting && !isSuccess,
                    buttonTag = "pick_comments_json_button",
                    clearTag = "clear_comments_json_button",
                    onPick = { pickComments.launch(arrayOf("application/json", "text/plain", "*/*")) },
                    onClear = { commentsUri = null },
                )

                PrInlineSection(
                    sendPr = sendPr,
                    onSendPrChange = { sendPr = it },
                    autoBranchName = autoBranch,
                    githubToken = githubToken,
                    onGithubTokenChange = { githubToken = it },
                    isSubmitting = isSubmitting || isSuccess,
                    localOnlyNotice = "Solo local: si no envías la PR, los archivos que actualices solo se verán en local en este dispositivo.",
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
                        if (hasAnyFile) {
                            onSubmit(questionsEnUri, questionsEsUri, commentsUri, sendPr, autoBranch, githubToken)
                        }
                    },
                    enabled = canConfirm,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("confirm_import_comments_button"),
                ) {
                    Text(if (sendPr) "Actualizar y enviar PR" else "Actualizar solo en local")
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

@Composable
private fun OptionalJsonPickerRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    defaultLabel: String,
    selectedLabel: String,
    isSelected: Boolean,
    enabled: Boolean,
    buttonTag: String,
    clearTag: String,
    onPick: () -> Unit,
    onClear: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        OutlinedButton(
            onClick = onPick,
            enabled = enabled,
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .testTag(buttonTag),
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                text = if (isSelected) selectedLabel else defaultLabel,
                modifier = Modifier.weight(1f),
            )
        }
        if (isSelected && enabled) {
            IconButton(
                onClick = onClear,
                modifier = Modifier.testTag(clearTag),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Close,
                    contentDescription = "Quitar $selectedLabel",
                )
            }
        }
    }
}
