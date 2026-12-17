package com.tailcat.vpn.ui.screens.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.tailcat.vpn.R
import com.tailcat.vpn.service.EngineAvailability
import com.tailcat.vpn.ui.text.asString
import com.tailcat.vpn.ui.theme.AccentMint
import com.tailcat.vpn.ui.theme.RedDegraded
import com.tailcat.vpn.ui.theme.SurfaceElevated
import com.tailcat.vpn.ui.theme.TextPrimary
import com.tailcat.vpn.ui.theme.TextSecondary
import com.tailcat.vpn.ui.theme.YellowWarning

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EngineStatusCard(engineAvailability: EngineAvailability) {
    var showSheet by rememberSaveable { mutableStateOf(false) }
    val statusColor = if (engineAvailability.isAvailable) AccentMint else RedDegraded
    val summary = when {
        !engineAvailability.isAvailable -> stringResource(R.string.settings_engine_unavailable)
        engineAvailability.testRouting -> stringResource(R.string.settings_engine_preview)
        else -> stringResource(R.string.settings_engine_ready)
    }
    val message = engineAvailability.message.asString()

    SettingsNavRow(
        title = stringResource(R.string.settings_engine_title),
        subtitle = if (engineAvailability.testRouting) {
            stringResource(R.string.settings_engine_test_routing)
        } else {
            message
        },
        value = summary,
        valueColor = statusColor,
        onClick = { showSheet = true }
    )

    if (showSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showSheet = false },
            sheetState = sheetState,
            containerColor = SurfaceElevated,
            contentColor = TextPrimary
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp)
            ) {
                Text(
                    text = stringResource(R.string.settings_engine_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = TextPrimary
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = statusColor
                )
                if (engineAvailability.testRouting) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = stringResource(R.string.settings_engine_leak_warning),
                        style = MaterialTheme.typography.bodySmall,
                        color = YellowWarning
                    )
                }
                if (!engineAvailability.isAvailable) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = stringResource(R.string.settings_engine_disabled),
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                }
            }
        }
    }
}
