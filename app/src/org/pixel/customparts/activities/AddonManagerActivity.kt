package org.pixel.customparts.activities

import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.pixel.customparts.R
import org.pixel.customparts.core.ApkModulesGate
import org.pixel.customparts.dynamicDarkColorScheme
import org.pixel.customparts.dynamicLightColorScheme
import org.pixel.customparts.manager.lsplant.RemotePrefs
import org.pixel.customparts.ui.SliderMorphRoot
import org.pixel.customparts.ui.TopBarBlurOverlay
import org.pixel.customparts.ui.TopStatusVeil
import org.pixel.customparts.ui.addons.AddonJarsTabContent
import org.pixel.customparts.ui.addons.AddonScopeFlightOverlay
import org.pixel.customparts.ui.addons.AddonUiModel
import org.pixel.customparts.ui.addons.AppInfoItem
import org.pixel.customparts.ui.addons.ScopeFlightTarget
import org.pixel.customparts.ui.addons.XposedModuleUiModel
import org.pixel.customparts.ui.addons.XposedModulesTabContent
import org.pixel.customparts.ui.addons.addModuleToRegistry
import org.pixel.customparts.ui.addons.deleteAddon
import org.pixel.customparts.ui.addons.enterAddonSafeMode
import org.pixel.customparts.ui.addons.exitAddonSafeMode
import org.pixel.customparts.ui.addons.importAddonJar
import org.pixel.customparts.ui.addons.isSafeModeActive
import org.pixel.customparts.ui.addons.loadInstalledApps
import org.pixel.customparts.ui.addons.removeModuleFromRegistry
import org.pixel.customparts.ui.addons.scanAddons
import org.pixel.customparts.ui.addons.scanInstalledModules
import org.pixel.customparts.ui.addons.syncWhitelist
import org.pixel.customparts.ui.addons.writeAddonEnabled
import org.pixel.customparts.ui.addons.writeCustomTargets
import org.pixel.customparts.ui.addons.writeScopeMode
import org.pixel.customparts.ui.recordLayer
import org.pixel.customparts.ui.rememberGraphicsLayerRecordingState
import org.pixel.customparts.ui.rememberSliderMorphHostState
import kotlin.math.roundToInt

private const val TAB_ADDON_JARS = 0
private const val TAB_ADDON_APK_MODULES = 1

class AddonManagerActivity : ComponentActivity() {
    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        setContent {
            val darkTheme = isSystemInDarkTheme()
            val context = LocalContext.current
            val colorScheme = if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)

            MaterialTheme(colorScheme = colorScheme) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    AddonManagerScreen(onBack = { finish() })
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddonManagerScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val configuration = LocalConfiguration.current

    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE ||
        configuration.screenWidthDp >= 600

    // APK tab stays visible while the Vector handoff is active: gated on
    // the manager switch only (isManagerEnabled), not the external check,
    // so the manual handoff toggle inside remains reachable to switch back.
    // (isEnabled would hide the tab the moment the handoff turns on —
    // a one-way trap needing `settings` CLI to undo.)
    val apkModulesEnabled = remember { ApkModulesGate.isManagerEnabled(context) }
    val pageCount = if (apkModulesEnabled) 2 else 1
    val legacyBadge = stringResource(R.string.addon_legacy_badge)

    // 3-Pass Non-Cyclic Blur Stack (AppIcons / Overscroll architecture):
    // Pass 1 (scrollBlur): pager content
    // Pass 2 (cardModalBlur): Pass 1 + Level-1 Flight Pseudo-Modals
    // Pass 3 (sliderModalBlur): Pass 2 + Level-2 SliderMorphOverlay (for inline addon sliders)
    val scrollBlur = rememberGraphicsLayerRecordingState()
    val cardModalBlur = rememberGraphicsLayerRecordingState()
    val sliderModalBlur = rememberGraphicsLayerRecordingState()
    val sliderMorphHost = rememberSliderMorphHostState()

    val pagerState = rememberStudioPagerState(pageCount)
    val jarsListState = rememberLazyListState()
    val modulesListState = rememberLazyListState()

