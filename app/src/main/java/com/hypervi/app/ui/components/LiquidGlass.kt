package com.hypervi.app.ui.components

import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.hypervi.app.ui.theme.HyperViTokens
import com.hypervi.app.ui.theme.LocalLiquidPalette
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Calibrated Apple iOS / HyperOS 4 spring physics tokens.
 * Honors Android's system "Remove animations" accessibility setting.
 */
object AppleMotion {
    fun <T> snappySpring(): SpringSpec<T> = SpringSpec(
        dampingRatio = 0.80f,
        stiffness = 560f
    )

    fun <T> fluidSpring(): SpringSpec<T> = SpringSpec(
        dampingRatio = 0.84f,
        stiffness = 380f
    )

    fun <T> dockLensSpring(): SpringSpec<T> = SpringSpec(
        dampingRatio = 0.78f,
        stiffness = 420f
    )

    const val TAB_FADE_MS = 220
}

@Composable
fun rememberReducedMotion(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        runCatching {
            val scale = Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            )
            scale == 0f
        }.getOrDefault(false)
    }
}

/**
 * Calm neutral-tinted HyperOS 4 backdrop without decorative radial blobs.
 * Keeps foreground typography crisp and gives frosted glass cards clean separation.
 */
@Composable
fun LiquidBackdrop(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val liquid = LocalLiquidPalette.current
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(liquid.backdropTop, liquid.backdropBottom)
                )
            )
    ) {
        content()
    }
}

enum class LiquidSurfaceTone {
    NEUTRAL,
    SUCCESS,
    ALERT
}

/**
 * Frosted Apple Liquid Glass card with:
 * - Vertical translucent light-catching fill
 * - Diagonal specular rim refraction
 * - Delicate top inner glossy sheen
 * - Opt-in spring size morphing (animateSize = true only on expanding cards)
 * - Opt-in Border Beam sweep (showBorderBeam = true only while an operation is actively running)
 */
