package org.pixel.customparts.ui.addons

import android.os.SystemClock
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.pixel.customparts.R
import org.pixel.customparts.activities.AddonPageActivity
import org.pixel.customparts.activities.SecondaryActionPill
import org.pixel.customparts.activities.StudioCoordsRef
import org.pixel.customparts.activities.unclippedBoundsInRoot
import org.pixel.customparts.ui.edgeOutline

@Composable
internal fun AddonJarsTabContent(
    addons: List<AddonUiModel>,
    isInitialLoading: Boolean,
    safeModeActive: Boolean,
    listState: LazyListState,
    pagePadding: PaddingValues,
    activeScopeKey: String?,
    onEnterSafeMode: () -> Unit,
    onExitSafeMode: () -> Unit,
    onImportJar: () -> Unit,
    onToggleAddon: (AddonUiModel, Boolean) -> Unit,
    onDeleteAddon: (AddonUiModel) -> Unit,
    onOpenScopeFlight: (AddonUiModel, String, Rect, () -> Rect) -> Unit,
    onRefresh: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var highlightedAddonId by remember { mutableStateOf<String?>(null) }
    val armedDeletes = remember { mutableStateMapOf<String, Long>() }

    val systemAddons = remember(addons) { addons.filter { it.isSystem } }
    val userAddons = remember(addons) { addons.filter { !it.isSystem } }
    val activeCount = remember(addons) { addons.count { it.enabled } }
    val activeAppsMap = remember(addons) { buildActiveAppsMap(addons) }

    fun scrollToAddonAndHighlight(addonId: String) {
        scope.launch {
            var idx = 0
            if (safeModeActive) idx++
            idx++ // overview/import card
            if (activeAppsMap.isNotEmpty()) idx++
            idx++ // system header
            val sysIdx = systemAddons.indexOfFirst { it.id == addonId }
            val targetIdx = if (sysIdx >= 0) {
                idx + sysIdx
            } else {
                idx += if (systemAddons.isEmpty()) 1 else systemAddons.size
                idx++ // user header
                val usrIdx = userAddons.indexOfFirst { it.id == addonId }
                if (usrIdx >= 0) idx + usrIdx else -1
            }
            if (targetIdx >= 0) {
                listState.animateScrollToItem(targetIdx)
            }
            highlightedAddonId = addonId
            delay(1500)
            if (highlightedAddonId == addonId) highlightedAddonId = null
        }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = pagePadding,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (isInitialLoading && addons.isEmpty()) {
            items(4, key = { "jar_skeleton_$it" }) {
                SkeletonAddonCard()
            }
            return@LazyColumn
        }

        if (safeModeActive) {
            item(key = "jar_safe_mode") {
                val bg = MaterialTheme.colorScheme.errorContainer
                Card(
                    colors = CardDefaults.cardColors(containerColor = bg),
                    shape = RoundedCornerShape(24.dp),
                    border = BorderStroke(1.dp, bg.edgeOutline()),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Rounded.Warning,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.size(22.dp)
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = stringResource(R.string.addon_safe_mode_title),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                        Text(
                            text = stringResource(R.string.addon_safe_mode_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.85f)
                        )
                        SecondaryActionPill(
                            icon = Icons.Rounded.Check,
                            label = stringResource(R.string.addon_safe_mode_exit),
                            enabled = true,
                            onClick = onExitSafeMode,
                            modifier = Modifier.fillMaxWidth(),
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError
                        )
                    }
                }
            }
        }

        // Overview + Import JAR + Safe Mode card
        item(key = "jar_overview_import") {
            val bg = MaterialTheme.colorScheme.surface
            Card(
                colors = CardDefaults.cardColors(containerColor = bg),
                shape = RoundedCornerShape(24.dp),
                border = BorderStroke(1.dp, bg.edgeOutline()),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = stringResource(R.string.addon_active_count, activeCount, addons.size),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = stringResource(R.string.addon_count, userAddons.size),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        SecondaryActionPill(
                            icon = Icons.Rounded.Add,
                            label = stringResource(R.string.addon_import),
                            enabled = true,
                            onClick = onImportJar,
                            modifier = Modifier.weight(1f),
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        if (!safeModeActive) {
                            SecondaryActionPill(
                                icon = Icons.Rounded.Warning,
                                label = stringResource(R.string.addon_safe_mode_enter),
                                enabled = true,
                                onClick = onEnterSafeMode,
                                modifier = Modifier.weight(1f),
                                containerColor = MaterialTheme.colorScheme.errorContainer,
                                contentColor = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                    }
                }
            }
        }

        if (activeAppsMap.isNotEmpty()) {
            item(key = "jar_active_apps") {
                ActiveAppsSection(
                    activeAppsMap = activeAppsMap,
                    onAddonClick = ::scrollToAddonAndHighlight,
                    onDisableAddon = { addonId ->
                        addons.find { it.id == addonId }?.let { onToggleAddon(it, false) }
                    }
                )
            }
        }

        // === System addons ===
        item(key = "header_system_addons") {
            SectionHeader(stringResource(R.string.addon_section_system))
        }

        if (systemAddons.isEmpty()) {
            item(key = "empty_system_addons") {
                EmptySectionCard(
                    title = stringResource(R.string.addon_system_empty_title),
                    description = stringResource(R.string.addon_system_empty_desc)
                )
            }
        } else {
            items(systemAddons, key = { "sys_${it.id}" }) { addon ->
                val armedTime = armedDeletes[addon.id] ?: 0L
                val trashArmed = armedTime > 0L
                LaunchedEffect(armedTime) {
                    if (armedTime <= 0L) return@LaunchedEffect
                    delay(3000L)
                    if (armedDeletes[addon.id] == armedTime) armedDeletes.remove(addon.id)
                }
                AddonCard(
                    addon = addon,
                    isSystem = true,
                    isHighlighted = highlightedAddonId == addon.id,
                    isScopeHiddenForFlight = activeScopeKey == "jar_${addon.id}",
                    trashArmed = trashArmed,
                    onToggle = { onToggleAddon(addon, it) },
                    onOpenScopeFlight = { pillSummary, bounds, provider ->
                        onOpenScopeFlight(addon, pillSummary, bounds, provider)
                    },
                    onTrashClick = if (addon.hasDataOverride) {
                        {
                            if (trashArmed) {
                                armedDeletes.remove(addon.id)
                                onDeleteAddon(addon)
                            } else {
                                armedDeletes[addon.id] = SystemClock.uptimeMillis()
                            }
                        }
                    } else null,
                    onRefresh = onRefresh
                )
            }
        }

        // === User addons ===
        item(key = "header_user_addons") {
            SectionHeader(stringResource(R.string.addon_section_user))
        }

        if (userAddons.isEmpty()) {
            item(key = "empty_user_addons") {
                EmptySectionCard(
                    title = stringResource(R.string.addon_user_empty_title),
                    description = stringResource(R.string.addon_user_empty_desc)
                )
            }
        } else {
            items(userAddons, key = { "usr_${it.id}" }) { addon ->
                val armedTime = armedDeletes[addon.id] ?: 0L
                val trashArmed = armedTime > 0L
                LaunchedEffect(armedTime) {
                    if (armedTime <= 0L) return@LaunchedEffect
                    delay(3000L)
                    if (armedDeletes[addon.id] == armedTime) armedDeletes.remove(addon.id)
                }
                AddonCard(
                    addon = addon,
                    isSystem = false,
                    isHighlighted = highlightedAddonId == addon.id,
                    isScopeHiddenForFlight = activeScopeKey == "jar_${addon.id}",
                    trashArmed = trashArmed,
                    onToggle = { onToggleAddon(addon, it) },
                    onOpenScopeFlight = { pillSummary, bounds, provider ->
                        onOpenScopeFlight(addon, pillSummary, bounds, provider)
                    },
                    onTrashClick = {
                        if (trashArmed) {
                            armedDeletes.remove(addon.id)
                            onDeleteAddon(addon)
                        } else {
                            armedDeletes[addon.id] = SystemClock.uptimeMillis()
                        }
                    },
                    onRefresh = onRefresh
                )
            }
        }
    }
}

