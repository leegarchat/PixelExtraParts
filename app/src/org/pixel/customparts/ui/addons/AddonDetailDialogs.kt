package org.pixel.customparts.ui.addons

import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp as lerpColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.util.lerp as lerpFloat
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.zIndex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.pixel.customparts.R
import org.pixel.customparts.activities.AppIconsSearchField
import org.pixel.customparts.activities.AppIconsTabs
import org.pixel.customparts.activities.BitmapIcon
import org.pixel.customparts.activities.DrawableIcon
import org.pixel.customparts.activities.EmptyStateText
import org.pixel.customparts.activities.LoadingDialogContent
import org.pixel.customparts.activities.SecondaryActionPill
import org.pixel.customparts.activities.StudioCoordsRef
import org.pixel.customparts.activities.StudioTabStyledApplyButton
import org.pixel.customparts.activities.cardFlightBlurMask
import org.pixel.customparts.activities.sstepE
import org.pixel.customparts.dynamicDarkColorScheme
import org.pixel.customparts.dynamicLightColorScheme
import org.pixel.customparts.ui.GraphicsLayerRecordingState
import org.pixel.customparts.ui.SliderTitleText
import org.pixel.customparts.ui.TopBarBlurOverlay
import org.pixel.customparts.ui.TopStatusVeil
import org.pixel.customparts.ui.edgeOutline
import org.pixel.customparts.ui.recordLayer
import org.pixel.customparts.ui.rememberGraphicsLayerRecordingState
import java.util.Locale
import kotlin.math.roundToInt

// =====================================================================
// Unified 1:1 Flight Pseudo-Modal for Target Scope & App Picker
// =====================================================================

@Stable
internal data class ScopeFlightTarget(
    val key: String,
    val title: String,
    val subtitle: String,
    val pillSummaryText: String = "",
    val idLine: String,
    val extraInfoLine: String? = null,
    val description: String = "",
    val iconBitmap: Bitmap? = null,
    val iconDrawable: Drawable? = null,
    val defaultTargets: Set<String>,
    val initialScopeMode: Int,
    val initialCustomTargets: Set<String>,
    val isApkModule: Boolean,
    val source: Rect = Rect.Zero,
    val sourceBoundsProvider: () -> Rect = { source },
    val onSave: (scopeMode: Int, customTargets: Set<String>) -> Unit,
    val sessionId: Long = System.nanoTime()
)

