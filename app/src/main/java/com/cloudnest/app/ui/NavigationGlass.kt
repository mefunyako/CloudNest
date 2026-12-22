package com.cloudnest.app.ui

import android.graphics.RenderEffect as AndroidRenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp

internal val LocalBottomClearance = compositionLocalOf { 0.dp }

@Composable
internal fun NavigationGlass(
    modifier: Modifier, backdrop: GraphicsLayer?, backdropOrigin: () -> Offset, liquid: Boolean,
    content: @Composable BoxScope.() -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val dark = colors.surface.luminance() < 0.5f
    val density = LocalDensity.current.density
    var size by remember { mutableStateOf(IntSize.Zero) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    val effect = remember(backdrop, density, liquid, size) {
        if (backdrop != null && size.width > 0 && size.height > 0 && Build.VERSION.SDK_INT >= 31) {
            val blurRadius = density * when {
                liquid -> 3f
                Build.VERSION.SDK_INT >= 33 -> 13f
                else -> 28f
            }
            val blur = AndroidRenderEffect.createBlurEffect(blurRadius, blurRadius, Shader.TileMode.CLAMP)
            val material = if (Build.VERSION.SDK_INT >= 33) {
                runCatching {
                    if (liquid) liquidEffect(size, density, blur) else frostedEffect(size, density, blur)
                }.getOrDefault(blur)
            } else blur
            material.asComposeRenderEffect()
        } else null
    }
    val haze = when {
        effect == null -> if (liquid) 0.66f else 0.99f
        liquid -> if (dark) 0.63f else 0.68f
        else -> if (dark) 0.92f else 0.96f
    }
    val materialColor = if (dark) colors.surface else Color(0xFFFBFBF9)
    val edge = if (liquid) Brush.verticalGradient(listOf(
        Color.White.copy(alpha = if (dark) 0.65f else 0.98f),
        colors.outline.copy(alpha = 0.72f),
        if (dark) colors.outline.copy(alpha = 0.60f) else colors.outlineVariant,
    )) else Brush.verticalGradient(listOf(colors.outlineVariant, colors.outlineVariant))

    Box(modifier.onSizeChanged { size = it }.onGloballyPositioned { coordinates ->
        // The blur is recorded from the parent viewport, so keep this offset local to it.
        offset = coordinates.positionInRoot()
    }.clip(CircleShape)) {
        if (effect != null && backdrop != null) {
            Box(Modifier.matchParentSize().navigationBackdrop(backdrop, effect) { offset - backdropOrigin() })
        }
        Box(Modifier.matchParentSize().background(materialColor.copy(alpha = haze)))
        if (liquid) {
            Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(
                Color.White.copy(alpha = if (dark) 0.13f else 0.3f), Color.Transparent, colors.primary.copy(alpha = 0.05f),
            ))))
        }
        Box(Modifier.matchParentSize().border(1.dp, edge, CircleShape))
        content()
    }
}

private fun Modifier.navigationBackdrop(layer: GraphicsLayer, effect: RenderEffect, offset: () -> Offset) =
    graphicsLayer { renderEffect = effect }.drawBehind {
        val position = offset()
        translate(-position.x, -position.y) { drawLayer(layer) }
    }

@RequiresApi(33)
private fun frostedEffect(size: IntSize, density: Float, blur: AndroidRenderEffect): AndroidRenderEffect {
    val shader = RuntimeShader("""
        uniform shader backdrop;
        uniform float tile;
        uniform float2 extent;

        half4 main(float2 p) {
            float2 samplePoint = (floor(p / tile) + 0.5) * tile;
            return backdrop.eval(min(samplePoint, extent - float2(0.5)));
        }
    """.trimIndent())
    shader.setFloatUniform("tile", 11f * density)
    shader.setFloatUniform("extent", size.width.toFloat(), size.height.toFloat())
    return AndroidRenderEffect.createChainEffect(
        AndroidRenderEffect.createRuntimeShaderEffect(shader, "backdrop"), blur,
    )
}

@RequiresApi(33)
private fun liquidEffect(size: IntSize, density: Float, blur: AndroidRenderEffect): AndroidRenderEffect {
    val shader = RuntimeShader("""
        uniform shader backdrop;
        uniform float2 center;
        uniform float bend;

        half4 main(float2 p) {
            float2 delta = p - center;
            float segment = max(center.x - center.y, 0.0);
            float2 normal = float2(delta.x - clamp(delta.x, -segment, segment), delta.y);
            float radius = length(normal);
            float rim = smoothstep(center.y * 0.5, center.y, radius);
            float2 samplePoint = p - normal * (bend * rim / max(radius, 1.0));
            return backdrop.eval(samplePoint);
        }
    """.trimIndent())
    shader.setFloatUniform("center", size.width / 2f, size.height / 2f)
    shader.setFloatUniform("bend", 9f * density)
    return AndroidRenderEffect.createChainEffect(
        AndroidRenderEffect.createRuntimeShaderEffect(shader, "backdrop"), blur,
    )
}
