package com.cloudnest.app.ui

import androidx.compose.ui.res.pluralStringResource
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.cloudnest.app.R
import com.cloudnest.app.data.BatchRenamePreview
import com.cloudnest.app.data.DriveFile
import com.cloudnest.app.data.RenameIssue
import com.cloudnest.app.data.RenamePreviewEntry
import com.cloudnest.app.data.RenameRule
import com.cloudnest.app.data.parentPath
import com.cloudnest.app.data.previewBatchRename
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private enum class RenameRuleKind(@get:StringRes val label: Int, val create: () -> RenameRule) {
    Replace(R.string.batch_rename_replace, { RenameRule.Replace() }),
    Regex(R.string.batch_rename_regex, { RenameRule.Replace(regex = true) }),
    Prefix(R.string.batch_rename_prefix, { RenameRule.Affix(before = true) }),
    Suffix(R.string.batch_rename_suffix, { RenameRule.Affix(before = false) }),
    Numbering(R.string.batch_rename_numbering, { RenameRule.Numbering() }),
    Cleanup(R.string.batch_rename_cleanup, { RenameRule.Cleanup() }),
    Episode(R.string.batch_rename_episode, { RenameRule.Episode() }),
}

private data class RenameRuleItem(val id: Int, val kind: RenameRuleKind, val rule: RenameRule = kind.create())

@Composable
internal fun BatchRenameSheet(files: List<DriveFile>, knownFiles: List<DriveFile>, close: () -> Unit,
    rename: (List<Pair<DriveFile, String>>) -> Unit) {
    var rules by remember(files) { mutableStateOf(listOf(RenameRuleItem(0, RenameRuleKind.Replace))) }
    var nextId by remember(files) { mutableIntStateOf(1) }
    var tab by remember(files) { mutableIntStateOf(0) }
    val ruleScroll = rememberLazyListState()
    val previewScroll = rememberLazyListState()
    var scrollToRule by remember { mutableIntStateOf(-1) }
    LaunchedEffect(scrollToRule) {
        if (scrollToRule >= 0) {
            val index = rules.indexOfFirst { it.id == scrollToRule }
            if (index >= 0) ruleScroll.animateScrollToItem(index)
            scrollToRule = -1
        }
    }
    val preview = key(files, rules, knownFiles) {
        val currentRules = rules
        val result by produceState<BatchRenamePreview?>(null) {
            value = withContext(Dispatchers.Default) { previewBatchRename(files, currentRules.map { it.rule }, knownFiles) }
        }
        result
    }
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val multipleParents = remember(files) { files.map { parentPath(it.path) }.distinct().size > 1 }
    val summary = when {
        preview == null -> stringResource(R.string.batch_rename_updating)
        preview.selectionError != null -> stringResource(preview.selectionError.message)
        preview.ruleError != null -> stringResource(R.string.batch_rename_review_rule, preview.ruleError.index + 1)
        preview.entries.any(RenamePreviewEntry::blocked) -> stringResource(R.string.batch_rename_review_preview)
        preview.changes.isEmpty() -> stringResource(R.string.batch_rename_no_changes)
        else -> pluralStringResource(R.plurals.batch_rename_change_count, files.size, preview.changes.size, files.size)
    }
    fun move(index: Int, to: Int) {
        rules = rules.toMutableList().apply { add(to, removeAt(index)) }
    }

    CloudSheet(close, scroll = false, header = { dismiss ->
        SheetHeading(stringResource(R.string.batch_rename), dismiss)
        PillTabs(listOf(stringResource(R.string.batch_rename_rules), stringResource(R.string.batch_rename_preview)), tab,
            onSelect = {
                focus.clearFocus()
                keyboard?.hide()
                tab = it
            }, compact = true)
    }, footer = { _ ->
        HorizontalDivider()
        Text(summary, Modifier.padding(top = 8.dp, bottom = 6.dp), style = MaterialTheme.typography.bodySmall,
            color = if (preview?.selectionError != null || preview?.entries?.any(RenamePreviewEntry::blocked) == true)
                MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
        CloudButton(stringResource(R.string.rename), {
            if (preview?.canRename == true) {
                focus.clearFocus()
                keyboard?.hide()
                rename(preview.changes)
            }
        }, Modifier.fillMaxWidth(), enabled = preview?.canRename == true)
    }) { _ ->
        if (tab == 0) LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth(), state = ruleScroll) {
            itemsIndexed(rules, key = { _, item -> item.id }) { index, item ->
                Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        val label = stringResource(item.kind.label)
                        RuleTypeMenu(
                            label = stringResource(R.string.batch_rename_rule_label, index + 1, label),
                            current = item.kind, modifier = Modifier.weight(1f),
                        ) { kind -> rules = rules.map { if (it.id == item.id) RenameRuleItem(item.id, kind) else it } }
                        if (rules.size > 1) RuleActions(label, index, rules.lastIndex, ::move) {
                            rules = rules.filterNot { it.id == item.id }
                        }
                    }
                    key(item.kind) {
                        RuleFields(item.rule) { rule ->
                            rules = rules.map { if (it.id == item.id) it.copy(rule = rule) else it }
                        }
                    }
                    preview?.ruleError?.takeIf { it.index == index }?.let { RenameIssueText(it.issue) }
                }
                HorizontalDivider()
            }
            item {
                RuleTypeMenu(stringResource(R.string.batch_rename_add_rule), modifier = Modifier.padding(vertical = 4.dp)) { kind ->
                    val item = RenameRuleItem(nextId++, kind)
                    rules = rules + item
                    scrollToRule = item.id
                }
            }
        } else LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth(), state = previewScroll) {
            if (preview?.ruleError != null) item {
                Box(Modifier.padding(vertical = 16.dp)) { RenameIssueText(preview.ruleError.issue) }
            }
            items(preview?.entries.orEmpty(), key = { it.file.path }) { entry ->
                RenamePreviewRow(entry, multipleParents)
                HorizontalDivider()
            }
        }
    }
}