@Composable
internal fun AddonScopeFlightOverlay(
    target: ScopeFlightTarget?,
    installedApps: List<AppInfoItem>,
    installedAppsLoading: Boolean,
    scrollBlur: GraphicsLayerRecordingState,
    topInsetPx: Float,
    closeSignal: Int,
    onProgress: (Float) -> Unit,
    onClose: () -> Unit
) {
    val flight = target ?: return
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current

    val flightAnim = remember(flight.sessionId) { Animatable(0f) }
    var closing by remember(flight.sessionId) { mutableStateOf(false) }

    val hostCoordsRef = remember(flight.sessionId) { StudioCoordsRef() }
    val cardCoordsRef = remember(flight.sessionId) { StudioCoordsRef() }
    val flightCoordsRef = remember(flight.sessionId) { StudioCoordsRef() }

    var scopeMode by remember(flight.sessionId) { mutableIntStateOf(flight.initialScopeMode.coerceIn(0, 2)) }
    var customTargets by remember(flight.sessionId) { mutableStateOf(flight.initialCustomTargets) }
    var savedPillSummary by remember(flight.sessionId) { mutableStateOf<String?>(null) }
    var searchQuery by rememberSaveable(flight.sessionId) { mutableStateOf("") }
    var showSystemApps by rememberSaveable(flight.sessionId) { mutableStateOf(false) }
    var launchableOnly by rememberSaveable(flight.sessionId) { mutableStateOf(false) }

    var fallbackApps by remember(flight.sessionId) { mutableStateOf<List<AppInfoItem>>(emptyList()) }
    var fallbackLoading by remember(flight.sessionId) { mutableStateOf(false) }

    val allApps = if (installedApps.isNotEmpty()) installedApps else fallbackApps
    val appsLoading = (installedAppsLoading && installedApps.isEmpty()) || fallbackLoading

    // Freeze initial pinned ordering per session so rows never jump under the finger while toggling
    val initiallyPinned = remember(flight.sessionId) {
        flight.initialCustomTargets + flight.defaultTargets
    }

    LaunchedEffect(flight.sessionId) {
        withFrameNanos { }
        if (!closing) {
            haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
            flightAnim.animateTo(
                targetValue = 1f,
                animationSpec = spring(
                    stiffness = 105f,
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    visibilityThreshold = 0.002f
                )
            )
        }
    }

    LaunchedEffect(flight.sessionId, installedApps.isEmpty(), installedAppsLoading) {
        if (installedApps.isEmpty() && !installedAppsLoading && fallbackApps.isEmpty()) {
            fallbackLoading = true
            fallbackApps = withContext(Dispatchers.IO) {
                loadInstalledApps(context.packageManager)
            }
            fallbackLoading = false
        }
    }

    fun closeAnimated(afterClose: (() -> Unit)? = null) {
        if (closing) return
        closing = true
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
        scope.launch {
            flightAnim.stop()
            try {
                flightAnim.animateTo(
                    targetValue = 0f,
                    animationSpec = spring(
                        stiffness = 155f,
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        visibilityThreshold = 0.005f
                    )
                )
            } finally {
                onProgress(0f)
                afterClose?.invoke()
                onClose()
            }
        }
    }

    BackHandler(enabled = !closing) {
        closeAnimated()
    }

    val initialCloseSignal = remember(flight.sessionId) { closeSignal }
    LaunchedEffect(closeSignal) {
        if (closeSignal > initialCloseSignal && !closing) {
            closeAnimated()
        }
    }

    val rawT = flightAnim.value.coerceIn(0f, 1f)
    val morphT = sstepE(rawT, 0f, 1f)
    DisposableEffect(morphT) {
        onProgress(morphT)
        onDispose { }
    }

    val startBg = MaterialTheme.colorScheme.surfaceContainerHighest
    val endBg = MaterialTheme.colorScheme.surfaceContainerHigh
    val containerColor = lerpColor(startBg, endBg, sstepE(morphT, 0.10f, 0.72f))
    val scrimAlpha = 0.42f * sstepE(morphT, 0.40f, 0.92f)
    val blurReveal = sstepE(morphT, 0.45f, 0.96f)
    val cornerProgress = sstepE(morphT, 0.22f, 0.86f)
    val modalShape = RoundedCornerShape(lerp(14.dp, 26.dp, cornerProgress))
    val cardBorderColor = containerColor.edgeOutline()

    val flightProgress = sstepE(morphT, 0.0f, 0.96f)
    val contentReveal = sstepE(morphT, 0.16f, 0.88f)

    val topInsetDp = with(density) { topInsetPx.coerceAtLeast(0f).toDp() }
    val navBottomDp = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val imeBottomDp = WindowInsets.ime.asPaddingValues().calculateBottomPadding()
    val effectiveBottomDp = maxOf(navBottomDp, imeBottomDp)
    val effectiveBottomPx = with(density) { effectiveBottomDp.toPx() }

    val appsByPkg = remember(allApps) { allApps.associateBy { it.packageName } }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .zIndex(1f)
    ) {
        val maxW = maxWidth
        val maxH = maxHeight
        val fallbackWpx = with(density) { maxWidth.toPx() }
        val fallbackHpx = with(density) { maxHeight.toPx() }

        val liveSource = flight.sourceBoundsProvider().let {
            if (it.width > 1f && it.height > 1f) it else flight.source
        }
        val endW = (maxW - 16.dp).coerceAtLeast(0.dp)
        val startW = if (liveSource.width > 1f) {
            with(density) { liveSource.width.roundToInt().toDp() }
        } else {
            endW
        }.coerceIn(0.dp, maxW)

        val endH = (maxH - topInsetDp - effectiveBottomDp - 8.dp).coerceAtLeast(240.dp)
        val startH = if (liveSource.height > 1f) {
            with(density) { liveSource.height.roundToInt().toDp() }
        } else {
            44.dp
        }.coerceIn(42.dp, maxH)

        val cardWidth: Dp = lerp(startW, endW, sstepE(morphT, 0f, 0.90f))
        val cardHeight: Dp = lerp(startH, endH, sstepE(morphT, 0f, 0.92f))

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = scrimAlpha))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = { if (!closing) closeAnimated() }
                )
        )

        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = topInsetDp, bottom = effectiveBottomDp)
                .onPlaced { hostCoordsRef.value = it }
                .onGloballyPositioned { hostCoordsRef.value = it },
            contentAlignment = Alignment.Center
        ) {
            val hostBounds = hostCoordsRef.value?.boundsInRoot()
            val targetHost = when {
                hostBounds != null && hostBounds.width > 1f && hostBounds.height > 1f -> hostBounds
                else -> Rect(
                    0f,
                    topInsetPx.coerceAtMost(fallbackHpx),
                    fallbackWpx,
                    (fallbackHpx - effectiveBottomPx).coerceAtLeast(topInsetPx + 1f)
                )
            }
            val src = liveSource
            val dockW = 1f - flightProgress
            val cardWpx = with(density) { cardWidth.toPx() }.roundToInt()
            val cardHpx = with(density) { cardHeight.toPx() }.roundToInt().coerceAtLeast(1)
            val hostWpx = targetHost.width.roundToInt()
            val hostHpx = targetHost.height.roundToInt()
            val e0x = (hostWpx - cardWpx) / 2 + cardWpx / 2f - targetHost.width / 2f
            val e0y = (hostHpx - cardHpx) / 2 + cardHpx / 2f - targetHost.height / 2f

            val dx = if (targetHost.width > 1f && src.width > 1f) {
                (src.center.x - targetHost.center.x - e0x) * dockW
            } else 0f
            val dy = if (targetHost.height > 1f && src.height > 1f) {
                (src.center.y - targetHost.center.y - e0y) * dockW
            } else 0f

            val clipViewport = scrollBlur.contentBounds
                .takeIf { it.width > 1f && it.height > 1f }
                ?: Rect(0f, 0f, fallbackWpx, fallbackHpx)

            Box(
                modifier = Modifier
                    .width(cardWidth)
                    .height(cardHeight)
                    .onPlaced { flightCoordsRef.value = it }
                    .graphicsLayer {
                        translationX = dx
                        translationY = dy
                    }
                    .drawWithContent {
                        if (clipViewport.width > 1f && flightProgress < 0.999f) {
                            val w = size.width
                            val h = size.height
                            val rL = src.center.x - w / 2f
                            val rT = src.center.y - h / 2f
                            val keep = 1f - flightProgress
                            clipRect(
                                left = (clipViewport.left - rL).coerceIn(0f, w) * keep,
                                top = (clipViewport.top - rT).coerceIn(0f, h) * keep,
                                right = w - (w - (clipViewport.right - rL).coerceIn(0f, w)) * keep,
                                bottom = h - (h - (clipViewport.bottom - rT).coerceIn(0f, h)) * keep
                            ) {
                                this@drawWithContent.drawContent()
                            }
                        } else {
                            drawContent()
                        }
                    },
                contentAlignment = Alignment.TopCenter
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(modalShape)
                        .border(1.dp, cardBorderColor, modalShape)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            enabled = !closing,
                            onClick = {}
                        )
                ) {
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .background(containerColor)
                    )
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        Box(
                            modifier = Modifier
                                .matchParentSize()
                                .graphicsLayer {
                                    clip = true
                                    alpha = blurReveal
                                }
                                .onPlaced { cardCoordsRef.value = it }
                                .onGloballyPositioned { cardCoordsRef.value = it }
                                .cardFlightBlurMask(
                                    state = scrollBlur,
                                    coordsProvider = { cardCoordsRef.value }
                                )
                        )
                        Box(
                            modifier = Modifier
                                .matchParentSize()
                                .background(
                                    containerColor.copy(
                                        alpha = lerpFloat(1f, 0.66f, blurReveal)
                                    )
                                )
                        )
                    }

                    val pillFaceAlpha = 1f - sstepE(morphT, 0.04f, 0.30f)
                    val expandedHeaderAlpha = sstepE(morphT, 0.16f, 0.62f)
                    val headerHeight = lerp(startH, 76.dp, cornerProgress)
                    val displayPillSummary = savedPillSummary ?: flight.pillSummaryText.ifBlank { flight.title }

                    Column(modifier = Modifier.fillMaxSize()) {
                        // 1. 1:1 Pill Face <-> Expanded Modal Header
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(headerHeight)
                        ) {
                            if (pillFaceAlpha > 0.01f) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .alpha(pillFaceAlpha)
                                        .padding(horizontal = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Tune,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = displayPillSummary,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Icon(
                                        imageVector = Icons.Rounded.KeyboardArrowDown,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }

                            if (expandedHeaderAlpha > 0.01f) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .alpha(expandedHeaderAlpha)
                                        .clickable(
                                            interactionSource = remember { MutableInteractionSource() },
                                            indication = null,
                                            enabled = !closing && morphT > 0.5f,
                                            onClick = {
                                                haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                                                closeAnimated()
                                            }
                                        )
                                        .padding(horizontal = 20.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    if (flight.iconBitmap != null) {
                                        BitmapIcon(
                                            bitmap = flight.iconBitmap,
                                            size = 44.dp,
                                            fallback = Icons.Rounded.Extension
                                        )
                                    } else {
                                        DrawableIcon(
                                            drawable = flight.iconDrawable,
                                            size = 44.dp,
                                            fallback = Icons.Rounded.Extension
                                        )
                                    }

                                    Column(
                                        modifier = Modifier
                                            .weight(1f)
                                            .padding(horizontal = 12.dp),
                                        verticalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        SliderTitleText(
                                            title = flight.title,
                                            growProgress = sstepE(morphT, 0.16f, 0.80f),
                                            maxGrow = 1.25f,
                                            baseStyle = MaterialTheme.typography.titleMedium.copy(
                                                fontWeight = FontWeight.Bold
                                            ),
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                        Text(
                                            text = flight.subtitle,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }

                                    Box(
                                        modifier = Modifier.size(32.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.KeyboardArrowDown,
                                            contentDescription = stringResource(R.string.btn_close),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier
                                                .size(22.dp)
                                                .rotate(lerpFloat(0f, 180f, cornerProgress))
                                        )
                                    }
                                }
                            }
                        }

                        // 2. Unfolding Body: Mode Tabs + Dynamic Target Content + Footer
                        if (contentReveal > 0.005f) {
                            val animatedModePos by animateFloatAsState(
                                targetValue = scopeMode.toFloat(),
                                animationSpec = spring(
                                    stiffness = Spring.StiffnessMediumLow,
                                    dampingRatio = Spring.DampingRatioNoBouncy
                                ),
                                label = "ScopeModeTabPos"
                            )

                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f)
                                    .alpha(contentReveal)
                                    .padding(bottom = 16.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                // Segmented mode selector: Manifest | Custom | Merge
                                AppIconsTabs(
                                    titles = listOf(
                                        stringResource(R.string.addon_scope_label_default),
                                        stringResource(R.string.addon_scope_label_custom),
                                        stringResource(R.string.addon_scope_label_merge)
                                    ),
                                    position = animatedModePos,
                                    onTabClick = { scopeMode = it }
                                )

                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .weight(1f)
                                        .padding(horizontal = 20.dp)
                                ) {
                                    AnimatedContent(
                                        targetState = scopeMode,
                                        transitionSpec = {
                                            val dir = if (targetState > initialState) 1 else -1
                                            (slideInHorizontally(
                                                animationSpec = spring(
                                                    stiffness = Spring.StiffnessMediumLow,
                                                    dampingRatio = Spring.DampingRatioNoBouncy
                                                )
                                            ) { fullW -> dir * fullW } + fadeIn(tween(180))) togetherWith
                                                (slideOutHorizontally(
                                                    animationSpec = spring(
                                                        stiffness = Spring.StiffnessMediumLow,
                                                        dampingRatio = Spring.DampingRatioNoBouncy
                                                    )
                                                ) { fullW -> -dir * fullW } + fadeOut(tween(140)))
                                        },
                                        label = "ScopeModeContentSlide"
                                    ) { currentMode ->
                                        if (currentMode == 0) {
                                            // Mode 0: Manifest targets only (read-only overview)
                                            LazyColumn(
                                                modifier = Modifier.fillMaxSize(),
                                                verticalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                if (flight.description.isNotBlank() || flight.extraInfoLine != null) {
                                                    item(key = "scope_meta_info") {
                                                        val infoBg = MaterialTheme.colorScheme.surface
                                                        Card(
                                                            shape = RoundedCornerShape(18.dp),
                                                            colors = CardDefaults.cardColors(containerColor = infoBg),
                                                            border = BorderStroke(1.dp, infoBg.edgeOutline()),
                                                            modifier = Modifier.fillMaxWidth()
                                                        ) {
                                                            Column(
                                                                modifier = Modifier.padding(14.dp),
                                                                verticalArrangement = Arrangement.spacedBy(4.dp)
                                                            ) {
                                                                if (flight.description.isNotBlank()) {
                                                                    Text(
                                                                        text = flight.description,
                                                                        style = MaterialTheme.typography.bodySmall,
                                                                        color = MaterialTheme.colorScheme.onSurface
                                                                    )
                                                                }
                                                                Text(
                                                                    text = flight.idLine,
                                                                    style = MaterialTheme.typography.labelSmall,
                                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                                )
                                                                flight.extraInfoLine?.let { cls ->
                                                                    Text(
                                                                        text = cls,
                                                                        style = MaterialTheme.typography.labelSmall,
                                                                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                                                                        maxLines = 1,
                                                                        overflow = TextOverflow.Ellipsis
                                                                    )
                                                                }
                                                            }
                                                        }
                                                    }
                                                }

                                                if (flight.defaultTargets.isEmpty()) {
                                                    item(key = "manifest_empty") {
                                                        EmptyStateText(stringResource(R.string.addon_no_apps_available))
                                                    }
                                                } else if (appsLoading && allApps.isEmpty()) {
                                                    item(key = "manifest_loading") {
                                                        LoadingDialogContent()
                                                    }
                                                } else {
                                                    item(key = "manifest_header") {
                                                        Text(
                                                            text = "${stringResource(R.string.addon_targets_default)} (${flight.defaultTargets.size})",
                                                            style = MaterialTheme.typography.labelLarge,
                                                            fontWeight = FontWeight.SemiBold,
                                                            color = MaterialTheme.colorScheme.primary,
                                                            modifier = Modifier.padding(top = 4.dp)
                                                        )
                                                    }
                                                    items(flight.defaultTargets.sorted(), key = { "def_$it" }) { pkg ->
                                                        val appItem = appsByPkg[pkg]
                                                        ManifestTargetRow(
                                                            packageName = pkg,
                                                            label = appItem?.label ?: pkg,
                                                            icon = appItem?.icon,
                                                            showBuiltinBadge = !flight.isApkModule && pkg in BUILTIN_WHITELIST
                                                        )
                                                    }
                                                }
                                            }
                                        } else {
                                            // Mode 1 (Custom ONLY — nothing locked!) or Mode 2 (Merge — manifest locked + custom)
                                            val lockDefaults = currentMode == 2
                                            AddonAppPickerListSection(
                                                allApps = allApps,
                                                isLoading = appsLoading,
                                                defaultTargets = flight.defaultTargets,
                                                lockDefaults = lockDefaults,
                                                selected = customTargets,
                                                initiallyPinned = initiallyPinned,
                                                searchQuery = searchQuery,
                                                showSystemApps = showSystemApps,
                                                launchableOnly = launchableOnly,
                                                onSearchChange = { searchQuery = it },
                                                onToggleSystem = { showSystemApps = !showSystemApps },
                                                onToggleLaunchable = { launchableOnly = !launchableOnly },
                                                onSelectionChange = { customTargets = it }
                                            )
                                        }
                                    }
                                }

                                // Sticky Footer: Cancel + Save
                                val effectiveCount = when (scopeMode) {
                                    1 -> customTargets.size
                                    2 -> (flight.defaultTargets + customTargets).size
                                    else -> flight.defaultTargets.size
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 20.dp),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    SecondaryActionPill(
                                        icon = Icons.Rounded.Close,
                                        label = stringResource(R.string.addon_btn_cancel),
                                        enabled = !closing,
                                        onClick = { closeAnimated() },
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(46.dp)
                                    )
                                    StudioTabStyledApplyButton(
                                        isActive = false,
                                        applyLabel = "${stringResource(R.string.addon_btn_save)} ($effectiveCount)",
                                        activeLabel = stringResource(R.string.addon_btn_save),
                                        enabled = !closing && morphT > 0.5f,
                                        onClick = {
                                            val finalMode = scopeMode
                                            val finalCustom = customTargets
                                            val finalTargets = when (finalMode) {
                                                1 -> finalCustom
                                                2 -> flight.defaultTargets + finalCustom
                                                else -> flight.defaultTargets
                                            }
                                            val modeText = context.getString(
                                                when (finalMode) {
                                                    1 -> R.string.addon_scope_label_custom
                                                    2 -> R.string.addon_scope_label_merge
                                                    else -> R.string.addon_scope_label_default
                                                }
                                            )
                                            val targetsText = if (finalTargets.isEmpty()) {
                                                if (flight.isApkModule) "—" else ""
                                            } else {
                                                val shown = finalTargets.take(2).joinToString(", ") { it.substringAfterLast('.') }
                                                if (finalTargets.size > 2) "$shown +${finalTargets.size - 2}" else shown
                                            }
                                            savedPillSummary = if (targetsText.isEmpty()) modeText else "$modeText • $targetsText"
                                            flight.onSave(finalMode, finalCustom)
                                            closeAnimated()
                                        },
                                        modifier = Modifier.weight(1.35f)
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

@Composable
private fun ManifestTargetRow(
    packageName: String,
    label: String,
    icon: Drawable?,
    showBuiltinBadge: Boolean
) {
    val bgColor = MaterialTheme.colorScheme.surface
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = bgColor),
        border = BorderStroke(1.dp, bgColor.edgeOutline()),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            DrawableIcon(drawable = icon, size = 38.dp, fallback = Icons.Rounded.Apps)
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = packageName,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (showBuiltinBadge) {
                val badgeBg = MaterialTheme.colorScheme.primaryContainer
                Box(
                    modifier = Modifier
                        .padding(start = 8.dp)
                        .clip(CircleShape)
                        .background(badgeBg)
                        .border(1.dp, badgeBg.edgeOutline(), CircleShape)
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                ) {
                    Text(
                        text = stringResource(R.string.addon_builtin_badge),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
            }
        }
    }
}

// =====================================================================
// Reusable Searchable & Filterable App Picker List (Zero Dialogs)
// =====================================================================

@Composable
internal fun AddonAppPickerListSection(
    allApps: List<AppInfoItem>,
    isLoading: Boolean,
    defaultTargets: Set<String>,
    lockDefaults: Boolean,
    selected: Set<String>,
    initiallyPinned: Set<String>,
    searchQuery: String,
    showSystemApps: Boolean,
    launchableOnly: Boolean,
    onSearchChange: (String) -> Unit,
    onToggleSystem: () -> Unit,
    onToggleLaunchable: () -> Unit,
    onSelectionChange: (Set<String>) -> Unit,
    modifier: Modifier = Modifier
) {
    val haptics = LocalHapticFeedback.current

    val filteredApps = remember(
        allApps, searchQuery, showSystemApps, launchableOnly,
        selected, defaultTargets, initiallyPinned
    ) {
        val query = searchQuery.trim().lowercase(Locale.getDefault())
        allApps
            .filter { app ->
                val isAlwaysVisible = app.packageName in selected || app.packageName in defaultTargets
                if (launchableOnly && !app.isLaunchable && !isAlwaysVisible) return@filter false
                if (!showSystemApps && app.isSystem && !isAlwaysVisible) return@filter false
                if (query.isNotEmpty()) {
                    app.label.lowercase(Locale.getDefault()).contains(query) ||
                        app.packageName.lowercase(Locale.US).contains(query)
                } else {
                    true
                }
            }
            .sortedWith(
                compareByDescending<AppInfoItem> { it.packageName in initiallyPinned }
                    .thenBy { it.label.lowercase(Locale.getDefault()) }
            )
    }

    Column(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        AppIconsSearchField(
            query = searchQuery,
            hint = stringResource(R.string.addon_search_apps),
            onQueryChange = onSearchChange
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AddonFilterPill(
                label = stringResource(R.string.addon_show_system),
                selected = showSystemApps,
                onClick = onToggleSystem,
                modifier = Modifier.weight(1f)
            )
            AddonFilterPill(
                label = stringResource(R.string.addon_launchable_only),
                selected = launchableOnly,
                onClick = onToggleLaunchable,
                modifier = Modifier.weight(1f)
            )
        }

        // Quick actions in Custom-only mode: seed from manifest or clear all
        if (!lockDefaults && (defaultTargets.isNotEmpty() || selected.isNotEmpty())) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (defaultTargets.isNotEmpty() && !selected.containsAll(defaultTargets)) {
                    SecondaryActionPill(
                        icon = Icons.Rounded.ContentCopy,
                        label = stringResource(R.string.addon_scope_label_default),
                        enabled = true,
                        onClick = { onSelectionChange(selected + defaultTargets) },
                        modifier = Modifier.weight(1f)
                    )
                }
                if (selected.isNotEmpty()) {
                    SecondaryActionPill(
                        icon = Icons.Rounded.Close,
                        label = stringResource(R.string.addon_selected_count, selected.size),
                        enabled = true,
                        onClick = { onSelectionChange(emptySet()) },
                        modifier = Modifier.weight(1f),
                        containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f),
                        contentColor = MaterialTheme.colorScheme.onErrorContainer
                    )
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentAlignment = Alignment.Center
        ) {
            when {
                isLoading -> LoadingDialogContent()
                filteredApps.isEmpty() -> EmptyStateText(
                    if (searchQuery.isNotBlank()) stringResource(R.string.addon_no_apps_match, searchQuery)
                    else stringResource(R.string.addon_no_apps_available)
                )
                else -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(items = filteredApps, key = { it.packageName }) { app ->
                        val isManifestTarget = app.packageName in defaultTargets
                        val isLocked = lockDefaults && isManifestTarget
                        val isChecked = isLocked || (app.packageName in selected)

                        val rowBg = if (isChecked) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = if (isLocked) 0.35f else 0.55f)
                        } else {
                            MaterialTheme.colorScheme.surface
                        }

                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(18.dp))
                                .clickable(enabled = !isLocked) {
                                    haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                                    val next = if (app.packageName in selected) {
                                        selected - app.packageName
                                    } else {
                                        selected + app.packageName
                                    }
                                    onSelectionChange(next)
                                },
                            shape = RoundedCornerShape(18.dp),
                            colors = CardDefaults.cardColors(containerColor = rowBg),
                            border = BorderStroke(1.dp, rowBg.edgeOutline())
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                DrawableIcon(
                                    drawable = app.icon,
                                    size = 40.dp,
                                    fallback = Icons.Rounded.Apps
                                )

                                Spacer(Modifier.width(12.dp))

                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = app.label,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false)
                                        )
                                        if (isManifestTarget) {
                                            SmallTagPill(
                                                text = stringResource(R.string.addon_default_target_badge),
                                                bg = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                                                fg = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                        if (app.isSystem) {
                                            SmallTagPill(
                                                text = stringResource(R.string.launcher_hidden_apps_system_badge),
                                                bg = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f),
                                                fg = MaterialTheme.colorScheme.onErrorContainer
                                            )
                                        }
                                    }
                                    Text(
                                        text = app.packageName,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                Checkbox(
                                    checked = isChecked,
                                    onCheckedChange = null,
                                    enabled = !isLocked,
                                    modifier = Modifier.padding(start = 10.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SmallTagPill(text: String, bg: Color, fg: Color) {
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(bg)
            .padding(horizontal = 6.dp, vertical = 2.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = fg,
            maxLines = 1
        )
    }
}

@Composable
private fun AddonFilterPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val haptics = LocalHapticFeedback.current
    val selFraction by animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = spring(
            stiffness = Spring.StiffnessMediumLow,
            dampingRatio = Spring.DampingRatioNoBouncy
        ),
        label = "AddonFilterPillFraction"
    )
    val corner by animateDpAsState(
        targetValue = if (selected) 24.dp else 14.dp,
        animationSpec = spring(
            stiffness = Spring.StiffnessMediumLow,
            dampingRatio = Spring.DampingRatioNoBouncy
        ),
        label = "AddonFilterPillCorner"
    )
    val bgColor by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surface
        },
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "AddonFilterPillBg"
    )
    val contentColor by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.onPrimaryContainer
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "AddonFilterPillFg"
    )
    val shape = RoundedCornerShape(corner)

    Row(
        modifier = modifier
            .height(40.dp)
            .graphicsLayer {
                val scale = 0.97f + 0.03f * selFraction
                scaleX = scale
                scaleY = scale
            }
            .clip(shape)
            .background(bgColor)
            .border(1.dp, bgColor.edgeOutline(), shape)
            .clickable {
                haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                onClick()
            }
            .padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selFraction >= 0.5f) FontWeight.Bold else FontWeight.Medium,
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center
        )
    }
}

