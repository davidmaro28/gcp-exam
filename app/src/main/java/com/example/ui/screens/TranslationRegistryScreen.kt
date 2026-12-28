package com.example.ui.screens

import android.content.Intent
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
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.local.TranslationReportEntity
import com.example.model.AffectedTranslationPart
import com.example.model.TranslationReportStatus
import com.example.ui.components.ReportTranslationDialog
import com.example.ui.theme.MonoStatTextStyle

private enum class RegistryFilter(val labelEs: String) {
    ALL("Todos"),
    OPEN("Pendientes"),
    REVIEWED("Revisados"),
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TranslationRegistryScreen(
    reports: List<TranslationReportEntity>,
    onBack: () -> Unit,
    onEditReport: (String, AffectedTranslationPart, String) -> Unit,
    onMarkReviewed: (String) -> Unit,
    onDeleteReport: (String) -> Unit,
    onRequestExportJson: ((String) -> Unit) -> Unit,
) {
    val context = LocalContext.current
    var filter by remember { mutableStateOf(RegistryFilter.ALL) }
    var editingReport by remember { mutableStateOf<TranslationReportEntity?>(null) }

    val filteredReports = reports.filter { rep ->
        when (filter) {
            RegistryFilter.ALL -> true
            RegistryFilter.OPEN -> rep.status != TranslationReportStatus.REVIEWED.name
            RegistryFilter.REVIEWED -> rep.status == TranslationReportStatus.REVIEWED.name
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Errores de traducción", style = MaterialTheme.typography.titleLarge)
                        Text(
                            text = "${reports.size} registro(s) guardados",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("translations_back_button"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = "Volver",
                        )
                    }
                },
                actions = {
                    if (reports.isNotEmpty()) {
                        IconButton(
                            onClick = {
                                onRequestExportJson { json ->
                                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(Intent.EXTRA_SUBJECT, "Exam Prep - Errores de traducción")
                                        putExtra(Intent.EXTRA_TEXT, json)
                                    }
                                    context.startActivity(
                                        Intent.createChooser(shareIntent, "Exportar registro de traducciones")
                                    )
                                }
                            },
                            modifier = Modifier.testTag("export_translations_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Share,
                                contentDescription = "Exportar registro JSON",
                            )
                        }
                    }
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
            if (reports.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .widthIn(max = 520.dp)
                        .padding(28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Translate,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(52.dp),
                    )
                    Spacer(Modifier.heightIn(min = 12.dp))
                    Text(
                        text = "Sin errores de traducción registrados",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Spacer(Modifier.heightIn(min = 6.dp))
                    Text(
                        text = "Cuando encuentres una traducción confusa durante un test, toca el icono de bandera para guardarla aquí y corregirla en futuras versiones.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .widthIn(max = 680.dp),
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    item {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            RegistryFilter.entries.forEach { itemFilter ->
                                FilterChip(
                                    selected = filter == itemFilter,
                                    onClick = { filter = itemFilter },
                                    label = { Text(itemFilter.labelEs) },
                                    modifier = Modifier.heightIn(min = 48.dp),
                                )
                            }
                        }
                    }

                    items(
                        items = filteredReports,
                        key = { it.reportId },
                    ) { report ->
                        val isReviewed = report.status == TranslationReportStatus.REVIEWED.name
                        val partEnum = AffectedTranslationPart.entries.firstOrNull {
                            it.name == report.affectedPart
                        } ?: AffectedTranslationPart.BOTH

                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = MaterialTheme.shapes.medium,
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = "Pregunta #${report.questionNumber}",
                                            style = MonoStatTextStyle,
                                        )
                                        Surface(
                                            shape = RoundedCornerShape(8.dp),
                                            color = MaterialTheme.colorScheme.surfaceVariant,
                                        ) {
                                            Text(
                                                text = report.examId.ifBlank { "ace" }.uppercase(),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                            )
                                        }
                                        Surface(
                                            shape = RoundedCornerShape(8.dp),
                                            color = MaterialTheme.colorScheme.primaryContainer,
                                        ) {
                                            Text(
                                                text = partEnum.labelEs,
                                                style = MaterialTheme.typography.labelMedium,
                                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                            )
                                        }
                                    }

                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = if (isReviewed) {
                                            MaterialTheme.colorScheme.secondaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.tertiaryContainer
                                        },
                                    ) {
                                        Text(
                                            text = if (isReviewed) "Revisado" else "Pendiente",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = if (isReviewed) {
                                                MaterialTheme.colorScheme.onSecondaryContainer
                                            } else {
                                                MaterialTheme.colorScheme.onTertiaryContainer
                                            },
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                        )
                                    }
                                }

                                if (report.userNote.isNotBlank()) {
                                    Text(
                                        text = "Nota: ${report.userNote}",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                    )
                                }

                                Surface(
                                    shape = MaterialTheme.shapes.small,
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                                ) {
                                    Column(
                                        modifier = Modifier.padding(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Text(
                                            text = "EN: ${report.questionTextEn}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        if (report.optionsSnapshotEn.isNotBlank()) {
                                            Text(
                                                text = report.optionsSnapshotEn,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                        HorizontalDivider()
                                        Text(
                                            text = "ES: ${report.questionTextEs}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurface,
                                        )
                                        if (report.optionsSnapshotEs.isNotBlank()) {
                                            Text(
                                                text = report.optionsSnapshotEs,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurface,
                                            )
                                        }
                                    }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    if (!isReviewed) {
                                        OutlinedButton(
                                            onClick = { editingReport = report },
                                            modifier = Modifier.heightIn(min = 48.dp),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Outlined.Edit,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp),
                                            )
                                            Spacer(Modifier.width(4.dp))
                                            Text("Editar")
                                        }
                                        Button(
                                            onClick = { onMarkReviewed(report.reportId) },
                                            modifier = Modifier
                                                .weight(1f)
                                                .heightIn(min = 48.dp),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Outlined.CheckCircle,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp),
                                            )
                                            Spacer(Modifier.width(4.dp))
                                            Text("Marcar revisado")
                                        }
                                    } else {
                                        Spacer(Modifier.weight(1f))
                                    }

                                    IconButton(
                                        onClick = { onDeleteReport(report.reportId) },
                                        modifier = Modifier.testTag("delete_report_${report.reportId}"),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.DeleteOutline,
                                            contentDescription = "Eliminar reporte",
                                            tint = MaterialTheme.colorScheme.error,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    editingReport?.let { target ->
        val currentPart = AffectedTranslationPart.entries.firstOrNull {
            it.name == target.affectedPart
        } ?: AffectedTranslationPart.BOTH
        ReportTranslationDialog(
            questionNumber = target.questionNumber,
            questionTextEn = target.questionTextEn,
            questionTextEs = target.questionTextEs,
            initialPart = currentPart,
            initialNote = target.userNote,
            isEditing = true,
            onDismiss = { editingReport = null },
            onSubmit = { part, note ->
                onEditReport(target.reportId, part, note)
                editingReport = null
            },
        )
    }
}
