package com.cyclealarm.app.ui.import

import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.res.pluralStringResource
import android.app.TimePickerDialog
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cyclealarm.app.ui.weekdayRes
import com.cyclealarm.app.R
import com.cyclealarm.app.core.DisplayPrefs
import com.cyclealarm.app.ui.components.CycleSwitch
import com.cyclealarm.app.importer.DetectedLayout
import com.cyclealarm.app.importer.ImportOptions
import com.cyclealarm.app.importer.ImportWarning
import com.cyclealarm.app.importer.ImportedEntry
import com.cyclealarm.app.importer.SectionTimeTable
import com.cyclealarm.app.data.ImportWeeklyPolicy
import com.cyclealarm.app.ui.import.components.PreviewTable
import com.cyclealarm.app.ui.theme.timePickerContext
import com.cyclealarm.app.viewmodel.ImportUiState
import com.cyclealarm.app.viewmodel.ImportViewModel
import java.time.LocalTime

private val MIME_TYPES = arrayOf(
    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
    "text/csv",
    "text/comma-separated-values",
    "text/plain",
    "application/vnd.ms-excel"
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImportScreen(
    viewModel: ImportViewModel = viewModel(),
    onClose: () -> Unit
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val alarmCount by viewModel.alarmCount.collectAsStateWithLifecycle()
    val undoAvailable by viewModel.undoAvailable.collectAsStateWithLifecycle()
    val undoConfirm by viewModel.undoConfirm.collectAsStateWithLifecycle()

    undoConfirm?.let { preview ->
        AlertDialog(
            onDismissRequest = { viewModel.cancelUndo() },
            title = { Text(stringResource(R.string.import_undo_confirm_title)) },
            text = {
                Text(
                    pluralStringResource(R.plurals.import_undo_new_alarms, preview.extraAlarms, preview.extraAlarms) +
                        (if (preview.extraDateAlarms > 0) pluralStringResource(R.plurals.import_undo_new_date_alarms, preview.extraDateAlarms, preview.extraDateAlarms) else "") +
                        (if (preview.extraTypes > 0) pluralStringResource(R.plurals.import_undo_new_types, preview.extraTypes, preview.extraTypes) else "") +
                        (if (preview.extraPlans > 0) pluralStringResource(R.plurals.import_undo_new_plans, preview.extraPlans, preview.extraPlans) else "") +
                        stringResource(R.string.import_undo_continue)
                )
            },
            confirmButton = {
                TextButton(onClick = { viewModel.confirmUndo() }) { Text(stringResource(R.string.import_undo_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.cancelUndo() }) { Text(stringResource(R.string.action_cancel)) }
            }
        )
    }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { viewModel.onFileSelected(it) }
    }
    BackHandler { viewModel.closeImport(onClose) }

    var showOptions by rememberSaveable { mutableStateOf(false) }
    var showManual by rememberSaveable { mutableStateOf(false) }
    var showOverwrite by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(state is ImportUiState.Preview) {
        if (state is ImportUiState.Preview) viewModel.refreshAlarmCount()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.import_title)) },
                navigationIcon = {
                    IconButton(onClick = { viewModel.closeImport(onClose) }) {
                        Icon(Icons.Default.Close, contentDescription = stringResource(R.string.action_close))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    titleContentColor = MaterialTheme.colorScheme.onBackground,
                    navigationIconContentColor = MaterialTheme.colorScheme.onBackground
                )
            )
        }
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when (val current = state) {
                ImportUiState.Idle -> IdleContent(
                    onPick = { launcher.launch(MIME_TYPES) },
                    undoAvailable = undoAvailable,
                    onUndo = viewModel::undo
                )

                ImportUiState.Reading -> LoadingContent(stringResource(R.string.import_reading))
                ImportUiState.Parsing -> LoadingContent(stringResource(R.string.import_parsing))
                ImportUiState.Writing -> LoadingContent(stringResource(R.string.import_writing))

                is ImportUiState.SheetPick -> SheetPickContent(
                    names = current.sheetNames,
                    onPick = viewModel::selectSheet
                )

                is ImportUiState.Preview -> PreviewContent(
                    state = current,
                    onToggle = viewModel::toggleSelected,
                    onToggleAll = viewModel::setAllSelected,
                    onEdit = viewModel::updateEntry,
                    onDelete = viewModel::deleteEntry,
                    onOptions = { showOptions = true },
                    onManual = { showManual = true },
                    onConfirm = {
                        if (current.options.overwrite) showOverwrite = true else viewModel.write(weeklyConfirmed = true)
                    },
                    onCancelWeekly = viewModel::reset
                )

                is ImportUiState.Done -> DoneContent(
                    state = current,
                    undoAvailable = undoAvailable,
                    onUndo = viewModel::undo,
                    onClose = { viewModel.closeImport(onClose) }
                )

                is ImportUiState.Error -> ErrorContent(
                    message = current.message,
                    onRetry = viewModel::reset,
                    onClose = { viewModel.closeImport(onClose) }
                )
            }
        }
    }

    if (showOptions) {
        (state as? ImportUiState.Preview)?.let { preview ->
            OptionsDialog(
                options = preview.options,
                onDismiss = { showOptions = false },
                onApply = { lead, fallback, overwrite, sections ->
                    viewModel.updateOptions(lead, fallback, overwrite, sections)
                    showOptions = false
                }
            )
        }
    }

    if (showManual) {
        ManualMappingDialog(
            onDismiss = { showManual = false },
            onApply = { layout ->
                viewModel.applyManualLayout(layout)
                showManual = false
            }
        )
    }

    if (showOverwrite) {
        AlertDialog(
            onDismissRequest = { showOverwrite = false },
            title = { Text(stringResource(R.string.import_overwrite_title)) },
            text = { Text(pluralStringResource(R.plurals.import_overwrite_text, alarmCount, alarmCount)) },
            confirmButton = {
                TextButton(onClick = {
                    showOverwrite = false
                    // 用户已经明确确认覆盖 → 等同于确认「切每周」，否则周课表条目会被静默跳过
                    viewModel.write(weeklyConfirmed = true)
                }) { Text(stringResource(R.string.import_overwrite_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { showOverwrite = false }) { Text(stringResource(R.string.action_cancel)) }
            }
        )
    }
}

// ---------------------------------------------------------------------
// 各状态内容
// ---------------------------------------------------------------------

@Composable
private fun IdleContent(
    onPick: () -> Unit,
    undoAvailable: Boolean,
    onUndo: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp)
            .widthIn(max = 640.dp)
            .wrapContentWidth(Alignment.CenterHorizontally),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(stringResource(R.string.import_pick_title), style = MaterialTheme.typography.titleMedium)
        Text(
            stringResource(R.string.import_pick_desc),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Button(onClick = onPick, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.import_pick_button))
        }
        OutlinedButton(onClick = {}, enabled = false, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.import_no_ocr))
        }
        if (undoAvailable) {
            OutlinedButton(onClick = onUndo, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.import_undo_last))
            }
        }
        Text(
            stringResource(R.string.import_empty_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun LoadingContent(message: String) {
    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        CircularProgressIndicator()
        Text(message, modifier = Modifier.padding(top = 16.dp))
    }
}

@Composable
private fun SheetPickContent(names: List<String>, onPick: (String) -> Unit) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item { Text(stringResource(R.string.import_pick_sheet), style = MaterialTheme.typography.titleMedium) }
        items(names) { name ->
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onPick(name) }
                    .semantics { role = Role.Button }
            ) {
                Text(name, modifier = Modifier.padding(16.dp))
            }
        }
    }
}

