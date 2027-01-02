package com.cloudnest.app.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Article
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.automirrored.outlined.Notes
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.sp
import com.cloudnest.app.R
import com.cloudnest.app.data.FileKind
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Button as MiuixButton
import top.yukonga.miuix.kmp.basic.ButtonDefaults as MiuixButtonDefaults
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator as MiuixCircularProgressIndicator
import top.yukonga.miuix.kmp.basic.IconButton as MiuixIconButton
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator as MiuixLinearProgressIndicator
import top.yukonga.miuix.kmp.basic.ProgressIndicatorDefaults as MiuixProgressIndicatorDefaults
import top.yukonga.miuix.kmp.basic.Surface as MiuixSurface
import top.yukonga.miuix.kmp.symbol.Symbol
import top.yukonga.miuix.kmp.symbol.VariableSymbol
import top.yukonga.miuix.kmp.theme.Colors as MiuixColors
import top.yukonga.miuix.kmp.theme.LocalContentColor as MiuixLocalContentColor
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.darkColorScheme as miuixDarkColorScheme
import top.yukonga.miuix.kmp.theme.lightColorScheme as miuixLightColorScheme

internal object CloudSpacing {
    val gap = 8.dp
    val gutter = 16.dp
    val touch = 48.dp
}

private val cloudShadow = 5.dp

internal val cloudLight = lightColorScheme(
    primary = Color(0xFF2259C5), onPrimary = Color.White,
    primaryContainer = Color(0xFFDDE9FF), onPrimaryContainer = Color(0xFF173967),
    secondary = Color(0xFF475E7A), onSecondary = Color.White,
    secondaryContainer = Color(0xFFF0F0EE), onSecondaryContainer = Color(0xFF273D5C),
    tertiary = Color(0xFF385F77), onTertiary = Color.White,
    tertiaryContainer = Color(0xFFDDEDF5), onTertiaryContainer = Color(0xFF214457),
    background = Color(0xFFFAFAF9), onBackground = Color(0xFF202124),
    surface = Color.White, onSurface = Color(0xFF202124), onSurfaceVariant = Color(0xFF585B60),
    surfaceVariant = Color(0xFFF1F1EF), surfaceContainer = Color(0xFFF5F5F3),
    surfaceContainerLow = Color(0xFFFCFCFB), surfaceContainerHigh = Color(0xFFEEEEEC),
    surfaceContainerHighest = Color(0xFFE7E7E4), outline = Color(0xFF6D7076),
    outlineVariant = Color(0xFFE4E4E0), error = Color(0xFFB62E3A), onError = Color.White,
    errorContainer = Color(0xFFFFEAED), onErrorContainer = Color(0xFF92212D),
)

private val cloudDark = darkColorScheme(
    primary = Color(0xFFA9C5FF), onPrimary = Color(0xFF142D58),
    primaryContainer = Color(0xFF25334A), onPrimaryContainer = Color(0xFFE0EBFF),
    inversePrimary = cloudLight.primary,
    secondary = Color(0xFFBACDE7), onSecondary = Color(0xFF23374E),
    secondaryContainer = Color(0xFF2B2B2B), onSecondaryContainer = Color(0xFFE1E1E1),
    tertiary = Color(0xFFA5D0E4), onTertiary = Color(0xFF153B4C),
    tertiaryContainer = Color(0xFF204354), onTertiaryContainer = Color(0xFFC6E9F6),
    background = Color(0xFF090909), onBackground = Color(0xFFF1F1F1),
    surface = Color(0xFF151515), onSurface = Color(0xFFF1F1F1), onSurfaceVariant = Color(0xFFBDBDBD),
    surfaceDim = Color(0xFF111111), surfaceBright = Color(0xFF333333),
    surfaceTint = Color(0xFFA3A3A3), surfaceVariant = Color(0xFF252525),
    surfaceContainerLowest = Color(0xFF050505), surfaceContainerLow = Color(0xFF101010),
    surfaceContainer = Color(0xFF1B1B1B), surfaceContainerHigh = Color(0xFF222222),
    surfaceContainerHighest = Color(0xFF292929),
    inverseSurface = Color(0xFFEEEEEE), inverseOnSurface = Color(0xFF242424),
    outline = Color(0xFF969696), outlineVariant = Color(0xFF353535),
    error = Color(0xFFFFA8AA), onError = Color(0xFF5A111D),
    errorContainer = Color(0xFF502632), onErrorContainer = Color(0xFFFFD9DC),
)

