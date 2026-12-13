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
import androidx.compose.ui.unit.dp
import com.tailcat.vpn.service.EngineAvailability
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
        !engineAvailability.isAvailable -> "Unavailable"
        engineAvailability.testRouting -> "Preview"
        else -> "Ready"
    }

    SettingsNavRow(
        title = "Tunnel engine",
        subtitle = if (engineAvailability.testRouting) {
            "Test-routing development preview"
        } else {
            engineAvailability.message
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
                    text = "Tunnel engine",
                    style = MaterialTheme.typography.titleMedium,
                    color = TextPrimary
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = engineAvailability.message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = statusColor
                )
                if (engineAvailability.testRouting) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "Physical leak acceptance testing is still pending; this preview is not a hardened privacy VPN.",
                        style = MaterialTheme.typography.bodySmall,
                        color = YellowWarning
                    )
                }
                if (!engineAvailability.isAvailable) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "Connections remain disabled until a compatible native engine reports a live WireGuard and Magicsock data plane.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                }
            }
        }
    }
}