@Composable
private fun PreviewContent(
    state: ImportUiState.Preview,
    onToggle: (Int) -> Unit,
    onToggleAll: (Boolean) -> Unit,
    onEdit: (Int, ImportedEntry) -> Unit,
    onDelete: (Int) -> Unit,
    onOptions: () -> Unit,
    onManual: () -> Unit,
    onConfirm: () -> Unit,
    onCancelWeekly: () -> Unit
) {
    val needsConfirm = state.warnings.size
    val selectedEntries = state.entries.filterIndexed { index, _ -> index in state.selected }
    val requiresWeeklySwitch = ImportWeeklyPolicy.requiresWeeklySwitch(selectedEntries)
    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Text(
            pluralStringResource(
                R.plurals.import_recognized,
                state.entries.size,
                state.entries.size,
                state.selected.size
            ) +
                if (needsConfirm > 0) pluralStringResource(R.plurals.import_needs_confirm, needsConfirm, needsConfirm) else "",
            style = MaterialTheme.typography.titleMedium
        )
        Text(
            stringResource(R.string.import_sheet, state.sheetName),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (requiresWeeklySwitch) {
            Card(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        stringResource(R.string.import_weekly_desc),
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = onCancelWeekly) { Text(stringResource(R.string.action_cancel)) }
                        TextButton(onClick = onConfirm) { Text(stringResource(R.string.import_weekly_confirm)) }
                    }
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            TextButton(onClick = { onToggleAll(true) }) { Text(stringResource(R.string.import_select_all)) }
            TextButton(onClick = { onToggleAll(false) }) { Text(stringResource(R.string.import_select_none)) }
            if (state.needsManualMapping) {
                TextButton(onClick = onManual) { Text(stringResource(R.string.import_manual_structure)) }
            }
        }

        if (state.entries.isEmpty()) {
            Card(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.import_nothing), style = MaterialTheme.typography.titleSmall)
                    Text(
                        stringResource(R.string.import_nothing_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedButton(onClick = onManual, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.import_manual_title))
                    }
                }
            }
        } else {
            Box(modifier = Modifier.weight(1f)) {
                PreviewTable(
                    entries = state.entries,
                    selected = state.selected,
                    onToggle = onToggle,
                    onEdit = onEdit,
                    onDelete = onDelete
                )
            }
        }

        WarningsCard(state.warnings)

        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(onClick = onOptions, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.import_options))
            }
            Button(
                onClick = onConfirm,
                enabled = state.selected.isNotEmpty(),
                modifier = Modifier.weight(1f)
            ) {
                Text(
                    if (requiresWeeklySwitch) {
                        stringResource(R.string.import_confirm_weekly, state.selected.size)
                    } else {
                        stringResource(R.string.import_confirm, state.selected.size)
                    }
                )
            }
        }
    }
}

