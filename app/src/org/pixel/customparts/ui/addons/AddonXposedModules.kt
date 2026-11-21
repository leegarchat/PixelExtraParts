package org.pixel.customparts.ui.addons

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.provider.Settings
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.pixel.customparts.R
import org.pixel.customparts.activities.AppIconsSearchField
import org.pixel.customparts.activities.DrawableIcon
import org.pixel.customparts.activities.StudioCoordsRef
import org.pixel.customparts.activities.unclippedBoundsInRoot
import org.pixel.customparts.core.ApkModulesGate
import org.pixel.customparts.ui.SettingsGroupCard
import org.pixel.customparts.ui.edgeOutline
import java.util.Locale
import java.util.zip.ZipFile

private const val XPOSED_MODULE_LIST_KEY = "pixelparts_xposed_modules"
private const val IGNORED_PACKAGE = "android"

data class XposedModuleUiModel(
    /** Engine key (matches pixel_addon_<keyId>_enabled/scope keys). */
    val keyId: String,
    val id: String,
    val packageName: String,
    val label: String,
    val apkPath: String,
    val versionName: String,
    val minApi: Int,
    val staticScope: Boolean,
    val scopes: Set<String>,
    val isLegacy: Boolean,
    val enabled: Boolean,
    val scopeMode: Int,
    val customTargets: Set<String>,
    val icon: Drawable? = null,
    val hasLaunchUi: Boolean = false
)

