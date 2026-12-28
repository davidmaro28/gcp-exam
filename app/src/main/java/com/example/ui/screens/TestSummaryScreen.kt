package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.model.AffectedTranslationPart
import com.example.model.DisplayLanguage
import com.example.model.ManualOverride
import com.example.model.QuestionComment
import com.example.model.QuestionEvaluation
import com.example.model.QuestionItem
import com.example.ui.components.CommunityCommentsSection
import com.example.ui.components.CommunityVotesCard
import com.example.ui.components.LanguageTogglePill
import com.example.ui.components.ManualOverrideButtonsRow
import com.example.ui.components.ReportTranslationDialog
import com.example.ui.theme.MonoBadgeTextStyle
import com.example.ui.theme.MonoStatTextStyle
import com.example.ui.viewmodel.TestSessionUiState
import kotlin.math.roundToInt

private enum class SummaryFilter(val labelEs: String) {
    ALL("Todas"),
    FAILED("Falladas"),
    CORRECT("Acertadas"),
    MANUAL("Marcadas"),
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TestSummaryScreen(
    uiState: TestSessionUiState,
    toastMessage: String?,
    onClearToast: () -> Unit,
    onSelectLanguage: (DisplayLanguage) -> Unit,
    onMarkFailed: (Int) -> Unit,
    onMarkCorrect: (Int) -> Unit,
    onSubmitTranslationReport: (QuestionItem, AffectedTranslationPart, String) -> Unit,
    onDoneToHome: () -> Unit,
) {
    val snackbarHostState = remember { SnackbarHostState() }
    var activeFilter by remember { mutableStateOf(SummaryFilter.ALL) }
    val expandedQuestions = remember { mutableStateMapOf<Int, Boolean>() }
    var reportTarget by remember { mutableStateOf<QuestionItem?>(null) }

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
                        .padding(padding),
                    contentAlignment = Alignment.Center,
                ) {
                    Button(onClick = onDoneToHome) {
                        Text("Volver al inicio")
                    }
                }
            }
        }
        is TestSessionUiState.Ready -> {
            val session = uiState.session
            val items = uiState.questions.map { q ->
                val selected = session.answersByQuestion[q.number]
                val autoCorrect = QuestionEvaluation.isSelectionCorrect(q, selected)
                val override = QuestionEvaluation.parseManualOverride(
                    uiState.progressByQuestion[q.number]?.manualOverride
                )
                val effectiveCorrect = when (override) {
                    ManualOverride.FORCED_CORRECT -> true
                    ManualOverride.FORCED_FAILED -> false
                    ManualOverride.NONE -> autoCorrect
                }
                Triple(q, selected, effectiveCorrect to override)
            }

            val total = items.size.coerceAtLeast(1)
            val correctCount = items.count { it.third.first }
            val failedCount = items.size - correctCount
            val manualCount = items.count { it.third.second != ManualOverride.NONE }
            val percent = ((correctCount.toFloat() / total.toFloat()) * 100f).roundToInt()

            val filteredItems = items.filter { (_, _, outcome) ->
                val (isCorrect, override) = outcome
                when (activeFilter) {
                    SummaryFilter.ALL -> true
                    SummaryFilter.FAILED -> !isCorrect
                    SummaryFilter.CORRECT -> isCorrect
                    SummaryFilter.MANUAL -> override != ManualOverride.NONE
                }
            }

            Scaffold(
                contentWindowInsets = WindowInsets.safeDrawing,
                snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
                topBar = {
                    TopAppBar(
                        title = { Text("Resumen del test", style = MaterialTheme.typography.titleLarge) },
                        actions = {
                            LanguageTogglePill(
                                selectedLanguage = session.displayLanguage,
                                onSelect = onSelectLanguage,
                                hasSpanishTranslation = uiState.hasSpanishTranslation,
                                testTagPrefix = "summary_lang",
                            )
                            Spacer(Modifier.width(8.dp))
                        },
                    )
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
                        item {
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                shape = MaterialTheme.shapes.large,
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
                                ),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                            ) {
                                Column(
                                    modifier = Modifier.padding(18.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Column {
                                            Text(
                                                text = "$percent% de acierto",
                                                style = MaterialTheme.typography.displaySmall,
                                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                            )
                                            Text(
                                                text = "$correctCount correctas · $failedCount falladas · $manualCount marcadas",
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f),
                                            )
                                        }
                                    }

                                    Button(
                                        onClick = onDoneToHome,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 48.dp)
                                            .testTag("summary_home_button"),
                                    ) {
                                        Icon(Icons.Outlined.Home, contentDescription = null)
                                        Spacer(Modifier.width(8.dp))
                                        Text("Volver al inicio")
                                    }
                                }
                            }
                        }

                        item {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                SummaryFilter.entries.forEach { filter ->
                                    FilterChip(
                                        selected = activeFilter == filter,
                                        onClick = { activeFilter = filter },
                                        label = { Text(filter.labelEs) },
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .testTag("summary_filter_${filter.name.lowercase()}"),
                                    )
                                }
                            }
                        }

                        items(
                            items = filteredItems,
                            key = { it.first.number },
                        ) { (question, selected, outcome) ->
                            val (effectiveCorrect, override) = outcome
                            val isExpanded = expandedQuestions[question.number] ?: !effectiveCorrect

                            SummaryQuestionCard(
                                question = question,
                                selectedAnswer = selected,
                                effectiveCorrect = effectiveCorrect,
                                manualOverride = override,
                                displayLanguage = session.displayLanguage,
                                hasSpanishTranslation = uiState.hasSpanishTranslation,
                                comments = uiState.commentsByQuestion[question.number].orEmpty(),
                                expanded = isExpanded,
                                onToggleExpand = {
                                    expandedQuestions[question.number] = !isExpanded
                                },
                                onMarkFailed = { onMarkFailed(question.number) },
                                onMarkCorrect = { onMarkCorrect(question.number) },
                                onReportTranslation = { reportTarget = question },
                            )
                        }
                    }
                }
            }

            reportTarget?.let { target ->
                ReportTranslationDialog(
                    questionNumber = target.number,
                    questionTextEn = target.textEn,
                    questionTextEs = target.textEs,
                    onDismiss = { reportTarget = null },
                    onSubmit = { part, note ->
                        onSubmitTranslationReport(target, part, note)
                        reportTarget = null
                    },
                )
            }
        }
    }
}

