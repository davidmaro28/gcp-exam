package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.School
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.core.content.FileProvider
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.remote.GitHubExamContributor
import com.example.model.ExamCatalogEntry
import com.example.ui.components.AutoBranchPreviewCard
import com.example.ui.components.ImportCommentsWithPrDialog
import com.example.ui.components.PatPrivacyNoticeBanner
import com.example.ui.components.PrInlineSection
import com.example.ui.components.PrSubmissionFeedbackSection
import com.example.ui.theme.MonoBadgeTextStyle
import com.example.ui.viewmodel.ExamHubCardItem
import com.example.ui.viewmodel.ExamsHubUiState
import com.example.ui.viewmodel.PrSubmissionState
import com.google.firebase.auth.FirebaseUser
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExamsHubScreen(
    uiState: ExamsHubUiState,
    currentUser: FirebaseUser?,
    onSelectExam: (String) -> Unit,
    onImportCommentsForExam: (
        examId: String,
        questionsEnUri: Uri?,
        questionsEsUri: Uri?,
        commentsUri: Uri?,
        sendPr: Boolean,
        branchName: String,
        token: String,
        onLocalOnlyDone: () -> Unit,
    ) -> Unit,
    onClearLocalCommentsForExam: (String) -> Unit,
    onImportCustomExam: (
        title: String,
        shortCode: String,
        provider: String,
        description: String,
        questionsUri: Uri,
        questionsEsUri: Uri?,
        commentsUri: Uri?,
        sendPr: Boolean,
        branchName: String,
        token: String,
        onLocalOnlyDone: () -> Unit,
    ) -> Unit,
    onDeleteCustomExam: (String) -> Unit,
    onSubmitExamPullRequest: (examId: String, branchName: String, token: String) -> Unit,
    onExportExamPrZip: (examId: String, branchName: String, onReady: (File) -> Unit) -> Unit,
    onResetPrSubmissionState: () -> Unit,
    onClearMessages: () -> Unit,
    onOpenSyncSheet: () -> Unit,
) {
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    var commentsDialogTarget by remember { mutableStateOf<ExamHubCardItem?>(null) }
    var showImportExamDialog by remember { mutableStateOf(false) }
    var deleteTargetExam by remember { mutableStateOf<ExamHubCardItem?>(null) }
    var sharePrTarget by remember { mutableStateOf<ExamHubCardItem?>(null) }

    LaunchedEffect(uiState.statusMessage, uiState.errorMessage) {
        val msg = uiState.errorMessage ?: uiState.statusMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            onClearMessages()
        }
    }

    val bgTop = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.28f)
    val bgBottom = MaterialTheme.colorScheme.background

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = stringResource(R.string.app_name),
                            style = MaterialTheme.typography.titleLarge,
                        )
                        Text(
                            text = stringResource(R.string.exams_hub_title),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = onOpenSyncSheet,
                        modifier = Modifier.testTag("hub_sync_button"),
                    ) {
                        Icon(
                            imageVector = if (currentUser != null) {
                                Icons.Outlined.CloudDone
                            } else {
                                Icons.Outlined.CloudOff
                            },
                            tint = if (currentUser != null) {
                                MaterialTheme.colorScheme.secondary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            contentDescription = stringResource(R.string.home_sync_action),
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background.copy(alpha = 0.92f),
                ),
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = {
                    onResetPrSubmissionState()
                    showImportExamDialog = true
                },
                icon = { Icon(Icons.Outlined.Add, contentDescription = null) },
                text = { Text("Añadir examen (JSON)") },
                modifier = Modifier.testTag("import_exam_button"),
            )
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawBehind {
                    drawRect(
                        brush = Brush.verticalGradient(
                            colors = listOf(bgTop, bgBottom),
                            startY = 0f,
                            endY = size.height * 0.45f,
                        )
                    )
                    drawCircle(
                        color = bgTop.copy(alpha = 0.35f),
                        radius = size.width * 0.45f,
                        center = Offset(size.width * 0.9f, size.height * 0.08f),
                    )
                }
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 660.dp),
            ) {
                if (uiState.isBusy) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }

                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = 20.dp,
                        end = 20.dp,
                        top = 16.dp,
                        bottom = 96.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    item {
                        Surface(
                            shape = MaterialTheme.shapes.large,
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)),
                        ) {
                            Row(
                                modifier = Modifier.padding(16.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.School,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(28.dp),
                                )
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(
                                        text = "Elige tu certificación o importa un banco nuevo",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    Text(
                                        text = "El último examen abierto queda guardado como predeterminado al iniciar la app, pero puedes volver aquí cuando quieras.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }

                    items(
                        items = uiState.exams,
                        key = { it.entry.id },
                    ) { item ->
                        ExamHubCard(
                            item = item,
                            onOpen = { onSelectExam(item.entry.id) },
                            onImportComments = {
                                onResetPrSubmissionState()
                                commentsDialogTarget = item
                            },
                            onClearLocalComments = { onClearLocalCommentsForExam(item.entry.id) },
                            onSharePr = {
                                onResetPrSubmissionState()
                                sharePrTarget = item
                            },
                            onDeleteCustom = { deleteTargetExam = item },
                        )
                    }
                }
            }
        }
    }

    if (showImportExamDialog) {
        ImportCustomExamDialog(
            isBusy = uiState.isBusy,
            prSubmissionState = uiState.prSubmissionState,
            onDismiss = {
                onResetPrSubmissionState()
                showImportExamDialog = false
            },
            onSubmit = { title, code, provider, desc, qUri, qEsUri, cUri, sendPr, branchName, token ->
                onImportCustomExam(
                    title,
                    code,
                    provider,
                    desc,
                    qUri,
                    qEsUri,
                    cUri,
                    sendPr,
                    branchName,
                    token,
                ) {
                    showImportExamDialog = false
                }
            },
        )
    }

    commentsDialogTarget?.let { target ->
        val alreadyHasComments =
            !target.entry.commentsPath.isNullOrBlank() || target.entry.hasImportedCommentsOverride
        ImportCommentsWithPrDialog(
            examTitle = target.entry.title,
            defaultBranchSeed = target.entry.title.ifBlank { target.entry.id },
            alreadyHasComments = alreadyHasComments,
            existingWarningDetail = if (alreadyHasComments) {
                "'${target.entry.title}' ya tiene archivos/comentarios cargados. " +
                    "Si los actualizas sin PR se guardarán únicamente en local para no entrar en conflicto con los compartidos."
            } else {
                "Si actualizas preguntas o comentarios sin enviar PR, los cambios se guardarán únicamente en local en este dispositivo."
            },
            prSubmissionState = uiState.prSubmissionState,
            isBusy = uiState.isBusy,
            onSubmit = { enUri, esUri, cUri, sendPr, branchName, token ->
                onImportCommentsForExam(
                    target.entry.id,
                    enUri,
                    esUri,
                    cUri,
                    sendPr,
                    branchName,
                    token,
                ) {
                    commentsDialogTarget = null
                }
            },
            onDismiss = {
                onResetPrSubmissionState()
                commentsDialogTarget = null
            },
        )
    }

    deleteTargetExam?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTargetExam = null },
            title = { Text("¿Eliminar examen personalizado?") },
            text = {
                Text("Se eliminará '${target.entry.title}' y sus archivos locales importados de este dispositivo.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteCustomExam(target.entry.id)
                        deleteTargetExam = null
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text("Eliminar")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { deleteTargetExam = null },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text("Cancelar")
                }
            },
        )
    }
    sharePrTarget?.let { target ->
        ShareExamPrDialog(
            entry = target.entry,
            prSubmissionState = uiState.prSubmissionState,
            isBusy = uiState.isBusy,
            onSubmitPr = { branchName, token ->
                onSubmitExamPullRequest(target.entry.id, branchName, token)
            },
            onExportZip = { branchName ->
                onExportExamPrZip(target.entry.id, branchName) { zipFile ->
                    runCatching {
                        val contentUri = FileProvider.getUriForFile(
                            context,
                            "${context.packageName}.fileprovider",
                            zipFile,
                        )
                        val shareIntent = Intent(Intent.ACTION_SEND).apply {
                            type = "application/zip"
                            putExtra(Intent.EXTRA_STREAM, contentUri)
                            putExtra(
                                Intent.EXTRA_SUBJECT,
                                "Paquete PR: ${target.entry.title} (rama $branchName)",
                            )
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        context.startActivity(
                            Intent.createChooser(shareIntent, "Compartir paquete PR (.zip)")
                        )
                    }
                }
            },
            onOpenPrUrl = { url ->
                runCatching {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                }
            },
            onDismiss = {
                onResetPrSubmissionState()
                sharePrTarget = null
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ExamHubCard(
    item: ExamHubCardItem,
    onOpen: () -> Unit,
    onImportComments: () -> Unit,
    onClearLocalComments: () -> Unit,
    onSharePr: () -> Unit,
    onDeleteCustom: () -> Unit,
) {
    val entry = item.entry
    val hasComments = !entry.commentsPath.isNullOrBlank() || entry.hasImportedCommentsOverride
    val hasQuestionOverride = !entry.isCustom &&
        (entry.hasLocalQuestionsOverride || entry.hasLocalQuestionsEsOverride)
    val hasAnyOverride = entry.hasImportedCommentsOverride || hasQuestionOverride

    Card(
        onClick = onOpen,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("exam_card_${entry.id}"),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = if (item.isDefaultSelected) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.32f)
            } else {
                MaterialTheme.colorScheme.surface
            },
        ),
        border = BorderStroke(
            width = if (item.isDefaultSelected) 1.5.dp else 1.dp,
            color = if (item.isDefaultSelected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.outlineVariant
            },
        ),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.primary,
                        ) {
                            Text(
                                text = entry.shortCode.ifBlank { entry.id.uppercase() },
                                style = MonoBadgeTextStyle,
                                color = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                        ) {
                            Text(
                                text = entry.provider,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            )
                        }
                        if (item.isDefaultSelected) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.secondaryContainer,
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.CheckCircle,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                        modifier = Modifier.size(13.dp),
                                    )
                                    Text(
                                        text = "Predeterminado",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }
                        }
                    }

                    Text(
                        text = entry.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (entry.description.isNotBlank()) {
                        Text(
                            text = entry.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                if (entry.isCustom) {
                    IconButton(
                        onClick = onDeleteCustom,
                        modifier = Modifier.testTag("delete_custom_exam_${entry.id}"),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.DeleteOutline,
                            contentDescription = "Eliminar examen",
                            tint = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = if (hasQuestionOverride) {
                        MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f)
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
                    },
                ) {
                    Text(
                        text = buildString {
                            append(if (entry.hasSecondaryLanguage) "Idiomas: EN / ES" else "Idioma: ${entry.primaryLanguage}")
                            if (hasQuestionOverride) append(" · Local")
                        },
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = if (entry.hasImportedCommentsOverride) {
                        MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f)
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
                    },
                ) {
                    Text(
                        text = when {
                            entry.hasImportedCommentsOverride && !entry.commentsPath.isNullOrBlank() ->
                                "Comentarios: incluidos + locales"
                            entry.hasImportedCommentsOverride -> "Comentarios locales"
                            hasComments -> "Comentarios incluidos"
                            else -> "Sin comentarios"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
                if (item.attemptedCount > 0 || item.failedCount > 0) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                    ) {
                        Text(
                            text = "${item.masteredCount} OK · ${item.failedCount} KO",
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                }
                if (item.hasActiveSession && !item.activeSessionLabel.isNullOrBlank()) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.tertiaryContainer,
                    ) {
                        Text(
                            text = "En curso (${item.activeSessionLabel})",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                }
            }

            Surface(
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.5f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.3f)),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.WarningAmber,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = "Aviso: si actualizas archivos ya existentes sin PR será únicamente en local (este dispositivo).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                    )
                }
            }

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = onOpen,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("open_exam_${entry.id}"),
                ) {
                    Text(if (item.isDefaultSelected) "Continuar examen" else "Abrir examen")
                    Spacer(Modifier.width(6.dp))
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.ArrowForward,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                }

                OutlinedButton(
                    onClick = onImportComments,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("import_comments_exam_${entry.id}"),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.UploadFile,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("Actualizar preguntas y/o comentarios")
                }

                if (hasAnyOverride) {
                    TextButton(
                        onClick = onClearLocalComments,
                        modifier = Modifier
                            .align(Alignment.End)
                            .heightIn(min = 48.dp)
                            .testTag("clear_comments_exam_${entry.id}"),
                    ) {
                        Text(if (hasQuestionOverride) "Quitar cambios locales" else "Quitar comentarios locales")
                    }
                }

                if (entry.isCustom || hasAnyOverride) {
                    OutlinedButton(
                        onClick = onSharePr,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("share_pr_exam_${entry.id}"),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.CloudUpload,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Enviar PR a GitHub")
                    }
                }
            }
        }
    }
}

