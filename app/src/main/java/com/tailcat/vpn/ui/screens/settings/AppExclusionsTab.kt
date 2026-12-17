package com.tailcat.vpn.ui.screens.settings

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.tailcat.vpn.R
import com.tailcat.vpn.TailcatApplication
import com.tailcat.vpn.core.model.TunnelState
import com.tailcat.vpn.service.SplitTunnelExclusions
import com.tailcat.vpn.ui.text.isolateLtr
import com.tailcat.vpn.ui.text.ltr
import com.tailcat.vpn.ui.text.ltrContent
import com.tailcat.vpn.ui.theme.AccentMint
import com.tailcat.vpn.ui.theme.TailcatButtons
import com.tailcat.vpn.ui.theme.TailcatShapes
import com.tailcat.vpn.ui.theme.panel
import com.tailcat.vpn.ui.theme.TextMuted
import com.tailcat.vpn.ui.theme.TextSecondary
import com.tailcat.vpn.ui.theme.YellowWarning

data class AppInfoItem(
    val packageName: String,
    val appName: String,
    val uid: Int = -1,
    /** Other apps sharing this UID: Android excludes them together. */
    val sharedWith: List<String> = emptyList()
)

/** Loads every installed package; runs off the main thread (hundreds of labels). */
internal fun loadInstalledApps(context: Context): List<AppInfoItem> {
    val pm = context.packageManager
    val apps = if (Build.VERSION.SDK_INT >= 33) {
        pm.getInstalledApplications(
            PackageManager.ApplicationInfoFlags.of(PackageManager.GET_META_DATA.toLong())
        )
    } else {
        @Suppress("DEPRECATION")
        pm.getInstalledApplications(PackageManager.GET_META_DATA)
    }
    val labelled = apps
        .filterNot { it.packageName == context.packageName }
        .map { info ->
            Triple(
                info.packageName,
                runCatching { info.loadLabel(pm).toString() }.getOrDefault(info.packageName),
                info.uid
            )
        }
        .filter { it.second.isNotBlank() }
        .distinctBy { it.first }
    val peers = SplitTunnelExclusions.sharedUidPeers(labelled)
    return labelled
        .map { (pkg, name, uid) -> AppInfoItem(pkg, name, uid, peers[pkg].orEmpty()) }
        .sortedBy { it.appName.lowercase() }
}

/** Split-tunnel picker: checked apps bypass the VPN. */
@Composable
internal fun AppExclusionsTab(
    app: TailcatApplication,
    installedApps: List<AppInfoItem>?,
    appQuery: String,
    onAppQueryChange: (String) -> Unit,
    excludedApps: Set<String>,
    onExcludedAppsChange: (Set<String>) -> Unit
) {
    val resources = LocalContext.current.resources
    val configuration = LocalConfiguration.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    // Re-filtered only when the list, the query or the locale changes, not on
    // every recomposition (the list can hold hundreds of apps).
    val visibleApps = remember(installedApps, excludedApps, appQuery, configuration, rtl) {
        val installed = installedApps.orEmpty()
        val installedPackages = installed.mapTo(HashSet(installed.size)) { it.packageName }
        val uninstalledExcluded = (excludedApps - installedPackages)
            .sorted()
            .map { pkg ->
                AppInfoItem(
                    packageName = pkg,
                    appName = resources.getString(
                        R.string.settings_apps_not_installed,
                        if (rtl) isolateLtr(pkg) else pkg
                    )
                )
            }
        (uninstalledExcluded + installed).filter { item ->
            appQuery.isBlank() ||
                item.appName.contains(appQuery, ignoreCase = true) ||
                item.packageName.contains(appQuery, ignoreCase = true)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .imePadding()
    ) {
        OutlinedTextField(
            value = appQuery,
            onValueChange = onAppQueryChange,
            singleLine = true,
            placeholder = { Text(stringResource(R.string.settings_apps_search), color = TextMuted) },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp)
        )
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(horizontal = 16.dp, vertical = 0.dp)
        ) {
            item {
                val appliedExclusions by app.tunnelController.appliedExclusions.collectAsStateWithLifecycle()
                Text(
                    stringResource(R.string.settings_apps_intro),
                    style = MaterialTheme.typography.bodyMedium.copy(color = TextSecondary),
                    modifier = Modifier.padding(bottom = 12.dp, top = 6.dp)
                )
                val tunnelState by app.tunnelController.tunnelState.collectAsStateWithLifecycle()
                if (tunnelState != TunnelState.DISCONNECTED &&
                    appliedExclusions != null && excludedApps != appliedExclusions
                ) {
                    Text(
                        stringResource(R.string.settings_apps_changed_while_active),
                        style = MaterialTheme.typography.bodySmall.copy(color = YellowWarning),
                        modifier = Modifier.padding(bottom = 12.dp)
                    )
                } else if (tunnelState != TunnelState.DISCONNECTED) {
                    Text(
                        stringResource(R.string.settings_changes_next_connection),
                        style = MaterialTheme.typography.bodySmall.copy(color = TextMuted),
                        modifier = Modifier.padding(bottom = 12.dp)
                    )
                }
                if (installedApps == null) {
                    Text(
                        stringResource(R.string.settings_apps_loading),
                        style = MaterialTheme.typography.bodySmall.copy(color = TextMuted),
                        modifier = Modifier.padding(bottom = 12.dp)
                    )
                }
            }

            items(visibleApps, key = { it.packageName }) { item ->
                val isExcluded = item.packageName in excludedApps
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 6.dp)
                        .panel(TailcatShapes.Tile)
                        .clip(TailcatShapes.Tile)
                        .toggleable(
                            value = isExcluded,
                            role = Role.Checkbox,
                            onValueChange = { checked ->
                                onExcludedAppsChange(
                                    if (checked) {
                                        excludedApps + item.packageName
                                    } else {
                                        excludedApps - item.packageName
                                    }
                                )
                            }
                        )
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                ) {
                    Icon(Icons.Default.Apps, null, tint = AccentMint, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(item.appName, style = MaterialTheme.typography.bodyLarge)
                        Text(
                            item.packageName,
                            style = MaterialTheme.typography.labelMedium.ltrContent().copy(color = TextMuted)
                        )
                        if (item.sharedWith.isNotEmpty()) {
                            val shown = item.sharedWith.take(3).map { ltr(it) }.joinToString()
                            val more = item.sharedWith.size - 3
                            Text(
                                if (more > 0) {
                                    pluralStringResource(R.plurals.settings_apps_shared_uid_more, more, shown, more)
                                } else {
                                    stringResource(R.string.settings_apps_shared_uid, shown)
                                },
                                style = MaterialTheme.typography.labelMedium.copy(color = YellowWarning)
                            )
                        }
                        if (SplitTunnelExclusions.isSystemUid(item.uid)) {
                            Text(
                                stringResource(R.string.settings_apps_system_uid, ltr(item.uid.toString())),
                                style = MaterialTheme.typography.labelMedium.copy(color = YellowWarning)
                            )
                        }
                    }
                    Checkbox(
                        checked = isExcluded,
                        onCheckedChange = null,
                        colors = TailcatButtons.checkbox(uncheckedColor = TextMuted)
                    )
                }
            }
        }
    }
}