@Composable
fun LiquidGlassCard(
    modifier: Modifier = Modifier,
    tone: LiquidSurfaceTone = LiquidSurfaceTone.NEUTRAL,
    cornerRadius: Dp = HyperViTokens.RadiusCard,
    contentPadding: PaddingValues = PaddingValues(HyperViTokens.SpaceMd),
    animateSize: Boolean = false,
    showBorderBeam: Boolean = false,
    content: @Composable () -> Unit
) {
    val liquid = LocalLiquidPalette.current
    val reducedMotion = rememberReducedMotion()
    val primaryColor = MaterialTheme.colorScheme.primary
    val shape = RoundedCornerShape(cornerRadius)

    val fillBrush = when (tone) {
        LiquidSurfaceTone.NEUTRAL -> Brush.verticalGradient(
            listOf(liquid.glassFillTop, liquid.glassFillBottom)
        )
        LiquidSurfaceTone.SUCCESS -> Brush.verticalGradient(
            listOf(liquid.successSurfaceTop, liquid.successSurfaceBottom)
        )
        LiquidSurfaceTone.ALERT -> Brush.verticalGradient(
            listOf(
                MaterialTheme.colorScheme.errorContainer.copy(alpha = if (liquid.isDark) 0.72f else 0.92f),
                MaterialTheme.colorScheme.errorContainer.copy(alpha = if (liquid.isDark) 0.48f else 0.78f)
            )
        )
    }

    val borderBrush = when (tone) {
        LiquidSurfaceTone.NEUTRAL -> Brush.linearGradient(
            colors = listOf(liquid.rimHighlight, liquid.rimMid, liquid.rimBottomRefraction)
        )
        LiquidSurfaceTone.SUCCESS -> Brush.linearGradient(
            colors = listOf(liquid.innerTopGloss, liquid.successBorder, liquid.successBorder)
        )
        LiquidSurfaceTone.ALERT -> Brush.linearGradient(
            colors = listOf(
                MaterialTheme.colorScheme.error.copy(alpha = 0.65f),
                MaterialTheme.colorScheme.error.copy(alpha = 0.30f)
            )
        )
    }

    val sizeAnimModifier = if (animateSize && !reducedMotion) {
        Modifier.animateContentSize(animationSpec = AppleMotion.fluidSpring())
    } else {
        Modifier
    }

    val beamModifier = if (showBorderBeam) {
        if (reducedMotion) {
            Modifier.border(width = 1.5.dp, color = primaryColor, shape = shape)
        } else {
            val infinite = rememberInfiniteTransition(label = "border_beam")
            val angle by infinite.animateFloat(
                initialValue = 0f,
                targetValue = 360f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 1800, easing = LinearEasing),
                    repeatMode = RepeatMode.Restart
                ),
                label = "border_beam_angle"
            )
            Modifier.drawWithContent {
                drawContent()
                val strokePx = 1.5.dp.toPx()
                val rPx = cornerRadius.toPx()
                val sweep = Brush.sweepGradient(
                    colorStops = arrayOf(
                        0.0f to Color.Transparent,
                        0.68f to Color.Transparent,
                        0.84f to primaryColor.copy(alpha = 0.85f),
                        0.93f to Color.White.copy(alpha = if (liquid.isDark) 0.90f else 0.70f),
                        1.0f to Color.Transparent
                    ),
                    center = Offset(size.width / 2f, size.height / 2f)
                )
                rotate(degrees = angle, pivot = Offset(size.width / 2f, size.height / 2f)) {
                    drawRoundRect(
                        brush = sweep,
                        topLeft = Offset(strokePx / 2f, strokePx / 2f),
                        size = Size(size.width - strokePx, size.height - strokePx),
                        cornerRadius = CornerRadius(rPx, rPx),
                        style = Stroke(width = strokePx)
                    )
                }
            }
        }
    } else {
        Modifier
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (!liquid.isDark) {
                    Modifier.shadow(
                        elevation = 8.dp,
                        shape = shape,
                        ambientColor = Color.Black.copy(alpha = 0.06f),
                        spotColor = Color.Black.copy(alpha = 0.08f)
                    )
                } else {
                    Modifier
                }
            )
            .clip(shape)
            .background(fillBrush)
            .border(width = 1.dp, brush = borderBrush, shape = shape)
            .drawBehind {
                val sheenHeight = size.height.coerceAtMost(40.dp.toPx())
                drawRoundRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            liquid.innerTopGloss.copy(alpha = if (liquid.isDark) 0.14f else 0.55f),
                            Color.Transparent
                        ),
                        startY = 0f,
                        endY = sheenHeight
                    ),
                    topLeft = Offset(1.dp.toPx(), 1.dp.toPx()),
                    size = Size(size.width - 2.dp.toPx(), sheenHeight),
                    cornerRadius = CornerRadius(cornerRadius.toPx(), cornerRadius.toPx())
                )
            }
            .then(beamModifier)
            .then(sizeAnimModifier)
            .padding(contentPadding)
    ) {
        content()
    }
}

/**
 * Glossy HyperOS 4 / Apple primary CTA button with tactile spring press scale & haptic feedback.
 */
@Composable
fun LiquidPrimaryButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit
) {
    val liquid = LocalLiquidPalette.current
    val haptic = LocalHapticFeedback.current
    val reducedMotion = rememberReducedMotion()
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()

    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled && !reducedMotion) 0.968f else 1f,
        animationSpec = AppleMotion.snappySpring(),
        label = "primary_btn_scale"
    )
    val shape = RoundedCornerShape(HyperViTokens.RadiusControl)
    val fillBrush = if (enabled) {
        Brush.verticalGradient(listOf(liquid.primaryGlossTop, liquid.primaryGlossBottom))
    } else {
        Brush.verticalGradient(
            listOf(
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
            )
        )
    }

    Row(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .defaultMinSize(minHeight = HyperViTokens.MinTouchTarget)
            .clip(shape)
            .background(fillBrush)
            .border(
                width = 1.dp,
                brush = Brush.verticalGradient(
                    listOf(
                        Color.White.copy(alpha = if (enabled) 0.40f else 0.10f),
                        Color.White.copy(alpha = if (enabled) 0.08f else 0.04f)
                    )
                ),
                shape = shape
            )
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                role = Role.Button
            ) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            }
            .padding(horizontal = HyperViTokens.SpaceMd, vertical = 12.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        val textColor = if (enabled) Color.White else MaterialTheme.colorScheme.onSurfaceVariant
        CompositionLocalProvider(LocalContentColor provides textColor) {
            content()
        }
    }
}

/**
 * Translucent Liquid Glass secondary button with specular rim & tactile Apple spring press scale.
 */
