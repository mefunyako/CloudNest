package com.cloudnest.app

import android.content.Context
import android.graphics.Rect
import android.util.AttributeSet
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect as DrawRect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.journeyapps.barcodescanner.BarcodeView
import kotlin.math.roundToInt

private const val ShortScanWindowDp = 620

class ShareBarcodeView(context: Context, attrs: AttributeSet) : BarcodeView(context, attrs) {
    override fun calculateFramingRect(container: Rect, surface: Rect): Rect {
        val safe = ViewCompat.getRootWindowInsets(this)
            ?.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()) ?: Insets.NONE
        val frame = shareScanFrame(container.width(), container.height(), resources.displayMetrics.density, safe)
        return if (frame.intersect(surface)) frame else super.calculateFramingRect(container, surface)
    }
}

private fun shareScanFrame(width: Int, height: Int, density: Float, safe: Insets): Rect {
    fun pixels(dp: Int) = (dp * density).roundToInt()
    val shortWindow = height < pixels(ShortScanWindowDp)
    val topLimit = (safe.top + pixels(68)).coerceAtMost((height - 1).coerceAtLeast(0))
    val bottomLimit = (height - safe.bottom - pixels(if (shortWindow) 140 else 158)).coerceAtLeast(topLimit + 1)
    val safeWidth = width - safe.left - safe.right
    val side = minOf(pixels(264), safeWidth - pixels(40), bottomLimit - topLimit).coerceAtLeast(1)
    val left = safe.left + (safeWidth - side) / 2
    val top = (height * 0.389f - side / 2f).roundToInt().coerceIn(topLimit, bottomLimit - side)
    return Rect(left, top, left + side, top + side)
}