@Composable
private fun RuleTypeMenu(label: String, modifier: Modifier = Modifier, current: RenameRuleKind? = null,
    onSelect: (RenameRuleKind) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier) {
        if (current == null) {
            TextButton(onClick = { expanded = true }, Modifier.heightIn(min = CloudSpacing.touch)) {
                Icon(Icons.Outlined.Add, null, Modifier.size(18.dp))
                Text(label, Modifier.padding(start = 4.dp))
            }
        } else {
            OutlinedButton(onClick = { expanded = true }, Modifier.fillMaxWidth().heightIn(min = CloudSpacing.touch),
                shape = MaterialTheme.shapes.small) {
                Text(label, Modifier.weight(1f))
                Icon(Icons.Outlined.ArrowDropDown, null)
            }
        }
        CloudMenu(expanded, { expanded = false }) {
            RenameRuleKind.entries.forEach { kind ->
                DropdownMenuItem(text = { Text(stringResource(kind.label)) }, onClick = {
                    expanded = false
                    if (kind != current) onSelect(kind)
                }, enabled = kind != current)
            }
        }
    }
}

@Composable
private fun RuleActions(label: String, index: Int, last: Int, move: (Int, Int) -> Unit, remove: () -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }, Modifier.size(CloudSpacing.touch)) {
            Icon(Icons.Outlined.MoreVert, stringResource(R.string.batch_rename_rule_actions, index + 1, label))
        }
        CloudMenu(expanded, { expanded = false }) {
            DropdownMenuItem({ Text(stringResource(R.string.batch_rename_move_up)) }, {
                expanded = false
                move(index, index - 1)
            }, enabled = index > 0)
            DropdownMenuItem({ Text(stringResource(R.string.batch_rename_move_down)) }, {
                expanded = false
                move(index, index + 1)
            }, enabled = index < last)
            DropdownMenuItem({ Text(stringResource(R.string.remove)) }, {
                expanded = false
                remove()
            })
        }
    }
}

