package com.rexmusic.app.ui.components

import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.MutatorMutex
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastCoerceAtMost
import androidx.compose.ui.util.fastCoerceIn
import androidx.compose.ui.util.fastFirstOrNull
import androidx.compose.ui.util.fastRoundToInt
import androidx.compose.ui.util.lerp
import com.kyant.backdrop.RuntimeShader
import com.kyant.backdrop.asComposeShader
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberBackdrop
import com.kyant.backdrop.backdrops.rememberCombinedBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.isRuntimeShaderSupported
import com.kyant.backdrop.shadow.InnerShadow
import com.kyant.backdrop.shadow.Shadow
import com.kyant.shapes.Capsule
import com.rexmusic.app.domain.model.LiquidGlassQuality
import com.rexmusic.app.ui.theme.LocalRexGlassEnv
import com.rexmusic.app.ui.theme.RexColors
import com.rexmusic.app.ui.theme.RexLiquidGlassTokens
import com.rexmusic.app.ui.theme.adaptiveLiquidGlass
import com.rexmusic.app.ui.theme.clampRefractionHeightPx
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tanh

/**
 * Multi-pointer aware drag gesture inspector modeled directly on Kyant0 AndroidLiquidGlass 2.0.2.
 */
suspend fun PointerInputScope.rexInspectDragGestures(
    onDragStart: (down: PointerInputChange) -> Unit = {},
    onDragEnd: (change: PointerInputChange) -> Unit = {},
    onDragCancel: () -> Unit = {},
    onDrag: (change: PointerInputChange, dragAmount: Offset) -> Unit
) {
    awaitEachGesture {
        val initialDown = awaitFirstDown(false, PointerEventPass.Initial)
        val down = awaitFirstDown(false)
        onDragStart(down)
        onDrag(initialDown, Offset.Zero)
        val upEvent = rexDragLoop(
            pointerId = initialDown.id,
            onDrag = { onDrag(it, it.positionChange()) }
        )
        if (upEvent == null) {
            onDragCancel()
        } else {
            onDragEnd(upEvent)
        }
    }
}

private suspend inline fun AwaitPointerEventScope.rexDragLoop(
    pointerId: PointerId,
    onDrag: (PointerInputChange) -> Unit
): PointerInputChange? {
    val isPointerUp = currentEvent.changes.fastFirstOrNull { it.id == pointerId }?.pressed != true
    if (isPointerUp) return null
    var pointer = pointerId
    while (true) {
        val change = rexAwaitDragOrUp(pointer) ?: return null
        if (change.isConsumed) return null
        if (change.changedToUpIgnoreConsumed()) return change
        onDrag(change)
        pointer = change.id
    }
}

private suspend inline fun AwaitPointerEventScope.rexAwaitDragOrUp(
    pointerId: PointerId
): PointerInputChange? {
    var pointer = pointerId
    while (true) {
        val event = awaitPointerEvent()
        val dragEvent = event.changes.fastFirstOrNull { it.id == pointer } ?: return null
        if (dragEvent.changedToUpIgnoreConsumed()) {
            val otherDown = event.changes.fastFirstOrNull { it.pressed }
            if (otherDown == null) {
                return dragEvent
            } else {
                pointer = otherDown.id
            }
        } else if (dragEvent.previousPosition != dragEvent.position) {
            return dragEvent
        }
    }
}

/**
 * Velocity-driven spring animation powering fluid droplet stretch/squish and drag-slide across
 * liquid glass docks, sliders, and toggles.
 */
class RexDampedDragAnimation(
    private val animationScope: CoroutineScope,
    val initialValue: Float,
    val valueRange: ClosedFloatingPointRange<Float>,
    val visibilityThreshold: Float,
    val initialScale: Float,
    val pressedScale: Float,
    val onDragStarted: RexDampedDragAnimation.(position: Offset) -> Unit,
    val onDragStopped: RexDampedDragAnimation.() -> Unit,
    val onDrag: RexDampedDragAnimation.(size: IntSize, dragAmount: Offset) -> Unit
) {
    private val valueAnimationSpec = spring(1f, 950f, visibilityThreshold)
    private val velocityAnimationSpec = spring(0.5f, 300f, visibilityThreshold * 10f)
    private val pressProgressAnimationSpec = spring(1f, 900f, 0.001f)
    private val scaleXAnimationSpec = spring(0.62f, 260f, 0.001f)
    private val scaleYAnimationSpec = spring(0.72f, 260f, 0.001f)

    private val valueAnimation = Animatable(initialValue, visibilityThreshold)
    private val velocityAnimation = Animatable(0f, 5f)
    private val pressProgressAnimation = Animatable(0f, 0.001f)
    private val scaleXAnimation = Animatable(initialScale, 0.001f)
    private val scaleYAnimation = Animatable(initialScale, 0.001f)

    private val mutatorMutex = MutatorMutex()
    private val velocityTracker = VelocityTracker()

    val value: Float get() = valueAnimation.value
    val progress: Float
        get() {
            val span = (valueRange.endInclusive - valueRange.start).takeIf { it > 0f } ?: 1f
            return ((value - valueRange.start) / span).fastCoerceIn(0f, 1f)
        }
    val targetValue: Float get() = valueAnimation.targetValue
    val pressProgress: Float get() = pressProgressAnimation.value
    val scaleX: Float get() = scaleXAnimation.value
    val scaleY: Float get() = scaleYAnimation.value
    val velocity: Float get() = velocityAnimation.value

    val modifier: Modifier = Modifier.pointerInput(Unit) {
        rexInspectDragGestures(
            onDragStart = { down ->
                onDragStarted(down.position)
                press()
            },
            onDragEnd = {
                onDragStopped()
                release()
            },
            onDragCancel = {
                onDragStopped()
                release()
            }
        ) { _, dragAmount ->
            onDrag(size, dragAmount)
        }
    }

    fun press() {
        velocityTracker.resetTracking()
        animationScope.launch {
            launch { pressProgressAnimation.animateTo(1f, pressProgressAnimationSpec) }
            launch { scaleXAnimation.animateTo(pressedScale, scaleXAnimationSpec) }
            launch { scaleYAnimation.animateTo(pressedScale, scaleYAnimationSpec) }
        }
    }

    fun release() {
        animationScope.launch {
            withFrameNanos { }
            if (value != targetValue) {
                val threshold = (valueRange.endInclusive - valueRange.start) * 0.025f
                snapshotFlow { valueAnimation.value }
                    .filter { abs(it - valueAnimation.targetValue) <= threshold }
                    .first()
            }
            launch { pressProgressAnimation.animateTo(0f, pressProgressAnimationSpec) }
            launch { scaleXAnimation.animateTo(initialScale, scaleXAnimationSpec) }
            launch { scaleYAnimation.animateTo(initialScale, scaleYAnimationSpec) }
        }
    }

    fun updateValue(value: Float) {
        val target = value.coerceIn(valueRange)
        animationScope.launch {
            valueAnimation.animateTo(target, valueAnimationSpec) { updateVelocity() }
        }
    }

    fun animateToValue(value: Float) {
        animationScope.launch {
            mutatorMutex.mutate {
                press()
                val target = value.coerceIn(valueRange)
                launch { valueAnimation.animateTo(target, valueAnimationSpec) }
                if (velocity != 0f) {
                    launch { velocityAnimation.animateTo(0f, velocityAnimationSpec) }
                }
                release()
            }
        }
    }

    private fun updateVelocity() {
        velocityTracker.addPosition(System.currentTimeMillis(), Offset(value, 0f))
        val span = (valueRange.endInclusive - valueRange.start).takeIf { it > 0f } ?: 1f
        val targetVel = velocityTracker.calculateVelocity().x / span
        animationScope.launch { velocityAnimation.animateTo(targetVel, velocityAnimationSpec) }
    }
}

/**
 * Interactive touch-following specular radial light powered by AGSL RuntimeShader on Android 13+
 * and clean additive light fallback on older hardware or non-shader tiers.
 */
class RexInteractiveHighlight(
    val animationScope: CoroutineScope,
    enableRuntimeShader: Boolean,
    val position: (size: Size, offset: Offset) -> Offset = { _, offset -> offset }
) {
    private val pressProgressSpec = spring(0.5f, 300f, 0.001f)
    private val positionSpec = spring(0.5f, 300f, Offset.VisibilityThreshold)

    private val pressProgressAnimation = Animatable(0f, 0.001f)
    private val positionAnimation = Animatable(Offset.Zero, Offset.VectorConverter, Offset.VisibilityThreshold)

    private var startPosition = Offset.Zero
    val pressProgress: Float get() = pressProgressAnimation.value
    val offset: Offset get() = positionAnimation.value - startPosition

    private val enableShader = enableRuntimeShader &&
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        isRuntimeShaderSupported()

    private val shader: RuntimeShader? by lazy(LazyThreadSafetyMode.NONE) {
        if (!enableShader) return@lazy null
        runCatching {
            RuntimeShader(
                """
uniform float2 size;
layout(color) uniform half4 color;
uniform float radius;
uniform float2 position;

half4 main(float2 coord) {
    float dist = distance(coord, position);
    float intensity = smoothstep(radius, radius * 0.45, dist);
    return color * intensity;
}"""
            )
        }.getOrNull()
    }

    val modifier: Modifier = Modifier.drawWithContent {
        val progress = pressProgressAnimation.value
        if (progress > 0.002f) {
            val activeShader = shader
            if (activeShader != null) {
                drawRect(Color.White.copy(alpha = 0.07f * progress), blendMode = BlendMode.Plus)
                activeShader.apply {
                    val pos = position(size, positionAnimation.value)
                    setFloatUniform("size", size.width, size.height)
                    setColorUniform("color", Color.White.copy(alpha = 0.16f * progress))
                    setFloatUniform("radius", size.minDimension * 1.55f)
                    setFloatUniform(
                        "position",
                        pos.x.fastCoerceIn(0f, size.width.coerceAtLeast(1f)),
                        pos.y.fastCoerceIn(0f, size.height.coerceAtLeast(1f))
                    )
                }
                drawRect(ShaderBrush(activeShader.asComposeShader()), blendMode = BlendMode.Plus)
            } else {
                drawRect(Color.White.copy(alpha = 0.18f * progress), blendMode = BlendMode.Plus)
            }
        }
        drawContent()
    }

    val gestureModifier: Modifier = Modifier.pointerInput(animationScope) {
        rexInspectDragGestures(
            onDragStart = { down ->
                startPosition = down.position
                animationScope.launch {
                    launch { pressProgressAnimation.animateTo(1f, pressProgressSpec) }
                    launch { positionAnimation.snapTo(startPosition) }
                }
            },
            onDragEnd = {
                animationScope.launch {
                    launch { pressProgressAnimation.animateTo(0f, pressProgressSpec) }
                    launch { positionAnimation.animateTo(startPosition, positionSpec) }
                }
            },
            onDragCancel = {
                animationScope.launch {
                    launch { pressProgressAnimation.animateTo(0f, pressProgressSpec) }
                    launch { positionAnimation.animateTo(startPosition, positionSpec) }
                }
            }
        ) { change, _ ->
            animationScope.launch { positionAnimation.snapTo(change.position) }
        }
    }
}

