package com.example.ui.screens

import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.AllInclusive
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Shuffle
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.DecodedTestSession
import com.example.model.PoolType
import com.example.ui.components.ExcludedQuestionsDialog
import com.example.ui.components.ImportCommentsWithPrDialog
import com.example.ui.theme.MonoStatTextStyle
import com.example.ui.viewmodel.HomeUiState
import com.example.ui.viewmodel.PrSubmissionState
import com.google.firebase.auth.FirebaseUser

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    uiState: HomeUiState,
    currentUser: FirebaseUser?,
    onOpenExamsHub: () -> Unit,
    onResumeSession: (String) -> Unit,
    onOpenConfigurator: (presetPool: PoolType?, presetSelectionRandom: Boolean?) -> Unit,
    onOpenTranslationRegistry: () -> Unit,
    onOpenSyncSheet: () -> Unit,
    onImportComments: (
        questionsEnUri: Uri?,
        questionsEsUri: Uri?,
        commentsUri: Uri?,
        sendPr: Boolean,
        branchName: String,
        token: String,
        onLocalOnlyDone: () -> Unit,
    ) -> Unit,
    onResetPrSubmissionState: () -> Unit,
    onClearLocalComments: () -> Unit,
    onClearCommentsStatus: () -> Unit,
) {
    var showExcludedDialog by remember { mutableStateOf(false) }
    var showImportCommentsDialog by remember { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(uiState.commentsStatusMessage) {
        val msg = uiState.commentsStatusMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            onClearCommentsStatus()
        }
    }

    val bgTop = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.28f)
    val bgBottom = MaterialTheme.colorScheme.background

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(
                        onClick = onOpenExamsHub,
                        modifier = Modifier.testTag("open_exams_hub_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.GridView,
                            contentDescription = stringResource(R.string.exams_hub_switch),
                        )
                    }
                },
                title = {
                    Column {
                        Text(
                            text = uiState.activeExam?.title ?: stringResource(R.string.app_name),
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = uiState.activeExam?.let {
                                "${it.shortCode} · ${it.provider}"
                            } ?: stringResource(R.string.app_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
                actions = {
                    if (uiState.bankSummary?.hasSpanishTranslation != false) {
                        IconButton(
                            onClick = onOpenTranslationRegistry,
                            modifier = Modifier.testTag("open_translations_button"),
                        ) {
                            BadgedBox(
                                badge = {
                                    if (uiState.openTranslationReportsCount > 0) {
                                        Badge {
                                            Text(uiState.openTranslationReportsCount.toString())
                                        }
                                    }
                                },
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Translate,
                                    contentDescription = stringResource(R.string.home_translations_action),
                                )
                            }
                        }
                    }
                    IconButton(
                        onClick = onOpenSyncSheet,
                        modifier = Modifier.testTag("open_sync_button"),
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
                        center = Offset(size.width * 0.92f, size.height * 0.08f),
                    )
                }
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter,
        ) {
            when {
                uiState.isLoading -> {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            CircularProgressIndicator()
                            Text(
                                text = "Cargando banco de preguntas…",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                !uiState.loadError.isNullOrBlank() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = uiState.loadError,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
                else -> {
                    val bank = uiState.bankSummary
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .widthIn(max = 640.dp),
                        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        // 1. Active session resume card (if any)
                        uiState.activeSession?.let { active ->
                            item {
                                ResumeSessionCard(
                                    session = active,
                                    onResume = { onResumeSession(active.entity.sessionId) },
                                )
                            }
                        }

                        // ACE-only order clarification note
                        if (uiState.activeExam?.id.equals("ace", ignoreCase = true)) {
                            item {
                                Surface(
                                    shape = MaterialTheme.shapes.medium,
                                    color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.55f),
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.35f)),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("ace_order_notice_home"),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(12.dp),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        verticalAlignment = Alignment.Top,
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.Info,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.tertiary,
                                        )
                                        Text(
                                            text = "Nota sobre ACE: este examen aún no se ha actualizado con el orden correcto de las preguntas.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                                        )
                                    }
                                }
                            }
                        }

                        // 2. Bank Overview & Progress Telemetry
                        if (bank != null) {
                            item {
                                BankMetricsCard(
                                    eligibleCount = bank.eligibleQuestions.size,
                                    masteredCount = uiState.masteredCount,
                                    failedPoolCount = uiState.failedPoolCount,
                                    unansweredCount = uiState.unansweredCount,
                                )
                            }
                        }

                        // 3. Combinable Test Launcher Section
                        item {
                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = "Modos de práctica y examen",
                                        style = MaterialTheme.typography.titleMedium,
                                    )
                                    Surface(
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.primaryContainer,
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .clip(CircleShape)
                                            .clickable { onOpenConfigurator(null, null) }
                                            .testTag("open_custom_config_chip"),
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Outlined.Tune,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                                modifier = Modifier.size(18.dp),
                                            )
                                            Text(
                                                text = "Combinar",
                                                style = MaterialTheme.typography.labelLarge,
                                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                            )
                                        }
                                    }
                                }

                                ModeLaunchCard(
                                    title = "Selección aleatoria",
                                    subtitle = "Elige 10, 25, 50 o una cantidad personalizada en modo Práctica o Examen.",
                                    badge = "10 / 25 / 50 / N",
                                    icon = Icons.Outlined.Shuffle,
                                    accentColor = MaterialTheme.colorScheme.primary,
                                    onClick = { onOpenConfigurator(PoolType.ALL, true) },
                                    testTag = "mode_card_random",
                                )

                                ModeLaunchCard(
                                    title = "Todas las preguntas",
                                    subtitle = "Recorre las ${bank?.eligibleQuestions?.size ?: 0} preguntas válidas del banco completo y retoma en cualquier momento.",
                                    badge = "${bank?.eligibleQuestions?.size ?: 0} preguntas",
                                    icon = Icons.Outlined.AllInclusive,
                                    accentColor = MaterialTheme.colorScheme.secondary,
                                    onClick = { onOpenConfigurator(PoolType.ALL, false) },
                                    testTag = "mode_card_all",
                                )

                                ModeLaunchCard(
                                    title = "Solo preguntas falladas",
                                    subtitle = if (uiState.failedPoolCount > 0) {
                                        "Repasa las ${uiState.failedPoolCount} preguntas que fallaste o marcaste manualmente para revisar."
                                    } else {
                                        "Aún no tienes preguntas falladas. Aparecerán aquí al fallar o marcar alguna."
                                    },
                                    badge = "${uiState.failedPoolCount} falladas",
                                    icon = Icons.Outlined.ErrorOutline,
                                    accentColor = MaterialTheme.colorScheme.error,
                                    onClick = { onOpenConfigurator(PoolType.FAILED_ONLY, null) },
                                    testTag = "mode_card_failed",
                                )

                                ModeLaunchCard(
                                    title = "Solo no contestadas aún",
                                    subtitle = if (uiState.unansweredCount > 0) {
                                        "Practica las ${uiState.unansweredCount} preguntas que aún no has respondido (excluye OK y KO)."
                                    } else {
                                        "Ya has respondido todas las preguntas válidas del banco (OK o KO)."
                                    },
                                    badge = "${uiState.unansweredCount} sin ver",
                                    icon = Icons.Outlined.RadioButtonUnchecked,
                                    accentColor = MaterialTheme.colorScheme.tertiary,
                                    onClick = { onOpenConfigurator(PoolType.UNANSWERED_ONLY, null) },
                                    testTag = "mode_card_unanswered",
                                )
                            }
                        }

                        // 4. Primary CTA
                        item {
                            Button(
                                onClick = { onOpenConfigurator(null, null) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 54.dp)
                                    .testTag("home_new_test_button"),
                                shape = MaterialTheme.shapes.medium,
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Tune,
                                    contentDescription = null,
                                    modifier = Modifier.size(20.dp),
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = stringResource(R.string.home_new_test_cta),
                                    style = MaterialTheme.typography.titleSmall,
                                )
                            }
                        }

                        // 5. Community comments & questions updater card
                        item {
                            CommentsFileStatusCard(
                                loadedQuestionCount = uiState.loadedCommentsQuestionCount,
                                hasImportedOverride = uiState.hasImportedCommentsOverride,
                                hasLocalQuestionOverrides = uiState.hasLocalQuestionOverrides,
                                onImportComments = {
                                    onResetPrSubmissionState()
                                    showImportCommentsDialog = true
                                },
                                onClearLocalComments = onClearLocalComments,
                                onSwitchExam = onOpenExamsHub,
                            )
                        }

                        // 6. Excluded questions transparency notice
                        if (bank != null && bank.excludedQuestions.isNotEmpty()) {
                            item {
                                ExcludedNoticeCard(
                                    tiedCount = bank.tiedCount,
                                    noVotesCount = bank.noVotesCount,
                                    onClick = { showExcludedDialog = true },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showExcludedDialog && uiState.bankSummary != null) {
        ExcludedQuestionsDialog(
            excludedQuestions = uiState.bankSummary.excludedQuestions,
            onDismiss = { showExcludedDialog = false },
        )
    }

    if (showImportCommentsDialog) {
        val activeExam = uiState.activeExam
        val defaultBranchSeed = activeExam?.title ?: activeExam?.id ?: "comentarios"
        ImportCommentsWithPrDialog(
            examTitle = activeExam?.title ?: stringResource(R.string.app_name),
            defaultBranchSeed = defaultBranchSeed,
            alreadyHasComments = uiState.loadedCommentsQuestionCount > 0,
            existingWarningDetail = if (uiState.loadedCommentsQuestionCount > 0) {
                "Este examen ya tiene archivos y comentarios cargados (${uiState.loadedCommentsQuestionCount} preg.). " +
                    "Si los actualizas sin enviar PR se guardarán únicamente en local en este dispositivo."
            } else {
                "Si actualizas preguntas o comentarios sin enviar PR, se guardarán únicamente en local en este dispositivo."
            },
            prSubmissionState = uiState.prSubmissionState,
            isBusy = uiState.prSubmissionState is PrSubmissionState.Submitting,
            onSubmit = { enUri, esUri, cUri, sendPr, branchName, token ->
                onImportComments(enUri, esUri, cUri, sendPr, branchName, token) {
                    showImportCommentsDialog = false
                }
            },
            onDismiss = {
                onResetPrSubmissionState()
                showImportCommentsDialog = false
            },
        )
    }
}

@Composable
private fun ResumeSessionCard(
    session: DecodedTestSession,
    onResume: () -> Unit,
) {
    val total = session.questionNumbers.size.coerceAtLeast(1)
    val answered = session.answersByQuestion.size
    val progress = ((session.currentIndex + 1).toFloat() / total.toFloat()).coerceIn(0f, 1f)

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.primary,
                ) {
                    Text(
                        text = "${session.mode.labelEs} · ${session.poolType.labelEs}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
                Text(
                    text = "${session.displayLanguage.code} · ${session.currentIndex + 1}/$total",
                    style = MonoStatTextStyle,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = stringResource(R.string.home_resume_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
                Text(
                    text = "$answered de $total respondidas · Pregunta actual #${session.questionNumbers.getOrNull(session.currentIndex) ?: 0}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f),
                )
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(7.dp)
                        .clip(CircleShape),
                )
            }

            Button(
                onClick = onResume,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("resume_session_button"),
            ) {
                Icon(
                    imageVector = Icons.Outlined.PlayArrow,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.home_resume_cta))
            }
        }
    }
}