@Composable
fun LiquidGlassButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit
) {
    val liquid = LocalLiquidPalette.current
    val haptic = LocalHapticFeedback.current
    val reducedMotion = rememberReducedMotion()
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()

    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled && !reducedMotion) 0.968f else 1f,
        animationSpec = AppleMotion.snappySpring(),
        label = "glass_btn_scale"
    )
    val shape = RoundedCornerShape(HyperViTokens.RadiusControl)

    Row(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .defaultMinSize(minHeight = HyperViTokens.MinTouchTarget)
            .clip(shape)
            .background(
                Brush.verticalGradient(
                    listOf(liquid.glassFillElevatedTop, liquid.glassFillElevatedBottom)
                )
            )
            .border(
                width = 1.dp,
                brush = Brush.linearGradient(
                    listOf(liquid.rimHighlight, liquid.rimMid, liquid.rimBottomRefraction)
                ),
                shape = shape
            )
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                role = Role.Button
            ) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            }
            .padding(horizontal = HyperViTokens.SpaceMd, vertical = 12.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        val textColor = if (enabled) {
            MaterialTheme.colorScheme.onSurface
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
        }
        CompositionLocalProvider(LocalContentColor provides textColor) {
            content()
        }
    }
}

/**
 * Tactile Hold-to-Confirm fill button (inspired by Stringers hold-to-confirm-fill-button)
 * to prevent accidental destructive taps such as removing bloatware or restoring backups.
 */
