package com.example.ui.screens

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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.PoolType
import com.example.model.QuestionEvaluation
import com.example.model.QuestionItem
import com.example.model.SelectionType
import com.example.model.TestMode

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TestConfigScreen(
    examId: String,
    eligibleQuestions: List<QuestionItem>,
    failedQuestionNumbers: Set<Int>,
    unansweredQuestionNumbers: Set<Int>,
    excludedCount: Int,
    hasSpanishTranslation: Boolean,
    initialPool: PoolType,
    initialSelectionRandom: Boolean,
    configError: String?,
    onBack: () -> Unit,
    onStartTest: (
        mode: TestMode,
        poolType: PoolType,
        selectionType: SelectionType,
        randomCount: Int,
        shuffleAll: Boolean,
        recentFirst: Boolean,
        randomizeSelection: Boolean,
        selectedTopics: Set<String>,
    ) -> Unit,
) {
    val isAceExam = examId.equals("ace", ignoreCase = true)
    val eligibleTotalCount = eligibleQuestions.size
    val failedPoolCount = failedQuestionNumbers.size
    val unansweredCount = unansweredQuestionNumbers.size

    var selectedPool by remember(initialPool) { mutableStateOf(initialPool) }
    var previousPoolBeforeUnanswered by remember(initialPool) {
        mutableStateOf(
            if (initialPool == PoolType.UNANSWERED_ONLY) PoolType.ALL else initialPool
        )
    }
    var selectedStrategy by remember(initialSelectionRandom) {
        mutableStateOf(if (initialSelectionRandom) SelectionType.RANDOM else SelectionType.ALL_QUESTIONS)
    }
    var selectedMode by remember { mutableStateOf(TestMode.PRACTICE) }
    var presetCount by remember { mutableIntStateOf(25) }
    var useCustomCount by remember { mutableStateOf(false) }
    var customCountText by remember { mutableStateOf("15") }
    var shuffleAllQuestions by remember { mutableStateOf(false) }
    var recentFirst by remember { mutableStateOf(false) }
    var randomizeSelection by remember { mutableStateOf(true) }
    var selectedTopics by remember(examId) { mutableStateOf(emptySet<String>()) }

    val availableTopics = remember(eligibleQuestions) {
        QuestionEvaluation.extractAvailableTopics(eligibleQuestions)
    }
    val canFilterTopics = availableTopics.size > 1
    val activeSelectedTopics = remember(canFilterTopics, availableTopics, selectedTopics) {
        if (canFilterTopics) selectedTopics.filter { it in availableTopics }.toSet() else emptySet()
    }
    val poolQuestions = remember(eligibleQuestions, selectedPool, failedQuestionNumbers, unansweredQuestionNumbers) {
        when (selectedPool) {
            PoolType.ALL -> eligibleQuestions
            PoolType.FAILED_ONLY -> eligibleQuestions.filter { it.number in failedQuestionNumbers }
            PoolType.UNANSWERED_ONLY -> eligibleQuestions.filter { it.number in unansweredQuestionNumbers }
        }
    }
    val topicCounts = remember(availableTopics, poolQuestions) {
        val map = LinkedHashMap<String, Int>(availableTopics.size)
        for (t in availableTopics) map[t] = 0
        for (q in poolQuestions) {
            val t = QuestionEvaluation.normalizeTopicId(q.topic)
            map[t] = (map[t] ?: 0) + 1
        }
        map
    }
    val candidatePool = remember(poolQuestions, activeSelectedTopics, canFilterTopics) {
        if (canFilterTopics) QuestionEvaluation.filterQuestionsByTopics(poolQuestions, activeSelectedTopics) else poolQuestions
    }

    val onlyUnansweredChecked = selectedPool == PoolType.UNANSWERED_ONLY
    val availablePoolCount = candidatePool.size
    val parsedCustom = customCountText.toIntOrNull()?.coerceAtLeast(1) ?: 1
    val requestedRandomCount = if (useCustomCount) parsedCustom else presetCount
    val effectiveCount = when (selectedStrategy) {
        SelectionType.RANDOM -> requestedRandomCount.coerceAtMost(availablePoolCount.coerceAtLeast(0))
        SelectionType.ALL_QUESTIONS -> availablePoolCount
    }
    val recentWindowSize = if (effectiveCount > 0) (effectiveCount * 2).coerceAtMost(availablePoolCount) else 0

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                title = { Text("Configurar test", style = MaterialTheme.typography.titleLarge) },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("config_back_button"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = "Volver",
                        )
                    }
                },
            )
        },
        bottomBar = {
            Surface(
                tonalElevation = 3.dp,
                shadowElevation = 6.dp,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .imePadding()
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Button(
                        onClick = {
                            onStartTest(
                                selectedMode,
                                selectedPool,
                                selectedStrategy,
                                requestedRandomCount,
                                shuffleAllQuestions,
                                recentFirst,
                                randomizeSelection,
                                activeSelectedTopics,
                            )
                        },
                        enabled = availablePoolCount > 0 && effectiveCount > 0,
                        modifier = Modifier
                            .fillMaxWidth()
                            .widthIn(max = 600.dp)
                            .heightIn(min = 52.dp)
                            .testTag("start_configured_test_button"),
                    ) {
                        Icon(Icons.Outlined.PlayArrow, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = if (effectiveCount > 0) {
                                "Iniciar (${effectiveCount} preguntas)"
                            } else {
                                "Sin preguntas disponibles"
                            },
                            style = MaterialTheme.typography.titleSmall,
                        )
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
                    .widthIn(max = 620.dp),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                // 1. Pool Source
                item {
                    ConfigSectionCard(title = "1. Origen de las preguntas") {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            FilterChip(
                                selected = selectedPool == PoolType.ALL,
                                onClick = {
                                    selectedPool = PoolType.ALL
                                    previousPoolBeforeUnanswered = PoolType.ALL
                                },
                                label = { Text("Todo el banco ($eligibleTotalCount)") },
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("pool_all_chip"),
                            )
                            FilterChip(
                                selected = selectedPool == PoolType.FAILED_ONLY,
                                onClick = {
                                    selectedPool = PoolType.FAILED_ONLY
                                    previousPoolBeforeUnanswered = PoolType.FAILED_ONLY
                                },
                                label = { Text("Solo falladas ($failedPoolCount)") },
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("pool_failed_chip"),
                            )
                            FilterChip(
                                selected = selectedPool == PoolType.UNANSWERED_ONLY,
                                onClick = {
                                    if (selectedPool != PoolType.UNANSWERED_ONLY) {
                                        previousPoolBeforeUnanswered = selectedPool
                                    }
                                    selectedPool = PoolType.UNANSWERED_ONLY
                                },
                                label = { Text("No contestadas ($unansweredCount)") },
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("pool_unanswered_chip"),
                            )
                        }

                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                        )

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(MaterialTheme.shapes.small)
                                .toggleable(
                                    value = onlyUnansweredChecked,
                                    role = Role.Checkbox,
                                    onValueChange = { checked ->
                                        if (checked) {
                                            if (selectedPool != PoolType.UNANSWERED_ONLY) {
                                                previousPoolBeforeUnanswered = selectedPool
                                            }
                                            selectedPool = PoolType.UNANSWERED_ONLY
                                        } else {
                                            selectedPool = previousPoolBeforeUnanswered
                                        }
                                    },
                                )
                                .heightIn(min = 48.dp)
                                .padding(vertical = 4.dp)
                                .testTag("only_unanswered_checkbox"),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = onlyUnansweredChecked,
                                onCheckedChange = null,
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.config_only_unanswered_label),
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                Text(
                                    text = "Excluye todas las ya contestadas (tanto OK como KO) y las marcadas manualmente.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }

                        if (onlyUnansweredChecked && previousPoolBeforeUnanswered == PoolType.FAILED_ONLY) {
                            Text(
                                text = "Nota: las preguntas falladas (KO) ya cuentan como contestadas y quedan excluidas.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.tertiary,
                            )
                        }

                        if (selectedPool == PoolType.FAILED_ONLY && failedPoolCount == 0) {
                            Text(
                                text = "Todavía no tienes preguntas falladas ni marcadas manualmente para repaso.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        if (selectedPool == PoolType.UNANSWERED_ONLY && unansweredCount == 0) {
                            Text(
                                text = "Ya has contestado todas las preguntas válidas del banco (OK o KO).",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }

                // 1b. Topic Filter (only when the exam has more than 1 topic)
                if (canFilterTopics) {
                    item {
                        ConfigSectionCard(title = "Topics") {
                            Text(
                                text = if (activeSelectedTopics.isEmpty()) {
                                    "Todos los topics seleccionados. Puedes elegir uno o varios y combinarlo con las preguntas más recientes."
                                } else {
                                    "${activeSelectedTopics.size} topic(s) seleccionado(s). Puedes combinarlo con las preguntas más recientes."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                FilterChip(
                                    selected = activeSelectedTopics.isEmpty(),
                                    onClick = { selectedTopics = emptySet() },
                                    label = { Text("Todos (${poolQuestions.size})") },
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("topic_chip_all"),
                                )
                                availableTopics.forEach { topic ->
                                    val isSelected = topic in activeSelectedTopics
                                    val count = topicCounts[topic] ?: 0
                                    FilterChip(
                                        selected = isSelected,
                                        onClick = {
                                            selectedTopics = if (isSelected) {
                                                selectedTopics - topic
                                            } else {
                                                selectedTopics + topic
                                            }
                                        },
                                        label = { Text("Topic $topic ($count)") },
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .testTag("topic_chip_$topic"),
                                    )
                                }
                            }
                            if (availablePoolCount == 0 && activeSelectedTopics.isNotEmpty()) {
                                Text(
                                    text = "No hay preguntas que coincidan con los topics y el origen seleccionados.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                    }
                }

                // 2. Selection Strategy & Count
                item {
                    ConfigSectionCard(title = "2. Selección y cantidad") {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Priorizar preguntas más recientes",
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                Text(
                                    text = "Ordena de forma inversa: a menor nº de pregunta, más antigua es.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Spacer(Modifier.width(12.dp))
                            Switch(
                                checked = recentFirst,
                                onCheckedChange = { recentFirst = it },
                                modifier = Modifier.testTag("recent_first_switch"),
                            )
                        }

                        if (isAceExam) {
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.55f),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.35f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("ace_order_notice_config"),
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
                                    )
                                    Text(
                                        text = "Nota: el examen de ACE aún no se ha actualizado dejando el orden correcto de las preguntas.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                                    )
                                }
                            }
                        }

                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                        )

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            FilterChip(
                                selected = selectedStrategy == SelectionType.RANDOM,
                                onClick = { selectedStrategy = SelectionType.RANDOM },
                                label = { Text("Por cantidad") },
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("strategy_random_chip"),
                            )
                            FilterChip(
                                selected = selectedStrategy == SelectionType.ALL_QUESTIONS,
                                onClick = { selectedStrategy = SelectionType.ALL_QUESTIONS },
                                label = { Text("Todas las preguntas") },
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("strategy_all_chip"),
                            )
                        }

                        if (selectedStrategy == SelectionType.RANDOM) {
                            Text(
                                text = "Número de preguntas:",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                listOf(10, 25, 50).forEach { count ->
                                    FilterChip(
                                        selected = !useCustomCount && presetCount == count,
                                        onClick = {
                                            useCustomCount = false
                                            presetCount = count
                                        },
                                        label = { Text("$count") },
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .testTag("count_chip_$count"),
                                    )
                                }
                                FilterChip(
                                    selected = useCustomCount,
                                    onClick = { useCustomCount = true },
                                    label = { Text("Personalizada") },
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("count_chip_custom"),
                                )
                            }

                            if (useCustomCount) {
                                OutlinedTextField(
                                    value = customCountText,
                                    onValueChange = { raw ->
                                        val digits = raw.filter { it.isDigit() }.take(3)
                                        customCountText = digits
                                    },
                                    label = {
                                        Text(
                                            if (availablePoolCount > 0) {
                                                "Cantidad personalizada (1–$availablePoolCount)"
                                            } else {
                                                "Cantidad personalizada"
                                            }
                                        )
                                    },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    singleLine = true,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("custom_count_input"),
                                )
                            }

                            val randomHelperText = when {
                                recentFirst && randomizeSelection && effectiveCount > 0 ->
                                    "Mezcla las $recentWindowSize más recientes (ventana 2×) y saca $effectiveCount al azar."
                                recentFirst && randomizeSelection ->
                                    "Mezcla el doble de las preguntas pedidas más recientes (ventana 2×)."
                                recentFirst && effectiveCount > 0 ->
                                    "Saca exactamente las $effectiveCount más recientes en orden de mayor a menor nº."
                                recentFirst ->
                                    "Saca exactamente las X preguntas más recientes en orden descendente."
                                randomizeSelection && effectiveCount > 0 ->
                                    "Selecciona $effectiveCount preguntas al azar."
                                randomizeSelection ->
                                    "Selecciona las preguntas al azar."
                                effectiveCount > 0 ->
                                    "Saca las primeras $effectiveCount en orden numérico ascendente."
                                else ->
                                    "Saca las primeras X en orden numérico ascendente."
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = if (recentFirst) "Orden aleatorio (ventana 2×)" else "Orden aleatorio",
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                    Text(
                                        text = randomHelperText,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Spacer(Modifier.width(12.dp))
                                Switch(
                                    checked = randomizeSelection,
                                    onCheckedChange = { randomizeSelection = it },
                                    modifier = Modifier.testTag("randomize_selection_switch"),
                                )
                            }

                            if (availablePoolCount in 1 until requestedRandomCount) {
                                Text(
                                    text = "Solo hay $availablePoolCount preguntas en este origen; se incluirán todas ellas.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.tertiary,
                                )
                            }
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Barajar orden completo",
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                    Text(
                                        text = when {
                                            shuffleAllQuestions -> "Baraja todas las preguntas seleccionadas."
                                            recentFirst -> "Desactivado ordena de más reciente a más antigua (mayor a menor nº)."
                                            else -> "Desactivado mantiene el orden numérico del examen."
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Switch(
                                    checked = shuffleAllQuestions,
                                    onCheckedChange = { shuffleAllQuestions = it },
                                    modifier = Modifier.testTag("shuffle_all_switch"),
                                )
                            }
                        }
                    }
                }

                // 3. Correction Mode
                item {
                    ConfigSectionCard(title = "3. Modalidad de corrección") {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            TestMode.entries.forEach { mode ->
                                val isSelected = selectedMode == mode
                                Surface(
                                    onClick = { selectedMode = mode },
                                    shape = MaterialTheme.shapes.medium,
                                    color = if (isSelected) {
                                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
                                    } else {
                                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                                    },
                                    border = BorderStroke(
                                        width = if (isSelected) 1.5.dp else 1.dp,
                                        color = if (isSelected) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.outlineVariant
                                        },
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("mode_option_${mode.name.lowercase()}"),
                                ) {
                                    Column(
                                        modifier = Modifier.padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Text(
                                            text = mode.labelEs,
                                            style = MaterialTheme.typography.titleSmall,
                                            color = if (isSelected) {
                                                MaterialTheme.colorScheme.onPrimaryContainer
                                            } else {
                                                MaterialTheme.colorScheme.onSurface
                                            },
                                        )
                                        Text(
                                            text = mode.descriptionEs,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // 4. Excluded note
                if (excludedCount > 0 || hasSpanishTranslation) {
                    item {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Info,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            val langText = if (hasSpanishTranslation) {
                                "Idioma principal: inglés (puedes cambiar a castellano en cualquier pregunta sin salir del test)."
                            } else {
                                "Idioma del banco: inglés."
                            }
                            val exclText = if (excludedCount > 0) {
                                " $excludedCount preguntas empatadas o sin votos excluidas."
                            } else {
                                ""
                            }
                            Text(
                                text = "$langText$exclText",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                if (!configError.isNullOrBlank()) {
                    item {
                        Text(
                            text = configError,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ConfigSectionCard(
    title: String,
    content: @Composable () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
            )
            content()
        }
    }
}
