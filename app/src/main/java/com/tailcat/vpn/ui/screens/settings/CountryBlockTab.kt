package com.tailcat.vpn.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tailcat.vpn.R
import com.tailcat.vpn.TailcatApplication
import com.tailcat.vpn.core.geo.CountryInfo
import com.tailcat.vpn.core.model.TunnelState
import com.tailcat.vpn.ui.text.ltr
import com.tailcat.vpn.ui.theme.AccentMint
import com.tailcat.vpn.ui.theme.TailcatButtons
import com.tailcat.vpn.ui.theme.TailcatShapes
import com.tailcat.vpn.ui.theme.TextMuted
import com.tailcat.vpn.ui.theme.TextSecondary
import com.tailcat.vpn.ui.theme.YellowWarning
import com.tailcat.vpn.ui.theme.panel

/**
 * Country filter: checked countries' IP ranges are refused by the tunnel.
 * [countries] is null while the bundled data loads; [loadFailed] means it could
 * not be read. A previously saved selection is kept either way. Country names
 * come from the platform's locale data ([CountryInfo.name]), not from string
 * resources.
 */
@Composable
internal fun CountryBlockTab(
    app: TailcatApplication,
    countries: List<CountryInfo>?,
    loadFailed: Boolean,
    query: String,
    onQueryChange: (String) -> Unit,
    blocked: Set<String>,
    onBlockedChange: (Set<String>) -> Unit
) {
    val visible = remember(countries, query) {
        val all = countries.orEmpty()
        val needle = query.trim()
        if (needle.isEmpty()) {
            all
        } else {
            all.filter {
                it.name.contains(needle, ignoreCase = true) || it.code.equals(needle, ignoreCase = true)
            }
        }
    }
    // A saved code the data no longer lists must stay visible: it stops the tunnel.
    val blockedNames = remember(countries, blocked) {
        val names = countries.orEmpty().associate { it.code to it.name }
        blocked.map { names[it] ?: it }.sorted()
    }
    val selectionUnreadable = remember { app.preferencesStore.readBlockedCountries() == null }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .imePadding()
    ) {
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            singleLine = true,
            placeholder = { Text(stringResource(R.string.country_search), color = TextMuted) },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp)
        )
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(horizontal = 16.dp)
        ) {
            item {
                val tunnelState by app.tunnelController.tunnelState.collectAsStateWithLifecycle()
                val applied by app.tunnelController.appliedBlockedCountries.collectAsStateWithLifecycle()
                Text(
                    stringResource(R.string.country_intro),
                    style = MaterialTheme.typography.bodyMedium.copy(color = TextSecondary),
                    modifier = Modifier.padding(bottom = 12.dp, top = 6.dp)
                )
                if (tunnelState != TunnelState.DISCONNECTED &&
                    applied != null && blocked != applied
                ) {
                    Text(
                        stringResource(R.string.country_changed_while_active),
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
                if (selectionUnreadable) {
                    Text(
                        stringResource(R.string.country_selection_unreadable),
                        style = MaterialTheme.typography.bodySmall.copy(color = YellowWarning),
                        modifier = Modifier.padding(bottom = 12.dp)
                    )
                }
                if (loadFailed) {
                    Text(
                        if (blocked.isEmpty()) {
                            stringResource(R.string.country_data_unreadable_reinstall)
                        } else {
                            stringResource(R.string.country_data_unreadable_preserved)
                        },
                        style = MaterialTheme.typography.bodySmall.copy(color = YellowWarning),
                        modifier = Modifier.padding(bottom = 12.dp)
                    )
                } else if (countries == null) {
                    Text(
                        stringResource(R.string.country_loading),
                        style = MaterialTheme.typography.bodySmall.copy(color = TextMuted),
                        modifier = Modifier.padding(bottom = 12.dp)
                    )
                }
                if (blocked.isNotEmpty()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp)
                    ) {
                        Text(
                            stringResource(R.string.country_blocking, blockedNames.joinToString()),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = { onBlockedChange(emptySet()) }) {
                            Text(stringResource(R.string.country_clear), color = AccentMint)
                        }
                    }
                }
            }

            items(visible, key = { it.code }) { item ->
                val isBlocked = item.code in blocked
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 6.dp)
                        .panel(TailcatShapes.Tile)
                        .clip(TailcatShapes.Tile)
                        .toggleable(
                            value = isBlocked,
                            role = Role.Checkbox,
                            onValueChange = { checked ->
                                onBlockedChange(if (checked) blocked + item.code else blocked - item.code)
                            }
                        )
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                ) {
                    Text(item.flag, style = MaterialTheme.typography.titleLarge)
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(item.name, style = MaterialTheme.typography.bodyLarge)
                        // The count uses the locale's digits and grouping, like any count;
                        // the ISO code is a technical value.
                        val ranges = pluralStringResource(
                            R.plurals.country_range_count,
                            item.prefixCount,
                            "%,d".format(item.prefixCount)
                        )
                        Text(
                            "${ltr(item.code)} · $ranges",
                            style = MaterialTheme.typography.labelMedium.copy(color = TextMuted)
                        )
                    }
                    Checkbox(
                        checked = isBlocked,
                        onCheckedChange = null,
                        colors = TailcatButtons.checkbox(uncheckedColor = TextMuted)
                    )
                }
            }
        }
    }
}