    var addons by remember { mutableStateOf<List<AddonUiModel>>(emptyList()) }
    var xposedModules by remember { mutableStateOf<List<XposedModuleUiModel>>(emptyList()) }
    var installedApps by remember { mutableStateOf<List<AppInfoItem>>(emptyList()) }
    var installedAppsLoading by remember { mutableStateOf(true) }
    var isInitialLoading by remember { mutableStateOf(true) }
    var isSilentRefreshing by remember { mutableStateOf(false) }
    var safeModeActive by remember { mutableStateOf(isSafeModeActive(context)) }

    // Level-1 Flight Pseudo-Modal state (Target Scope + App Picker — zero Dialogs)
    var scopeFlight by remember { mutableStateOf<ScopeFlightTarget?>(null) }
    var scopeFlightT by remember { mutableFloatStateOf(0f) }
    var level1CloseSignal by remember { mutableIntStateOf(0) }

    suspend fun loadInstalledAppsCache() {
        val loaded = withContext(Dispatchers.IO) {
            loadInstalledApps(context.packageManager)
        }
        installedApps = loaded
        installedAppsLoading = false
    }

    suspend fun loadDataSilent(sync: Boolean = true, refreshApps: Boolean = false) {
        if (addons.isEmpty() && xposedModules.isEmpty() && isInitialLoading) {
            isInitialLoading = true
        } else {
            isSilentRefreshing = true
        }
        withContext(Dispatchers.IO) {
            val scannedAddons = scanAddons(context)
            if (sync) syncWhitelist(context, scannedAddons)
            val scannedModules = if (apkModulesEnabled) scanInstalledModules(context) else emptyList()
            val safe = isSafeModeActive(context)
            val reloadedApps = if (refreshApps) loadInstalledApps(context.packageManager) else null
            withContext(Dispatchers.Main) {
                addons = scannedAddons
                xposedModules = scannedModules
                safeModeActive = safe
                if (reloadedApps != null) {
                    installedApps = reloadedApps
                    installedAppsLoading = false
                }
            }
        }
        isInitialLoading = false
        isSilentRefreshing = false
    }

    LaunchedEffect(Unit) {
        launch { loadDataSilent(sync = true) }
        launch { loadInstalledAppsCache() }
    }