@Composable
private fun ShareExamPrDialog(
    entry: ExamCatalogEntry,
    prSubmissionState: PrSubmissionState,
    isBusy: Boolean,
    onSubmitPr: (branchName: String, token: String) -> Unit,
    onExportZip: (branchName: String) -> Unit,
    onOpenPrUrl: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var githubToken by remember(entry.id) { mutableStateOf("") }
    var showToken by remember(entry.id) { mutableStateOf(false) }

    val seed = entry.title.ifBlank { entry.id }
    val autoBranch = if (entry.isCustom) {
        GitHubExamContributor.buildBranchName(seed, isCommentsOnly = false)
    } else {
        val hasAny = entry.hasLocalQuestionsOverride ||
            entry.hasLocalQuestionsEsOverride ||
            entry.hasImportedCommentsOverride
        GitHubExamContributor.buildBranchName(
            examTitleOrId = seed,
            includeQuestionsEn = if (hasAny) entry.hasLocalQuestionsOverride else false,
            includeQuestionsEs = if (hasAny) entry.hasLocalQuestionsEsOverride else false,
            includeComments = if (hasAny) entry.hasImportedCommentsOverride else true,
        )
    }
    val isSubmitting = prSubmissionState is PrSubmissionState.Submitting
    val isSuccess = prSubmissionState is PrSubmissionState.Success
    val canSubmitPr = !isSubmitting &&
        !isSuccess &&
        !isBusy &&
        githubToken.isNotBlank()

    AlertDialog(
        onDismissRequest = { if (!isSubmitting) onDismiss() },
        title = {
            Text(
                text = "Enviar PR a GitHub",
                style = MaterialTheme.typography.titleLarge,
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "Crea automáticamente una rama para '${entry.title}' y abre una Pull Request hacia main pendiente de validación.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                AutoBranchPreviewCard(autoBranchName = autoBranch)

                OutlinedTextField(
                    value = githubToken,
                    onValueChange = { githubToken = it },
                    label = { Text("Token personal GitHub (PAT) *") },
                    placeholder = { Text("github_pat_... o ghp_...") },
                    singleLine = true,
                    enabled = !isSubmitting && !isSuccess,
                    visualTransformation = if (showToken) {
                        androidx.compose.ui.text.input.VisualTransformation.None
                    } else {
                        androidx.compose.ui.text.input.PasswordVisualTransformation()
                    },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = androidx.compose.ui.text.input.KeyboardType.Password,
                    ),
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

                PrSubmissionFeedbackSection(
                    prSubmissionState = prSubmissionState,
                    onOpenPrUrl = onOpenPrUrl,
                )

                OutlinedButton(
                    onClick = { onExportZip(autoBranch) },
                    enabled = !isSubmitting && !isBusy,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("pr_export_zip_button"),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Archive,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("Exportar ZIP para PR (sin token)")
                }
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
                    onClick = { onSubmitPr(autoBranch, githubToken) },
                    enabled = canSubmitPr,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("pr_submit_button"),
                ) {
                    Text("Crear rama y abrir PR")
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
                    Text("Cerrar")
                }
            }
        },
    )
}