@Composable
fun LiquidHoldConfirmButton(
    label: String,
    holdingLabel: String = "Tiếp tục giữ...",
    onConfirm: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    isBusy: Boolean = false,
    busyLabel: String = "Đang xử lý",
    isDestructive: Boolean = true,
    holdDurationMs: Long = 950L,
    leadingIcon: ImageVector? = null
) {
    val liquid = LocalLiquidPalette.current
    val haptic = LocalHapticFeedback.current
    val reducedMotion = rememberReducedMotion()
    val scope = rememberCoroutineScope()
    val latestOnConfirm by rememberUpdatedState(onConfirm)
    val progress = remember { Animatable(0f) }
    var isHolding by remember { mutableStateOf(false) }

    val accentColor = if (isDestructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    val contentColor = when {
        !enabled && !isBusy -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
        else -> accentColor
    }
    val shape = RoundedCornerShape(HyperViTokens.RadiusControl)
    val scale by animateFloatAsState(
        targetValue = if (isHolding && !reducedMotion) 0.98f else 1f,
        animationSpec = AppleMotion.snappySpring(),
        label = "hold_btn_scale"
    )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .defaultMinSize(minHeight = HyperViTokens.MinTouchTarget)
            .clip(shape)
            .background(
                Brush.verticalGradient(
                    listOf(liquid.glassFillElevatedTop, liquid.glassFillElevatedBottom)
                )
            )
            .border(
                width = 1.dp,
                color = if (enabled && !isBusy) accentColor.copy(alpha = 0.48f) else liquid.dividerColor,
                shape = shape
            )
            .semantics {
                role = Role.Button
                onClick(label = label) {
                    if (enabled && !isBusy) {
                        latestOnConfirm()
                        true
                    } else {
                        false
                    }
                }
            }
            .pointerInput(enabled, isBusy, holdDurationMs) {
                if (!enabled || isBusy) return@pointerInput
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    isHolding = true
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    val holdJob = scope.launch {
                        progress.snapTo(0f)
                        progress.animateTo(
                            targetValue = 1f,
                            animationSpec = tween(
                                durationMillis = if (reducedMotion) 550 else holdDurationMs.toInt(),
                                easing = LinearEasing
                            )
                        )
                        isHolding = false
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        latestOnConfirm()
                        progress.snapTo(0f)
                    }
                    waitForUpOrCancellation()
                    if (holdJob.isActive) {
                        holdJob.cancel()
                        isHolding = false
                        scope.launch {
                            progress.animateTo(
                                targetValue = 0f,
                                animationSpec = if (reducedMotion) tween(0) else AppleMotion.snappySpring()
                            )
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        // GPU-only fill bar driven by scaleX
        Box(
            modifier = Modifier
                .matchParentSize()
                .graphicsLayer {
                    scaleX = progress.value
                    transformOrigin = TransformOrigin(0f, 0.5f)
                }
                .background(
                    Brush.horizontalGradient(
                        listOf(
                            accentColor.copy(alpha = 0.22f),
                            accentColor.copy(alpha = 0.42f)
                        )
                    )
                )
        )

        Row(
            modifier = Modifier.padding(horizontal = HyperViTokens.SpaceMd, vertical = 12.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (isBusy) {
                CircularProgressIndicator(
                    modifier = Modifier.size(HyperViTokens.IconSizeSmall),
                    strokeWidth = 2.dp,
                    color = accentColor
                )
                Spacer(modifier = Modifier.width(HyperViTokens.SpaceSm))
                Text(
                    text = busyLabel,
                    style = MaterialTheme.typography.labelLarge,
                    color = accentColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            } else {
                if (leadingIcon != null) {
                    Icon(
                        imageVector = leadingIcon,
                        contentDescription = null,
                        tint = contentColor,
                        modifier = Modifier.size(HyperViTokens.IconSizeSmall)
                    )
                    Spacer(modifier = Modifier.width(HyperViTokens.SpaceXs))
                }
                Text(
                    text = if (isHolding) holdingLabel else label,
                    style = MaterialTheme.typography.labelLarge,
                    color = contentColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/**
 * Apple iOS 26 style Liquid Glass Segmented Control with a GPU-only spring-gliding lens thumb.
 */
@Composable
fun LiquidSegmentedControl(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    if (options.isEmpty()) return
    val liquid = LocalLiquidPalette.current
    val haptic = LocalHapticFeedback.current
    val reducedMotion = rememberReducedMotion()
    val safeIndex = selectedIndex.coerceIn(0, options.lastIndex)
    val outerShape = RoundedCornerShape(HyperViTokens.SpaceMd)
    val thumbShape = RoundedCornerShape(HyperViTokens.RadiusControl)

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(HyperViTokens.MinTouchTarget)
            .clip(outerShape)
            .background(
                Brush.verticalGradient(
                    listOf(liquid.glassFillTop, liquid.glassFillBottom)
                )
            )
            .border(
                width = 1.dp,
                brush = Brush.linearGradient(listOf(liquid.rimHighlight, liquid.rimMid)),
                shape = outerShape
            )
            .padding(HyperViTokens.SpaceXs)
    ) {
        val density = LocalDensity.current
        val segmentWidth = maxWidth / options.size
        val targetOffsetPx = with(density) { (segmentWidth * safeIndex).toPx() }
        val thumbOffsetPx by animateFloatAsState(
            targetValue = targetOffsetPx,
            animationSpec = if (reducedMotion) tween(0) else AppleMotion.dockLensSpring(),
            label = "segment_thumb_offset_px"
        )

        // Gliding optical glass thumb (GPU translationX only)
        Box(
            modifier = Modifier
                .graphicsLayer { translationX = thumbOffsetPx }
                .width(segmentWidth)
                .fillMaxHeight()
                .clip(thumbShape)
                .background(
                    Brush.verticalGradient(
                        listOf(liquid.dockLensFillTop, liquid.dockLensFillBottom)
                    )
                )
                .border(1.dp, liquid.dockLensRim, thumbShape)
        )

        Row(modifier = Modifier.fillMaxSize()) {
            options.forEachIndexed { index, label ->
                val selected = index == safeIndex
                val textColor by animateColorAsState(
                    targetValue = if (selected) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    animationSpec = tween(160),
                    label = "segment_label_color"
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(thumbShape)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            role = Role.Tab
                        ) {
                            if (!selected) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onSelect(index)
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelLarge,
                        color = textColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

data class DockDestination(
    val label: String,
    val icon: ImageVector
)

/**
 * Floating Apple iOS 26 / HyperOS 4 Liquid Glass Navigation Dock
 * with GPU-only spring sliding lens, horizontal drag gesture, rubber-band edges,
 * and velocity-based optical lens stretch (inspired by Stringers liquid-glass-floating-tabbar).
 */
@Composable
fun LiquidGlassDock(
    items: List<DockDestination>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val liquid = LocalLiquidPalette.current
    val haptic = LocalHapticFeedback.current
    val reducedMotion = rememberReducedMotion()
    val safeIndex = selectedIndex.coerceIn(0, items.lastIndex)
    val latestOnSelect by rememberUpdatedState(onSelect)
    val dockShape = RoundedCornerShape(HyperViTokens.RadiusDock)
    val lensShape = RoundedCornerShape(HyperViTokens.RadiusDockLens)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = HyperViTokens.SpaceMd, vertical = HyperViTokens.CardGap)
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp)
                .shadow(
                    elevation = if (liquid.isDark) 16.dp else 12.dp,
                    shape = dockShape,
                    ambientColor = Color.Black.copy(alpha = if (liquid.isDark) 0.36f else 0.08f),
                    spotColor = Color.Black.copy(alpha = if (liquid.isDark) 0.42f else 0.10f)
                )
                .clip(dockShape)
                .background(
                    Brush.verticalGradient(listOf(liquid.dockFillTop, liquid.dockFillBottom))
                )
                .border(
                    width = 1.dp,
                    brush = Brush.linearGradient(
                        listOf(liquid.rimHighlight, liquid.rimMid, liquid.rimBottomRefraction)
                    ),
                    shape = dockShape
                )
                .padding(HyperViTokens.SpaceXs)
        ) {
            val density = LocalDensity.current
            val slotWidth = maxWidth / items.size
            val slotWidthPx = with(density) { slotWidth.toPx() }.coerceAtLeast(1f)
            val maxOffsetPx = slotWidthPx * items.lastIndex

            var isDragging by remember { mutableStateOf(false) }
            var dragOffsetPx by remember { mutableFloatStateOf(0f) }
            var lastDragDelta by remember { mutableFloatStateOf(0f) }

            val targetRestOffsetPx = slotWidthPx * safeIndex
            val animatedOffsetPx by animateFloatAsState(
                targetValue = if (isDragging) dragOffsetPx else targetRestOffsetPx,
                animationSpec = if (reducedMotion || isDragging) tween(0) else AppleMotion.dockLensSpring(),
                label = "dock_lens_offset_px"
            )
            val lensScaleX by animateFloatAsState(
                targetValue = if (isDragging && !reducedMotion) {
                    1f + (abs(lastDragDelta) * 0.008f).coerceAtMost(0.10f)
                } else {
                    1f
                },
                animationSpec = AppleMotion.snappySpring(),
                label = "dock_lens_stretch_x"
            )
            val lensScaleY by animateFloatAsState(
                targetValue = if (isDragging && !reducedMotion) {
                    1f - (abs(lastDragDelta) * 0.004f).coerceAtMost(0.05f)
                } else {
                    1f
                },
                animationSpec = AppleMotion.snappySpring(),
                label = "dock_lens_stretch_y"
            )

            val highlightedIndex = if (isDragging) {
                (dragOffsetPx / slotWidthPx).roundToInt().coerceIn(0, items.lastIndex)
            } else {
                safeIndex
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(items.size, slotWidthPx, safeIndex) {
                        detectHorizontalDragGestures(
                            onDragStart = {
                                isDragging = true
                                dragOffsetPx = slotWidthPx * safeIndex
                                lastDragDelta = 0f
                            },
                            onHorizontalDrag = { change, dragAmount ->
                                change.consume()
                                lastDragDelta = dragAmount
                                val nextRaw = dragOffsetPx + dragAmount
                                dragOffsetPx = when {
                                    nextRaw < 0f -> nextRaw * 0.25f
                                    nextRaw > maxOffsetPx -> maxOffsetPx + (nextRaw - maxOffsetPx) * 0.25f
                                    else -> nextRaw
                                }
                            },
                            onDragEnd = {
                                val projected = dragOffsetPx + lastDragDelta * 0.35f
                                val target = (projected / slotWidthPx).roundToInt().coerceIn(0, items.lastIndex)
                                isDragging = false
                                lastDragDelta = 0f
                                if (target != safeIndex) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    latestOnSelect(target)
                                }
                            },
                            onDragCancel = {
                                isDragging = false
                                lastDragDelta = 0f
                            }
                        )
                    }
            ) {
                // Gliding Liquid Glass Lens Pill (GPU transform only)
                Box(
                    modifier = Modifier
                        .graphicsLayer {
                            translationX = animatedOffsetPx
                            scaleX = lensScaleX
                            scaleY = lensScaleY
                        }
                        .width(slotWidth)
                        .fillMaxHeight()
                        .clip(lensShape)
                        .background(
                            Brush.verticalGradient(
                                listOf(liquid.dockLensFillTop, liquid.dockLensFillBottom)
                            )
                        )
                        .border(1.dp, liquid.dockLensRim, lensShape)
                )

                Row(modifier = Modifier.fillMaxSize()) {
                    items.forEachIndexed { index, item ->
                        val selected = index == highlightedIndex
                        val tint by animateColorAsState(
                            targetValue = if (selected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            animationSpec = tween(180),
                            label = "dock_item_tint"
                        )
                        val itemScale by animateFloatAsState(
                            targetValue = if (selected && !reducedMotion) 1.03f else 1f,
                            animationSpec = AppleMotion.snappySpring(),
                            label = "dock_item_scale"
                        )

                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .graphicsLayer {
                                    scaleX = itemScale
                                    scaleY = itemScale
                                }
                                .clip(lensShape)
                                .semantics { this.selected = selected }
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    role = Role.Tab
                                ) {
                                    if (index != safeIndex) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        latestOnSelect(index)
                                    }
                                },
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                imageVector = item.icon,
                                contentDescription = null,
                                tint = tint,
                                modifier = Modifier.size(HyperViTokens.IconSize)
                            )
                            Spacer(modifier = Modifier.height(HyperViTokens.SpaceXs))
                            Text(
                                text = item.label,
                                style = MaterialTheme.typography.labelMedium,
                                color = tint,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

enum class ToastSeverity {
    INFO,
    SUCCESS,
    ERROR
}

data class PillToastData(
    val id: Long,
    val message: String,
    val severity: ToastSeverity = ToastSeverity.INFO
)

/**
 * Floating Liquid Glass Dynamic Pill Toast (inspired by Stringers dynamic-pill-toast-notification).
 * Supports tap or horizontal swipe to dismiss and clearly differentiates info/success/error states.
 */
@Composable
fun DynamicPillToast(
    toast: PillToastData?,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val liquid = LocalLiquidPalette.current
    val reducedMotion = rememberReducedMotion()
    var lastToast by remember { mutableStateOf<PillToastData?>(null) }
    if (toast != null) {
        lastToast = toast
    }
    val display = toast ?: lastToast
    val shape = RoundedCornerShape(HyperViTokens.RadiusDockLens)

    AnimatedVisibility(
        visible = toast != null,
        modifier = modifier,
        enter = if (reducedMotion) {
            fadeIn(tween(120))
        } else {
            fadeIn(tween(180)) +
                slideInVertically(AppleMotion.fluidSpring()) { it / 2 } +
                scaleIn(initialScale = 0.92f, animationSpec = AppleMotion.fluidSpring())
        },
        exit = if (reducedMotion) {
            fadeOut(tween(100))
        } else {
            fadeOut(tween(160)) +
                slideOutVertically(tween(180)) { it / 2 } +
                scaleOut(targetScale = 0.94f, animationSpec = tween(160))
        }
    ) {
        display?.let { item ->
            val iconVector = when (item.severity) {
                ToastSeverity.SUCCESS -> Icons.Outlined.CheckCircle
                ToastSeverity.ERROR -> Icons.Outlined.ErrorOutline
                ToastSeverity.INFO -> Icons.Outlined.Info
            }
            val iconTint = when (item.severity) {
                ToastSeverity.SUCCESS -> liquid.successTint
                ToastSeverity.ERROR -> MaterialTheme.colorScheme.error
                ToastSeverity.INFO -> MaterialTheme.colorScheme.primary
            }
            val borderColor = when (item.severity) {
                ToastSeverity.SUCCESS -> liquid.successBorder
                ToastSeverity.ERROR -> MaterialTheme.colorScheme.error.copy(alpha = 0.55f)
                ToastSeverity.INFO -> liquid.dockLensRim
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .shadow(
                        elevation = 12.dp,
                        shape = shape,
                        ambientColor = Color.Black.copy(alpha = if (liquid.isDark) 0.36f else 0.10f),
                        spotColor = Color.Black.copy(alpha = if (liquid.isDark) 0.42f else 0.12f)
                    )
                    .clip(shape)
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                MaterialTheme.colorScheme.surfaceContainerHigh,
                                MaterialTheme.colorScheme.surfaceContainer
                            )
                        )
                    )
                    .border(width = 1.dp, color = borderColor, shape = shape)
                    .pointerInput(item.id) {
                        var totalDrag = 0f
                        detectHorizontalDragGestures(
                            onDragStart = { totalDrag = 0f },
                            onHorizontalDrag = { _, delta -> totalDrag += delta },
                            onDragEnd = {
                                if (abs(totalDrag) > 60f) onDismiss()
                            }
                        )
                    }
                    .clickable(onClick = onDismiss)
                    .padding(horizontal = HyperViTokens.SpaceMd, vertical = HyperViTokens.CardGap),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(HyperViTokens.CardGap)
            ) {
                Icon(
                    imageVector = iconVector,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(HyperViTokens.IconSize)
                )
                Text(
                    text = item.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}