    val importSuccessMsg = stringResource(R.string.addon_import_success)
    val importFailedMsg = stringResource(R.string.addon_import_failed)

    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val success = withContext(Dispatchers.IO) { importAddonJar(context, uri) }
                Toast.makeText(
                    context,
                    if (success) importSuccessMsg else importFailedMsg,
                    Toast.LENGTH_SHORT
                ).show()
                if (success) loadDataSilent(sync = true)
            }
        }
    }

    // Collapsible Frosted Header state
    val statusBarTopDp = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBottomDp = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val topBarRowHeightDp = 56.dp
    val statusPlusTopBarPx = with(density) { (statusBarTopDp + topBarRowHeightDp).toPx() }

    var collapsibleMaxHeightPx by remember {
        mutableFloatStateOf(if (apkModulesEnabled) with(density) { 60.dp.toPx() } else 0f)
    }
    var collapseOffsetPx by remember { mutableFloatStateOf(0f) }
    var headerRevealJob by remember { mutableStateOf<Job?>(null) }

    fun revealHeaderSmoothly() {
        if (collapseOffsetPx > -0.5f || headerRevealJob?.isActive == true) return
        headerRevealJob = scope.launch {
            val anim = Animatable(collapseOffsetPx)
            anim.animateTo(
                targetValue = 0f,
                animationSpec = spring(
                    stiffness = Spring.StiffnessMediumLow,
                    dampingRatio = Spring.DampingRatioNoBouncy
                )
            ) {
                collapseOffsetPx = value
            }
        }
    }

    fun triggerSilentRefresh() {
        if (isSilentRefreshing || isInitialLoading) return
        revealHeaderSmoothly()
        scope.launch {
            if (pagerState.anchor == TAB_ADDON_JARS) {
                if (jarsListState.firstVisibleItemIndex > 0 || jarsListState.firstVisibleItemScrollOffset > 0) {
                    jarsListState.animateScrollToItem(0)
                }
            } else {
                if (modulesListState.firstVisibleItemIndex > 0 || modulesListState.firstVisibleItemScrollOffset > 0) {
                    modulesListState.animateScrollToItem(0)
                }
            }
        }
        scope.launch { loadDataSilent(sync = true, refreshApps = true) }
    }

    val anyLevel1ModalOpen = scopeFlight != null
    val nestedMorphOpen = sliderMorphHost.request != null
    val anyModalOpen = anyLevel1ModalOpen || nestedMorphOpen

    val nestedScrollConnection = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (scopeFlight != null || sliderMorphHost.request != null) return Offset.Zero
                if (available.y > 0.5f && collapsibleMaxHeightPx > 1f) {
                    headerRevealJob?.cancel()
                    collapseOffsetPx = (collapseOffsetPx + available.y)
                        .coerceIn(-collapsibleMaxHeightPx, 0f)
                }
                return Offset.Zero
            }

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource
            ): Offset {
                if (scopeFlight != null || sliderMorphHost.request != null) return Offset.Zero
                if (consumed.y < -0.5f && collapsibleMaxHeightPx > 1f) {
                    headerRevealJob?.cancel()
                    collapseOffsetPx = (collapseOffsetPx + consumed.y)
                        .coerceIn(-collapsibleMaxHeightPx, 0f)
                }
                return Offset.Zero
            }
        }
    }

    LaunchedEffect(pagerState.anchor) {
        revealHeaderSmoothly()
    }

    val visibleCollapsiblePx = if (apkModulesEnabled) {
        (collapsibleMaxHeightPx + collapseOffsetPx).coerceAtLeast(0f)
    } else {
        0f
    }
    val effectiveHeaderHeightPx = statusPlusTopBarPx + visibleCollapsiblePx
    val effectiveHeaderHeightDp = with(density) { effectiveHeaderHeightPx.toDp() }
    val listTopPaddingDp = with(density) {
        (statusPlusTopBarPx + if (apkModulesEnabled) collapsibleMaxHeightPx else 0f).toDp()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .nestedScroll(nestedScrollConnection)
    ) {
        SliderMorphRoot(
            host = sliderMorphHost,
            blurState = cardModalBlur,
            morphBlurState = sliderModalBlur,
            morphBackgroundColor = MaterialTheme.colorScheme.surfaceContainer
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .then(
                        if (anyLevel1ModalOpen || nestedMorphOpen) {
                            Modifier.recordLayer(
                                state = cardModalBlur,
                                backgroundColor = MaterialTheme.colorScheme.surfaceContainer
                            )
                        } else {
                            Modifier
                        }
                    )
            ) {
                // Pass 1: Pager content recorded into scrollBlur
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .recordLayer(
                            state = scrollBlur,
                            backgroundColor = MaterialTheme.colorScheme.surfaceContainer
                        )
                ) {
                    EffectStudioPager(
                        state = pagerState,
                        userScrollEnabled = pageCount > 1 && !anyModalOpen,
                        onHorizontalDragDetected = { revealHeaderSmoothly() },
                        modifier = Modifier.fillMaxSize()
                    ) { page ->
                        val pagePadding = PaddingValues(
                            start = 16.dp,
                            top = listTopPaddingDp + 12.dp,
                            end = 16.dp,
                            bottom = navBottomDp + 28.dp
                        )

                        when (page) {
                            TAB_ADDON_JARS -> {
                                AddonJarsTabContent(
                                    addons = addons,
                                    isInitialLoading = isInitialLoading,
                                    safeModeActive = safeModeActive,
                                    listState = jarsListState,
                                    pagePadding = pagePadding,
                                    activeScopeKey = scopeFlight?.key,
                                    onEnterSafeMode = {
                                        enterAddonSafeMode(context)
                                        safeModeActive = true
                                    },
                                    onExitSafeMode = {
                                        exitAddonSafeMode(context)
                                        safeModeActive = false
                                    },
                                    onImportJar = {
                                        filePickerLauncher.launch("application/java-archive")
                                    },
                                    onToggleAddon = { addon, enabled ->
                                        writeAddonEnabled(context, addon.id, enabled)
                                        val updatedList = addons.map {
                                            if (it.id == addon.id) it.copy(enabled = enabled) else it
                                        }
                                        addons = updatedList
                                        scope.launch(Dispatchers.IO) {
                                            syncWhitelist(context, updatedList)
                                        }
                                    },
                                    onDeleteAddon = { addon ->
                                        scope.launch {
                                            withContext(Dispatchers.IO) {
                                                deleteAddon(context, addon, addons)
                                                syncWhitelist(context, emptyList())
                                            }
                                            loadDataSilent(sync = false)
                                        }
                                    },
                                    onOpenScopeFlight = { addon, pillSummary, bounds, provider ->
                                        scopeFlight = ScopeFlightTarget(
                                            key = "jar_${addon.id}",
                                            title = addon.name,
                                            subtitle = "${addon.author} • v${addon.version}",
                                            pillSummaryText = pillSummary,
                                            idLine = addon.id,
                                            extraInfoLine = addon.entryClass.takeIf { it.isNotBlank() },
                                            description = addon.description,
                                            iconBitmap = addon.iconBitmap,
                                            defaultTargets = addon.defaultTargets,
                                            initialScopeMode = addon.scopeMode,
                                            initialCustomTargets = addon.customTargets,
                                            isApkModule = false,
                                            source = bounds,
                                            sourceBoundsProvider = provider,
                                            onSave = { mode, custom ->
                                                writeScopeMode(context, addon.id, mode)
                                                writeCustomTargets(context, addon.id, custom)
                                                val updatedList = addons.map {
                                                    if (it.id == addon.id) {
                                                        it.copy(scopeMode = mode, customTargets = custom)
                                                    } else it
                                                }
                                                addons = updatedList
                                                scope.launch(Dispatchers.IO) {
                                                    syncWhitelist(context, updatedList)
                                                }
                                            }
                                        )
                                    },
                                    onRefresh = {
                                        scope.launch { loadDataSilent(sync = true) }
                                    }
                                )
                            }

                            else -> {
                                XposedModulesTabContent(
                                    modules = xposedModules,
                                    isInitialLoading = isInitialLoading,
                                    listState = modulesListState,
                                    pagePadding = pagePadding,
                                    activeScopeKey = scopeFlight?.key,
                                    onToggleModule = { mod, enabled ->
                                        writeAddonEnabled(context, mod.keyId, enabled)
                                        xposedModules = xposedModules.map {
                                            if (it.id == mod.id) it.copy(enabled = enabled) else it
                                        }
                                        scope.launch(Dispatchers.IO) {
                                            if (enabled) {
                                                addModuleToRegistry(context, mod.apkPath)
                                                try {
                                                    RemotePrefs.ensureModulePrefsFile(mod.packageName)
                                                } catch (_: Throwable) {}
                                            } else {
                                                removeModuleFromRegistry(context, mod.apkPath)
                                            }
                                            try {
                                                syncWhitelist(context, addons)
                                            } catch (_: Throwable) {}
                                        }
                                    },
                                    onOpenScopeFlight = { mod, pillSummary, bounds, provider ->
                                        scopeFlight = ScopeFlightTarget(
                                            key = "apk_${mod.id}",
                                            title = mod.label,
                                            subtitle = buildString {
                                                if (mod.versionName.isNotEmpty()) append("v${mod.versionName}")
                                                if (mod.minApi > 0) {
                                                    if (isNotEmpty()) append(" • ")
                                                    append("API ${mod.minApi}")
                                                }
                                                if (mod.isLegacy) {
                                                    if (isNotEmpty()) append(" • ")
                                                    append(legacyBadge)
                                                }
                                            }.ifEmpty { mod.packageName },
                                            pillSummaryText = pillSummary,
                                            idLine = mod.packageName,
                                            iconDrawable = mod.icon,
                                            defaultTargets = mod.scopes,
                                            initialScopeMode = mod.scopeMode,
                                            initialCustomTargets = mod.customTargets,
                                            isApkModule = true,
                                            source = bounds,
                                            sourceBoundsProvider = provider,
                                            onSave = { mode, custom ->
                                                writeScopeMode(context, mod.keyId, mode)
                                                writeCustomTargets(context, mod.keyId, custom)
                                                xposedModules = xposedModules.map {
                                                    if (it.id == mod.id) {
                                                        it.copy(scopeMode = mode, customTargets = custom)
                                                    } else it
                                                }
                                                scope.launch(Dispatchers.IO) {
                                                    try {
                                                        syncWhitelist(context, addons)
                                                    } catch (_: Throwable) {}
                                                }
                                            }
                                        )
                                    },
                                    onExternalToggled = { manual ->
                                        try {
                                            Settings.Global.putInt(
                                                context.contentResolver,
                                                "pixel_addon_external_xposed_manual",
                                                if (manual) 1 else 0
                                            )
                                        } catch (_: Throwable) {}
                                        scope.launch(Dispatchers.IO) {
                                            try {
                                                syncWhitelist(context, addons)
                                            } catch (_: Throwable) {}
                                        }
                                    }
                                )
                            }
                        }
                    }
                }

                // Level-1 Flight Pseudo-Modal: Unified Target Scope & App Picker
                AddonScopeFlightOverlay(
                    target = scopeFlight,
                    installedApps = installedApps,
                    installedAppsLoading = installedAppsLoading,
                    scrollBlur = scrollBlur,
                    topInsetPx = effectiveHeaderHeightPx,
                    closeSignal = level1CloseSignal,
                    onProgress = { scopeFlightT = it },
                    onClose = { scopeFlight = null }
                )
            }
        } // end SliderMorphRoot

        // Frosted Blur Overlay over Pinned Header (zIndex = 2f inside TopBarBlurOverlay)
        TopBarBlurOverlay(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter),
            topBarHeight = effectiveHeaderHeightDp,
            blurState = scrollBlur,
            morphBlurState = if (nestedMorphOpen) sliderModalBlur else cardModalBlur,
            morphActive = anyLevel1ModalOpen || nestedMorphOpen,
            tintBoost = maxOf(0.25f * scopeFlightT, 0.25f * sliderMorphHost.morphProgress)
        )

        // Status bar veil (zIndex = 3f inside TopStatusVeil)
        TopStatusVeil(
            backgroundColor = MaterialTheme.colorScheme.surfaceContainer,
            veilHeight = statusBarTopDp + 14.dp,
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
        )

        // Crisp Pinned Header UI above the frost overlay (zIndex = 4f)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .zIndex(4f)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
                .padding(top = statusBarTopDp)
        ) {
            val spinTransition = rememberInfiniteTransition(label = "AddonRefreshSpin")
            val spinAngle by spinTransition.animateFloat(
                initialValue = 0f,
                targetValue = 360f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 750, easing = LinearEasing),
                    repeatMode = RepeatMode.Restart
                ),
                label = "AddonRefreshSpinAngle"
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(topBarRowHeightDp)
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.nav_back)
                    )
                }
                Text(
                    text = stringResource(R.string.addon_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                IconButton(
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                        filePickerLauncher.launch("application/java-archive")
                    }
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = stringResource(R.string.addon_import),
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }
                IconButton(
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                        triggerSilentRefresh()
                    },
                    enabled = !isInitialLoading
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = stringResource(R.string.menu_refresh),
                        tint = if (isSilentRefreshing) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        modifier = Modifier.rotate(if (isSilentRefreshing) spinAngle else 0f)
                    )
                }
            }

            if (apkModulesEnabled) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clipToBounds()
                        .layout { measurable, constraints ->
                            val placeable = measurable.measure(constraints)
                            val fullH = placeable.height.toFloat()
                            collapsibleMaxHeightPx = fullH
                            val visH = (fullH + collapseOffsetPx).roundToInt().coerceAtLeast(0)
                            val yOff = collapseOffsetPx.roundToInt().coerceIn(-placeable.height, 0)
                            layout(placeable.width, visH) {
                                placeable.placeRelative(0, yOff)
                            }
                        }
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = if (isLandscape) 48.dp else 0.dp)
                    ) {
                        Spacer(Modifier.height(4.dp))
                        AppIconsTabs(
                            titles = listOf(
                                stringResource(R.string.addon_tab_jars),
                                stringResource(R.string.addon_tab_modules)
                            ),
                            position = pagerState.position,
                            pagerState = pagerState,
                            onTabClick = { index ->
                                scope.launch {
                                    pagerState.animateScrollToPage(index, isDirectTap = true)
                                }
                            }
                        )
                        Spacer(Modifier.height(10.dp))
                    }
                }
            }
        }

        // Full-header tap/swipe blocker when any pseudo-modal is open
        if (anyModalOpen) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(effectiveHeaderHeightDp)
                    .align(Alignment.TopCenter)
                    .zIndex(5f)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {
                            if (nestedMorphOpen) {
                                sliderMorphHost.requestAnimatedClose()
                            } else {
                                level1CloseSignal++
                            }
                        }
                    )
            )
        }
    }
}