private val defaultType = Typography()
private val cloudType = Typography(
    headlineSmall = defaultType.headlineSmall.copy(fontWeight = FontWeight.Bold, fontSize = 26.sp, lineHeight = 34.sp),
    titleLarge = defaultType.titleLarge.copy(fontWeight = FontWeight.SemiBold),
    titleMedium = defaultType.titleMedium.copy(fontWeight = FontWeight.SemiBold),
    titleSmall = defaultType.titleSmall.copy(fontWeight = FontWeight.SemiBold),
    bodyMedium = defaultType.bodyMedium.copy(lineHeight = 21.sp),
    bodySmall = defaultType.bodySmall.copy(lineHeight = 18.sp),
    labelLarge = defaultType.labelLarge.copy(fontWeight = FontWeight.SemiBold),
)

private val cloudShapes = Shapes(
    extraSmall = RoundedCornerShape(10.dp), small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp), large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(26.dp),
)

private fun MiuixColors.withCloudColors(colors: ColorScheme) = copy(
    primary = colors.primary,
    onPrimary = colors.onPrimary,
    primaryContainer = colors.primaryContainer,
    onPrimaryContainer = colors.onPrimaryContainer,
    background = colors.background,
    onBackground = colors.onBackground,
    surface = colors.surface,
    onSurface = colors.onSurface,
    surfaceVariant = colors.surfaceVariant,
    error = colors.error,
    onError = colors.onError,
    errorContainer = colors.errorContainer,
    onErrorContainer = colors.onErrorContainer,
)

private val cloudMiuixLight = miuixLightColorScheme().withCloudColors(cloudLight)
private val cloudMiuixDark = miuixDarkColorScheme().withCloudColors(cloudDark)

@Composable
internal fun CloudTheme(dark: Boolean = false, content: @Composable () -> Unit) {
    MiuixTheme(colors = if (dark) cloudMiuixDark else cloudMiuixLight) {
        MaterialTheme(colorScheme = if (dark) cloudDark else cloudLight, typography = cloudType,
            shapes = cloudShapes, content = content)
    }
}

internal val ColorScheme.usesDarkSurfaces: Boolean
    get() = surface.luminance() < 0.35f

internal val ColorScheme.neutralContentColor: Color
    get() = if (usesDarkSurfaces) Color.White else Color.Black

@Composable
internal fun loadingIndicatorColor(): Color =
    if (MaterialTheme.colorScheme.surface.luminance() < 0.35f) Color(0xFFD4D4D4) else Color(0xFF555555)

@Composable
internal fun LoadingSpinner(modifier: Modifier = Modifier) {
    MiuixCircularProgressIndicator(
        modifier = modifier,
        colors = MiuixProgressIndicatorDefaults.progressIndicatorColors(
            foregroundColor = loadingIndicatorColor(),
            backgroundColor = MaterialTheme.colorScheme.outlineVariant,
        ),
    )
}

private data class NavigationIcon(val outline: Int, val filled: Int)

private val navigationIcons = listOf(
    NavigationIcon(R.drawable.ic_home_nav, R.drawable.ic_home_nav_selected),
    NavigationIcon(R.drawable.ic_transfer_nav, R.drawable.ic_transfer_nav_selected),
    NavigationIcon(R.drawable.ic_settings_nav, R.drawable.ic_settings_nav_selected),
)

@Composable
internal fun PillNavigation(selected: Int, labelsVisible: Boolean, liquid: Boolean, backdrop: GraphicsLayer?,
    backdropOrigin: () -> Offset, enabled: Boolean, navigate: (Int) -> Unit,
) {
    Box(
        Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        NavigationGlass(Modifier.widthIn(max = if (labelsVisible) 480.dp else 340.dp).fillMaxWidth(),
            backdrop, backdropOrigin, liquid) {
            val labels = listOf(stringResource(R.string.nav_home), stringResource(R.string.nav_transfers),
                stringResource(R.string.nav_settings))
            PillTabStrip(labels, selected, navigate, enabled, compact = false, vertical = false,
                icons = navigationIcons, labelsVisible = labelsVisible)
        }
    }
}