internal fun resolveModuleLaunchIntent(pm: PackageManager, pkg: String): Intent? {
    runCatching { pm.getLaunchIntentForPackage(pkg) }.getOrNull()?.let {
        return it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    return runCatching {
        val settingsIntent = Intent(Intent.ACTION_MAIN)
            .addCategory("de.robv.android.xposed.category.MODULE_SETTINGS")
            .setPackage(pkg)
        val info = pm.queryIntentActivities(settingsIntent, 0)
            .firstOrNull { it.activityInfo != null && it.activityInfo.exported }
            ?.activityInfo
            ?: return@runCatching null
        Intent(Intent.ACTION_MAIN)
            .addCategory("de.robv.android.xposed.category.MODULE_SETTINGS")
            .setClassName(info.packageName, info.name)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }.getOrNull()
}

internal fun getEffectiveModuleTargets(mod: XposedModuleUiModel): Set<String> {
    val raw = when (mod.scopeMode) {
        1 -> mod.customTargets
        2 -> mod.scopes + mod.customTargets
        else -> mod.scopes
    }
    return raw.filter { it != IGNORED_PACKAGE && it != "*" && it.isNotBlank() }.toSet()
}

private fun readModuleRegistry(context: Context): Set<String> {
    val raw = try {
        Settings.Global.getString(context.contentResolver, XPOSED_MODULE_LIST_KEY)
    } catch (_: Throwable) { null }
    if (raw.isNullOrBlank()) return emptySet()
    return raw.split(",").map { it.trim() }.filter { it.isNotEmpty() }.toSet()
}

internal fun addModuleToRegistry(context: Context, apkPath: String) {
    try {
        val cur = readModuleRegistry(context).toMutableSet()
        if (cur.add(apkPath)) {
            Settings.Global.putString(
                context.contentResolver,
                XPOSED_MODULE_LIST_KEY,
                cur.joinToString(",")
            )
        }
    } catch (_: Throwable) {}
}

internal fun removeModuleFromRegistry(context: Context, apkPath: String) {
    try {
        val cur = readModuleRegistry(context).toMutableSet()
        if (cur.remove(apkPath)) {
            Settings.Global.putString(
                context.contentResolver,
                XPOSED_MODULE_LIST_KEY,
                cur.joinToString(",")
            )
        }
    } catch (_: Throwable) {}
}

/**
 * Detect installed LSPosed modules: manifest meta-data `xposedminversion`
 * (legacy) or META-INF/xposed entries (modern).
 */
internal fun scanInstalledModules(context: Context): List<XposedModuleUiModel> {
    if (!ApkModulesGate.isEnabled(context)) return emptyList()
    val pm = context.packageManager
    val out = ArrayList<XposedModuleUiModel>()
    val apps = try {
        pm.getInstalledApplications(PackageManager.GET_META_DATA)
    } catch (_: Throwable) { return emptyList() }
    for (info in apps) {
        if (info.packageName == context.packageName) continue
        val legacyMeta = try {
            info.metaData?.containsKey("xposedminversion") == true
        } catch (_: Throwable) { false }
        var modern = false
        var minApi = 0
        var staticScope = false
        val scopes = HashSet<String>()
        var entryCount = 0
        var legacyZipMarker = false
        try {
            ZipFile(info.sourceDir).use { zip ->
                if (zip.getEntry("META-INF/xposed/java_init.list") != null) {
                    modern = true
                    zip.getEntry("META-INF/xposed/module.prop")?.let { e ->
                        zip.getInputStream(e).bufferedReader().useLines { lines ->
                            lines.forEach { l ->
                                val t = l.trim()
                                if (t.startsWith("minApiVersion=")) {
                                    minApi = t.substringAfter("=").toIntOrNull() ?: 0
                                } else if (t.startsWith("staticScope=")) {
                                    staticScope = t.substringAfter("=").trim()
                                        .equals("true", ignoreCase = true)
                                }
                            }
                        }
                    }
                    zip.getEntry("META-INF/xposed/scope.list")?.let { e ->
                        zip.getInputStream(e).bufferedReader().useLines { lines ->
                            lines.forEach { l ->
                                val t = l.trim()
                                if (t.isNotEmpty() && !t.startsWith("#")) scopes.add(t)
                            }
                        }
                    }
                    entryCount = 1
                } else {
                    if (zip.getEntry("assets/xposed_init") != null ||
                        zip.getEntry("META-INF/yukihookapi_init") != null
                    ) {
                        legacyZipMarker = true
                        entryCount = 1
                    }
                    zip.getEntry("META-INF/xposed/scope.list")?.let { e ->
                        zip.getInputStream(e).bufferedReader().useLines { lines ->
                            lines.forEach { l ->
                                val t = l.trim()
                                if (t.isNotEmpty() && !t.startsWith("#")) scopes.add(t)
                            }
                        }
                    }
                }
            }
        } catch (_: Throwable) { continue }
        val isLegacy = (legacyMeta || legacyZipMarker) && !modern
        if (!isLegacy && !modern && entryCount == 0) continue
        if (isLegacy) {
            try {
                val md = info.metaData
                val resId = md?.getInt("xposedscope", 0) ?: 0
                if (resId != 0) {
                    try {
                        scopes.addAll(
                            pm.getResourcesForApplication(info).getStringArray(resId)
                                .filter { it.isNotBlank() }
                        )
                    } catch (_: Throwable) {}
                } else {
                    md?.getString("xposedscope")?.split(";")?.forEach { s ->
                        val t = s.trim()
                        if (t.isNotEmpty()) scopes.add(t)
                    }
                }
            } catch (_: Throwable) {}
        }
        if (!legacyMeta && !modern && entryCount == 0) continue
        val pkg = info.packageName
        val keyId = pkg
        val label = try { pm.getApplicationLabel(info).toString() } catch (_: Throwable) { pkg }
        val version = try {
            pm.getPackageInfo(pkg, 0)?.versionName ?: ""
        } catch (_: Throwable) { "" }
        val icon = try { pm.getApplicationIcon(info) } catch (_: Throwable) { null }
        val hasLaunchUi = resolveModuleLaunchIntent(pm, pkg) != null
        val enabled = readAddonEnabled(context, keyId, false)
        val scopeMode = readScopeMode(context, keyId)
        val customTargets = readCustomTargets(context, keyId)
        out.add(
            XposedModuleUiModel(
                keyId = keyId,
                id = pkg,
                packageName = pkg,
                label = label,
                apkPath = info.sourceDir,
                versionName = version,
                minApi = minApi,
                staticScope = staticScope,
                scopes = scopes,
                isLegacy = isLegacy,
                enabled = enabled,
                scopeMode = scopeMode,
                customTargets = customTargets,
                icon = icon,
                hasLaunchUi = hasLaunchUi
            )
        )
    }
    return out.sortedBy { it.label.lowercase(Locale.getDefault()) }
}

@Composable
internal fun XposedModulesTabContent(
    modules: List<XposedModuleUiModel>,
    isInitialLoading: Boolean,
    listState: LazyListState,
    pagePadding: PaddingValues,
    activeScopeKey: String?,
    onToggleModule: (XposedModuleUiModel, Boolean) -> Unit,
    onOpenScopeFlight: (XposedModuleUiModel, String, Rect, () -> Rect) -> Unit,
    onExternalToggled: (Boolean) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var highlightedModuleId by remember { mutableStateOf<String?>(null) }

    var manualExternal by remember {
        mutableStateOf(
            try {
                Settings.Global.getInt(
                    context.contentResolver,
                    "pixel_addon_external_xposed_manual",
                    0
                ) == 1
            } catch (_: Throwable) { false }
        )
    }
    val externalActive = remember(manualExternal) {
        try {
            ApkModulesGate.isExternalXposedActive(context)
        } catch (_: Throwable) { false }
    }

    val activeModuleAppsMap = remember(modules) { buildActiveModuleAppsMap(modules) }
    val filteredModules = remember(modules, searchQuery) {
        val q = searchQuery.trim().lowercase(Locale.getDefault())
        if (q.isEmpty()) modules
        else modules.filter {
            it.label.lowercase(Locale.getDefault()).contains(q) ||
                it.packageName.lowercase(Locale.US).contains(q)
        }
    }

    fun scrollToModuleAndHighlight(moduleId: String) {
        scope.launch {
            if (searchQuery.isNotBlank()) searchQuery = ""
            var idx = 1 // apk_external_manual_switch
            if (activeModuleAppsMap.isNotEmpty()) idx++
            if (modules.size > 3) idx++
            idx++ // apk_modules_header
            val modIdx = modules.indexOfFirst { it.id == moduleId }
            if (modIdx >= 0) {
                listState.animateScrollToItem(idx + modIdx)
            }
            highlightedModuleId = moduleId
            delay(1500)
            if (highlightedModuleId == moduleId) highlightedModuleId = null
        }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = pagePadding,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (isInitialLoading && modules.isEmpty()) {
            items(3, key = { "mod_skeleton_$it" }) {
                SkeletonAddonCard()
            }
            return@LazyColumn
        }

        // Manual parasitic-Vector / external framework override card (full multi-line title)
        item(key = "apk_external_manual_switch") {
            SettingsGroupCard(title = "") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                            val next = !manualExternal
                            manualExternal = next
                            onExternalToggled(next)
                        }
                        .padding(horizontal = 20.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.addon_external_manual_title),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = stringResource(R.string.addon_external_manual_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = manualExternal,
                        onCheckedChange = { checked ->
                            haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                            manualExternal = checked
                            onExternalToggled(checked)
                        }
                    )
                }
            }
        }

        // System-server scope is unsupported by the built-in host: APK modules
        // hook app processes only (SystemUI/Launcher/apps). Deep system_server
        // hooks (ActivityManager/PackageManager internals) need Vector/LSPosed.
        item(key = "apk_systemserver_card") {
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer),
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = stringResource(R.string.addon_systemserver_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                    Text(
                        text = stringResource(R.string.addon_systemserver_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                }
            }
        }

        if (externalActive || manualExternal) {
            item(key = "apk_external_active_banner") {                val bg = MaterialTheme.colorScheme.surface
                Card(
                    colors = CardDefaults.cardColors(containerColor = bg),
                    shape = RoundedCornerShape(24.dp),
                    border = BorderStroke(1.dp, bg.edgeOutline()),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 18.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.addon_external_xposed_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = stringResource(R.string.addon_external_xposed_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            return@LazyColumn
        }

        if (modules.isEmpty()) {
            item(key = "apk_modules_empty") {
                EmptySectionCard(
                    title = stringResource(R.string.addon_modules_empty_title),
                    description = stringResource(R.string.addon_modules_empty_desc)
                )
            }
            return@LazyColumn
        }

        if (activeModuleAppsMap.isNotEmpty()) {
            item(key = "apk_active_apps") {
                ActiveModuleAppsSection(
                    activeAppsMap = activeModuleAppsMap,
                    onModuleClick = ::scrollToModuleAndHighlight,
                    onDisableModule = { mod -> onToggleModule(mod, false) }
                )
            }
        }

        if (modules.size > 3) {
            item(key = "apk_modules_search") {
                AppIconsSearchField(
                    query = searchQuery,
                    hint = stringResource(R.string.addon_search_apps),
                    onQueryChange = { searchQuery = it }
                )
            }
        }

        item(key = "apk_modules_header") {
            val activeCount = modules.count { it.enabled }
            SectionHeader(
                "${stringResource(R.string.addon_tab_modules)} • $activeCount/${modules.size}"
            )
        }

        if (filteredModules.isEmpty()) {
            item(key = "apk_modules_no_match") {
                EmptySectionCard(
                    title = stringResource(R.string.addon_no_apps_match, searchQuery),
                    description = ""
                )
            }
        } else {
            items(filteredModules, key = { it.id }) { mod ->
                XposedModuleCard(
                    mod = mod,
                    isHighlighted = highlightedModuleId == mod.id,
                    isScopeHiddenForFlight = activeScopeKey == "apk_${mod.id}",
                    onToggle = { onToggleModule(mod, it) },
                    onOpenScopeFlight = { pillSummary, bounds, provider ->
                        onOpenScopeFlight(mod, pillSummary, bounds, provider)
                    }
                )
            }
        }
    }
}

@Composable
private fun XposedModuleCard(
    mod: XposedModuleUiModel,
    isHighlighted: Boolean,
    isScopeHiddenForFlight: Boolean,
    onToggle: (Boolean) -> Unit,
    onOpenScopeFlight: (String, Rect, () -> Rect) -> Unit
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val scopeCoordsRef = remember(mod.id) { StudioCoordsRef() }
    val effectiveTargets = remember(mod.scopeMode, mod.scopes, mod.customTargets) {
        getEffectiveModuleTargets(mod)
    }
    val contentAlpha = if (mod.enabled) 1f else 0.55f

    val cardBg by animateColorAsState(
        targetValue = if (mod.enabled) {
            MaterialTheme.colorScheme.surfaceContainerHigh
        } else {
            MaterialTheme.colorScheme.surface
        },
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "XposedCardBg"
    )

    val infiniteTransition = rememberInfiniteTransition(label = "modHighlightPulse")
    val pulseAlpha by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 0.25f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 300),
            repeatMode = RepeatMode.Reverse
        ),
        label = "modPulseAlpha"
    )

    Card(
        colors = CardDefaults.cardColors(containerColor = cardBg),
        shape = RoundedCornerShape(24.dp),
        border = BorderStroke(1.dp, cardBg.edgeOutline()),
        modifier = Modifier.fillMaxWidth()
    ) {
        Box {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // 1. Module Header — tap toggles module ON/OFF
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                            onToggle(!mod.enabled)
                        },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    DrawableIcon(
                        drawable = mod.icon,
                        size = 44.dp,
                        fallback = Icons.Rounded.Extension
                    )

                    Spacer(Modifier.width(14.dp))

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .alpha(contentAlpha),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Text(
                            text = mod.label,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = mod.packageName,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (mod.versionName.isNotBlank()) {
                                MetaBadge("v${mod.versionName}")
                            }
                            if (mod.minApi > 0) {
                                MetaBadge("API ${mod.minApi}")
                            }
                            if (mod.isLegacy) {
                                MetaBadge(stringResource(R.string.addon_legacy_badge), accent = true)
                            }
                        }
                    }

                    Spacer(Modifier.width(10.dp))

                    Switch(
                        checked = mod.enabled,
                        onCheckedChange = {
                            haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                            onToggle(it)
                        }
                    )
                }

                // 2. Target Scope Bar + optional Launch Module UI button
                val modeLabel = when (mod.scopeMode) {
                    1 -> stringResource(R.string.addon_scope_label_custom)
                    2 -> stringResource(R.string.addon_scope_label_merge)
                    else -> stringResource(R.string.addon_scope_label_default)
                }
                val targetsSummary = if (effectiveTargets.isEmpty()) {
                    "—"
                } else {
                    val shown = effectiveTargets.take(2).joinToString(", ") { it.substringAfterLast('.') }
                    if (effectiveTargets.size > 2) "$shown +${effectiveTargets.size - 2}" else shown
                }
                val summaryText = "$modeLabel • $targetsSummary"
                val pillBg = MaterialTheme.colorScheme.surfaceContainerHighest
                val pillShape = RoundedCornerShape(14.dp)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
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

                    if (mod.hasLaunchUi) {
                        val openBg = MaterialTheme.colorScheme.primaryContainer
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(pillShape)
                                .background(openBg)
                                .border(1.dp, openBg.edgeOutline(), pillShape)
                                .clickable {
                                    haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                                    runCatching {
                                        resolveModuleLaunchIntent(context.packageManager, mod.packageName)
                                            ?.let { context.startActivity(it) }
                                    }
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                                contentDescription = mod.label,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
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
private fun MetaBadge(text: String, accent: Boolean = false) {
    val bg = if (accent) {
        MaterialTheme.colorScheme.secondaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainerHighest
    }
    val fg = if (accent) {
        MaterialTheme.colorScheme.onSecondaryContainer
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(bg)
            .border(1.dp, bg.edgeOutline(), CircleShape)
            .padding(horizontal = 7.dp, vertical = 2.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = fg,
            maxLines = 1
        )
    }
}