@Composable
private fun RuleFields(rule: RenameRule, update: (RenameRule) -> Unit) {
    when (rule) {
        is RenameRule.Replace -> {
            RenameField(if (rule.regex) R.string.batch_rename_pattern else R.string.batch_rename_search,
                rule.search, { update(rule.copy(search = it)) })
            RenameField(R.string.batch_rename_replacement, rule.replacement, { update(rule.copy(replacement = it)) },
                help = if (rule.regex) R.string.batch_rename_regex_help else null)
            RenameToggle(R.string.batch_rename_match_case, rule.matchCase) { update(rule.copy(matchCase = it)) }
            RenameToggle(R.string.batch_rename_all_matches, rule.all) { update(rule.copy(all = it)) }
            if (rule.regex) RenameToggle(R.string.batch_rename_include_extension, rule.includeExtension) {
                update(rule.copy(includeExtension = it))
            }
        }
        is RenameRule.Affix -> {
            RenameField(if (rule.before) R.string.batch_rename_prefix else R.string.batch_rename_suffix,
                rule.text, { update(rule.copy(text = it)) })
            RenameField(R.string.batch_rename_separator, rule.separator, { update(rule.copy(separator = it)) })
        }
        is RenameRule.Numbering -> {
            PillTabs(listOf(stringResource(R.string.batch_rename_prefix), stringResource(R.string.batch_rename_suffix)),
                if (rule.before) 0 else 1, { update(rule.copy(before = it == 0)) }, compact = true)
            RenameField(R.string.batch_rename_start_number, rule.start, { update(rule.copy(start = it)) }, numeric = true)
            RenameField(R.string.batch_rename_digits, rule.digits, { update(rule.copy(digits = it)) }, numeric = true)
            RenameField(R.string.batch_rename_number_format, rule.format, { update(rule.copy(format = it)) },
                help = R.string.batch_rename_number_help)
            RenameField(R.string.batch_rename_separator, rule.separator, { update(rule.copy(separator = it)) })
        }
        is RenameRule.Cleanup -> {
            RenameField(R.string.batch_rename_remove_characters, rule.characters, { update(rule.copy(characters = it)) },
                help = R.string.batch_rename_cleanup_help)
            RenameToggle(R.string.batch_rename_replace_illegal, rule.replaceIllegal) { update(rule.copy(replaceIllegal = it)) }
        }
        is RenameRule.Episode -> {
            RenameField(R.string.batch_rename_episode_prefix, rule.prefix, { update(rule.copy(prefix = it)) })
            RenameField(R.string.batch_rename_episode_template, rule.template, { update(rule.copy(template = it)) },
                help = R.string.batch_rename_episode_help)
            RenameField(R.string.batch_rename_season, rule.season, { update(rule.copy(season = it)) }, numeric = true)
            RenameField(R.string.batch_rename_episode_offset, rule.offset, { update(rule.copy(offset = it)) })
            RenameField(R.string.batch_rename_digits, rule.digits, { update(rule.copy(digits = it)) }, numeric = true)
            RenameField(R.string.batch_rename_episode_before, rule.before, { update(rule.copy(before = it)) })
            RenameField(R.string.batch_rename_episode_after, rule.after, { update(rule.copy(after = it)) })
        }
    }
}

@Composable
private fun RenameField(@StringRes label: Int, value: String, change: (String) -> Unit, numeric: Boolean = false,
    @StringRes help: Int? = null) {
    OutlinedTextField(value, change, Modifier.fillMaxWidth(), label = { Text(stringResource(label)) },
        supportingText = help?.let { { Text(stringResource(it)) } }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = if (numeric) KeyboardType.Number else KeyboardType.Text),
        shape = MaterialTheme.shapes.small)
}

@Composable
private fun RenameToggle(@StringRes label: Int, checked: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = CloudSpacing.touch).toggleable(checked, role = Role.Switch, onValueChange = change),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(label), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked, onCheckedChange = null)
    }
}

@Composable
private fun RenamePreviewRow(entry: RenamePreviewEntry, showParent: Boolean) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        if (showParent) Text(parentPath(entry.file.path), style = type.labelMedium, color = colors.onSurfaceVariant)
        Text(entry.file.name, style = type.bodyMedium, color = if (entry.changed) colors.onSurfaceVariant else colors.onSurface,
            modifier = Modifier.semantics { heading() })
        if (entry.changed && entry.name.isNotEmpty()) {
            Text(entry.name, style = type.titleSmall, color = if (entry.blocked) colors.onSurface else colors.primary)
        }
        if (entry.issue != null) RenameIssueText(entry.issue, error = entry.blocked)
        else if (!entry.changed) Text(stringResource(R.string.batch_rename_unchanged),
            style = type.bodySmall, color = colors.onSurfaceVariant)
    }
}

@Composable
private fun RenameIssueText(issue: RenameIssue, error: Boolean = true) {
    Text(stringResource(issue.message), style = MaterialTheme.typography.bodySmall,
        color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
}

private val RenameIssue.message: Int get() = when (this) {
    RenameIssue.SearchRequired -> R.string.batch_rename_search_required
    RenameIssue.InvalidPattern -> R.string.batch_rename_invalid_pattern
    RenameIssue.InvalidReplacement -> R.string.batch_rename_invalid_replacement
    RenameIssue.TextRequired -> R.string.batch_rename_text_required
    RenameIssue.InvalidStart -> R.string.batch_rename_invalid_start
    RenameIssue.InvalidDigits -> R.string.batch_rename_invalid_digits
    RenameIssue.InvalidNumberFormat -> R.string.batch_rename_invalid_number_format
    RenameIssue.InvalidSeason -> R.string.batch_rename_invalid_season
    RenameIssue.InvalidOffset -> R.string.batch_rename_invalid_offset
    RenameIssue.EpisodeTemplateRequired -> R.string.batch_rename_episode_template_required
    RenameIssue.EpisodeMissing -> R.string.batch_rename_episode_missing
    RenameIssue.EpisodeOutOfRange -> R.string.batch_rename_episode_out_of_range
    RenameIssue.InvalidName -> R.string.batch_rename_invalid_name
    RenameIssue.NestedSelection -> R.string.batch_rename_nested_selection
    RenameIssue.DuplicateTarget -> R.string.batch_rename_duplicate_target
    RenameIssue.OccupiedTarget -> R.string.batch_rename_occupied_target
}