@Composable
fun RexLiquidButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = Color.Unspecified,
    surfaceColor: Color = Color.Unspecified,
    height: Dp = 46.dp,
    horizontalPadding: Dp = 18.dp,
    isOverlaySurface: Boolean = false,
    content: @Composable RowScope.() -> Unit
) {
    val env = LocalRexGlassEnv.current
    if (env.isMaterial3) {
        val m3Bg = when {
            surfaceColor.isSpecified && surfaceColor.alpha >= 0.85f -> surfaceColor
            tint.isSpecified -> tint
            else -> MaterialTheme.colorScheme.secondaryContainer
        }
        Row(
            modifier = modifier
                .alpha(if (enabled) 1f else 0.45f)
                .height(height)
                .clip(CircleShape)
                .background(m3Bg, CircleShape)
                .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
                .padding(horizontal = horizontalPadding),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
            content = content
        )
        return
    }
    val canShader = env.isLiquidGlass &&
        env.liveShadersEnabled &&
        env.quality == LiquidGlassQuality.FULL_REFRACTION &&
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        isRuntimeShaderSupported()
    val glassBackdrop = if (canShader) env.backdropFor(isOverlaySurface) else null
    val useFullGlass = glassBackdrop != null
    val isInteractive = enabled && !env.reducedMotion
    val scope = rememberCoroutineScope()
    val highlight = remember(scope, useFullGlass) {
        RexInteractiveHighlight(scope, enableRuntimeShader = useFullGlass)
    }

    val capsuleShape = remember { Capsule() }
    val perfBorderBrush = remember(env.accentColor, env.isLightTheme) {
        RexLiquidGlassTokens.frostedBorderBrush(env.accentColor, env.isLightTheme)
    }
    val baseMod = modifier
        .alpha(if (enabled) 1f else 0.45f)
        .then(
            if (glassBackdrop != null) {
                Modifier.drawBackdrop(
                    backdrop = glassBackdrop,
                    shape = { capsuleShape },
                    effects = {
                        vibrancy()
                        blur(
                            if (isOverlaySurface) {
                                RexLiquidGlassTokens.BUTTON_BLUR_OVERLAY_DP.dp.toPx()
                            } else {
                                RexLiquidGlassTokens.BUTTON_BLUR_DP.dp.toPx()
                            }
                        )
                        if (size.width > 4f && size.height > 4f) {
                            lens(
                                refractionHeight = clampRefractionHeightPx(
                                    rawPx = RexLiquidGlassTokens.BUTTON_REFRACTION_HEIGHT_DP.dp.toPx(),
                                    minDimensionPx = size.minDimension
                                ),
                                refractionAmount = RexLiquidGlassTokens.BUTTON_REFRACTION_AMOUNT_DP.dp.toPx(),
                                depthEffect = true,
                                chromaticAberration = true
                            )
                        }
                    },
                    highlight = {
                        Highlight.Default.copy(alpha = RexLiquidGlassTokens.BUTTON_HIGHLIGHT_ALPHA)
                    },
                    innerShadow = {
                        val p = highlight.pressProgress
                        InnerShadow(
                            radius = (RexLiquidGlassTokens.BUTTON_INNER_SHADOW_REST_RADIUS_DP +
                                RexLiquidGlassTokens.BUTTON_INNER_SHADOW_PRESS_DELTA_RADIUS_DP * p).dp,
                            color = Color.White,
                            alpha = (RexLiquidGlassTokens.BUTTON_INNER_SHADOW_REST_ALPHA +
                                RexLiquidGlassTokens.BUTTON_INNER_SHADOW_PRESS_DELTA_ALPHA * p).coerceIn(0f, 0.92f)
                        )
                    },
                    layerBlock = if (isInteractive) {
                        {
                            val width = size.width.coerceAtLeast(1f)
                            val heightPx = size.height.coerceAtLeast(1f)
                            val progress = highlight.pressProgress
                            val scaleVal = lerp(1f, 1f + 4f.dp.toPx() / heightPx, progress)
                            val maxOffset = size.minDimension.coerceAtLeast(1f)
                            val offset = highlight.offset
                            translationX = maxOffset * tanh(0.05f * offset.x / maxOffset)
                            translationY = maxOffset * tanh(0.05f * offset.y / maxOffset)
                            val maxDragScale = 4f.dp.toPx() / heightPx
                            val offsetAngle = atan2(offset.y, offset.x)
                            scaleX = scaleVal + maxDragScale * abs(cos(offsetAngle) * offset.x / size.maxDimension.coerceAtLeast(1f)) * (width / heightPx).fastCoerceAtMost(1f)
                            scaleY = scaleVal + maxDragScale * abs(sin(offsetAngle) * offset.y / size.maxDimension.coerceAtLeast(1f)) * (heightPx / width).fastCoerceAtMost(1f)
                        }
                    } else null,
                    onDrawSurface = {
                        val bottomAnchorBase = when {
                            env.isLightTheme -> RexColors.LavenderCloudSecondary
                            env.amoledPureBlack -> Color.Black
                            else -> RexColors.DeepOceanBase
                        }
                        if (tint.isSpecified) {
                            drawRect(tint, blendMode = BlendMode.Hue)
                            val midAlpha = if (tint.alpha < 0.25f) {
                                tint.alpha
                            } else {
                                RexLiquidGlassTokens.BUTTON_TINT_ALPHA
                            }
                            drawRect(
                                Brush.verticalGradient(
                                    colors = listOf(
                                        Color.White.copy(alpha = if (env.isLightTheme) 0.50f else RexLiquidGlassTokens.BUTTON_TOP_SHEEN_ALPHA),
                                        tint.copy(alpha = midAlpha),
                                        tint.copy(alpha = midAlpha * 0.6f)
                                            .compositeOver(bottomAnchorBase)
                                            .copy(alpha = RexLiquidGlassTokens.BUTTON_BOTTOM_ANCHOR_ALPHA)
                                    )
                                )
                            )
                        } else if (!surfaceColor.isSpecified) {
                            val midTint = if (env.isLightTheme) RexColors.LavenderCloudSurface else if (env.amoledPureBlack) Color(0xFF0A0F18) else RexColors.DeepOceanMid
                            drawRect(
                                Brush.verticalGradient(
                                    colors = listOf(
                                        Color.White.copy(alpha = if (env.isLightTheme) 0.52f else RexLiquidGlassTokens.BUTTON_TOP_SHEEN_ALPHA),
                                        midTint.copy(alpha = RexLiquidGlassTokens.BUTTON_TINT_ALPHA),
                                        bottomAnchorBase.copy(alpha = RexLiquidGlassTokens.BUTTON_BOTTOM_ANCHOR_ALPHA)
                                    )
                                )
                            )
                        }
                        if (surfaceColor.isSpecified) {
                            drawRect(surfaceColor)
                        }
                    }
                )
            } else if (env.isVinylStudio) {
                val fillColor = when {
                    surfaceColor.isSpecified -> surfaceColor
                    tint.isSpecified -> {
                        if (tint.luminance() > 0.45f) {
                            tint.copy(alpha = 0.72f).compositeOver(Color(0xFF1F2126))
                        } else {
                            tint.copy(alpha = 0.94f)
                        }
                    }
                    else -> Color(0xFF24262A)
                }
                Modifier
                    .shadow(4.dp, capsuleShape, clip = false)
                    .clip(capsuleShape)
                    .background(fillColor, capsuleShape)
                    .border(
                        BorderStroke(1.dp, Color.White.copy(alpha = if (env.isLightTheme) 0.14f else 0.20f)),
                        capsuleShape
                    )
            } else if (tint.isSpecified && tint.alpha >= 0.20f && !surfaceColor.isSpecified) {
                val frostedColors = RexLiquidGlassTokens.frostedSurfaceColors(
                    tint = tint,
                    amoledPureBlack = env.amoledPureBlack,
                    isLightTheme = env.isLightTheme,
                    isHazeBacked = false
                )
                val accentBrush = Brush.verticalGradient(
                    colors = listOf(
                        tint.copy(alpha = 0.62f).compositeOver(frostedColors[0]).copy(alpha = frostedColors[0].alpha),
                        tint.copy(alpha = 0.72f).compositeOver(frostedColors[1]).copy(alpha = frostedColors[1].alpha),
                        tint.copy(alpha = 0.56f).compositeOver(frostedColors[2]).copy(alpha = frostedColors[2].alpha)
                    )
                )
                Modifier
                    .clip(capsuleShape)
                    .background(accentBrush, capsuleShape)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.White.copy(alpha = RexLiquidGlassTokens.PERF_INNER_SHEEN_TOP_ALPHA),
                                Color.Transparent,
                                Color.White.copy(alpha = RexLiquidGlassTokens.PERF_INNER_SHEEN_BOTTOM_ALPHA)
                            )
                        ),
                        capsuleShape
                    )
                    .border(BorderStroke(RexLiquidGlassTokens.PERF_BORDER_WIDTH_DP.dp, perfBorderBrush), capsuleShape)
            } else {
                Modifier.adaptiveLiquidGlass(
                    shape = capsuleShape,
                    tint = if (surfaceColor.isSpecified) surfaceColor
                    else if (tint.isSpecified) tint
                    else Color(0xFF14223B).copy(alpha = RexLiquidGlassTokens.BUTTON_TINT_ALPHA),
                    blurRadius = RexLiquidGlassTokens.PERF_HAZE_BLUR_DP.dp,
                    isOverlaySurface = isOverlaySurface
                )
            }
        )
        .clickable(
            enabled = enabled,
            interactionSource = null,
            indication = if (isInteractive && useFullGlass) null else LocalIndication.current,
            role = Role.Button,
            onClick = onClick
        )
        .then(
            if (isInteractive) {
                Modifier
                    .then(highlight.modifier)
                    .then(highlight.gestureModifier)
            } else Modifier
        )
        .height(height)
        .padding(horizontal = horizontalPadding)

    Row(
        modifier = baseMod,
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
        content = content
    )
}