@Composable
private fun WarningsCard(warnings: List<ImportWarning>) {
    if (warnings.isEmpty()) return
    Card(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(pluralStringResource(R.plurals.import_warnings, warnings.size, warnings.size), style = MaterialTheme.typography.titleSmall)
            warnings.take(6).forEach { warning ->
                Text(
                    "· ${warning.message}" + if (warning.sourceRef.isNotBlank()) "（${warning.sourceRef}）" else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (warnings.size > 6) {
                Text(
                    pluralStringResource(R.plurals.import_warnings_more, warnings.size - 6, warnings.size - 6),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun DoneContent(
    state: ImportUiState.Done,
    undoAvailable: Boolean,
    onUndo: () -> Unit,
    onClose: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(pluralStringResource(
            R.plurals.import_done_total,
            state.cycleCount + state.dateCount,
            state.cycleCount + state.dateCount
        ), style = MaterialTheme.typography.titleMedium)
        if (state.rescheduleFailed) {
            Text(
                stringResource(R.string.import_reschedule_failed),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )
        }
        Text(
            pluralStringResource(
                R.plurals.import_done_detail,
                state.cycleCount,
                state.cycleCount,
                state.dateCount
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (state.switchedToWeekly) {
            Text(
                stringResource(R.string.import_done_weekly),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary
            )
        }
        if (state.skippedWeeklyCount > 0) {
            // 之前这里静默丢弃周课表条目，用户只看到「已导入 0 条」
            Text(
                pluralStringResource(
                    R.plurals.import_done_skipped,
                    state.skippedWeeklyCount,
                    state.skippedWeeklyCount
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )
        }
        if (undoAvailable) {
            OutlinedButton(onClick = onUndo, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.import_undo_this))
            }
        }
        Button(onClick = onClose, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.action_done))
        }
    }
}

@Composable
private fun ErrorContent(message: String, onRetry: () -> Unit, onClose: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(stringResource(R.string.import_failed), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.error)
        Text(message, style = MaterialTheme.typography.bodyMedium)
        Button(onClick = onRetry, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.import_retry)) }
        OutlinedButton(onClick = onClose, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.import_back)) }
    }
}

// ---------------------------------------------------------------------
// 选项对话框
// ---------------------------------------------------------------------