// =====================================================================
// Compat wrapper for APP_LIST addon settings (AddonSettingControlsExtra)
// =====================================================================

@Composable
internal fun AppPickerDialog(
    defaultTargets: Set<String>,
    selectedPackages: Set<String>,
    launchableOnlyDefault: Boolean = false,
    onDismiss: () -> Unit,
    onConfirm: (Set<String>) -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        StandaloneAddonAppPickerScreen(
            title = stringResource(R.string.addon_select_apps),
            defaultTargets = defaultTargets,
            selectedPackages = selectedPackages,
            launchableOnlyDefault = launchableOnlyDefault,
            onDismiss = onDismiss,
            onConfirm = onConfirm
        )
    }
}

@Composable
private fun StandaloneAddonAppPickerScreen(
    title: String,
    defaultTargets: Set<String>,
    selectedPackages: Set<String>,
    launchableOnlyDefault: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (Set<String>) -> Unit
) {
    val context = LocalContext.current
    val blurState = rememberGraphicsLayerRecordingState()
    val statusBarTopDp = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBottomDp = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val topBarHeight = 56.dp + statusBarTopDp

    var allApps by remember { mutableStateOf<List<AppInfoItem>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    var selected by remember { mutableStateOf(selectedPackages) }
    var searchQuery by remember { mutableStateOf("") }
    var showSystemApps by remember { mutableStateOf(false) }
    var launchableOnly by remember { mutableStateOf(launchableOnlyDefault) }
    val initiallyPinned = remember(selectedPackages, defaultTargets) { selectedPackages + defaultTargets }

    LaunchedEffect(Unit) {
        allApps = withContext(Dispatchers.IO) { loadInstalledApps(context.packageManager) }
        isLoading = false
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surfaceContainer)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .recordLayer(state = blurState, backgroundColor = MaterialTheme.colorScheme.surfaceContainer)
                .padding(
                    start = 16.dp,
                    end = 16.dp,
                    top = topBarHeight + 12.dp,
                    bottom = navBottomDp + 16.dp
                ),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            AddonAppPickerListSection(
                allApps = allApps,
                isLoading = isLoading,
                defaultTargets = defaultTargets,
                lockDefaults = false,
                selected = selected,
                initiallyPinned = initiallyPinned,
                searchQuery = searchQuery,
                showSystemApps = showSystemApps,
                launchableOnly = launchableOnly,
                onSearchChange = { searchQuery = it },
                onToggleSystem = { showSystemApps = !showSystemApps },
                onToggleLaunchable = { launchableOnly = !launchableOnly },
                onSelectionChange = { selected = it },
                modifier = Modifier.weight(1f)
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SecondaryActionPill(
                    icon = Icons.Rounded.Close,
                    label = stringResource(R.string.addon_btn_cancel),
                    enabled = true,
                    onClick = onDismiss,
                    modifier = Modifier
                        .weight(1f)
                        .height(46.dp)
                )
                StudioTabStyledApplyButton(
                    isActive = false,
                    applyLabel = stringResource(R.string.addon_confirm_count, selected.size),
                    activeLabel = stringResource(R.string.addon_confirm_count, selected.size),
                    enabled = true,
                    onClick = { onConfirm(selected) },
                    modifier = Modifier.weight(1.35f)
                )
            }
        }

        TopBarBlurOverlay(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter),
            topBarHeight = topBarHeight,
            blurState = blurState
        )
        TopStatusVeil(
            backgroundColor = MaterialTheme.colorScheme.surfaceContainer,
            veilHeight = statusBarTopDp + 14.dp,
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .zIndex(4f)
                .padding(top = statusBarTopDp, start = 4.dp, end = 16.dp)
                .height(56.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onDismiss) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.nav_back))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = stringResource(R.string.addon_selected_count, selected.size),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