@Composable
fun RexLiquidIconCircle(
    onClick: () -> Unit,
    size: Dp = 44.dp,
    tint: Color = Color.Unspecified,
    surfaceColor: Color = Color(0xFF101829).copy(alpha = 0.48f),
    isOverlaySurface: Boolean = false,
    elevatedShadow: Boolean = false,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val env = LocalRexGlassEnv.current
    if (env.isMaterial3) {
        val m3Fill = when {
            tint.isSpecified -> tint
            surfaceColor.isSpecified && surfaceColor.alpha >= 0.8f -> surfaceColor
            else -> MaterialTheme.colorScheme.secondaryContainer
        }
        Box(
            modifier = modifier
                .size(size)
                .clip(CircleShape)
                .background(m3Fill, CircleShape)
                .clickable(role = Role.Button, onClick = onClick),
            contentAlignment = Alignment.Center,
            content = content
        )
        return
    }
    val canShader = env.isLiquidGlass &&
        env.liveShadersEnabled &&
        env.quality == LiquidGlassQuality.FULL_REFRACTION &&
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        isRuntimeShaderSupported()
    val glassBackdrop = if (canShader) env.backdropFor(isOverlaySurface) else null
    val useFullGlass = glassBackdrop != null
    val isInteractive = !env.reducedMotion
    val scope = rememberCoroutineScope()
    val highlight = remember(scope, useFullGlass) {
        RexInteractiveHighlight(scope, enableRuntimeShader = useFullGlass)
    }
    val capsuleShape = remember { Capsule() }
    val perfBorderBrush = remember(env.accentColor, env.isLightTheme) {
        RexLiquidGlassTokens.frostedBorderBrush(env.accentColor, env.isLightTheme)
    }

    Box(
        modifier = modifier
            .size(size)
            .then(
                if (glassBackdrop != null) {
                    Modifier.drawBackdrop(
                        backdrop = glassBackdrop,
                        shape = { capsuleShape },
                        effects = {
                            vibrancy()
                            blur(
                                if (isOverlaySurface) {
                                    RexLiquidGlassTokens.ICON_CIRCLE_BLUR_OVERLAY_DP.dp.toPx()
                                } else {
                                    RexLiquidGlassTokens.ICON_CIRCLE_BLUR_DP.dp.toPx()
                                }
                            )
                            if (this.size.width > 4f && this.size.height > 4f) {
                                lens(
                                    refractionHeight = clampRefractionHeightPx(
                                        rawPx = RexLiquidGlassTokens.ICON_CIRCLE_REFRACTION_HEIGHT_DP.dp.toPx(),
                                        minDimensionPx = this.size.minDimension
                                    ),
                                    refractionAmount = RexLiquidGlassTokens.ICON_CIRCLE_REFRACTION_AMOUNT_DP.dp.toPx(),
                                    depthEffect = true,
                                    chromaticAberration = true
                                )
                            }
                        },
                        highlight = {
                            Highlight.Default.copy(alpha = RexLiquidGlassTokens.ICON_CIRCLE_HIGHLIGHT_ALPHA)
                        },
                        shadow = if (elevatedShadow) {
                            { Shadow(radius = 12.dp, color = Color.Black.copy(alpha = 0.36f)) }
                        } else null,
                        innerShadow = {
                            val p = highlight.pressProgress
                            InnerShadow(
                                radius = (RexLiquidGlassTokens.ICON_CIRCLE_INNER_SHADOW_REST_RADIUS_DP +
                                    RexLiquidGlassTokens.ICON_CIRCLE_INNER_SHADOW_PRESS_DELTA_RADIUS_DP * p).dp,
                                color = Color.White,
                                alpha = (RexLiquidGlassTokens.ICON_CIRCLE_INNER_SHADOW_REST_ALPHA +
                                    RexLiquidGlassTokens.ICON_CIRCLE_INNER_SHADOW_PRESS_DELTA_ALPHA * p).coerceIn(0f, 0.92f)
                            )
                        },
                        layerBlock = if (isInteractive) {
                            {
                                val p = highlight.pressProgress
                                val s = lerp(1f, 1.09f, p)
                                scaleX = s
                                scaleY = s
                            }
                        } else null,
                        onDrawSurface = {
                            val bottomAnchorBase = when {
                                env.isLightTheme -> RexColors.LavenderCloudSecondary
                                env.amoledPureBlack -> Color.Black
                                else -> RexColors.DeepOceanBase
                            }
                            if (tint.isSpecified) {
                                drawRect(tint, blendMode = BlendMode.Hue)
                                val midAlpha = if (tint.alpha < 0.25f) {
                                    tint.alpha
                                } else {
                                    RexLiquidGlassTokens.ICON_CIRCLE_TINT_ALPHA
                                }
                                drawRect(
                                    Brush.verticalGradient(
                                        colors = listOf(
                                            Color.White.copy(alpha = if (env.isLightTheme) 0.52f else RexLiquidGlassTokens.ICON_CIRCLE_TOP_SHEEN_ALPHA),
                                            tint.copy(alpha = midAlpha),
                                            tint.copy(alpha = midAlpha * 0.6f)
                                                .compositeOver(bottomAnchorBase)
                                                .copy(alpha = RexLiquidGlassTokens.ICON_CIRCLE_BOTTOM_ANCHOR_ALPHA)
                                        )
                                    )
                                )
                            } else {
                                val midAlpha = RexLiquidGlassTokens.resolveQualityMidAlpha(
                                    surfaceColor.alpha,
                                    isOverlaySurface
                                )
                                drawRect(
                                    Brush.verticalGradient(
                                        colors = listOf(
                                            Color.White.copy(alpha = if (env.isLightTheme) 0.52f else RexLiquidGlassTokens.ICON_CIRCLE_TOP_SHEEN_ALPHA),
                                            surfaceColor.copy(alpha = midAlpha),
                                            bottomAnchorBase.copy(alpha = RexLiquidGlassTokens.ICON_CIRCLE_BOTTOM_ANCHOR_ALPHA)
                                        )
                                    )
                                )
                            }
                        }
                    )
                } else if (env.isVinylStudio) {
                    val fillColor = if (tint.isSpecified) {
                        tint.copy(alpha = tint.alpha.coerceAtLeast(0.94f))
                    } else if (env.isLightTheme) {
                        Color(0xFF232426)
                    } else {
                        Color(0xFF34363C)
                    }
                    val rimColor = if (env.isLightTheme) {
                        Color.Black.copy(alpha = 0.16f)
                    } else {
                        Color.White.copy(alpha = 0.18f)
                    }
                    Modifier
                        .shadow(elevation = if (elevatedShadow) 8.dp else 4.dp, shape = CircleShape, clip = false)
                        .clip(CircleShape)
                        .background(fillColor, CircleShape)
                        .border(BorderStroke(0.9.dp, rimColor), CircleShape)
                } else if (tint.isSpecified && tint.alpha >= 0.20f) {
                    val frostedColors = RexLiquidGlassTokens.frostedSurfaceColors(
                        tint = tint,
                        amoledPureBlack = env.amoledPureBlack,
                        isLightTheme = env.isLightTheme,
                        isHazeBacked = false
                    )
                    val accentBrush = Brush.verticalGradient(
                        colors = listOf(
                            tint.copy(alpha = 0.62f).compositeOver(frostedColors[0]).copy(alpha = frostedColors[0].alpha),
                            tint.copy(alpha = 0.72f).compositeOver(frostedColors[1]).copy(alpha = frostedColors[1].alpha),
                            tint.copy(alpha = 0.56f).compositeOver(frostedColors[2]).copy(alpha = frostedColors[2].alpha)
                        )
                    )
                    Modifier
                        .let { mod ->
                            if (elevatedShadow) mod.shadow(10.dp, CircleShape, clip = false) else mod
                        }
                        .clip(CircleShape)
                        .background(accentBrush, CircleShape)
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    Color.White.copy(alpha = RexLiquidGlassTokens.PERF_INNER_SHEEN_TOP_ALPHA),
                                    Color.Transparent,
                                    Color.White.copy(alpha = RexLiquidGlassTokens.PERF_INNER_SHEEN_BOTTOM_ALPHA)
                                )
                            ),
                            CircleShape
                        )
                        .border(BorderStroke(RexLiquidGlassTokens.PERF_BORDER_WIDTH_DP.dp, perfBorderBrush), CircleShape)
                } else {
                    Modifier.adaptiveLiquidGlass(
                        shape = capsuleShape,
                        tint = if (tint.isSpecified) tint else surfaceColor,
                        blurRadius = RexLiquidGlassTokens.PERF_HAZE_BLUR_DP.dp,
                        elevatedShadow = elevatedShadow,
                        isOverlaySurface = isOverlaySurface
                    )
                }
            )
            .clickable(
                interactionSource = null,
                indication = if (isInteractive && useFullGlass) null else LocalIndication.current,
                role = Role.Button,
                onClick = onClick
            )
            .then(
                if (isInteractive) {
                    Modifier
                        .then(highlight.modifier)
                        .then(highlight.gestureModifier)
                } else Modifier
            ),
        contentAlignment = Alignment.Center,
        content = content
    )
}