@Composable
internal fun SkeletonAddonCard() {
    val pulse = rememberInfiniteTransition(label = "SkeletonAddonPulse")
    val alpha by pulse.animateFloat(
        initialValue = 0.35f,
        targetValue = 0.75f,
        animationSpec = infiniteRepeatable(
            animation = tween(700),
            repeatMode = RepeatMode.Reverse
        ),
        label = "SkeletonAddonAlpha"
    )
    val bgColor = MaterialTheme.colorScheme.surface
    val blockColor = MaterialTheme.colorScheme.surfaceContainerHighest
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .height(148.dp),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = bgColor),
        border = BorderStroke(1.dp, bgColor.edgeOutline())
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp, vertical = 16.dp)
                .alpha(alpha),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(blockColor)
                )
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.55f)
                            .height(15.dp)
                            .clip(CircleShape)
                            .background(blockColor)
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.35f)
                            .height(11.dp)
                            .clip(CircleShape)
                            .background(blockColor)
                    )
                }
                Box(
                    modifier = Modifier
                        .width(48.dp)
                        .height(28.dp)
                        .clip(CircleShape)
                        .background(blockColor)
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(40.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(blockColor)
            )
        }
    }
}

@Composable
private fun AddonCard(
    addon: AddonUiModel,
    isSystem: Boolean,
    isHighlighted: Boolean,
    isScopeHiddenForFlight: Boolean,
    trashArmed: Boolean,
    onToggle: (Boolean) -> Unit,
    onOpenScopeFlight: (String, Rect, () -> Rect) -> Unit,
    onTrashClick: (() -> Unit)?,
    onRefresh: () -> Unit
) {
    val haptics = LocalHapticFeedback.current
    val effectiveTargets = remember(addon.scopeMode, addon.defaultTargets, addon.customTargets, addon.settingsOnly) {
        getEffectiveTargets(addon)
    }
    var settingsExpanded by remember(addon.id) { mutableStateOf(false) }

    val customCardColor = remember(addon.cardColor) {
        if (addon.cardColor.isNotEmpty()) {
            try { Color(android.graphics.Color.parseColor(addon.cardColor)) }
            catch (_: Throwable) { null }
        } else null
    }
    val baseCardColor by animateColorAsState(
        targetValue = customCardColor ?: if (addon.enabled) {
            MaterialTheme.colorScheme.surfaceContainerHigh
        } else {
            MaterialTheme.colorScheme.surface
        },
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "AddonCardBg"
    )

    val infiniteTransition = rememberInfiniteTransition(label = "highlightPulse")
    val pulseAlpha by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 0.25f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 300),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulseAlpha"
    )

    val hasExpandablePanel = addon.settings.isNotEmpty() ||
        addon.mainEntries.isNotEmpty() ||
        addon.updateUrl.isNotBlank()

    Card(
        colors = CardDefaults.cardColors(containerColor = baseCardColor),
        shape = RoundedCornerShape(24.dp),
        border = BorderStroke(1.dp, baseCardColor.edgeOutline()),
        modifier = Modifier.fillMaxWidth()
    ) {
        @Composable
        fun BackgroundLayers(modifier: Modifier = Modifier) {
            if (addon.backgroundBitmap != null) {
                val bgImageBitmap = remember(addon.id) { addon.backgroundBitmap.asImageBitmap() }
                val bgAlphaFloat = (addon.backgroundAlpha / 100f).coerceIn(0f, 1f) *
                    if (addon.enabled) 1f else 0.4f
                Image(
                    bitmap = bgImageBitmap,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = modifier
                        .alpha(bgAlphaFloat)
                        .then(
                            if (addon.backgroundBlur && addon.backgroundBlurRadius > 0)
                                Modifier.blur(addon.backgroundBlurRadius.dp)
                            else Modifier
                        )
                )
                if (addon.backgroundMode == "gradient" && addon.backgroundGradientSteps.size >= 2) {
                    val gradientColors = addon.backgroundGradientSteps.map { opacity ->
                        baseCardColor.copy(alpha = (opacity / 100f).coerceIn(0f, 1f))
                    }
                    Box(modifier = modifier.background(Brush.verticalGradient(colors = gradientColors)))
                }
            }
        }

        val toggleExpand = {
            haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
            settingsExpanded = !settingsExpanded
        }

        Box {
            if (addon.backgroundScope == "header") {
                Column {
                    Box {
                        BackgroundLayers(Modifier.matchParentSize())
                        AddonCardHeader(
                            addon = addon,
                            effectiveTargets = effectiveTargets,
                            hasExpandablePanel = hasExpandablePanel,
                            settingsExpanded = settingsExpanded,
                            isScopeHiddenForFlight = isScopeHiddenForFlight,
                            trashArmed = trashArmed,
                            onToggle = onToggle,
                            onHeaderClick = toggleExpand,
                            onOpenScopeFlight = onOpenScopeFlight,
                            onTrashClick = onTrashClick
                        )
                    }
                    AddonCardSettings(addon = addon, settingsExpanded = settingsExpanded, onRefresh = onRefresh)
                }
            } else {
                BackgroundLayers(Modifier.matchParentSize())
                Column {
                    AddonCardHeader(
                        addon = addon,
                        effectiveTargets = effectiveTargets,
                        hasExpandablePanel = hasExpandablePanel,
                        settingsExpanded = settingsExpanded,
                        isScopeHiddenForFlight = isScopeHiddenForFlight,
                        trashArmed = trashArmed,
                        onToggle = onToggle,
                        onHeaderClick = toggleExpand,
                        onOpenScopeFlight = onOpenScopeFlight,
                        onTrashClick = onTrashClick
                    )
                    AddonCardSettings(addon = addon, settingsExpanded = settingsExpanded, onRefresh = onRefresh)
                }
            }

            if (isHighlighted) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = pulseAlpha))
                )
            }
        }
    }
}

