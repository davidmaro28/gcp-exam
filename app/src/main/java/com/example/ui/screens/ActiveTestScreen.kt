package com.example.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.ImageNotSupported
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Verified
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.AffectedTranslationPart
import com.example.model.DisplayLanguage
import com.example.model.ManualOverride
import com.example.model.QuestionChoice
import com.example.model.QuestionEvaluation
import com.example.model.QuestionItem
import com.example.model.TestMode
import com.example.ui.components.CommunityCommentsSection
import com.example.ui.components.CommunityVotesCard
import com.example.ui.components.LanguageTogglePill
import com.example.ui.components.ManualOverrideButtonsRow
import com.example.ui.components.ReportTranslationDialog
import com.example.ui.theme.MonoBadgeTextStyle
import com.example.ui.theme.MonoStatTextStyle
import com.example.ui.theme.extendedColors
import com.example.ui.viewmodel.TestSessionUiState

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ActiveTestScreen(
    uiState: TestSessionUiState,
    toastMessage: String?,
    onClearToast: () -> Unit,
    onExitToHome: () -> Unit,
    onToggleChoice: (QuestionItem, String) -> Unit,
    onSelectLanguage: (DisplayLanguage) -> Unit,
    onGoToIndex: (Int) -> Unit,
    onPrevQuestion: () -> Unit,
    onNextQuestion: () -> Unit,
    onDeferQuestion: () -> Unit,
    onUnmarkDeferred: (Int) -> Unit,
    onCheckPracticeAnswer: (Int) -> Unit,
    onFinishTest: () -> Unit,
    onMarkFailed: (Int) -> Unit,
    onMarkCorrect: (Int) -> Unit,
    onSubmitTranslationReport: (QuestionItem, AffectedTranslationPart, String) -> Unit,
) {
    val snackbarHostState = remember { SnackbarHostState() }
    var showNavigatorSheet by remember { mutableStateOf(false) }
    var showFinishDialog by remember { mutableStateOf(false) }
    var showReportDialog by remember { mutableStateOf(false) }

    LaunchedEffect(toastMessage) {
        if (!toastMessage.isNullOrBlank()) {
            snackbarHostState.showSnackbar(toastMessage)
            onClearToast()
        }
    }

    when (uiState) {
        TestSessionUiState.Loading -> {
            Scaffold(contentWindowInsets = WindowInsets.safeDrawing) { padding ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator()
                }
            }
        }
        is TestSessionUiState.NotFound -> {
            Scaffold(contentWindowInsets = WindowInsets.safeDrawing) { padding ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding)
                        .padding(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(uiState.message, style = MaterialTheme.typography.titleMedium)
                        Button(onClick = onExitToHome) {
                            Text("Volver al inicio")
                        }
                    }
                }
            }
        }
        is TestSessionUiState.Ready -> {
            val session = uiState.session
            val question = uiState.currentQuestion
            val total = uiState.questions.size
            val currentIndex = session.currentIndex
            val selectedNormalized = session.answersByQuestion[question.number]
            val selectedSet = QuestionEvaluation.selectionToSet(selectedNormalized)
            val isPracticeRevealed =
                session.mode == TestMode.PRACTICE && question.number in session.revealedNumbers
            val isCurrentDeferred = !isPracticeRevealed && question.number in session.deferredNumbers
            val isLastQuestion = currentIndex == total - 1
            val currentProgress = uiState.progressByQuestion[question.number]
            val currentOverride = QuestionEvaluation.parseManualOverride(currentProgress?.manualOverride)
            val canCheckPractice = selectedSet.size >= question.requiredSelectionCount
            val isPremarkedMode = (session.mode == TestMode.PRACTICE && !isPracticeRevealed) ||
                isCurrentDeferred ||
                (selectedSet.isNotEmpty() && selectedSet.size < question.requiredSelectionCount)
            val extColors = MaterialTheme.extendedColors

            Scaffold(
                contentWindowInsets = WindowInsets.safeDrawing,
                snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
                topBar = {
                    Column {
                        TopAppBar(
                            navigationIcon = {
                                IconButton(
                                    onClick = onExitToHome,
                                    modifier = Modifier.testTag("test_exit_button"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Close,
                                        contentDescription = "Pausar y volver al inicio",
                                    )
                                }
                            },
                            title = {
                                Column {
                                    Text(
                                        text = "${currentIndex + 1} / $total",
                                        style = MonoStatTextStyle,
                                    )
                                    Text(
                                        text = buildString {
                                            append("Pregunta #${question.number} · ${session.mode.labelEs}")
                                            if (uiState.deferredCount > 0) {
                                                append(" · ${uiState.deferredCount} más tarde")
                                            }
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            },
                            actions = {
                                LanguageTogglePill(
                                    selectedLanguage = session.displayLanguage,
                                    onSelect = onSelectLanguage,
                                    hasSpanishTranslation = uiState.hasSpanishTranslation,
                                    testTagPrefix = "active_lang",
                                )
                                if (uiState.hasSpanishTranslation) {
                                    IconButton(
                                        onClick = { showReportDialog = true },
                                        modifier = Modifier.testTag("flag_translation_button"),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.Flag,
                                            contentDescription = stringResource(R.string.report_translation),
                                        )
                                    }
                                }
                                IconButton(
                                    onClick = { showNavigatorSheet = true },
                                    modifier = Modifier.testTag("open_question_grid_button"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Apps,
                                        contentDescription = "Mapa de preguntas",
                                    )
                                }
                            },
                        )
                        LinearProgressIndicator(
                            progress = { (currentIndex + 1).toFloat() / total.coerceAtLeast(1).toFloat() },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(4.dp),
                        )
                    }
                },
                bottomBar = {
                    Surface(
                        tonalElevation = 3.dp,
                        shadowElevation = 6.dp,
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .navigationBarsPadding()
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (!isPracticeRevealed) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    OutlinedButton(
                                        onClick = onDeferQuestion,
                                        colors = ButtonDefaults.outlinedButtonColors(
                                            containerColor = if (isCurrentDeferred) {
                                                extColors.deferredContainer
                                            } else {
                                                extColors.deferredContainer.copy(alpha = 0.45f)
                                            },
                                            contentColor = extColors.deferredOnContainer,
                                        ),
                                        border = BorderStroke(
                                            width = if (isCurrentDeferred) 1.5.dp else 1.dp,
                                            color = extColors.deferredBorder,
                                        ),
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 48.dp)
                                            .testTag("defer_question_button"),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.Schedule,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            text = if (isCurrentDeferred && isLastQuestion) {
                                                "Guardada para más tarde"
                                            } else {
                                                stringResource(R.string.answer_later)
                                            },
                                            maxLines = 1,
                                        )
                                    }

                                    if (session.mode == TestMode.EXAM && !isLastQuestion) {
                                        OutlinedButton(
                                            onClick = { showFinishDialog = true },
                                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                                            modifier = Modifier
                                                .heightIn(min = 48.dp)
                                                .testTag("early_finish_exam_button"),
                                        ) {
                                            Text("Terminar", maxLines = 1)
                                        }
                                    }
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                OutlinedButton(
                                    onClick = onPrevQuestion,
                                    enabled = currentIndex > 0,
                                    contentPadding = PaddingValues(horizontal = 12.dp),
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("prev_question_button"),
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                                        contentDescription = stringResource(R.string.prev_question),
                                        modifier = Modifier.size(18.dp),
                                    )
                                }

                                if (session.mode == TestMode.PRACTICE && !isPracticeRevealed) {
                                    Button(
                                        onClick = { onCheckPracticeAnswer(question.number) },
                                        enabled = canCheckPractice,
                                        contentPadding = PaddingValues(horizontal = 10.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 48.dp)
                                            .testTag("check_answer_button"),
                                    ) {
                                        Text(
                                            text = stringResource(R.string.check_answer_short),
                                            maxLines = 1,
                                        )
                                    }

                                    if (!isLastQuestion) {
                                        OutlinedButton(
                                            onClick = onNextQuestion,
                                            contentPadding = PaddingValues(horizontal = 12.dp),
                                            modifier = Modifier
                                                .heightIn(min = 48.dp)
                                                .testTag("next_question_button"),
                                        ) {
                                            Text(
                                                text = stringResource(R.string.next_question),
                                                maxLines = 1,
                                            )
                                            Spacer(Modifier.width(4.dp))
                                            Icon(
                                                imageVector = Icons.AutoMirrored.Outlined.ArrowForward,
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp),
                                            )
                                        }
                                    } else {
                                        Button(
                                            onClick = onFinishTest,
                                            contentPadding = PaddingValues(horizontal = 12.dp),
                                            modifier = Modifier
                                                .heightIn(min = 48.dp)
                                                .testTag("finish_test_button"),
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = MaterialTheme.colorScheme.secondary,
                                                contentColor = MaterialTheme.colorScheme.onSecondary,
                                            ),
                                        ) {
                                            Text("Finalizar", maxLines = 1)
                                        }
                                    }
                                } else if (!isLastQuestion) {
                                    Button(
                                        onClick = onNextQuestion,
                                        contentPadding = PaddingValues(horizontal = 14.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 48.dp)
                                            .testTag("next_question_button"),
                                    ) {
                                        Text(
                                            text = stringResource(R.string.next_question),
                                            maxLines = 1,
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Outlined.ArrowForward,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                } else {
                                    Button(
                                        onClick = {
                                            val unanswered = total - uiState.answeredCount
                                            if ((unanswered > 0 || uiState.deferredCount > 0) && session.mode == TestMode.EXAM) {
                                                showFinishDialog = true
                                            } else {
                                                onFinishTest()
                                            }
                                        },
                                        contentPadding = PaddingValues(horizontal = 14.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 48.dp)
                                            .testTag("finish_test_button"),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = MaterialTheme.colorScheme.secondary,
                                            contentColor = MaterialTheme.colorScheme.onSecondary,
                                        ),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.Verified,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text(stringResource(R.string.finish_exam), maxLines = 1)
                                    }
                                }
                            }
                        }
                    }
                },
            ) { innerPadding ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .widthIn(max = 680.dp),
                        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        // Question Header Chips + Text
                        item {
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                shape = MaterialTheme.shapes.large,
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.surface,
                                ),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            ) {
                                Column(
                                    modifier = Modifier.padding(18.dp),
                                    verticalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Surface(
                                            shape = RoundedCornerShape(8.dp),
                                            color = MaterialTheme.colorScheme.primaryContainer,
                                        ) {
                                            Text(
                                                text = "#${question.number}",
                                                style = MonoBadgeTextStyle,
                                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                            )
                                        }
                                        if (question.isMultiSelect) {
                                            Surface(
                                                shape = RoundedCornerShape(8.dp),
                                                color = MaterialTheme.colorScheme.tertiaryContainer,
                                            ) {
                                                Text(
                                                    text = "Elige ${question.requiredSelectionCount} opciones",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                                )
                                            }
                                        }
                                        if (isCurrentDeferred) {
                                            Surface(
                                                shape = RoundedCornerShape(8.dp),
                                                color = extColors.deferredContainer,
                                                border = BorderStroke(1.dp, extColors.deferredBorder),
                                            ) {
                                                Row(
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Outlined.Schedule,
                                                        contentDescription = null,
                                                        tint = extColors.deferredOnContainer,
                                                        modifier = Modifier.size(14.dp),
                                                    )
                                                    Text(
                                                        text = stringResource(R.string.deferred_badge),
                                                        style = MaterialTheme.typography.labelMedium,
                                                        color = extColors.deferredOnContainer,
                                                    )
                                                }
                                            }
                                        }
                                        if (currentOverride != ManualOverride.NONE) {
                                            val isForcedFail = currentOverride == ManualOverride.FORCED_FAILED
                                            Surface(
                                                shape = RoundedCornerShape(8.dp),
                                                color = if (isForcedFail) {
                                                    MaterialTheme.colorScheme.errorContainer
                                                } else {
                                                    MaterialTheme.colorScheme.secondaryContainer
                                                },
                                            ) {
                                                Text(
                                                    text = if (isForcedFail) {
                                                        "Marcada como fallida"
                                                    } else {
                                                        "Marcada como correcta"
                                                    },
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = if (isForcedFail) {
                                                        MaterialTheme.colorScheme.onErrorContainer
                                                    } else {
                                                        MaterialTheme.colorScheme.onSecondaryContainer
                                                    },
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                                )
                                            }
                                        }
                                    }

                                    if (isCurrentDeferred && session.mode == TestMode.EXAM && canCheckPractice) {
                                        Surface(
                                            shape = MaterialTheme.shapes.small,
                                            color = extColors.deferredContainer.copy(alpha = 0.7f),
                                            border = BorderStroke(1.dp, extColors.deferredBorder),
                                        ) {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Text(
                                                    text = "Tienes una respuesta premarcada para más tarde.",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = extColors.deferredOnContainer,
                                                    modifier = Modifier.weight(1f),
                                                )
                                                TextButton(
                                                    onClick = { onUnmarkDeferred(question.number) },
                                                    modifier = Modifier
                                                        .heightIn(min = 48.dp)
                                                        .testTag("confirm_deferred_button"),
                                                ) {
                                                    Text(
                                                        text = stringResource(R.string.confirm_answer),
                                                        color = extColors.deferredOnContainer,
                                                        fontWeight = FontWeight.SemiBold,
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    if (question.hasExternalDiagramPlaceholder) {
                                        Surface(
                                            shape = MaterialTheme.shapes.small,
                                            color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.65f),
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(10.dp),
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Outlined.ImageNotSupported,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.onTertiaryContainer,
                                                    modifier = Modifier.size(18.dp),
                                                )
                                                Text(
                                                    text = "El enunciado original incluía una imagen/diagrama externo ([sampleXML/...]) no adjunto en el archivo JSON.",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                                                )
                                            }
                                        }
                                    }

                                    AnimatedContent(
                                        targetState = session.displayLanguage,
                                        transitionSpec = { fadeIn() togetherWith fadeOut() },
                                        label = "questionLanguageText",
                                    ) { lang ->
                                        Text(
                                            text = question.textFor(lang),
                                            style = MaterialTheme.typography.bodyLarge,
                                            color = MaterialTheme.colorScheme.onSurface,
                                        )
                                    }
                                }
                            }
                        }

                        // Choices List
                        items(
                            count = question.choices.size,
                            key = { idx -> "${question.number}_${question.choices[idx].key}" },
                        ) { idx ->
                            val choice = question.choices[idx]
                            val isSelected = choice.key in selectedSet
                            val winnerLetters = QuestionEvaluation.selectionToSet(question.primaryWinnerAnswer)
                            val isWinnerLetter = choice.key in winnerLetters

                            ChoiceOptionCard(
                                choice = choice,
                                displayLanguage = session.displayLanguage,
                                isSelected = isSelected,
                                isPremarked = isPremarkedMode,
                                isRevealed = isPracticeRevealed,
                                isWinnerChoice = isWinnerLetter,
                                onClick = { onToggleChoice(question, choice.key) },
                            )
                        }

                        // Practice Feedback + Community Votes + Manual Override Buttons
                        item {
                            AnimatedVisibility(
                                visible = isPracticeRevealed,
                                enter = expandVertically() + fadeIn(),
                            ) {
                                val autoCorrect = QuestionEvaluation.isSelectionCorrect(
                                    question = question,
                                    selectedNormalized = selectedNormalized,
                                )
                                val effectiveCorrect = when (currentOverride) {
                                    ManualOverride.FORCED_CORRECT -> true
                                    ManualOverride.FORCED_FAILED -> false
                                    ManualOverride.NONE -> autoCorrect
                                }

                                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Surface(
                                        shape = MaterialTheme.shapes.medium,
                                        color = if (effectiveCorrect) {
                                            MaterialTheme.colorScheme.secondaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.errorContainer
                                        },
                                        border = BorderStroke(
                                            1.dp,
                                            if (effectiveCorrect) {
                                                MaterialTheme.colorScheme.secondary
                                            } else {
                                                MaterialTheme.colorScheme.error
                                            },
                                        ),
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(14.dp),
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Icon(
                                                imageVector = if (effectiveCorrect) {
                                                    Icons.Outlined.CheckCircle
                                                } else {
                                                    Icons.Outlined.ErrorOutline
                                                },
                                                contentDescription = null,
                                                tint = if (effectiveCorrect) {
                                                    MaterialTheme.colorScheme.onSecondaryContainer
                                                } else {
                                                    MaterialTheme.colorScheme.onErrorContainer
                                                },
                                            )
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = when {
                                                        currentOverride == ManualOverride.FORCED_CORRECT ->
                                                            "Marcada manualmente como correcta"
                                                        currentOverride == ManualOverride.FORCED_FAILED ->
                                                            "Marcada manualmente como fallida (para repaso)"
                                                        autoCorrect ->
                                                            "¡Correcta! Coincide con la comunidad (${question.primaryWinnerAnswer})"
                                                        else ->
                                                            "Incorrecta · La comunidad eligió ${question.primaryWinnerAnswer}"
                                                    },
                                                    style = MaterialTheme.typography.titleSmall,
                                                    color = if (effectiveCorrect) {
                                                        MaterialTheme.colorScheme.onSecondaryContainer
                                                    } else {
                                                        MaterialTheme.colorScheme.onErrorContainer
                                                    },
                                                )
                                                Text(
                                                    text = "Tu selección: ${selectedNormalized ?: "Ninguna"}",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = if (effectiveCorrect) {
                                                        MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.85f)
                                                    } else {
                                                        MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.85f)
                                                    },
                                                )
                                            }
                                        }
                                    }

                                    CommunityVotesCard(question = question)

                                    ManualOverrideButtonsRow(
                                        currentOverride = currentOverride,
                                        onMarkFailed = { onMarkFailed(question.number) },
                                        onMarkCorrect = { onMarkCorrect(question.number) },
                                        testTagPrefix = "practice",
                                    )

                                    // On-demand community comments: shown ONLY after checking the question, collapsed by default
                                    CommunityCommentsSection(
                                        questionNumber = question.number,
                                        comments = uiState.commentsByQuestion[question.number].orEmpty(),
                                        testTagPrefix = "practice_comments",
                                    )
                                }
                            }
                        }

                        // Even in Exam mode or before check, allow marking manually for review if desired?
                        // User asked: "Se debe habilitar la opción de Marcar como fallida y la opción de marcar como correcta a cualquier pregunta"
                        // Showing a subtle manual override row when already revealed OR in Exam mode summary (and optionally collapsible/available)
                        if (session.mode == TestMode.EXAM) {
                            item {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(
                                        text = "Marcado manual para tu banco de repaso:",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    ManualOverrideButtonsRow(
                                        currentOverride = currentOverride,
                                        onMarkFailed = { onMarkFailed(question.number) },
                                        onMarkCorrect = { onMarkCorrect(question.number) },
                                        testTagPrefix = "exam_live",
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (showNavigatorSheet) {
                val questionStatuses = remember(
                    uiState.questions,
                    session.answersByQuestion,
                    session.deferredNumbers,
                    session.revealedNumbers,
                    session.mode,
                    uiState.progressByQuestion,
                ) {
                    uiState.questions.map { q ->
                        val ans = session.answersByQuestion[q.number]
                        val ansSet = QuestionEvaluation.selectionToSet(ans)
                        val isComplete = ansSet.size >= q.requiredSelectionCount
                        val isDeferred = q.number in session.deferredNumbers
                        val isRevealed = q.number in session.revealedNumbers
                        val override = QuestionEvaluation.parseManualOverride(
                            uiState.progressByQuestion[q.number]?.manualOverride
                        )
                        val effectiveCorrect = when (override) {
                            ManualOverride.FORCED_CORRECT -> true
                            ManualOverride.FORCED_FAILED -> false
                            ManualOverride.NONE -> QuestionEvaluation.isSelectionCorrect(q, ans)
                        }
                        when (session.mode) {
                            TestMode.PRACTICE -> when {
                                isRevealed && effectiveCorrect -> QuestionMapStatus.CORRECT
                                isRevealed && !effectiveCorrect -> QuestionMapStatus.WRONG
                                isDeferred || !ans.isNullOrBlank() -> QuestionMapStatus.DEFERRED
                                else -> QuestionMapStatus.UNSEEN
                            }
                            TestMode.EXAM -> when {
                                isDeferred -> QuestionMapStatus.DEFERRED
                                isComplete && effectiveCorrect -> QuestionMapStatus.CORRECT
                                isComplete && !effectiveCorrect -> QuestionMapStatus.WRONG
                                !ans.isNullOrBlank() -> QuestionMapStatus.DEFERRED
                                else -> QuestionMapStatus.UNSEEN
                            }
                        }
                    }
                }
                val correctCount = questionStatuses.count { it == QuestionMapStatus.CORRECT }
                val wrongCount = questionStatuses.count { it == QuestionMapStatus.WRONG }
                val deferredMapCount = questionStatuses.count { it == QuestionMapStatus.DEFERRED }
                val unseenCount = questionStatuses.count { it == QuestionMapStatus.UNSEEN }

                ModalBottomSheet(onDismissRequest = { showNavigatorSheet = false }) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp)
                            .padding(bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = "Mapa de preguntas (${correctCount + wrongCount}/$total corregidas)",
                            style = MaterialTheme.typography.titleLarge,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            MapLegendItem(
                                color = MaterialTheme.colorScheme.secondaryContainer,
                                borderColor = MaterialTheme.colorScheme.secondary,
                                label = "${stringResource(R.string.map_legend_correct)} ($correctCount)",
                            )
                            MapLegendItem(
                                color = MaterialTheme.colorScheme.errorContainer,
                                borderColor = MaterialTheme.colorScheme.error,
                                label = "${stringResource(R.string.map_legend_wrong)} ($wrongCount)",
                            )
                            MapLegendItem(
                                color = extColors.deferredContainer,
                                borderColor = extColors.deferredBorder,
                                label = "${stringResource(R.string.map_legend_deferred)} ($deferredMapCount)",
                            )
                            MapLegendItem(
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                borderColor = MaterialTheme.colorScheme.outlineVariant,
                                label = "${stringResource(R.string.map_legend_unseen)} ($unseenCount)",
                            )
                        }
                        LazyVerticalGrid(
                            columns = GridCells.Adaptive(minSize = 54.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.heightIn(max = 360.dp),
                        ) {
                            itemsIndexed(uiState.questions) { idx, _ ->
                                val isCurrent = idx == currentIndex
                                val status = questionStatuses[idx]
                                val bg = when (status) {
                                    QuestionMapStatus.CORRECT -> MaterialTheme.colorScheme.secondaryContainer
                                    QuestionMapStatus.WRONG -> MaterialTheme.colorScheme.errorContainer
                                    QuestionMapStatus.DEFERRED -> extColors.deferredContainer
                                    QuestionMapStatus.UNSEEN -> MaterialTheme.colorScheme.surfaceVariant
                                }
                                val fg = when (status) {
                                    QuestionMapStatus.CORRECT -> MaterialTheme.colorScheme.onSecondaryContainer
                                    QuestionMapStatus.WRONG -> MaterialTheme.colorScheme.onErrorContainer
                                    QuestionMapStatus.DEFERRED -> extColors.deferredOnContainer
                                    QuestionMapStatus.UNSEEN -> MaterialTheme.colorScheme.onSurfaceVariant
                                }
                                val border = when {
                                    isCurrent -> BorderStroke(2.5.dp, MaterialTheme.colorScheme.primary)
                                    status == QuestionMapStatus.DEFERRED -> BorderStroke(1.dp, extColors.deferredBorder)
                                    else -> null
                                }
                                Surface(
                                    onClick = {
                                        onGoToIndex(idx)
                                        showNavigatorSheet = false
                                    },
                                    shape = RoundedCornerShape(12.dp),
                                    color = bg,
                                    border = border,
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("question_map_item_${idx + 1}"),
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text(
                                            text = "${idx + 1}",
                                            style = MonoBadgeTextStyle,
                                            fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium,
                                            color = fg,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (showFinishDialog) {
                val unanswered = total - uiState.answeredCount
                val deferredTotal = uiState.deferredCount
                AlertDialog(
                    onDismissRequest = { showFinishDialog = false },
                    title = { Text("¿Finalizar examen ahora?") },
                    text = {
                        Text(
                            when {
                                deferredTotal > 0 && unanswered > 0 ->
                                    "Tienes $deferredTotal pregunta(s) para responder más tarde y $unanswered sin responder de $total. Al finalizar verás la corrección completa y los votos de la comunidad."
                                deferredTotal > 0 ->
                                    "Tienes $deferredTotal pregunta(s) marcadas para responder más tarde de $total. Al finalizar verás la corrección completa y los votos de la comunidad."
                                unanswered > 0 ->
                                    "Tienes $unanswered pregunta(s) sin responder de $total. Al finalizar verás la corrección completa y los votos de la comunidad."
                                else ->
                                    "Has respondido las $total preguntas. ¿Quieres pasar al resumen y corrección?"
                            }
                        )
                    },
                    confirmButton = {
                        Button(
                            onClick = {
                                showFinishDialog = false
                                onFinishTest()
                            },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("confirm_finish_exam_button"),
                        ) {
                            Text("Ver resultados")
                        }
                    },
                    dismissButton = {
                        TextButton(
                            onClick = { showFinishDialog = false },
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text("Seguir en el test")
                        }
                    },
                )
            }

            if (showReportDialog) {
                ReportTranslationDialog(
                    questionNumber = question.number,
                    questionTextEn = question.textEn,
                    questionTextEs = question.textEs,
                    onDismiss = { showReportDialog = false },
                    onSubmit = { part, note ->
                        onSubmitTranslationReport(question, part, note)
                        showReportDialog = false
                    },
                )
            }
        }
    }
}

private enum class QuestionMapStatus {
    CORRECT,
    WRONG,
    DEFERRED,
    UNSEEN,
}

@Composable
private fun MapLegendItem(
    color: androidx.compose.ui.graphics.Color,
    borderColor: androidx.compose.ui.graphics.Color,
    label: String,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            modifier = Modifier.size(12.dp),
            shape = CircleShape,
            color = color,
            border = BorderStroke(1.dp, borderColor),
        ) {}
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ChoiceOptionCard(
    choice: QuestionChoice,
    displayLanguage: DisplayLanguage,
    isSelected: Boolean,
    isPremarked: Boolean,
    isRevealed: Boolean,
    isWinnerChoice: Boolean,
    onClick: () -> Unit,
) {
    val extColors = MaterialTheme.extendedColors
    val isPremarkedSelected = isSelected && !isRevealed && isPremarked
    val containerColor = when {
        isRevealed && isWinnerChoice -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.72f)
        isRevealed && isSelected && !isWinnerChoice -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.72f)
        isPremarkedSelected -> extColors.deferredContainer
        isSelected -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
        else -> MaterialTheme.colorScheme.surface
    }
    val borderColor = when {
        isRevealed && isWinnerChoice -> MaterialTheme.colorScheme.secondary
        isRevealed && isSelected && !isWinnerChoice -> MaterialTheme.colorScheme.error
        isPremarkedSelected -> extColors.deferredBorder
        isSelected -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.outlineVariant
    }

    Card(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .testTag("choice_${choice.key}"),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = containerColor),
        border = BorderStroke(if (isSelected || (isRevealed && isWinnerChoice)) 1.5.dp else 1.dp, borderColor),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(
                        when {
                            isRevealed && isWinnerChoice -> MaterialTheme.colorScheme.secondary
                            isRevealed && isSelected && !isWinnerChoice -> MaterialTheme.colorScheme.error
                            isPremarkedSelected -> extColors.deferredBadge
                            isSelected -> MaterialTheme.colorScheme.primary
                            else -> MaterialTheme.colorScheme.surfaceVariant
                        }
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = choice.key,
                    style = MonoBadgeTextStyle,
                    color = when {
                        isPremarkedSelected -> extColors.deferredOnBadge
                        isSelected || (isRevealed && isWinnerChoice) -> MaterialTheme.colorScheme.onPrimary
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }

            Text(
                text = choice.textFor(displayLanguage),
                style = MaterialTheme.typography.bodyMedium,
                color = if (isPremarkedSelected) extColors.deferredOnContainer else MaterialTheme.colorScheme.onSurface,
                fontWeight = if (isSelected) FontWeight.Medium else FontWeight.Normal,
                modifier = Modifier.weight(1f),
            )

            if (isRevealed && isWinnerChoice) {
                Icon(
                    imageVector = Icons.Outlined.Check,
                    contentDescription = "Opción correcta según la comunidad",
                    tint = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.size(20.dp),
                )
            } else if (isPremarkedSelected) {
                Icon(
                    imageVector = Icons.Outlined.Schedule,
                    contentDescription = stringResource(R.string.premarked_badge),
                    tint = extColors.deferredOnContainer,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}