@Composable
fun RexLiquidSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    onValueChangeFinished: (() -> Unit)? = null,
    activeColor: Color = LocalRexGlassEnv.current.accentColor,
    trackColor: Color = Color.White.copy(alpha = 0.22f),
    isOverlaySurface: Boolean = false
) {
    val env = LocalRexGlassEnv.current
    if (env.isMaterial3) {
        Slider(
            value = value.coerceIn(valueRange),
            onValueChange = onValueChange,
            valueRange = valueRange,
            onValueChangeFinished = onValueChangeFinished,
            colors = SliderDefaults.colors(
                thumbColor = activeColor,
                activeTrackColor = activeColor,
                inactiveTrackColor = MaterialTheme.colorScheme.surfaceVariant
            ),
            modifier = modifier.fillMaxWidth()
        )
        return
    }
    val canShader = env.isLiquidGlass &&
        env.liveShadersEnabled &&
        env.quality == LiquidGlassQuality.FULL_REFRACTION &&
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        isRuntimeShaderSupported()
    val glassBackdrop = if (canShader) env.backdropFor(isOverlaySurface) else null

    val span = (valueRange.endInclusive - valueRange.start).takeIf { it > 0f } ?: 1f
    val visibilityThreshold = (span * 0.002f).coerceAtLeast(0.0005f)
    val isLtr = LocalLayoutDirection.current == LayoutDirection.Ltr
    val animationScope = rememberCoroutineScope()
    var didDrag by remember { mutableStateOf(false) }
    val latestOnChange = remember(onValueChange) { onValueChange }
    val latestOnFinish = remember(onValueChangeFinished) { onValueChangeFinished }

    val trackBackdrop = rememberLayerBackdrop()
    val capsuleShape = remember { Capsule() }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(34.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        val trackWidth = constraints.maxWidth.coerceAtLeast(1)

        val dampedDragAnimation = remember(animationScope, valueRange) {
            RexDampedDragAnimation(
                animationScope = animationScope,
                initialValue = value.coerceIn(valueRange),
                valueRange = valueRange,
                visibilityThreshold = visibilityThreshold,
                initialScale = 1f,
                pressedScale = if (env.reducedMotion) 1.05f else 1.46f,
                onDragStarted = { didDrag = false },
                onDragStopped = {
                    if (didDrag) {
                        latestOnChange(targetValue)
                    }
                    latestOnFinish?.invoke()
                },
                onDrag = { _, dragAmount ->
                    if (!didDrag && dragAmount.x != 0f) didDrag = true
                    val delta = span * (dragAmount.x / trackWidth.toFloat())
                    val nextVal = (if (isLtr) targetValue + delta else targetValue - delta).coerceIn(valueRange)
                    updateValue(nextVal)
                    latestOnChange(nextVal)
                }
            )
        }

        LaunchedEffect(value, dampedDragAnimation) {
            val clamped = value.coerceIn(valueRange)
            if (abs(dampedDragAnimation.targetValue - clamped) > visibilityThreshold && dampedDragAnimation.pressProgress < 0.05f) {
                dampedDragAnimation.updateValue(clamped)
            }
        }

        Box(Modifier.layerBackdrop(trackBackdrop)) {
            Box(
                Modifier
                    .clip(capsuleShape)
                    .background(trackColor)
                    .pointerInput(animationScope, valueRange, trackWidth) {
                        detectTapGestures { position ->
                            val delta = span * (position.x / trackWidth.toFloat())
                            val targetVal = (if (isLtr) valueRange.start + delta else valueRange.endInclusive - delta)
                                .coerceIn(valueRange)
                            dampedDragAnimation.animateToValue(targetVal)
                            latestOnChange(targetVal)
                            latestOnFinish?.invoke()
                        }
                    }
                    .height(6.dp)
                    .fillMaxWidth()
            )

            Box(
                Modifier
                    .clip(capsuleShape)
                    .background(
                        Brush.horizontalGradient(
                            colors = listOf(activeColor.copy(alpha = 0.85f), activeColor)
                        )
                    )
                    .height(6.dp)
                    .layout { measurable, innerConstraints ->
                        val placeable = measurable.measure(innerConstraints)
                        val w = (innerConstraints.maxWidth * dampedDragAnimation.progress)
                            .fastRoundToInt()
                            .coerceIn(0, innerConstraints.maxWidth)
                        layout(w, placeable.height) {
                            placeable.place(0, 0)
                        }
                    }
            )
        }

        Box(
            Modifier
                .graphicsLayer {
                    val tx = (-size.width / 2f + trackWidth * dampedDragAnimation.progress)
                        .fastCoerceIn(-size.width / 4f, trackWidth - size.width * 3f / 4f)
                    translationX = if (isLtr) tx else -tx
                }
                .then(dampedDragAnimation.modifier)
                .then(
                    if (glassBackdrop != null) {
                        Modifier.drawBackdrop(
                            backdrop = rememberCombinedBackdrop(
                                glassBackdrop,
                                rememberBackdrop(trackBackdrop) { drawBackdrop ->
                                    val p = dampedDragAnimation.pressProgress
                                    val sx = lerp(2f / 3f, 1f, p)
                                    val sy = lerp(0f, 1f, p)
                                    scale(sx, sy) {
                                        drawBackdrop()
                                    }
                                }
                            ),
                            shape = { capsuleShape },
                            effects = {
                                val p = dampedDragAnimation.pressProgress
                                vibrancy()
                                blur(
                                    (RexLiquidGlassTokens.SLIDER_THUMB_BLUR_REST_DP -
                                        RexLiquidGlassTokens.SLIDER_THUMB_BLUR_PRESS_DELTA_DP * p).dp.toPx()
                                )
                                if (this.size.width > 4f && this.size.height > 4f) {
                                    lens(
                                        refractionHeight = clampRefractionHeightPx(
                                            rawPx = (RexLiquidGlassTokens.SLIDER_THUMB_REFRACTION_HEIGHT_REST_DP +
                                                RexLiquidGlassTokens.SLIDER_THUMB_REFRACTION_HEIGHT_PRESS_DELTA_DP * p).dp.toPx(),
                                            minDimensionPx = this.size.minDimension
                                        ),
                                        refractionAmount = (RexLiquidGlassTokens.SLIDER_THUMB_REFRACTION_AMOUNT_REST_DP +
                                            RexLiquidGlassTokens.SLIDER_THUMB_REFRACTION_AMOUNT_PRESS_DELTA_DP * p).dp.toPx(),
                                        depthEffect = true,
                                        chromaticAberration = true
                                    )
                                }
                            },
                            highlight = {
                                val p = dampedDragAnimation.pressProgress
                                Highlight.Default.copy(
                                    alpha = (RexLiquidGlassTokens.SLIDER_THUMB_HIGHLIGHT_REST_ALPHA +
                                        (1f - RexLiquidGlassTokens.SLIDER_THUMB_HIGHLIGHT_REST_ALPHA) * p).coerceIn(0f, 1f)
                                )
                            },
                            shadow = {
                                val p = dampedDragAnimation.pressProgress
                                Shadow(radius = 2.dp + 4.dp * p, color = Color.Black.copy(alpha = 0.22f + 0.16f * p))
                            },
                            innerShadow = {
                                val p = dampedDragAnimation.pressProgress
                                InnerShadow(
                                    radius = 2.dp + 3.dp * p,
                                    color = Color.White,
                                    alpha = (RexLiquidGlassTokens.SLIDER_THUMB_INNER_SHADOW_REST_ALPHA +
                                        (0.92f - RexLiquidGlassTokens.SLIDER_THUMB_INNER_SHADOW_REST_ALPHA) * p).coerceIn(0f, 0.92f)
                                )
                            },
                            layerBlock = {
                                scaleX = dampedDragAnimation.scaleX
                                scaleY = dampedDragAnimation.scaleY
                                val v = dampedDragAnimation.velocity / 10f
                                scaleX /= 1f - (v * 0.75f).fastCoerceIn(-0.2f, 0.2f)
                                scaleY *= 1f - (v * 0.25f).fastCoerceIn(-0.2f, 0.2f)
                            },
                            onDrawSurface = {
                                val p = dampedDragAnimation.pressProgress
                                drawRect(
                                    Brush.verticalGradient(
                                        colors = listOf(
                                            Color.White.copy(alpha = (0.56f - p * 0.28f).coerceIn(0.18f, 0.62f)),
                                            Color.White.copy(
                                                alpha = (RexLiquidGlassTokens.SLIDER_THUMB_WASH_REST_ALPHA - p * 0.26f)
                                                    .coerceIn(RexLiquidGlassTokens.SLIDER_THUMB_WASH_PRESS_MIN_ALPHA, 0.50f)
                                            ),
                                            activeColor.copy(alpha = (0.20f - p * 0.08f).coerceIn(0.08f, 0.24f))
                                        )
                                    )
                                )
                            }
                        )
                    } else if (env.isVinylStudio) {
                        val knobBg = if (env.isLightTheme) Color(0xFF232426) else Color(0xFFFAF8F4)
                        val knobBorder = if (env.isLightTheme) Color.White.copy(alpha = 0.65f) else Color(0xFF8C8F96)
                        Modifier
                            .graphicsLayer {
                                scaleX = dampedDragAnimation.scaleX
                                scaleY = dampedDragAnimation.scaleY
                            }
                            .clip(capsuleShape)
                            .background(knobBg)
                            .border(BorderStroke(1.dp, knobBorder), capsuleShape)
                    } else {
                        val frostedThumbBrush = Brush.verticalGradient(
                            colors = listOf(
                                Color(0xFFF6F9FF).copy(alpha = 0.90f),
                                Color(0xFFDAE5F5).copy(alpha = 0.84f),
                                Color(0xFFBFD0E9).copy(alpha = 0.88f)
                            )
                        )
                        val frostedThumbRim = Brush.linearGradient(
                            colors = listOf(
                                Color.White.copy(alpha = 0.92f),
                                activeColor.copy(alpha = 0.55f),
                                Color(0xFF94A3B8).copy(alpha = 0.45f)
                            )
                        )
                        Modifier
                            .graphicsLayer {
                                scaleX = dampedDragAnimation.scaleX
                                scaleY = dampedDragAnimation.scaleY
                            }
                            .shadow(3.dp, capsuleShape, clip = false)
                            .clip(capsuleShape)
                            .background(frostedThumbBrush, capsuleShape)
                            .border(BorderStroke(RexLiquidGlassTokens.PERF_BORDER_WIDTH_DP.dp, frostedThumbRim), capsuleShape)
                    }
                )
                .size(36.dp, 22.dp)
        )
    }
}