@Composable
private fun ImportCustomExamDialog(
    isBusy: Boolean,
    prSubmissionState: PrSubmissionState,
    onDismiss: () -> Unit,
    onSubmit: (
        title: String,
        shortCode: String,
        provider: String,
        description: String,
        questionsUri: Uri,
        questionsEsUri: Uri?,
        commentsUri: Uri?,
        sendPr: Boolean,
        branchName: String,
        token: String,
    ) -> Unit,
) {
    val context = LocalContext.current
    var title by remember { mutableStateOf("") }
    var shortCode by remember { mutableStateOf("") }
    var provider by remember { mutableStateOf("Google Cloud") }
    var description by remember { mutableStateOf("") }
    var questionsUri by remember { mutableStateOf<Uri?>(null) }
    var questionsEsUri by remember { mutableStateOf<Uri?>(null) }
    var commentsUri by remember { mutableStateOf<Uri?>(null) }

    var sendPr by remember { mutableStateOf(true) }
    var githubToken by remember { mutableStateOf("") }

    val pickQuestions = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri -> if (uri != null) questionsUri = uri }

    val pickQuestionsEs = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri -> if (uri != null) questionsEsUri = uri }

    val pickComments = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri -> if (uri != null) commentsUri = uri }

    val effectiveBranchSeed = title.ifBlank { shortCode.ifBlank { "nuevo-examen" } }
    val autoBranch = GitHubExamContributor.buildBranchName(
        effectiveBranchSeed,
        isCommentsOnly = false,
    )
    val isSubmitting = prSubmissionState is PrSubmissionState.Submitting
    val isSuccess = prSubmissionState is PrSubmissionState.Success
    val canSubmit = !isBusy &&
        !isSubmitting &&
        !isSuccess &&
        title.isNotBlank() &&
        questionsUri != null &&
        (!sendPr || githubToken.isNotBlank())

    AlertDialog(
        onDismissRequest = { if (!isSubmitting) onDismiss() },
        title = {
            Text(
                text = "Importar nuevo examen",
                style = MaterialTheme.typography.titleLarge,
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "Selecciona el JSON principal de preguntas y, opcionalmente, su traducción al castellano y su archivo comments.json.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = title,
                    onValueChange = { next ->
                        if (next.length <= 80) {
                            title = next
                        }
                    },
                    label = { Text("Nombre del examen *") },
                    placeholder = { Text("Ej. Professional Cloud Architect") },
                    singleLine = true,
                    enabled = !isSubmitting && !isSuccess,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = shortCode,
                        onValueChange = { if (it.length <= 8) shortCode = it.uppercase() },
                        label = { Text("Siglas") },
                        placeholder = { Text("PCA") },
                        singleLine = true,
                        enabled = !isSubmitting && !isSuccess,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = provider,
                        onValueChange = { if (it.length <= 40) provider = it },
                        label = { Text("Proveedor") },
                        singleLine = true,
                        enabled = !isSubmitting && !isSuccess,
                        modifier = Modifier.weight(1.4f),
                    )
                }
                OutlinedTextField(
                    value = description,
                    onValueChange = { if (it.length <= 160) description = it },
                    label = { Text("Descripción (opcional)") },
                    maxLines = 2,
                    enabled = !isSubmitting && !isSuccess,
                    modifier = Modifier.fillMaxWidth(),
                )

                OutlinedButton(
                    onClick = { pickQuestions.launch(arrayOf("application/json", "text/plain", "*/*")) },
                    enabled = !isSubmitting && !isSuccess,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                ) {
                    Icon(Icons.Outlined.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (questionsUri != null) "questions.json seleccionado ✓" else "1. Seleccionar questions.json *",
                        modifier = Modifier.weight(1f),
                    )
                }

                OutlinedButton(
                    onClick = { pickQuestionsEs.launch(arrayOf("application/json", "text/plain", "*/*")) },
                    enabled = !isSubmitting && !isSuccess,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                ) {
                    Icon(Icons.Outlined.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (questionsEsUri != null) "questions_es.json seleccionado ✓" else "2. Traducción ES (opcional)",
                        modifier = Modifier.weight(1f),
                    )
                }

                OutlinedButton(
                    onClick = { pickComments.launch(arrayOf("application/json", "text/plain", "*/*")) },
                    enabled = !isSubmitting && !isSuccess,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                ) {
                    Icon(Icons.Outlined.Forum, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (commentsUri != null) "comments.json seleccionado ✓" else "3. Archivo comments.json (opcional)",
                        modifier = Modifier.weight(1f),
                    )
                }

                PrInlineSection(
                    sendPr = sendPr,
                    onSendPrChange = { sendPr = it },
                    autoBranchName = autoBranch,
                    githubToken = githubToken,
                    onGithubTokenChange = { githubToken = it },
                    isSubmitting = isSubmitting || isSuccess,
                    localOnlyNotice = "Solo local: si no envías la PR, este examen y sus archivos solo se verán en local en este dispositivo.",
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
                        questionsUri?.let { qUri ->
                            onSubmit(
                                title,
                                shortCode,
                                provider,
                                description,
                                qUri,
                                questionsEsUri,
                                commentsUri,
                                sendPr,
                                autoBranch,
                                githubToken,
                            )
                        }
                    },
                    enabled = canSubmit,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    if (isBusy || isSubmitting) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    } else {
                        Text(if (sendPr) "Importar y enviar PR" else "Importar solo en local")
                    }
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