@Composable
private fun OptionsDialog(
    options: ImportOptions,
    onDismiss: () -> Unit,
    onApply: (lead: Int, fallback: LocalTime, overwrite: Boolean, sections: Map<Int, LocalTime>) -> Unit
) {
    val stateOnText = stringResource(R.string.state_on)
    val stateOffText = stringResource(R.string.state_off)
    val context = LocalContext.current
    var lead by rememberSaveable { mutableStateOf(options.leadMinutes) }
    var fallbackHour by rememberSaveable { mutableStateOf(options.fallbackTime.hour) }
    var fallbackMinute by rememberSaveable { mutableStateOf(options.fallbackTime.minute) }
    val fallback = LocalTime.of(fallbackHour, fallbackMinute)
    var overwrite by rememberSaveable { mutableStateOf(options.overwrite) }
    var sectionsEncoded by rememberSaveable {
        mutableStateOf(SectionTimeTable.encode(options.sectionTimes))
    }
    val sections = remember(sectionsEncoded) { SectionTimeTable.decode(sectionsEncoded) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.import_options_title)) },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(stringResource(R.string.import_lead, lead), style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { lead = (lead - 5).coerceAtLeast(0) }) { Text("-5") }
                    OutlinedButton(onClick = { lead = (lead + 5).coerceAtMost(60) }) { Text("+5") }
                }
                Text(
                    stringResource(R.string.import_lead_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedButton(
                    onClick = {
                        TimePickerDialog(
                            timePickerContext(context),
                            { _, h, m ->
                                fallbackHour = h
                                fallbackMinute = m
                            },
                            fallback.hour,
                            fallback.minute,
                            DisplayPrefs.is24Hour(context)
                        ).show()
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        stringResource(R.string.import_default_time, DisplayPrefs.formatTime(context, fallback.hour, fallback.minute))
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val stateText = if (overwrite) {
                        stringResource(R.string.state_on)
                    } else {
                        stringResource(R.string.state_off)
                    }
                    Text(
                        stringResource(R.string.import_overwrite_toggle),
                        modifier = Modifier
                            .weight(1f)
                            .semantics {
                                stateDescription = stateText
                            }
                    )
                    CycleSwitch(
                        checked = overwrite,
                        onCheckedChange = { overwrite = it },
                        modifier = Modifier.semantics {
                            stateDescription = if (overwrite) stateOnText else stateOffText
                        }
                    )
                }
                HorizontalDivider()
                Text(stringResource(R.string.import_sections), style = MaterialTheme.typography.titleSmall)
                (1..8).forEach { section ->
                    val time = sections[section] ?: SectionTimeTable.default()[section] ?: LocalTime.of(8, 0)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.import_section_n, section), modifier = Modifier.weight(1f))
                        OutlinedButton(
                            onClick = {
                                TimePickerDialog(
                                    timePickerContext(context),
                                    { _, h, m ->
                                        sectionsEncoded = SectionTimeTable.encode(
                                            sections + (section to LocalTime.of(h, m))
                                        )
                                    },
                                    time.hour,
                                    time.minute,
                                    DisplayPrefs.is24Hour(context)
                                ).show()
                            }
                        ) {
                            Text(DisplayPrefs.formatTime(context, time.hour, time.minute))
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onApply(lead, fallback, overwrite, sections) }) { Text(stringResource(R.string.action_apply)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } }
    )
}

// ---------------------------------------------------------------------
// 手动指定结构
// ---------------------------------------------------------------------