@Composable
internal fun PillTabs(
    labels: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier,
    enabled: Boolean = true, compact: Boolean = false, vertical: Boolean = false,
) {
    if (labels.isEmpty()) return
    val colors = MaterialTheme.colorScheme
    Surface(modifier.fillMaxWidth(), shape = if (vertical) RoundedCornerShape(29.dp) else CircleShape,
        color = colors.surface.copy(alpha = 0.98f), border = BorderStroke(1.dp, colors.outlineVariant),
        shadowElevation = cloudShadow) {
        PillTabStrip(labels, selected, onSelect, enabled, compact, vertical)
    }
}

@Composable
private fun PillTabStrip(labels: List<String>, selected: Int, onSelect: (Int) -> Unit,
    enabled: Boolean, compact: Boolean, vertical: Boolean,
    icons: List<NavigationIcon> = emptyList(), labelsVisible: Boolean = true,
) {
    val colors = MaterialTheme.colorScheme
    val spacing = 4.dp
    val position = if (icons.isNotEmpty()) rememberFilterIndicatorPosition(selected, labels.size)
        else animateFloatAsState(selected.toFloat(), CloudMotion.tween(CloudMotion.navigation), label = "pill indicator")
    val option: @Composable (Int, Modifier) -> Unit = { index, itemModifier ->
        PillOption(labels[index], icons.getOrNull(index), index == selected, { onSelect(index) },
            itemModifier, enabled, compact, vertical, labelsVisible)
    }
    Box(Modifier.fillMaxWidth().padding(5.dp)) {
        if (selected in labels.indices) {
            BoxWithConstraints(Modifier.matchParentSize()) {
                val extent = if (vertical) maxHeight else maxWidth
                val segment = ((extent - spacing * (labels.size - 1)) / labels.size).coerceAtLeast(0.dp)
                val indicator = if (vertical) Modifier.fillMaxWidth().height(segment)
                    else Modifier.width(segment).fillMaxHeight()
                Box(indicator.offset {
                    val offset = ((segment + spacing).toPx() * position.value.coerceIn(0f, labels.lastIndex.toFloat())).roundToInt()
                    if (vertical) IntOffset(0, offset) else IntOffset(offset, 0)
                }.background(colors.secondaryContainer.copy(
                    alpha = if (icons.isEmpty()) 1f else 0.86f), CircleShape))
            }
        }
        if (vertical) {
            Column(Modifier.fillMaxWidth().height(IntrinsicSize.Min).selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(spacing)) {
                labels.indices.forEach { option(it, Modifier.weight(1f).fillMaxWidth()) }
            }
        } else {
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(spacing)) {
                labels.indices.forEach { option(it, Modifier.weight(1f).fillMaxHeight()) }
            }
        }
    }
}