@Composable
fun RexLiquidToggle(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    activeColor: Color = RexColors.EmeraldGlow,
    isOverlaySurface: Boolean = false
) {
    val env = LocalRexGlassEnv.current
    if (env.isMaterial3) {
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                checkedTrackColor = activeColor
            ),
            modifier = modifier
        )
        return
    }
    val canShader = env.isLiquidGlass &&
        env.liveShadersEnabled &&
        env.quality == LiquidGlassQuality.FULL_REFRACTION &&
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        isRuntimeShaderSupported()
    val glassBackdrop = if (canShader) env.backdropFor(isOverlaySurface) else null

    val latestChecked by androidx.compose.runtime.rememberUpdatedState(checked)
    val latestOnCheckedChange by androidx.compose.runtime.rememberUpdatedState(onCheckedChange)

    val density = LocalDensity.current
    val isLtr = LocalLayoutDirection.current == LayoutDirection.Ltr
    val dragWidth = with(density) { 24f.dp.toPx() }
    val animationScope = rememberCoroutineScope()
    var fraction by remember { mutableFloatStateOf(if (checked) 1f else 0f) }

    val dampedDragAnimation = remember(animationScope) {
        RexDampedDragAnimation(
            animationScope = animationScope,
            initialValue = fraction,
            valueRange = 0f..1f,
            visibilityThreshold = 0.001f,
            initialScale = 1f,
            pressedScale = if (env.reducedMotion) 1.05f else 1.44f,
            onDragStarted = {},
            onDragStopped = {},
            onDrag = { _, _ -> }
        )
    }

    LaunchedEffect(dampedDragAnimation) {
        snapshotFlow { fraction }
            .collectLatest { f -> dampedDragAnimation.updateValue(f) }
    }
    LaunchedEffect(checked) {
        val target = if (checked) 1f else 0f
        if (target != fraction) {
            fraction = target
            dampedDragAnimation.animateToValue(target)
        }
    }

    val trackBackdrop = rememberLayerBackdrop()
    val trackColor = Color(0xFF787880).copy(alpha = 0.38f)
    val capsuleShape = remember { Capsule() }

    Box(
        modifier = modifier
            .semantics { role = Role.Switch }
            .pointerInput(dragWidth, isLtr) {
                val touchSlop = viewConfiguration.touchSlop
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    var totalDx = 0f
                    var totalDy = 0f
                    var isDragging = false
                    var cancelled = false
                    dampedDragAnimation.press()

                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.fastFirstOrNull { it.id == down.id }
                        if (change == null || change.changedToUpIgnoreConsumed()) {
                            break
                        }
                        val delta = change.position - change.previousPosition
                        totalDx += delta.x
                        totalDy += delta.y
                        if (!isDragging && (abs(totalDx) > touchSlop || abs(totalDy) > touchSlop)) {
                            if (abs(totalDy) > abs(totalDx) * 1.4f) {
                                cancelled = true
                                break
                            }
                            isDragging = true
                        }
                        if (isDragging && delta.x != 0f) {
                            change.consume()
                            val step = delta.x / dragWidth
                            fraction = if (isLtr) {
                                (fraction + step).fastCoerceIn(0f, 1f)
                            } else {
                                (fraction - step).fastCoerceIn(0f, 1f)
                            }
                        }
                    }

                    if (!cancelled) {
                        val nextChecked = if (isDragging) {
                            fraction >= 0.5f
                        } else {
                            !latestChecked
                        }
                        val target = if (nextChecked) 1f else 0f
                        fraction = target
                        dampedDragAnimation.animateToValue(target)
                        if (nextChecked != latestChecked || !isDragging) {
                            latestOnCheckedChange(nextChecked)
                        }
                    } else {
                        val target = if (latestChecked) 1f else 0f
                        fraction = target
                        dampedDragAnimation.animateToValue(target)
                    }
                    dampedDragAnimation.release()
                }
            },
        contentAlignment = Alignment.CenterStart
    ) {
        Box(
            Modifier
                .layerBackdrop(trackBackdrop)
                .clip(capsuleShape)
                .drawBehind {
                    val f = dampedDragAnimation.value
                    drawRect(lerp(trackColor, activeColor, f))
                }
                .size(62.dp, 28.dp)
        )

        Box(
            Modifier
                .graphicsLayer {
                    val f = dampedDragAnimation.value
                    val paddingPx = 2f.dp.toPx()
                    translationX = if (isLtr) lerp(paddingPx, paddingPx + dragWidth, f)
                    else lerp(-paddingPx, -(paddingPx + dragWidth), f)
                }
                .then(
                    if (glassBackdrop != null) {
                        Modifier.drawBackdrop(
                            backdrop = rememberCombinedBackdrop(
                                glassBackdrop,
                                rememberBackdrop(trackBackdrop) { drawBackdrop ->
                                    val p = dampedDragAnimation.pressProgress
                                    val sx = lerp(2f / 3f, 0.78f, p)
                                    val sy = lerp(0f, 0.78f, p)
                                    scale(sx, sy) {
                                        drawBackdrop()
                                    }
                                }
                            ),
                            shape = { capsuleShape },
                            effects = {
                                val p = dampedDragAnimation.pressProgress
                                vibrancy()
                                blur(
                                    (RexLiquidGlassTokens.TOGGLE_THUMB_BLUR_REST_DP -
                                        RexLiquidGlassTokens.TOGGLE_THUMB_BLUR_PRESS_DELTA_DP * p).dp.toPx()
                                )
                                if (this.size.width > 4f && this.size.height > 4f) {
                                    lens(
                                        refractionHeight = clampRefractionHeightPx(
                                            rawPx = (RexLiquidGlassTokens.TOGGLE_THUMB_REFRACTION_HEIGHT_REST_DP +
                                                RexLiquidGlassTokens.TOGGLE_THUMB_REFRACTION_HEIGHT_PRESS_DELTA_DP * p).dp.toPx(),
                                            minDimensionPx = this.size.minDimension
                                        ),
                                        refractionAmount = (RexLiquidGlassTokens.TOGGLE_THUMB_REFRACTION_AMOUNT_REST_DP +
                                            RexLiquidGlassTokens.TOGGLE_THUMB_REFRACTION_AMOUNT_PRESS_DELTA_DP * p).dp.toPx(),
                                        depthEffect = true,
                                        chromaticAberration = true
                                    )
                                }
                            },
                            highlight = {
                                val p = dampedDragAnimation.pressProgress
                                Highlight.Default.copy(
                                    alpha = (RexLiquidGlassTokens.TOGGLE_THUMB_HIGHLIGHT_REST_ALPHA +
                                        (1f - RexLiquidGlassTokens.TOGGLE_THUMB_HIGHLIGHT_REST_ALPHA) * p).coerceIn(0f, 1f)
                                )
                            },
                            shadow = {
                                val p = dampedDragAnimation.pressProgress
                                Shadow(radius = 2.dp + 3.dp * p, color = Color.Black.copy(alpha = 0.22f + 0.14f * p))
                            },
                            innerShadow = {
                                val p = dampedDragAnimation.pressProgress
                                InnerShadow(
                                    radius = 2.dp + 3.dp * p,
                                    color = Color.White,
                                    alpha = (RexLiquidGlassTokens.TOGGLE_THUMB_INNER_SHADOW_REST_ALPHA +
                                        (0.92f - RexLiquidGlassTokens.TOGGLE_THUMB_INNER_SHADOW_REST_ALPHA) * p).coerceIn(0f, 0.92f)
                                )
                            },
                            layerBlock = {
                                scaleX = dampedDragAnimation.scaleX
                                scaleY = dampedDragAnimation.scaleY
                                val v = dampedDragAnimation.velocity / 50f
                                scaleX /= 1f - (v * 0.75f).fastCoerceIn(-0.2f, 0.2f)
                                scaleY *= 1f - (v * 0.25f).fastCoerceIn(-0.2f, 0.2f)
                            },
                            onDrawSurface = {
                                val p = dampedDragAnimation.pressProgress
                                drawRect(
                                    Brush.verticalGradient(
                                        colors = listOf(
                                            Color.White.copy(alpha = (0.56f - p * 0.28f).coerceIn(0.18f, 0.62f)),
                                            Color.White.copy(
                                                alpha = (RexLiquidGlassTokens.TOGGLE_THUMB_WASH_REST_ALPHA - p * 0.26f)
                                                    .coerceIn(RexLiquidGlassTokens.TOGGLE_THUMB_WASH_PRESS_MIN_ALPHA, 0.50f)
                                            ),
                                            activeColor.copy(alpha = (0.18f - p * 0.08f).coerceIn(0.06f, 0.22f))
                                        )
                                    )
                                )
                            }
                        )
                    } else if (env.isVinylStudio) {
                        Modifier
                            .graphicsLayer {
                                scaleX = dampedDragAnimation.scaleX
                                scaleY = dampedDragAnimation.scaleY
                            }
                            .clip(capsuleShape)
                            .background(Color.White.copy(alpha = 0.96f))
                    } else {
                        val frostedThumbBrush = Brush.verticalGradient(
                            colors = listOf(
                                Color(0xFFF6F9FF).copy(alpha = 0.90f),
                                Color(0xFFDAE5F5).copy(alpha = 0.84f),
                                Color(0xFFBFD0E9).copy(alpha = 0.88f)
                            )
                        )
                        val frostedThumbRim = Brush.linearGradient(
                            colors = listOf(
                                Color.White.copy(alpha = 0.92f),
                                activeColor.copy(alpha = 0.45f),
                                Color(0xFF94A3B8).copy(alpha = 0.42f)
                            )
                        )
                        Modifier
                            .graphicsLayer {
                                scaleX = dampedDragAnimation.scaleX
                                scaleY = dampedDragAnimation.scaleY
                            }
                            .shadow(3.dp, capsuleShape, clip = false)
                            .clip(capsuleShape)
                            .background(frostedThumbBrush, capsuleShape)
                            .border(BorderStroke(RexLiquidGlassTokens.PERF_BORDER_WIDTH_DP.dp, frostedThumbRim), capsuleShape)
                    }
                )
                .size(34.dp, 24.dp)
        )
    }
}