@Composable
private fun ManualMappingDialog(
    onDismiss: () -> Unit,
    onApply: (DetectedLayout) -> Unit
) {
    var dated by rememberSaveable { mutableStateOf(false) }
    var headerRow by rememberSaveable { mutableStateOf(0) }
    var dateColumn by rememberSaveable { mutableStateOf(1) }
    var timeColumn by rememberSaveable { mutableStateOf<Int?>(2) }
    var weekColumnsEncoded by rememberSaveable {
        mutableStateOf(encodeWeekColumns(DEFAULT_WEEK_COLUMNS))
    }
    val weekColumns = remember(weekColumnsEncoded) { decodeWeekColumns(weekColumnsEncoded) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.import_manual_title)) },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { dated = false }) { Text(stringResource(R.string.import_by_weekday)) }
                    OutlinedButton(onClick = { dated = true }) { Text(stringResource(R.string.import_by_date)) }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.import_header_row, headerRow + 1), modifier = Modifier.weight(1f))
                    TextButton(onClick = { headerRow = (headerRow - 1).coerceAtLeast(0) }) { Text("-") }
                    TextButton(onClick = { headerRow += 1 }) { Text("+") }
                }
                if (dated) {
                    ColumnPicker(
                        label = stringResource(R.string.import_date_col),
                        selected = dateColumn,
                        onSelect = { dateColumn = it }
                    )
                    ColumnPicker(
                        label = stringResource(R.string.import_time_col),
                        selected = timeColumn,
                        allowNone = true,
                        onSelect = { timeColumn = it.takeIf { index -> index >= 0 } }
                    )
                } else {
                    (1..7).forEach { weekday ->
                        ColumnPicker(
                            label = weekdayName(weekday),
                            selected = weekColumns[weekday] ?: (weekday - 1),
                            onSelect = {
                                weekColumnsEncoded = encodeWeekColumns(weekColumns + (weekday to it))
                            }
                        )
                    }
                    ColumnPicker(
                        label = stringResource(R.string.import_time_section_col),
                        selected = timeColumn,
                        allowNone = true,
                        onSelect = { timeColumn = it.takeIf { index -> index >= 0 } }
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val dataStart = headerRow + 1
                val layout = if (dated) {
                    DetectedLayout.Dated(
                        headerRow = headerRow,
                        dateColumn = dateColumn,
                        weekdayColumn = null,
                        timeColumn = timeColumn,
                        titleColumns = (0..20).filter { it != dateColumn && it != timeColumn },
                        dataStartRow = dataStart
                    )
                } else {
                    DetectedLayout.WeeklyGrid(
                        headerRow = headerRow,
                        dayColumns = weekColumns,
                        timeColumn = timeColumn,
                        titleColumns = (0..20).filter { it !in weekColumns.values && it != timeColumn },
                        dataStartRow = dataStart
                    )
                }
                onApply(layout)
            }) { Text(stringResource(R.string.action_apply)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } }
    )
}

@Composable
private fun ColumnPicker(
    label: String,
    selected: Int?,
    allowNone: Boolean = false,
    onSelect: (Int) -> Unit
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.weight(1f))
        OutlinedButton(onClick = { expanded = true }) {
            Text(selected?.let { columnName(it) } ?: stringResource(R.string.import_none))
        }
    }
    if (expanded) {
        AlertDialog(
            onDismissRequest = { expanded = false },
            title = { Text(stringResource(R.string.import_pick_column, label)) },
            text = {
                Column(
                    modifier = Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())
                ) {
                    if (allowNone) {
                        Text(
                            stringResource(R.string.import_none),
                            modifier = Modifier.fillMaxWidth().clickable {
                                onSelect(-1)
                                expanded = false
                            }.semantics { role = Role.Button }.padding(12.dp)
                        )
                    }
                    (0..20).forEach { index ->
                        Text(
                            columnName(index),
                            modifier = Modifier.fillMaxWidth().clickable {
                                onSelect(index)
                                expanded = false
                            }.semantics { role = Role.Button }.padding(12.dp)
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { expanded = false }) { Text(stringResource(R.string.action_close)) }
            }
        )
    }
}

private fun columnName(index: Int): String = ('A' + index.coerceIn(0, 25)).toString()

@Composable
private fun weekdayName(weekday: Int): String =
    stringResource(weekdayRes(weekday))

private val DEFAULT_WEEK_COLUMNS = mapOf(1 to 1, 2 to 2, 3 to 3, 4 to 4, 5 to 5, 6 to 6, 7 to 7)

private fun encodeWeekColumns(columns: Map<Int, Int>): String =
    columns.toSortedMap().entries.joinToString(";") { "${it.key}=${it.value}" }

private fun decodeWeekColumns(raw: String): Map<Int, Int> =
    raw.split(';').mapNotNull { part ->
        val weekday = part.substringBefore('=', "").toIntOrNull()
        val column = part.substringAfter('=', "").toIntOrNull()
        if (weekday != null && column != null) weekday to column else null
    }.toMap().ifEmpty { DEFAULT_WEEK_COLUMNS }