class AddonAppPickerActivity : ComponentActivity() {
    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)

        val addonId = intent.getStringExtra(EXTRA_PICKER_ADDON_ID).orEmpty()
        val addonJar = intent.getStringExtra(EXTRA_PICKER_ADDON_JAR).orEmpty()
        val isSystemAddon = intent.getBooleanExtra(EXTRA_PICKER_IS_SYSTEM, false)
        val settingKey = intent.getStringExtra(EXTRA_PICKER_KEY).orEmpty()
        val settingTitle = intent.getStringExtra(EXTRA_PICKER_TITLE).orEmpty().ifBlank { settingKey }
        val provider = runCatching {
            SettingProvider.valueOf(intent.getStringExtra(EXTRA_PICKER_PROVIDER).orEmpty())
        }.getOrDefault(SettingProvider.GLOBAL)
        val storage = runCatching {
            SettingStorage.valueOf(intent.getStringExtra(EXTRA_PICKER_STORAGE).orEmpty())
        }.getOrDefault(SettingStorage.ADDON_FILE)
        val launchableOnly = intent.getBooleanExtra(EXTRA_PICKER_LAUNCHABLE_ONLY, false)
        val setting = AddonSettingDef(
            key = settingKey,
            title = settingTitle,
            type = SettingType.APP_LIST,
            provider = provider,
            storage = storage
        )
        val addon = AddonUiModel(
            id = addonId,
            entryClass = "",
            name = settingTitle,
            author = "",
            description = "",
            version = "",
            jarPath = addonJar,
            defaultTargets = emptySet(),
            enabled = true,
            scopeMode = 0,
            customTargets = emptySet(),
            isSystem = isSystemAddon
        )

        setContent {
            val context = LocalContext.current
            val colorScheme = if (isSystemInDarkTheme()) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            MaterialTheme(colorScheme = colorScheme) {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surfaceContainer) {
                    StandaloneAddonAppPickerScreen(
                        title = settingTitle,
                        defaultTargets = emptySet(),
                        selectedPackages = readStoredArray(context, setting, addon.id, addon.jarPath, addon.isSystem).toSet(),
                        launchableOnlyDefault = launchableOnly,
                        onDismiss = { finish() },
                        onConfirm = { packages ->
                            writeStoredArray(context, setting, addon.id, addon.jarPath, addon.isSystem, packages)
                            setResult(RESULT_OK)
                            finish()
                        }
                    )
                }
            }
        }
    }
}