@Composable
private fun SummaryQuestionCard(
    question: QuestionItem,
    selectedAnswer: String?,
    effectiveCorrect: Boolean,
    manualOverride: ManualOverride,
    displayLanguage: DisplayLanguage,
    hasSpanishTranslation: Boolean,
    comments: List<QuestionComment>,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onMarkFailed: () -> Unit,
    onMarkCorrect: () -> Unit,
    onReportTranslation: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(
            1.dp,
            if (effectiveCorrect) {
                MaterialTheme.colorScheme.secondary.copy(alpha = 0.4f)
            } else {
                MaterialTheme.colorScheme.error.copy(alpha = 0.45f)
            },
        ),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        imageVector = if (effectiveCorrect) {
                            Icons.Outlined.CheckCircle
                        } else {
                            Icons.Outlined.ErrorOutline
                        },
                        contentDescription = null,
                        tint = if (effectiveCorrect) {
                            MaterialTheme.colorScheme.secondary
                        } else {
                            MaterialTheme.colorScheme.error
                        },
                    )
                    Text(
                        text = "#${question.number}",
                        style = MonoStatTextStyle,
                    )
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                    ) {
                        Text(
                            text = "Tú: ${selectedAnswer ?: "—"} · Com: ${question.primaryWinnerAnswer}",
                            style = MonoBadgeTextStyle.copy(fontSize = MaterialTheme.typography.labelSmall.fontSize),
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                }

                TextButton(
                    onClick = onToggleExpand,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(if (expanded) "Ocultar" else "Revisar")
                    Spacer(Modifier.width(4.dp))
                    Icon(
                        imageVector = if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                        contentDescription = null,
                    )
                }
            }

            if (!expanded) {
                Text(
                    text = question.textFor(displayLanguage),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                )
            }

            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier.padding(top = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = question.textFor(displayLanguage),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                    )

                    question.choices.forEach { ch ->
                        val isWinner = ch.key in QuestionEvaluation.selectionToSet(question.primaryWinnerAnswer)
                        val isUser = ch.key in QuestionEvaluation.selectionToSet(selectedAnswer)
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = when {
                                isWinner -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f)
                                isUser -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.6f)
                                else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                            },
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(10.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = "${ch.key}.",
                                    style = MonoBadgeTextStyle,
                                )
                                Text(
                                    text = ch.textFor(displayLanguage),
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }

                    CommunityVotesCard(question = question)

                    ManualOverrideButtonsRow(
                        currentOverride = manualOverride,
                        onMarkFailed = onMarkFailed,
                        onMarkCorrect = onMarkCorrect,
                        testTagPrefix = "summary_${question.number}",
                    )

                    CommunityCommentsSection(
                        questionNumber = question.number,
                        comments = comments,
                        testTagPrefix = "summary_comments",
                    )

                    if (hasSpanishTranslation) {
                        OutlinedButton(
                            onClick = onReportTranslation,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("summary_report_translation_${question.number}"),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Flag,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("Reportar error de traducción")
                        }
                    }
                }
            }
        }
    }
}