data class RexDockTabItem(
    val route: String,
    val label: String,
    val icon: ImageVector
)

internal enum class DockTabAction {
    SCROLL_HOME_TO_TOP,
    NAVIGATE_HOME,
    NAVIGATE_TAB,
    NO_OP
}

internal fun resolveDockTabAction(
    currentRoute: String?,
    targetRoute: String,
    homeRoute: String = "home"
): DockTabAction = when {
    targetRoute == homeRoute && currentRoute == homeRoute -> DockTabAction.SCROLL_HOME_TO_TOP
    targetRoute == homeRoute -> DockTabAction.NAVIGATE_HOME
    currentRoute != targetRoute -> DockTabAction.NAVIGATE_TAB
    else -> DockTabAction.NO_OP
}

internal fun computeNextDockDragTarget(
    currentTarget: Float,
    dragAmountPx: Float,
    tabWidthPx: Float,
    tabsCount: Int,
    isLtr: Boolean
): Float {
    val maxIndex = (tabsCount - 1).coerceAtLeast(0).toFloat()
    val safeWidth = tabWidthPx.takeIf { it > 0f && it.isFinite() } ?: return currentTarget.fastCoerceIn(0f, maxIndex)
    val direction = if (isLtr) 1f else -1f
    return (currentTarget + (dragAmountPx / safeWidth) * direction).fastCoerceIn(0f, maxIndex)
}

internal fun shouldDispatchDockDragSelection(
    targetIndex: Int,
    previousIndex: Int,
    selectedIndex: Int
): Boolean = targetIndex != previousIndex || targetIndex != selectedIndex

internal object RexLiquidDockRefraction {
    const val BAR_BLUR_DP = 8f
    const val BAR_REFRACTION_HEIGHT_DP = 26f
    const val BAR_REFRACTION_AMOUNT_DP = 44f
    const val BAR_HIGHLIGHT_ALPHA = 0.94f
    const val BAR_INNER_SHADOW_RADIUS_DP = 5f
    const val BAR_INNER_SHADOW_ALPHA = 0.26f
    const val BAR_TINT_ALPHA = 0.44f
    const val BAR_TOP_SHEEN_ALPHA = 0.14f
    const val BAR_BOTTOM_ANCHOR_ALPHA = 0.42f

    const val TABS_LAYER_BLUR_REST_DP = 6f
    const val TABS_LAYER_BLUR_PRESS_DELTA_DP = 3f
    const val TABS_LAYER_REFRACTION_HEIGHT_DP = 24f
    const val TABS_LAYER_REFRACTION_AMOUNT_DP = 38f
    const val TABS_LAYER_TINT_ALPHA = 0.32f

    const val PILL_BLUR_REST_DP = 6f
    const val PILL_BLUR_PRESS_DELTA_DP = 4.5f
    const val PILL_REFRACTION_HEIGHT_REST_DP = 18f
    const val PILL_REFRACTION_HEIGHT_PRESS_DELTA_DP = 7f
    const val PILL_REFRACTION_AMOUNT_REST_DP = 32f
    const val PILL_REFRACTION_AMOUNT_PRESS_DELTA_DP = 16f
    const val PILL_HIGHLIGHT_REST_ALPHA = 0.86f
    const val PILL_HIGHLIGHT_PRESS_DELTA_ALPHA = 0.14f
    const val PILL_INNER_SHADOW_REST_ALPHA = 0.50f
    const val PILL_INNER_SHADOW_PRESS_DELTA_ALPHA = 0.42f
    const val PILL_CENTER_REST_ALPHA = 0.40f
    const val PILL_CENTER_PRESS_DELTA_ALPHA = 0.20f
}

private val LocalRexDockTabScale = staticCompositionLocalOf { { 1f } }

@Composable
private fun RowScope.RexLiquidDockTabContent(
    item: RexDockTabItem,
    selected: Boolean,
    onClick: (() -> Unit)? = null
) {
    val scaleProvider = LocalRexDockTabScale.current
    val activeColor = if (selected) {
        if (LocalRexGlassEnv.current.isSolidNativeSurface || LocalRexGlassEnv.current.isLightTheme) RexColors.TextPrimary else Color.White
    } else {
        RexColors.TextSecondary
    }
    Column(
        modifier = Modifier
            .clip(Capsule())
            .then(
                if (onClick != null) {
                    Modifier.clickable(
                        interactionSource = null,
                        indication = null,
                        role = Role.Tab,
                        onClick = onClick
                    )
                } else Modifier
            )
            .fillMaxHeight()
            .weight(1f)
            .graphicsLayer {
                val s = scaleProvider()
                scaleX = s
                scaleY = s
            },
        verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            imageVector = item.icon,
            contentDescription = item.label,
            tint = activeColor,
            modifier = Modifier.size(21.dp)
        )
        Text(
            text = item.label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = activeColor,
            maxLines = 1
        )
    }
}

/**
 * Flagship Kyant0 AndroidLiquidGlass 2.0.2 LiquidBottomTabs floating dock:
 * - Tappable & draggable across tabs with damped spring squish/stretch
 * - Magnifies & refracts the underlying icons + page content via rememberCombinedBackdrop
 * - Graceful high-speed fallback on FROSTED / PERFORMANCE modes
 */
