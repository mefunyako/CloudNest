package com.cloudnest.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyHorizontalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.DriveFileMove
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.ui.res.stringResource
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.cloudnest.app.R
import com.cloudnest.app.data.DriveFile

internal enum class FileCommand(val id: String, val label: Int, val icon: ImageVector, val shortLabel: Int = label) {
    NewFolder("mkdir", R.string.new_folder, Icons.Outlined.CreateNewFolder),
    Download("download", R.string.download, Icons.Outlined.FileDownload),
    DownloadLinks("downloadLinks", R.string.get_download_links, Icons.Outlined.Link, R.string.download_links_short),
    Rename("rename", R.string.rename, Icons.Outlined.Edit),
    BatchRename("batchRename", R.string.batch_rename, Icons.Outlined.Edit),
    Info("info", R.string.file_info, Icons.Outlined.Info, R.string.info),
    Copy("copy", R.string.copy_to, Icons.Outlined.ContentCopy, R.string.copy),
    Move("move", R.string.move_to, Icons.AutoMirrored.Outlined.DriveFileMove, R.string.move),
    Share("share", R.string.create_share, Icons.Outlined.Share, R.string.share),
    Delete("delete", R.string.delete, Icons.Outlined.DeleteOutline),
    CancelShare("cancelShare", R.string.cancel_share, Icons.Outlined.LinkOff),
    Restore("restore", R.string.restore, Icons.Outlined.Restore),
    DeletePermanently("deletePermanently", R.string.delete_permanently, Icons.Outlined.DeleteForever),
}

private fun fileCommands(files: List<DriveFile>) = buildList {
    add(FileCommand.Download)
    if (files.isNotEmpty() && files.none(DriveFile::directory)) add(FileCommand.DownloadLinks)
    add(if (files.size > 1) FileCommand.BatchRename else FileCommand.Rename)
    add(FileCommand.Info)
    add(FileCommand.Copy)
    add(FileCommand.Move)
    add(FileCommand.Share)
    add(FileCommand.Delete)
}

@Composable
internal fun BoxScope.SelectionTitle(visible: Boolean, count: Int, allSelected: Boolean,
    canSelectAll: Boolean, cancel: () -> Unit, toggleAll: () -> Unit,
) {
    val duration = CloudMotion.section
    AnimatedVisibility(visible, Modifier.matchParentSize(),
        enter = fadeIn(CloudMotion.tween(duration)), exit = fadeOut(CloudMotion.tween(duration)),
    ) {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainer).padding(horizontal = 10.dp)) {
            TextButton(onClick = cancel, enabled = visible, modifier = Modifier.align(Alignment.CenterStart)) { Text(stringResource(R.string.cancel)) }
            Text(stringResource(R.string.items_selected, count), Modifier.align(Alignment.Center),
                style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = toggleAll, enabled = visible && canSelectAll, modifier = Modifier.align(Alignment.CenterEnd)) {
                Text(if (allSelected) stringResource(R.string.deselect_all) else stringResource(R.string.select_all))
            }
        }
    }
}

@Composable
internal fun FileSelectionActions(files: List<DriveFile>, enabled: Boolean, onCommand: (FileCommand) -> Unit) {
    SelectionActions(fileCommands(files), enabled && files.isNotEmpty(), onCommand)
}

@Composable
internal fun SelectionActions(commands: List<FileCommand>, enabled: Boolean, onCommand: (FileCommand) -> Unit) {
    Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surface, shadowElevation = 4.dp) {
        Box(Modifier.fillMaxWidth()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
            .padding(horizontal = 12.dp, vertical = 6.dp), contentAlignment = Alignment.Center) {
            BoxWithConstraints(Modifier.widthIn(max = 480.dp).fillMaxWidth()) {
                val columns = 4
                val rows = if (commands.size > columns) 2 else 1
                val gap = 4.dp
                val cellWidth = with(LocalDensity.current) {
                    ((maxWidth.roundToPx() - gap.roundToPx() * (columns - 1)) / columns).toDp()
                }
                LazyHorizontalGrid(GridCells.Fixed(rows), Modifier.fillMaxWidth().height(54.dp * rows + gap * (rows - 1)),
                    horizontalArrangement = Arrangement.spacedBy(gap, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(gap)) {
                    items(commands, key = { it.id }) { command ->
                        FileCommandButton(command, Modifier.width(cellWidth).fillMaxHeight(), enabled) {
                            onCommand(command)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FileCommandButton(command: FileCommand, modifier: Modifier, enabled: Boolean, onClick: () -> Unit) {
    val tint = commandTint(command, enabled)
    Column(modifier.clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.surfaceContainerLow)
        .clickable(enabled = enabled, onClickLabel = stringResource(command.label), role = Role.Button, onClick = onClick)
        .padding(horizontal = 2.dp, vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically)) {
        Icon(command.icon, null, Modifier.size(20.dp), tint = tint)
        Text(stringResource(command.shortLabel), style = MaterialTheme.typography.labelMedium, color = tint,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun commandTint(command: FileCommand, enabled: Boolean) = MaterialTheme.colorScheme.let { colors ->
    when {
        !enabled -> colors.onSurfaceVariant.copy(alpha = 0.38f)
        command in setOf(FileCommand.Delete, FileCommand.DeletePermanently, FileCommand.CancelShare) -> colors.error
        else -> colors.onSurfaceVariant
    }
}