@Composable
internal fun ShareScanScreen(dark: Boolean, scanning: Boolean, albumEnabled: Boolean, back: () -> Unit,
    choosePhoto: () -> Unit, camera: @Composable () -> Unit,
) {
    val safe = WindowInsets.safeDrawing
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val sideInsets = safe.only(WindowInsetsSides.Horizontal)
    val glassStroke = Color.White.copy(alpha = if (dark) 0.16f else 0.28f)
    val glassFill = if (dark) Color(0x9E121C2A) else Color(0x29FFFFFF)
    BoxWithConstraints(Modifier.fillMaxSize().background(if (dark) Color(0xFF16233A) else Color(0xFF40597A))) {
        val frame = with(density) {
            shareScanFrame(maxWidth.roundToPx(), maxHeight.roundToPx(), this.density,
                Insets.of(safe.getLeft(this, direction), safe.getTop(this), safe.getRight(this, direction), safe.getBottom(this)))
        }
        camera()
        ShareScanOverlay(frame, dark, scanning, Modifier.matchParentSize())

        Box(Modifier.fillMaxWidth().windowInsetsPadding(safe.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
            .padding(horizontal = 17.dp).padding(top = 7.dp).heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
            IconButton(onClick = back, modifier = Modifier.align(Alignment.CenterStart).size(48.dp)) {
                Box(Modifier.size(42.dp).background(glassFill, CircleShape).border(1.dp, glassStroke, CircleShape),
                    contentAlignment = Alignment.Center) {
                    Icon(Icons.Outlined.ChevronLeft, stringResource(R.string.back), Modifier.size(24.dp), tint = Color.White)
                }
            }
            Text(stringResource(R.string.share_scan_title), Modifier.padding(horizontal = 54.dp).semantics { heading() },
                color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        }

        val shortWindow = maxHeight < ShortScanWindowDp.dp
        val hintTop = with(density) { frame.bottom.toDp() } + if (shortWindow) 12.dp else 30.dp
        Box(Modifier.align(Alignment.TopCenter).fillMaxWidth().windowInsetsPadding(sideInsets)
            .padding(start = 20.dp, top = hintTop, end = 20.dp), contentAlignment = Alignment.Center) {
            Text(stringResource(R.string.share_scan_hint), Modifier.background(Color(0xA8101A28), CircleShape)
                .border(1.dp, Color.White.copy(alpha = 0.18f), CircleShape).padding(horizontal = 20.dp, vertical = 10.dp),
                color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center)
        }

        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth()
            .windowInsetsPadding(safe.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
            .padding(start = 20.dp, end = 20.dp, bottom = if (shortWindow) 6.dp else 8.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.widthIn(max = 430.dp).fillMaxWidth().background(glassFill, CircleShape)
                .border(1.dp, glassStroke, CircleShape).padding(if (shortWindow) 8.dp else 10.dp)) {
                Surface(onClick = choosePhoto, enabled = albumEnabled,
                    modifier = Modifier.fillMaxWidth().alpha(if (albumEnabled) 1f else 0.6f),
                    shape = CircleShape, color = if (dark) Color(0xFF3473CE) else Color(0xFF2E6BE6),
                    contentColor = Color.White) {
                    Row(Modifier.heightIn(min = if (shortWindow) 48.dp else 58.dp).padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(9.dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Image, null, Modifier.size(21.dp))
                        Text(stringResource(R.string.share_scan_photo), fontSize = 16.sp, fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center)
                    }
                }
            }
        }
    }
}

@Composable
private fun ShareScanOverlay(frame: Rect, dark: Boolean, scanning: Boolean, modifier: Modifier) {
    val phase = if (scanning) rememberInfiniteTransition(label = "scan line").animateFloat(
        initialValue = 0f, targetValue = 1f, label = "scan position",
        animationSpec = infiniteRepeatable(tween(2600, easing = FastOutSlowInEasing), RepeatMode.Reverse),
    ) else null
    val accent = if (dark) Color(0xFF6FD3AE) else Color(0xFF7FC4F5)
    val lineCenter = if (dark) Color(0xFFD8FFF2) else Color(0xFFCFEAFF)
    Canvas(modifier) {
        val bounds = DrawRect(frame.left.toFloat(), frame.top.toFloat(), frame.right.toFloat(), frame.bottom.toFloat())
        val radius = minOf(28.dp.toPx(), bounds.width / 4)
        val mask = Path().apply {
            fillType = PathFillType.EvenOdd
            addRect(DrawRect(Offset.Zero, size))
            addRoundRect(RoundRect(bounds, CornerRadius(radius)))
        }
        drawPath(mask, if (dark) Color(0x9E04080E) else Color(0x75101A28))
        drawRect(Brush.verticalGradient(listOf(Color(0x57000000), Color.Transparent), endY = 120.dp.toPx()))
        drawRoundRect(Color.White.copy(alpha = 0.35f), bounds.topLeft, bounds.size, CornerRadius(radius),
            style = Stroke(1.5.dp.toPx()))

        val length = minOf(44.dp.toPx(), bounds.width / 3)
        val left = bounds.left
        val top = bounds.top
        val corner = Path().apply {
            moveTo(left, top + length)
            arcTo(DrawRect(left, top, left + radius * 2, top + radius * 2), 180f, 90f, false)
            lineTo(left + length, top)
        }
        for (x in listOf(1f, -1f)) for (y in listOf(1f, -1f)) {
            scale(x, y, pivot = bounds.center) {
                drawPath(corner, accent.copy(alpha = 0.24f), style = Stroke(9.dp.toPx(), cap = StrokeCap.Round))
                drawPath(corner, accent, style = Stroke(5.dp.toPx(), cap = StrokeCap.Round))
            }
        }

        val lineInset = minOf(16.dp.toPx(), bounds.width / 4)
        val lineX = bounds.left + lineInset
        val lineWidth = bounds.width - lineInset * 2
        val lineY = bounds.top + lineInset + (bounds.height - lineInset * 2) * (phase?.value ?: 0f)
        drawRoundRect(Brush.horizontalGradient(listOf(Color.Transparent, accent.copy(alpha = 0.36f), Color.Transparent),
            lineX, lineX + lineWidth), Offset(lineX, lineY - 4.dp.toPx()), Size(lineWidth, 8.dp.toPx()), CornerRadius(4.dp.toPx()))
        drawRoundRect(Brush.horizontalGradient(0f to Color.Transparent, 0.25f to accent, 0.5f to lineCenter,
            0.75f to accent, 1f to Color.Transparent, startX = lineX, endX = lineX + lineWidth),
            Offset(lineX, lineY - 1.5.dp.toPx()), Size(lineWidth, 3.dp.toPx()), CornerRadius(1.5.dp.toPx()))
    }
}
