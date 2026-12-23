package com.cloudnest.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.ui.res.stringResource
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cloudnest.app.R
import com.cloudnest.app.CloudModel
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.CallOutMenu

@Composable
internal fun TransferLimitMenu(model: CloudModel, upload: Boolean, enabled: Boolean) {
    if (!model.ready) return
    val label = if (upload) stringResource(R.string.concurrent_uploads) else stringResource(R.string.concurrent_downloads)
    val caption = stringResource(R.string.limit_value, label)
    val active = LocalPageActive.current
    val limits by model.transfers.limits.collectAsStateWithLifecycle()
    val limit = if (upload) limits.uploads else limits.downloads
    val counts = model.transfers.limitRange.toList()
    val colors = MaterialTheme.colorScheme
    var expanded by remember { mutableStateOf(false) }
    LaunchedEffect(active) { if (!active) expanded = false }

    Box {
        TextButton(onClick = { expanded = true }, enabled = enabled, modifier = Modifier.heightIn(min = CloudSpacing.touch),
            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp)) {
            Text(buildAnnotatedString {
                withStyle(SpanStyle(color = colors.onSurfaceVariant)) { append(caption) }
                withStyle(SpanStyle(color = colors.onSurface)) { append(limit.toString()) }
            }, style = MaterialTheme.typography.labelMedium)
            CloudSymbolIcon(MiuixIcons.Symbol.CallOutMenu, null, Modifier.padding(start = 2.dp).size(14.dp),
                colors.onSurfaceVariant, weight = 250f, iconSize = 16.dp)
        }
        CompactChoiceMenu(counts.map { stringResource(R.string.limit_count, it) }, counts.indexOf(limit),
            expanded && active && enabled, { expanded = false },
            selectedContentColor = if (colors.usesDarkSurfaces) colors.primary else colors.neutralContentColor,
        ) {
            val count = counts[it]
            if (count != limit) model.transfers.setLimit(upload, count)
        }
    }
}