@Composable
fun RexLiquidBottomDock(
    tabs: List<RexDockTabItem>,
    selectedIndex: Int,
    onTabSelected: (Int) -> Unit,
    accentColor: Color,
    modifier: Modifier = Modifier
) {
    val env = LocalRexGlassEnv.current
    if (env.isMaterial3) {
        val barContainer = when {
            env.isLightTheme -> Color(0xFFFFFFFF)
            env.amoledPureBlack -> Color(0xFF0A0C10)
            else -> Color(0xFF1A1D24)
        }
        NavigationBar(
            modifier = modifier
                .fillMaxWidth()
                .widthIn(max = 620.dp)
                .padding(horizontal = 10.dp)
                .clip(RoundedCornerShape(28.dp))
                .border(
                    BorderStroke(
                        1.dp,
                        if (env.isLightTheme) Color(0xFFE0E4EB) else Color.White.copy(alpha = 0.08f)
                    ),
                    RoundedCornerShape(28.dp)
                ),
            containerColor = barContainer,
            tonalElevation = 0.dp
        ) {
            tabs.forEachIndexed { idx, tab ->
                val isSel = idx == selectedIndex
                NavigationBarItem(
                    selected = isSel,
                    onClick = { onTabSelected(idx) },
                    icon = {
                        Icon(
                            imageVector = tab.icon,
                            contentDescription = tab.label,
                            modifier = Modifier.size(22.dp)
                        )
                    },
                    label = {
                        Text(
                            text = tab.label,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (isSel) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1
                        )
                    },
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        selectedTextColor = MaterialTheme.colorScheme.primary,
                        indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                        unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                )
            }
        }
        return
    }
    val canShader = env.isLiquidGlass &&
        env.liveShadersEnabled &&
        env.quality == LiquidGlassQuality.FULL_REFRACTION &&
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        isRuntimeShaderSupported()
    val activeOverlayBackdrop = if (canShader) env.overlayBackdrop else null
    val useFullGlass = activeOverlayBackdrop != null
    val tabsBackdrop = rememberLayerBackdrop()

    val tabsCount = tabs.size.coerceAtLeast(1)
    val containerTint = when {
        env.isLightTheme -> RexColors.LavenderCloudSurface.copy(alpha = 0.72f)
        env.amoledPureBlack -> Color(0xFF080C12).copy(alpha = 0.70f)
        else -> RexColors.DeepOceanMid.copy(alpha = 0.64f)
    }
    val qualityBarTint = when {
        env.isLightTheme -> RexColors.LavenderCloudSurface.copy(alpha = 0.56f)
        env.amoledPureBlack -> Color(0xFF070B11).copy(alpha = RexLiquidDockRefraction.BAR_TINT_ALPHA)
        else -> RexColors.DeepOceanMid.copy(alpha = RexLiquidDockRefraction.BAR_TINT_ALPHA)
    }
    val dockShape = remember { Capsule() }

    val dockHeight = 62.dp

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .widthIn(max = 580.dp)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        val density = LocalDensity.current
        val tabWidthPx = with(density) {
            ((constraints.maxWidth.toFloat() - 8.dp.toPx()).coerceAtLeast(1f)) / tabsCount
        }
        val offsetAnimation = remember { Animatable(0f) }
        val panelOffset by remember(density, constraints.maxWidth) {
            derivedStateOf {
                val maxW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
                val fraction = (offsetAnimation.value / maxW).fastCoerceIn(-1f, 1f)
                with(density) {
                    4.dp.toPx() * fraction.let { if (it > 0f) 1f else if (it < 0f) -1f else 0f } *
                        EaseOut.transform(abs(fraction))
                }
            }
        }

        val isLtr = LocalLayoutDirection.current == LayoutDirection.Ltr
        val animationScope = rememberCoroutineScope()
        val latestSelectedIndex by rememberUpdatedState(selectedIndex.coerceIn(0, tabsCount - 1))
        val latestOnTabSelected by rememberUpdatedState(onTabSelected)
        var currentIndex by remember { mutableIntStateOf(selectedIndex.coerceIn(0, tabsCount - 1)) }

        val dampedDragAnimation = remember(animationScope, tabsCount, tabWidthPx) {
            RexDampedDragAnimation(
                animationScope = animationScope,
                initialValue = currentIndex.toFloat(),
                valueRange = 0f..(tabsCount - 1).toFloat(),
                visibilityThreshold = 0.001f,
                initialScale = 1f,
                pressedScale = if (env.reducedMotion) 1.04f else 76f / 58f,
                onDragStarted = {},
                onDragStopped = {
                    val targetIdx = targetValue.fastRoundToInt().fastCoerceIn(0, tabsCount - 1)
                    val previousIdx = currentIndex
                    currentIndex = targetIdx
                    if (shouldDispatchDockDragSelection(targetIdx, previousIdx, latestSelectedIndex)) {
                        latestOnTabSelected(targetIdx)
                    }
                    animateToValue(targetIdx.toFloat())
                    animationScope.launch {
                        offsetAnimation.animateTo(0f, spring(1f, 300f, 0.5f))
                    }
                },
                onDrag = { _, dragAmount ->
                    val nextTarget = computeNextDockDragTarget(
                        currentTarget = targetValue,
                        dragAmountPx = dragAmount.x,
                        tabWidthPx = tabWidthPx,
                        tabsCount = tabsCount,
                        isLtr = isLtr
                    )
                    updateValue(nextTarget)
                    animationScope.launch {
                        offsetAnimation.snapTo(offsetAnimation.value + dragAmount.x)
                    }
                }
            )
        }

        LaunchedEffect(selectedIndex) {
            val safe = selectedIndex.coerceIn(0, tabsCount - 1)
            if (currentIndex != safe) {
                currentIndex = safe
            }
            if (abs(dampedDragAnimation.targetValue - safe.toFloat()) > 0.01f) {
                dampedDragAnimation.animateToValue(safe.toFloat())
            }
        }

        val interactiveHighlight = remember(animationScope, useFullGlass, dampedDragAnimation, tabWidthPx) {
            RexInteractiveHighlight(
                animationScope = animationScope,
                enableRuntimeShader = useFullGlass,
                position = { size, _ ->
                    Offset(
                        if (isLtr) (dampedDragAnimation.value + 0.5f) * tabWidthPx + panelOffset
                        else size.width - (dampedDragAnimation.value + 0.5f) * tabWidthPx + panelOffset,
                        size.height / 2f
                    )
                }
            )
        }

        // Layer 1: Primary Outer Floating Liquid Glass Bar (enhanced optical refraction in Quality mode)
        val panelGlassModifier = if (activeOverlayBackdrop != null) {
            Modifier
                .graphicsLayer { translationX = panelOffset }
                .drawBackdrop(
                    backdrop = activeOverlayBackdrop,
                    shape = { dockShape },
                    effects = {
                        vibrancy()
                        blur(RexLiquidDockRefraction.BAR_BLUR_DP.dp.toPx())
                        if (size.width > 4f && size.height > 4f) {
                            lens(
                                refractionHeight = RexLiquidDockRefraction.BAR_REFRACTION_HEIGHT_DP.dp.toPx()
                                    .fastCoerceAtMost(size.minDimension * 0.48f),
                                refractionAmount = RexLiquidDockRefraction.BAR_REFRACTION_AMOUNT_DP.dp.toPx(),
                                depthEffect = true,
                                chromaticAberration = true
                            )
                        }
                    },
                    highlight = { Highlight.Default.copy(alpha = RexLiquidDockRefraction.BAR_HIGHLIGHT_ALPHA) },
                    shadow = { Shadow(radius = 18.dp, color = Color.Black.copy(alpha = 0.48f)) },
                    innerShadow = {
                        InnerShadow(
                            radius = RexLiquidDockRefraction.BAR_INNER_SHADOW_RADIUS_DP.dp,
                            color = Color.White,
                            alpha = RexLiquidDockRefraction.BAR_INNER_SHADOW_ALPHA
                        )
                    },
                    layerBlock = {
                        val p = dampedDragAnimation.pressProgress
                        val s = lerp(1f, 1f + 10f.dp.toPx() / size.width.coerceAtLeast(1f), p)
                        scaleX = s
                        scaleY = s
                    },
                    onDrawSurface = {
                        val barBottomAnchor = when {
                            env.isLightTheme -> RexColors.LavenderCloudSecondary.copy(alpha = 0.44f)
                            env.amoledPureBlack -> Color.Black.copy(alpha = RexLiquidDockRefraction.BAR_BOTTOM_ANCHOR_ALPHA)
                            else -> RexColors.DeepOceanBase.copy(alpha = RexLiquidDockRefraction.BAR_BOTTOM_ANCHOR_ALPHA)
                        }
                        drawRect(
                            Brush.verticalGradient(
                                colors = listOf(
                                    Color.White.copy(alpha = if (env.isLightTheme) 0.56f else RexLiquidDockRefraction.BAR_TOP_SHEEN_ALPHA),
                                    qualityBarTint,
                                    barBottomAnchor
                                )
                            )
                        )
                    }
                )
        } else {
            Modifier.adaptiveLiquidGlass(
                shape = dockShape,
                tint = containerTint,
                blurRadius = RexLiquidGlassTokens.PERF_HAZE_BLUR_OVERLAY_DP.dp,
                elevatedShadow = true,
                isOverlaySurface = true
            )
        }

        val swipeModifier = Modifier.pointerInput(tabsCount, tabWidthPx, isLtr) {
            var dragTargetValue = currentIndex.toFloat()
            detectHorizontalDragGestures(
                onDragStart = { _ ->
                    dragTargetValue = dampedDragAnimation.targetValue
                    dampedDragAnimation.press()
                },
                onDragEnd = {
                    val targetIdx = dragTargetValue.fastRoundToInt().fastCoerceIn(0, tabsCount - 1)
                    val previousIdx = currentIndex
                    currentIndex = targetIdx
                    if (shouldDispatchDockDragSelection(targetIdx, previousIdx, latestSelectedIndex)) {
                        latestOnTabSelected(targetIdx)
                    }
                    dampedDragAnimation.animateToValue(targetIdx.toFloat())
                    dampedDragAnimation.release()
                    animationScope.launch {
                        offsetAnimation.animateTo(0f, spring(1f, 300f, 0.5f))
                    }
                },
                onDragCancel = {
                    val targetIdx = currentIndex.fastCoerceIn(0, tabsCount - 1)
                    dragTargetValue = targetIdx.toFloat()
                    dampedDragAnimation.animateToValue(targetIdx.toFloat())
                    dampedDragAnimation.release()
                    animationScope.launch {
                        offsetAnimation.animateTo(0f, spring(1f, 300f, 0.5f))
                    }
                },
                onHorizontalDrag = { _, dragAmount ->
                    dragTargetValue = computeNextDockDragTarget(
                        currentTarget = dragTargetValue,
                        dragAmountPx = dragAmount,
                        tabWidthPx = tabWidthPx,
                        tabsCount = tabsCount,
                        isLtr = isLtr
                    )
                    dampedDragAnimation.updateValue(dragTargetValue)
                    animationScope.launch {
                        offsetAnimation.snapTo(offsetAnimation.value + dragAmount)
                    }
                }
            )
        }

        // Layer 1 background bar
        Box(
            modifier = panelGlassModifier
                .height(dockHeight)
                .fillMaxWidth()
        )

        // Layer 2: Authentic Kyant0 AndroidLiquidGlass combined backdrop pill (refracts BOTH page + accent icons)
        if (activeOverlayBackdrop != null) {
            CompositionLocalProvider(
                LocalRexDockTabScale provides { lerp(1f, 1.2f, dampedDragAnimation.pressProgress) }
            ) {
                Row(
                    modifier = Modifier
                        .clearAndSetSemantics {}
                        .alpha(0f)
                        .layerBackdrop(tabsBackdrop)
                        .graphicsLayer { translationX = panelOffset }
                        .drawBackdrop(
                            backdrop = activeOverlayBackdrop,
                            shape = { dockShape },
                            effects = {
                                val p = dampedDragAnimation.pressProgress
                                vibrancy()
                                blur(
                                    (RexLiquidDockRefraction.TABS_LAYER_BLUR_REST_DP -
                                        RexLiquidDockRefraction.TABS_LAYER_BLUR_PRESS_DELTA_DP * p).dp.toPx()
                                )
                                if (p > 0.01f && size.width > 4f && size.height > 4f) {
                                    lens(
                                        refractionHeight = (RexLiquidDockRefraction.TABS_LAYER_REFRACTION_HEIGHT_DP * p).dp.toPx()
                                            .fastCoerceAtMost(size.minDimension * 0.48f),
                                        refractionAmount = (RexLiquidDockRefraction.TABS_LAYER_REFRACTION_AMOUNT_DP * p).dp.toPx(),
                                        depthEffect = true,
                                        chromaticAberration = true
                                    )
                                }
                            },
                            highlight = {
                                Highlight.Default.copy(alpha = dampedDragAnimation.pressProgress)
                            },
                            onDrawSurface = {
                                drawRect(containerTint.copy(alpha = RexLiquidDockRefraction.TABS_LAYER_TINT_ALPHA))
                            }
                        )
                        .height(dockHeight)
                        .fillMaxWidth()
                        .padding(4.dp)
                        .graphicsLayer(colorFilter = ColorFilter.tint(accentColor)),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    tabs.forEachIndexed { idx, tab ->
                        RexLiquidDockTabContent(
                            item = tab,
                            selected = idx == currentIndex,
                            onClick = null
                        )
                    }
                }
            }
        }
        Box(
            Modifier
                .padding(horizontal = 4.dp)
                .graphicsLayer {
                    translationX = if (isLtr) dampedDragAnimation.value * tabWidthPx + panelOffset
                    else size.width - (dampedDragAnimation.value + 1f) * tabWidthPx + panelOffset
                }
                .then(
                    if (activeOverlayBackdrop != null) {
                        Modifier.drawBackdrop(
                            backdrop = rememberCombinedBackdrop(activeOverlayBackdrop, tabsBackdrop),
                            shape = { dockShape },
                            effects = {
                                val p = dampedDragAnimation.pressProgress
                                vibrancy()
                                blur(
                                    (RexLiquidDockRefraction.PILL_BLUR_REST_DP -
                                        RexLiquidDockRefraction.PILL_BLUR_PRESS_DELTA_DP * p).dp.toPx()
                                )
                                if (size.width > 4f && size.height > 4f) {
                                    lens(
                                        refractionHeight = (RexLiquidDockRefraction.PILL_REFRACTION_HEIGHT_REST_DP +
                                            RexLiquidDockRefraction.PILL_REFRACTION_HEIGHT_PRESS_DELTA_DP * p).dp.toPx()
                                            .fastCoerceAtMost(size.minDimension * 0.48f),
                                        refractionAmount = (RexLiquidDockRefraction.PILL_REFRACTION_AMOUNT_REST_DP +
                                            RexLiquidDockRefraction.PILL_REFRACTION_AMOUNT_PRESS_DELTA_DP * p).dp.toPx(),
                                        depthEffect = true,
                                        chromaticAberration = true
                                    )
                                }
                            },
                            highlight = {
                                val p = dampedDragAnimation.pressProgress
                                Highlight.Default.copy(
                                    alpha = (RexLiquidDockRefraction.PILL_HIGHLIGHT_REST_ALPHA +
                                        p * RexLiquidDockRefraction.PILL_HIGHLIGHT_PRESS_DELTA_ALPHA).coerceIn(0f, 1f)
                                )
                            },
                            shadow = {
                                val p = dampedDragAnimation.pressProgress
                                Shadow(radius = 2.dp + 8.dp * p, color = Color.Black.copy(alpha = 0.28f + 0.18f * p))
                            },
                            innerShadow = {
                                val p = dampedDragAnimation.pressProgress
                                InnerShadow(
                                    radius = 3.dp + 5.dp * p,
                                    color = Color.White,
                                    alpha = (RexLiquidDockRefraction.PILL_INNER_SHADOW_REST_ALPHA +
                                        RexLiquidDockRefraction.PILL_INNER_SHADOW_PRESS_DELTA_ALPHA * p).coerceIn(0f, 0.92f)
                                )
                            },
                            layerBlock = {
                                scaleX = dampedDragAnimation.scaleX
                                scaleY = dampedDragAnimation.scaleY
                                val v = dampedDragAnimation.velocity / 10f
                                scaleX /= 1f - (v * 0.75f).fastCoerceIn(-0.2f, 0.2f)
                                scaleY *= 1f - (v * 0.25f).fastCoerceIn(-0.2f, 0.2f)
                            },
                            onDrawSurface = {
                                val p = dampedDragAnimation.pressProgress
                                drawRect(
                                    Brush.verticalGradient(
                                        colors = listOf(
                                            Color.White.copy(alpha = if (env.isLightTheme) 0.62f else (0.24f - p * 0.10f).coerceAtLeast(0.10f)),
                                            (if (env.isLightTheme) RexColors.LavenderCloudSurface else if (env.amoledPureBlack) Color(0xFF0A0F18) else RexColors.DeepOceanMid).copy(
                                                alpha = (RexLiquidDockRefraction.PILL_CENTER_REST_ALPHA -
                                                    p * RexLiquidDockRefraction.PILL_CENTER_PRESS_DELTA_ALPHA)
                                                    .coerceAtLeast(0.16f)
                                            ),
                                            accentColor.copy(alpha = (0.28f - p * 0.10f).coerceAtLeast(0.12f))
                                        )
                                    )
                                )
                            }
                        )
                    } else if (env.isVinylStudio) {
                        val thumbFill = if (env.isLightTheme) {
                            Brush.verticalGradient(listOf(Color(0xFFEFECE6), Color(0xFFDFDAD0)))
                        } else {
                            Brush.verticalGradient(listOf(Color(0xFF3D3F45), Color(0xFF313338)))
                        }
                        val thumbRim = if (env.isLightTheme) {
                            Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.90f), Color(0xFFC8C1B4)))
                        } else {
                            Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.24f), Color.White.copy(alpha = 0.08f)))
                        }
                        Modifier
                            .graphicsLayer {
                                scaleX = dampedDragAnimation.scaleX
                                scaleY = dampedDragAnimation.scaleY
                            }
                            .clip(dockShape)
                            .background(thumbFill)
                            .border(width = 1.dp, brush = thumbRim, shape = dockShape)
                    } else {
                        val frostedPillColors = RexLiquidGlassTokens.frostedSurfaceColors(
                            tint = accentColor.copy(alpha = 0.45f),
                            amoledPureBlack = env.amoledPureBlack,
                            isLightTheme = env.isLightTheme,
                            isHazeBacked = false
                        )
                        val frostedPillBrush = Brush.verticalGradient(
                            colors = listOf(
                                accentColor.copy(alpha = 0.22f).compositeOver(frostedPillColors[0]).copy(alpha = frostedPillColors[0].alpha),
                                accentColor.copy(alpha = 0.30f).compositeOver(frostedPillColors[1]).copy(alpha = frostedPillColors[1].alpha),
                                accentColor.copy(alpha = 0.36f).compositeOver(frostedPillColors[2]).copy(alpha = frostedPillColors[2].alpha)
                            )
                        )
                        Modifier
                            .graphicsLayer {
                                scaleX = dampedDragAnimation.scaleX
                                scaleY = dampedDragAnimation.scaleY
                            }
                            .clip(dockShape)
                            .background(frostedPillBrush, dockShape)
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(
                                        Color.White.copy(alpha = RexLiquidGlassTokens.PERF_INNER_SHEEN_TOP_ALPHA),
                                        Color.Transparent,
                                        Color.White.copy(alpha = RexLiquidGlassTokens.PERF_INNER_SHEEN_BOTTOM_ALPHA)
                                    )
                                ),
                                dockShape
                            )
                            .border(
                                width = RexLiquidGlassTokens.PERF_BORDER_WIDTH_DP.dp,
                                brush = Brush.linearGradient(
                                    colors = listOf(
                                        Color.White.copy(alpha = 0.42f),
                                        accentColor.copy(alpha = 0.40f),
                                        Color.White.copy(alpha = RexLiquidGlassTokens.PERF_BORDER_BOTTOM_ALPHA)
                                    )
                                ),
                                shape = dockShape
                            )
                    }
                )
                .height(54.dp)
                .fillMaxWidth(1f / tabsCount)
        )

        // Layer 3: Crisp Clickable Icons & Labels above frosted selected bubble
        CompositionLocalProvider(
            LocalRexDockTabScale provides { lerp(1f, 1.12f, dampedDragAnimation.pressProgress) }
        ) {
            Row(
                modifier = swipeModifier
                    .then(interactiveHighlight.modifier)
                    .height(dockHeight)
                    .fillMaxWidth()
                    .padding(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                tabs.forEachIndexed { idx, tab ->
                    val isSel = idx == currentIndex
                    RexLiquidDockTabContent(
                        item = tab,
                        selected = isSel,
                        onClick = {
                            currentIndex = idx
                            dampedDragAnimation.animateToValue(idx.toFloat())
                            latestOnTabSelected(idx)
                        }
                    )
                }
            }
        }
    }
}