@Composable
private fun BankMetricsCard(
    eligibleCount: Int,
    masteredCount: Int,
    failedPoolCount: Int,
    unansweredCount: Int,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface,
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            MetricColumn(
                value = eligibleCount.toString(),
                label = "Válidas",
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f),
            )
            MetricColumn(
                value = masteredCount.toString(),
                label = "OK",
                color = MaterialTheme.colorScheme.secondary,
                modifier = Modifier.weight(1f),
            )
            MetricColumn(
                value = failedPoolCount.toString(),
                label = "KO",
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.weight(1f),
            )
            MetricColumn(
                value = unansweredCount.toString(),
                label = "Sin ver",
                color = MaterialTheme.colorScheme.tertiary,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun MetricColumn(
    value: String,
    label: String,
    color: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = value,
            style = MaterialTheme.typography.headlineMedium,
            color = color,
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ModeLaunchCard(
    title: String,
    subtitle: String,
    badge: String,
    icon: ImageVector,
    accentColor: androidx.compose.ui.graphics.Color,
    onClick: () -> Unit,
    testTag: String,
) {
    Card(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .testTag(testTag),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface,
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(accentColor.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier.size(24.dp),
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.width(8.dp))
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = accentColor.copy(alpha = 0.12f),
                    ) {
                        Text(
                            text = badge,
                            style = MaterialTheme.typography.labelSmall,
                            color = accentColor,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.ArrowForward,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun CommentsFileStatusCard(
    loadedQuestionCount: Int,
    hasImportedOverride: Boolean,
    hasLocalQuestionOverrides: Boolean,
    onImportComments: () -> Unit,
    onClearLocalComments: () -> Unit,
    onSwitchExam: () -> Unit,
) {
    val hasAnyLocalOverride = hasImportedOverride || hasLocalQuestionOverrides
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Forum,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Preguntas y comentarios (JSON)",
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        text = if (loadedQuestionCount > 0) {
                            val source = if (hasImportedOverride) "incluidos + locales" else "archivo incluido"
                            val extra = if (hasLocalQuestionOverrides) " Preguntas locales activas." else ""
                            "$loadedQuestionCount pregunta(s) con comentarios ($source).$extra Se muestran bajo demanda tras responder."
                        } else {
                            val extra = if (hasLocalQuestionOverrides) " Preguntas locales activas." else ""
                            "Sin archivo comments.json cargado todavía para este examen.$extra"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = onImportComments,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("home_import_comments_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.UploadFile,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Actualizar preguntas y/o comentarios")
                    }
                    OutlinedButton(
                        onClick = onSwitchExam,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("home_switch_exam_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.GridView,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Exámenes")
                    }
                }
                if (hasAnyLocalOverride) {
                    TextButton(
                        onClick = onClearLocalComments,
                        modifier = Modifier
                            .align(Alignment.End)
                            .heightIn(min = 48.dp)
                            .testTag("home_clear_local_comments_button"),
                    ) {
                        Text(if (hasLocalQuestionOverrides) "Quitar cambios locales" else "Quitar comentarios locales")
                    }
                }
            }
        }
    }
}

@Composable
private fun ExcludedNoticeCard(
    tiedCount: Int,
    noVotesCount: Int,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("excluded_questions_notice"),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.55f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.4f)),
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Outlined.Info,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.tertiary,
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "${tiedCount + noVotesCount} preguntas excluidas del banco",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                )
                Text(
                    text = "$tiedCount con empate comunitario y $noVotesCount sin votos. Toca para ver el detalle.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.85f),
                )
            }
        }
    }
}