@Composable
private fun PillOption(label: String, icon: NavigationIcon?, selected: Boolean,
    select: () -> Unit, modifier: Modifier,
    enabled: Boolean, compact: Boolean, vertical: Boolean, labelsVisible: Boolean,
) {
    val colors = MaterialTheme.colorScheme
    val hasIcon = icon != null
    val unselected = if (hasIcon && colors.surface.luminance() >= 0.5f) colors.onSurface else colors.onSurfaceVariant
    val tone by animateColorAsState(if (selected) colors.primary else unselected,
        CloudMotion.tween(if (hasIcon) CloudMotion.control else CloudMotion.navigation), label = "pill foreground")
    val minHeight = when {
        hasIcon && labelsVisible -> 52.dp
        hasIcon -> CloudSpacing.touch
        compact -> 40.dp
        else -> CloudSpacing.touch
    }
    Column(modifier.heightIn(min = minHeight).clip(CircleShape)
        .selectable(selected, enabled = enabled, role = if (vertical) Role.RadioButton else Role.Tab, onClick = select)
        .padding(horizontal = if (vertical) 14.dp else 3.dp, vertical = if (!hasIcon) 6.dp else 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        val alpha = if (enabled) 1f else 0.55f
        if (icon != null) {
            val description = if (labelsVisible) null else label
            val size = Modifier.size(if (labelsVisible) 23.dp else 26.dp)
            if (selected) TwoToneIcon(painterResource(icon.filled), description, size, cloudLight.primary, Color.White, alpha)
            else Icon(painterResource(icon.outline), description, size, tint = colors.neutralContentColor.copy(alpha = alpha))
        }
        if (labelsVisible) Text(label, color = tone.copy(alpha = alpha),
            style = when {
                hasIcon -> MaterialTheme.typography.labelMedium.copy(fontSize = 13.sp, lineHeight = 18.sp)
                compact -> MaterialTheme.typography.labelMedium
                else -> MaterialTheme.typography.labelLarge
            },
            fontWeight = if (hasIcon) FontWeight.Normal else null,
            textAlign = TextAlign.Center)
    }
}

@Composable
internal fun TwoToneIcon(painter: Painter, description: String?, modifier: Modifier, body: Color, detail: Color,
    alpha: Float = 1f,
) {
    val filter = remember(body, detail) {
        // The resource draws an opaque black silhouette and white details. Keep its original alpha.
        ColorFilter.colorMatrix(ColorMatrix(floatArrayOf(
            detail.red - body.red, 0f, 0f, 0f, body.red * 255f,
            0f, detail.green - body.green, 0f, 0f, body.green * 255f,
            0f, 0f, detail.blue - body.blue, 0f, body.blue * 255f,
            0f, 0f, 0f, 1f, 0f,
        )))
    }
    Image(painter, description, modifier, alpha = alpha, colorFilter = filter)
}

@Composable
internal fun CloudSymbolIcon(symbol: VariableSymbol, contentDescription: String?, modifier: Modifier = Modifier,
    tint: Color = MaterialTheme.colorScheme.neutralContentColor,
    weight: Float = 330f,
    iconSize: Dp? = null,
) {
    if (iconSize == null) {
        Symbol(symbol, contentDescription, modifier, weight = weight, tint = tint)
    } else {
        Box(modifier, contentAlignment = Alignment.Center) {
            Symbol(symbol, contentDescription, Modifier.requiredSize(iconSize), weight = weight, tint = tint)
        }
    }
}

@Composable
private fun rememberFilterIndicatorPosition(selected: Int, count: Int): State<Float> {
    val position = remember(count) { Animatable(selected.toFloat()) }
    LaunchedEffect(selected, position) {
        val target = selected.toFloat()
        val distance = abs(target - position.value)
        if (distance == 0f) return@LaunchedEffect
        val duration = (116 + (distance * 44).roundToInt()).coerceAtMost(CloudMotion.navigation)
        position.animateTo(target, CloudMotion.tween(duration))
    }
    return position.asState()
}

@Composable
internal fun SegmentedFilters(labels: List<String>, selected: Int, enabled: Boolean, onSelect: (Int) -> Unit) {
    if (labels.isEmpty()) return
    val colors = MaterialTheme.colorScheme
    val dividerWidth = 1.dp
    val position = rememberFilterIndicatorPosition(selected, labels.size)
    Box(Modifier.fillMaxWidth().padding(horizontal = CloudSpacing.gutter), contentAlignment = Alignment.Center) {
        Surface(Modifier.widthIn(max = 480.dp).fillMaxWidth(), shape = CircleShape,
            color = colors.surfaceContainerLow, border = BorderStroke(1.dp, colors.outlineVariant)) {
            Box {
                if (selected in labels.indices) BoxWithConstraints(Modifier.matchParentSize()) {
                    val segment = ((maxWidth - dividerWidth * labels.lastIndex) / labels.size).coerceAtLeast(0.dp)
                    Box(Modifier.width(segment).fillMaxHeight().offset {
                        IntOffset(((segment + dividerWidth).toPx() * position.value).roundToInt(), 0)
                    }.padding(horizontal = 3.dp, vertical = 4.dp)
                        .background(colors.secondaryContainer, CircleShape)
                        .border(1.dp, colors.primary.copy(alpha = 0.23f), CircleShape))
                }
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).selectableGroup(),
                    verticalAlignment = Alignment.CenterVertically) {
                    labels.forEachIndexed { index, label ->
                        if (index > 0) VerticalDivider(Modifier.height(16.dp), thickness = dividerWidth,
                            color = colors.outlineVariant)
                        val current = index == selected
                        val tone by animateColorAsState(if (current) colors.primary else colors.onSurfaceVariant,
                            CloudMotion.tween(CloudMotion.control), label = "筛选文字")
                        Box(Modifier.weight(1f).fillMaxHeight().heightIn(min = CloudSpacing.touch).clip(CircleShape)
                            .selectable(current, enabled = enabled, role = Role.Tab, onClick = { onSelect(index) }),
                            contentAlignment = Alignment.Center) {
                            Text(label, Modifier.padding(horizontal = 6.dp, vertical = 6.dp),
                                style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center,
                                fontWeight = if (current) FontWeight.Bold else FontWeight.Normal,
                                color = tone.copy(alpha = if (enabled) 1f else 0.5f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun CloudCard(modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.surface,
    showBorder: Boolean = true, content: @Composable () -> Unit,
) {
    val border = if (showBorder) BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant) else null
    val contentColor = contentColorFor(color)
    MiuixSurface(modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = color,
        contentColor = contentColor, border = border) {
        CompositionLocalProvider(LocalContentColor provides contentColor, content = content)
    }
}

@Composable
internal fun CompactRecordCard(title: String, detail: String, selected: Boolean, modifier: Modifier = Modifier,
    detailColor: Color = MaterialTheme.colorScheme.onSurfaceVariant, actionSpacing: Dp = 7.dp, actionGap: Dp = 7.dp,
    leading: @Composable () -> Unit, actions: @Composable RowScope.() -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    CloudCard(color = if (selected) colors.secondaryContainer else colors.surface) {
        Row(Modifier.fillMaxWidth().then(modifier).padding(start = 10.dp, end = 2.dp, top = 4.dp, bottom = 4.dp)
            .heightIn(min = CloudSpacing.touch), horizontalArrangement = Arrangement.spacedBy(7.dp),
            verticalAlignment = Alignment.CenterVertically) {
            leading()
            // Text can use the blank inset before the action icon while the action keeps its full touch target.
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(actionSpacing),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(detail, style = MaterialTheme.typography.bodySmall, color = detailColor,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(actionGap), verticalAlignment = Alignment.CenterVertically,
                    content = actions)
            }
        }
    }
}

@Composable
internal fun ListEmptyState(title: String, icon: Painter, modifier: Modifier = Modifier) {
    val color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.52f)
    Column(modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Icon(icon, null, Modifier.size(64.dp), tint = color)
        Spacer(Modifier.height(10.dp))
        Text(title, style = MaterialTheme.typography.bodyMedium, color = color, textAlign = TextAlign.Center)
    }
}

@Composable
internal fun SectionTitle(title: String, modifier: Modifier = Modifier) {
    Text(title, modifier.semantics { heading() }, style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun IconTile(
    icon: ImageVector, modifier: Modifier = Modifier, size: Dp = 42.dp,
    paint: Color = MaterialTheme.colorScheme.primary, background: Color = MaterialTheme.colorScheme.primaryContainer,
) {
    Box(modifier.size(size).clip(MaterialTheme.shapes.small).background(background), contentAlignment = Alignment.Center) {
        Icon(icon, null, Modifier.size(22.dp), tint = paint)
    }
}

@Composable
internal fun FileArtwork(name: String, kind: FileKind, modifier: Modifier = Modifier, showIcon: Boolean = true,
    preview: @Composable () -> Unit = {},
) {
    if (kind == FileKind.Folder) {
        Box(modifier, contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.ic_cloud_folder), null, Modifier.size(width = 30.dp, height = 26.dp),
                tint = Color.Unspecified)
        }
        return
    }
    val style = fileArtworkStyle(name, kind)
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val tint = if (dark) style.dark else style.light
    Box(modifier.clip(MaterialTheme.shapes.small)
        .background(tint.copy(alpha = if (dark) 0.17f else 0.12f)), contentAlignment = Alignment.Center) {
        if (showIcon) Icon(style.icon, null, Modifier.size(23.dp), tint = tint)
        preview()
    }
}

private enum class FileArtworkStyle(val icon: ImageVector, val light: Color, val dark: Color) {
    Video(Icons.Outlined.Movie, Color(0xFF285AC4), Color(0xFF9ABBFF)),
    Audio(Icons.Outlined.AudioFile, SettingsIconColor.Pink.light, SettingsIconColor.Pink.dark),
    Image(Icons.Outlined.Image, Color(0xFF216C9B), Color(0xFF8BDCFF)),
    Archive(Icons.Outlined.FolderZip, Color(0xFF714DA8), Color(0xFFD0B2FC)),
    Text(Icons.AutoMirrored.Outlined.Notes, Color(0xFF87601B), Color(0xFFFFD58A)),
    Book(Icons.AutoMirrored.Outlined.MenuBook, Color(0xFF226D61), Color(0xFF8BDCCA)),
    Word(Icons.AutoMirrored.Outlined.Article, Color(0xFF3059A9), Color(0xFFA9C5FF)),
    Pdf(Icons.Outlined.PictureAsPdf, Color(0xFFA53443), Color(0xFFFFA9B2)),
    Spreadsheet(Icons.Outlined.TableChart, Color(0xFF2C6943), Color(0xFF90D7A5)),
    Slides(Icons.Outlined.Slideshow, Color(0xFFAE4E20), Color(0xFFFFB991)),
    Code(Icons.Outlined.Code, Color(0xFF3D6295), Color(0xFFABC9FA)),
    Document(Icons.Outlined.Description, Color(0xFF3F58A3), Color(0xFFB6C6FF)),
    Generic(Icons.AutoMirrored.Outlined.InsertDriveFile, Color(0xFF57647B), Color(0xFFB9C6DA)),
}

private fun fileArtworkStyle(name: String, kind: FileKind): FileArtworkStyle = when (kind) {
    FileKind.Video -> FileArtworkStyle.Video
    FileKind.Audio -> FileArtworkStyle.Audio
    FileKind.Image -> FileArtworkStyle.Image
    else -> when (name.substringAfterLast('.', "").lowercase()) {
        "zip", "zipx", "rar", "7z", "tar", "gz", "bz2", "xz", "tgz", "zst" -> FileArtworkStyle.Archive
        "txt", "log", "md", "markdown" -> FileArtworkStyle.Text
        "epub", "mobi", "azw", "azw3", "fb2" -> FileArtworkStyle.Book
        "doc", "docx", "docm", "dot", "dotx", "odt", "rtf" -> FileArtworkStyle.Word
        "pdf" -> FileArtworkStyle.Pdf
        "xls", "xlsx", "xlsm", "ods", "csv", "tsv" -> FileArtworkStyle.Spreadsheet
        "ppt", "pptx", "pptm", "odp", "key" -> FileArtworkStyle.Slides
        "html", "css", "js", "json", "xml", "kt", "java", "py" -> FileArtworkStyle.Code
        else -> if (kind == FileKind.Document) FileArtworkStyle.Document else FileArtworkStyle.Generic
    }
}

@Composable
internal fun CloudProgress(value: Float, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val progress by animateFloatAsState(value.coerceIn(0f, 1f), CloudMotion.tween(CloudMotion.navigation), label = "进度")
    MiuixLinearProgressIndicator(
        progress = { progress }, modifier = modifier.fillMaxWidth(), height = 5.dp,
        colors = MiuixProgressIndicatorDefaults.progressIndicatorColors(
            foregroundColor = colors.primary,
            backgroundColor = colors.surfaceVariant,
        ),
    )
}

@Composable
internal fun HeaderActionIcon(icon: ImageVector, label: String, onClick: () -> Unit, enabled: Boolean = true) {
    HeaderActionButton(label, onClick, enabled) { tint ->
        Icon(icon, label, Modifier.size(20.dp), tint = tint)
    }
}

@Composable
internal fun HeaderSymbolActionIcon(symbol: VariableSymbol, label: String, onClick: () -> Unit,
    enabled: Boolean = true,
) {
    HeaderActionButton(label, onClick, enabled) { tint ->
        CloudSymbolIcon(symbol, label, Modifier.size(20.dp), tint)
    }
}

@Composable
private fun HeaderActionButton(label: String, onClick: () -> Unit, enabled: Boolean,
    icon: @Composable (Color) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val background = if (colors.usesDarkSurfaces) Color.Black else Color.White
    val outline = if (colors.usesDarkSurfaces) Color.White.copy(alpha = 0.22f) else Color(0xFFE8E8E6)
    val border = if (enabled) outline else outline.copy(alpha = outline.alpha * 0.5f)
    val tint = colors.neutralContentColor.copy(alpha = if (enabled) 1f else 0.38f)
    MiuixIconButton(onClick = onClick, modifier = Modifier.size(CloudSpacing.touch).iconButtonSemantics(enabled),
        enabled = enabled) {
        Box(Modifier.size(36.dp).background(background, CircleShape).border(1.dp, border, CircleShape),
            contentAlignment = Alignment.Center) {
            icon(tint)
        }
    }
}

@Composable
internal fun ActionIcon(
    icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    primary: Boolean = false, danger: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    val background = when {
        danger -> colors.errorContainer
        primary -> colors.primary
        else -> colors.surfaceContainer
    }
    val tint = when {
        danger -> colors.onErrorContainer
        primary -> colors.onPrimary
        else -> colors.primary
    }
    MiuixIconButton(onClick = onClick, modifier = modifier.size(CloudSpacing.touch).iconButtonSemantics(enabled),
        enabled = enabled) {
        Box(Modifier.size(36.dp).background(background.copy(alpha = if (enabled) 1f else 0.5f),
            MaterialTheme.shapes.small), contentAlignment = Alignment.Center) {
            Icon(icon, label, Modifier.size(20.dp), tint = if (enabled) tint else colors.onSurfaceVariant.copy(alpha = 0.55f))
        }
    }
}

private fun Modifier.iconButtonSemantics(enabled: Boolean): Modifier = if (enabled) this else semantics {
    disabled()
    role = Role.Button
}

@Composable
internal fun CloudButton(
    label: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, danger: Boolean = false,
) {
    MiuixButton(
        onClick = onClick,
        modifier = modifier.heightIn(min = CloudSpacing.touch),
        enabled = enabled,
        cornerRadius = 12.dp,
        colors = if (danger) MiuixButtonDefaults.buttonColors(
            color = MaterialTheme.colorScheme.error,
            contentColor = MaterialTheme.colorScheme.onError,
        ) else MiuixButtonDefaults.buttonColorsPrimary(
            color = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
        ),
    ) {
        Text(label, color = MiuixLocalContentColor.current, style = MaterialTheme.typography.labelLarge,
            textAlign = TextAlign.Center)
    }
}

@Composable
internal fun CloudMenu(expanded: Boolean, close: () -> Unit, modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    DropdownMenu(expanded, close, modifier = modifier, shape = MaterialTheme.shapes.medium, containerColor = colors.surface,
        border = BorderStroke(1.dp, colors.outlineVariant), shadowElevation = cloudShadow, content = content)
}

@Composable
internal fun CompactMenuItem(label: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    ink: Color = MaterialTheme.colorScheme.onSurface, enabled: Boolean = true, maxLines: Int = Int.MAX_VALUE,
    trailing: (@Composable () -> Unit)? = null, icon: (@Composable () -> Unit)? = null,
) {
    Row(modifier.fillMaxWidth().clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        .widthIn(min = 112.dp).heightIn(min = 34.dp).padding(horizontal = 12.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) { icon() }
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Normal,
            color = if (enabled) ink else ink.copy(alpha = 0.38f), maxLines = maxLines, overflow = TextOverflow.Ellipsis)
        if (trailing != null) trailing()
    }
}

@Composable
internal fun CloudDialog(
    onDismissRequest: () -> Unit, confirmButton: @Composable () -> Unit,
    title: (@Composable () -> Unit)? = null, text: (@Composable () -> Unit)? = null,
    dismissButton: (@Composable () -> Unit)? = null, icon: (@Composable () -> Unit)? = null,
    properties: DialogProperties = DialogProperties(),
) {
    AlertDialog(onDismissRequest, confirmButton = confirmButton, title = title,
        text = text?.let { content -> { Box(Modifier.verticalScroll(rememberScrollState())) { content() } } },
        dismissButton = dismissButton, icon = icon, shape = MaterialTheme.shapes.extraLarge,
        properties = properties,
        containerColor = MaterialTheme.colorScheme.surface, iconContentColor = MaterialTheme.colorScheme.primary,
        titleContentColor = MaterialTheme.colorScheme.onSurface, textContentColor = MaterialTheme.colorScheme.onSurfaceVariant)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CloudSheet(close: () -> Unit, modifier: Modifier = Modifier, scroll: Boolean = true,
    maxHeight: Dp = Dp.Unspecified,
    header: (@Composable (dismiss: () -> Unit) -> Unit)? = null,
    footer: (@Composable (dismiss: () -> Unit) -> Unit)? = null,
    containerColor: Color = MaterialTheme.colorScheme.surface,
    scrimColor: Color = MaterialTheme.colorScheme.scrim.copy(alpha = 0.36f),
    dragHandle: @Composable () -> Unit = { BottomSheetDefaults.DragHandle(color = MaterialTheme.colorScheme.outlineVariant) },
    dismissOnClickOutside: Boolean = true,
    content: @Composable ColumnScope.(dismiss: (afterClosed: () -> Unit) -> Unit) -> Unit,
) {
    val state = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    val scope = rememberCoroutineScope()
    val finish by rememberUpdatedState(close)
    var hiding by remember { mutableStateOf(false) }
    val dismiss: (() -> Unit) -> Unit = { afterClosed ->
        if (!hiding) {
            hiding = true
            scope.launch {
                try {
                    state.hide()
                    if (!state.isVisible) {
                        finish()
                        afterClosed()
                    }
                } finally {
                    hiding = false
                }
            }
        }
    }
    val dismissSheet: () -> Unit = { dismiss {} }
    val contentMaxHeight = if (maxHeight.isSpecified) {
        val bottomInset = BottomSheetDefaults.modalWindowInsets.asPaddingValues().calculateBottomPadding()
        // The default handle is 4 dp tall with 22 dp of padding on each side.
        (maxHeight - bottomInset - 48.dp).coerceAtLeast(0.dp)
    } else Dp.Unspecified
    ModalBottomSheet(
        onDismissRequest = close, sheetState = state,
        sheetMaxWidth = 560.dp, shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp),
        containerColor = containerColor, scrimColor = scrimColor, dragHandle = dragHandle,
        properties = ModalBottomSheetProperties(shouldDismissOnClickOutside = dismissOnClickOutside),
    ) {
        // Keep the sheet's drag anchors relative to the full window.
        Column(modifier.fillMaxWidth().heightIn(max = contentMaxHeight)
            .padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
            header?.invoke(dismissSheet)
            if (scroll) Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                content(dismiss)
            } else content(dismiss)
            footer?.invoke(dismissSheet)
        }
    }
}

@Composable
internal fun SheetHeading(title: String, close: (() -> Unit)? = null, leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        leading?.invoke()
        Text(title, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (trailing != null) trailing()
        else if (close != null) ActionIcon(Icons.Outlined.Close, "关闭面板", close)
    }
}

@Composable
internal fun CloudRow(
    title: String, subtitle: String?, icon: ImageVector, onClick: () -> Unit, modifier: Modifier = Modifier,
    arrow: Boolean = true, danger: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    val tint = if (danger) colors.error else colors.primary
    Row(modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick)
        .heightIn(min = 58.dp).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        IconTile(icon, size = 38.dp, paint = tint, background = tint.copy(alpha = 0.10f))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = if (danger) tint else colors.onSurface,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (arrow) Icon(Icons.Outlined.ChevronRight, null, Modifier.size(20.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun accountBrush(): Brush = MaterialTheme.colorScheme.let {
    val colors = if (it.surface.luminance() < 0.35f) listOf(it.surface, it.surfaceContainerHigh)
        else listOf(it.surface, lerp(it.surface, it.primaryContainer, 0.48f))
    Brush.linearGradient(colors)
}