@Composable
private fun AddonCardHeader(
    addon: AddonUiModel,
    effectiveTargets: Set<String>,
    hasExpandablePanel: Boolean,
    settingsExpanded: Boolean,
    isScopeHiddenForFlight: Boolean,
    trashArmed: Boolean,
    onToggle: (Boolean) -> Unit,
    onHeaderClick: () -> Unit,
    onOpenScopeFlight: (String, Rect, () -> Rect) -> Unit,
    onTrashClick: (() -> Unit)?
) {
    val haptics = LocalHapticFeedback.current
    val contentAlpha = if (addon.enabled) 1f else 0.55f
    val scopeCoordsRef = remember(addon.id) { StudioCoordsRef() }
    val chevronRotation by animateFloatAsState(
        targetValue = if (settingsExpanded) 180f else 0f,
        animationSpec = spring(
            stiffness = Spring.StiffnessMediumLow,
            dampingRatio = Spring.DampingRatioNoBouncy
        ),
        label = "AddonChevronRot"
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. Identity row — tap toggles addon ON/OFF
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable {
                    haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                    onToggle(!addon.enabled)
                },
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (addon.iconBitmap != null) {
                val iconImageBitmap = remember(addon.id) { addon.iconBitmap.asImageBitmap() }
                Image(
                    bitmap = iconImageBitmap,
                    contentDescription = null,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(12.dp))
                )
            } else {
                val iconBg = if (addon.enabled) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHighest
                }
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(iconBg)
                        .border(1.dp, iconBg.edgeOutline(), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Extension,
                        contentDescription = null,
                        modifier = Modifier.size(22.dp),
                        tint = if (addon.enabled) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }
            }

            Spacer(Modifier.width(14.dp))

            Column(
                modifier = Modifier
                    .weight(1f)
                    .alpha(contentAlpha),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = addon.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    val verBg = MaterialTheme.colorScheme.surfaceContainerHighest
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(verBg)
                            .border(1.dp, verBg.edgeOutline(), CircleShape)
                            .padding(horizontal = 7.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = "v${addon.version}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                    }
                }
                Text(
                    text = "${addon.author} • ${addon.id}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(Modifier.width(10.dp))

            Switch(
                checked = addon.enabled,
                onCheckedChange = {
                    haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                    onToggle(it)
                }
            )
        }

        // 2. Description (optional)
        if (addon.description.isNotBlank()) {
            Text(
                text = addon.description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.alpha(contentAlpha)
            )
        }

        // 3. Action bar: Target Scope pill + Settings expand + 2-tap Trash
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (addon.settingsOnly) {
                SecondaryActionPill(
                    icon = Icons.Rounded.Settings,
                    label = stringResource(R.string.addon_settings_title),
                    enabled = true,
                    onClick = onHeaderClick,
                    modifier = Modifier.weight(1f)
                )
            } else {
                val scopeLabel = when (addon.scopeMode) {
                    1 -> stringResource(R.string.addon_scope_label_custom)
                    2 -> stringResource(R.string.addon_scope_label_merge)
                    else -> stringResource(R.string.addon_scope_label_default)
                }
                val summaryText = if (effectiveTargets.isEmpty()) {
                    scopeLabel
                } else {
                    val preview = effectiveTargets.take(2).joinToString(", ") { it.substringAfterLast('.') }
                    val tail = if (effectiveTargets.size > 2) " +${effectiveTargets.size - 2}" else ""
                    "$scopeLabel • $preview$tail"
                }
                val pillBg = MaterialTheme.colorScheme.surfaceContainerHighest
                val pillShape = RoundedCornerShape(14.dp)

                Row(
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp)
                        .onPlaced { scopeCoordsRef.value = it }
                        .onGloballyPositioned { scopeCoordsRef.value = it }
                        .alpha(if (isScopeHiddenForFlight) 0f else contentAlpha)
                        .clip(pillShape)
                        .background(pillBg)
                        .border(1.dp, pillBg.edgeOutline(), pillShape)
                        .clickable(enabled = !isScopeHiddenForFlight) {
                            haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                            val liveRect = scopeCoordsRef.value
                                ?.takeIf { it.isAttached }
                                ?.unclippedBoundsInRoot()
                                ?: Rect.Zero
                            onOpenScopeFlight(summaryText, liveRect) {
                                scopeCoordsRef.value
                                    ?.takeIf { it.isAttached }
                                    ?.unclippedBoundsInRoot()
                                    ?: liveRect
                            }
                        }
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
                        text = summaryText,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = stringResource(R.string.addon_select_apps),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            if (hasExpandablePanel) {
                val expandBg = if (settingsExpanded) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHighest
                }
                val expandShape = RoundedCornerShape(14.dp)
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(expandShape)
                        .background(expandBg)
                        .border(1.dp, expandBg.edgeOutline(), expandShape)
                        .clickable(onClick = onHeaderClick),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = stringResource(R.string.addon_settings_title),
                        tint = if (settingsExpanded) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier
                            .size(20.dp)
                            .rotate(chevronRotation)
                    )
                }
            }

            if (onTrashClick != null) {
                val trashCorner by animateFloatAsState(
                    targetValue = if (trashArmed) 22f else 14f,
                    animationSpec = spring(
                        stiffness = Spring.StiffnessMedium,
                        dampingRatio = Spring.DampingRatioNoBouncy
                    ),
                    label = "AddonTrashCorner"
                )
                val trashBg = MaterialTheme.colorScheme.errorContainer
                val trashShape = RoundedCornerShape(trashCorner.dp)
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(trashShape)
                        .background(trashBg)
                        .border(1.dp, trashBg.edgeOutline(), trashShape)
                        .clickable {
                            haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                            onTrashClick()
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (trashArmed) Icons.Rounded.Check else Icons.Rounded.Delete,
                        contentDescription = stringResource(R.string.addon_btn_remove),
                        tint = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun AddonCardSettings(
    addon: AddonUiModel,
    settingsExpanded: Boolean,
    onRefresh: () -> Unit
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val importFailedMsg = stringResource(R.string.addon_import_failed)
    var settingsRevision by remember(addon.id) { mutableIntStateOf(0) }
    val allSettings = remember(addon.settings) { flattenSettings(addon.settings) }

    fun onSettingChanged(setting: AddonSettingDef, booleanValue: Boolean?) {
        if (booleanValue == true) {
            applyExclusiveSettingLogic(context, addon, setting, allSettings)
        }
        settingsRevision++
    }

    val settingsImportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val ok = importAddonSettings(context, uri, addon)
            if (!ok) Toast.makeText(context, importFailedMsg, Toast.LENGTH_SHORT).show()
            settingsRevision++
        }
    }
    val settingsExportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) exportAddonSettings(context, uri, addon)
    }

    val hasInlineSettings = addon.settings.isNotEmpty() || addon.updateUrl.isNotBlank()
    val hasMainEntries = addon.mainEntries.isNotEmpty()

    AnimatedVisibility(
        visible = settingsExpanded,
        enter = expandVertically(
            animationSpec = spring(
                stiffness = Spring.StiffnessMediumLow,
                dampingRatio = Spring.DampingRatioNoBouncy
            )
        ) + fadeIn(tween(180)),
        exit = shrinkVertically(
            animationSpec = spring(
                stiffness = Spring.StiffnessMedium,
                dampingRatio = Spring.DampingRatioNoBouncy
            )
        ) + fadeOut(tween(140))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 16.dp)
        ) {
            HorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)
            )

            if (!hasInlineSettings) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Info,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.addon_no_inline_settings_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (hasMainEntries) {
                    val accent = parseOptionalColor(addon.accentColor) ?: MaterialTheme.colorScheme.primary
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        addon.mainEntries.forEach { entry ->
                            val rowBg = MaterialTheme.colorScheme.surfaceContainerHighest
                            val rowShape = RoundedCornerShape(16.dp)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(rowShape)
                                    .background(rowBg)
                                    .border(1.dp, rowBg.edgeOutline(), rowShape)
                                    .clickable {
                                        haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                                        AddonPageActivity.start(
                                            context,
                                            addonId = addon.id,
                                            pageId = entry.leafId,
                                            title = entry.title,
                                            includeTargetActivityEntries = true
                                        )
                                    }
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                AddonMainEntryIcon(
                                    entry = entry,
                                    containerSize = 32.dp,
                                    fallbackTint = accent,
                                    fallbackContainer = accent.copy(alpha = 0.14f)
                                )
                                Spacer(Modifier.width(12.dp))
                                Text(
                                    text = entry.title,
                                    style = MaterialTheme.typography.bodyMedium.withAddonTextSize(entry.titleSizeSp),
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                    tint = accent
                                )
                            }
                        }
                    }
                }
            } else {
                val settingCategories = remember(addon.settings) { buildAddonSettingCategories(addon.settings) }
                settingCategories.forEachIndexed { categoryIndex, category ->
                    val categoryTitle = category.title.ifBlank {
                        if (settingCategories.size == 1) stringResource(R.string.addon_settings_title) else ""
                    }
                    if (categoryTitle.isNotBlank()) {
                        Text(
                            text = categoryTitle,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = parseOptionalColor(addon.accentColor) ?: MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 4.dp)
                        )
                    }
                    if (category.description.isNotBlank()) {
                        Text(
                            text = category.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 6.dp)
                        )
                    }
                    category.settings.forEachIndexed { settingIndex, setting ->
                        if (settingIndex > 0) {
                            HorizontalDivider(
                                modifier = Modifier.padding(horizontal = 20.dp),
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                            )
                        }
                        key(setting.key) {
                            AddonSettingControl(
                                setting = setting,
                                addon = addon,
                                modifier = addonGroupItemModifier(setting),
                                allSettings = allSettings,
                                dependencyRevision = settingsRevision,
                                onSettingChanged = ::onSettingChanged
                            )
                        }
                    }
                    if (categoryIndex < settingCategories.lastIndex) {
                        Spacer(Modifier.height(6.dp))
                    }
                }
            }

            Box(modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)) {
                AddonSettingsActions(
                    addon = addon,
                    onImport = { settingsImportLauncher.launch(arrayOf("application/json", "text/*", "*/*")) },
                    onExport = { settingsExportLauncher.launch("${sanitizeFileSegment(addon.id)}_settings.json") },
                    onRefresh = onRefresh
                )
            }
        }
    }
}

