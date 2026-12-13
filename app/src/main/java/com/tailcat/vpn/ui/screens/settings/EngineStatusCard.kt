package com.tailcat.vpn.ui.screens.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import com.tailcat.vpn.ui.theme.TextSecondary
import com.tailcat.vpn.ui.theme.YellowWarning

@Composable
internal fun EngineStatusCard(engineAvailability: EngineAvailability) {
    var expanded by rememberSaveable { mutableStateOf(!engineAvailability.isAvailable) }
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
        expanded = expanded,
        onClick = { expanded = !expanded }
    )

    AnimatedVisibility(
        visible = expanded,
        enter = expandVertically() + fadeIn(),
        exit = shrinkVertically() + fadeOut()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 14.dp, bottom = 12.dp)
        ) {
            Text(
                text = engineAvailability.message,
                style = MaterialTheme.typography.bodySmall,
                color = statusColor
            )
            if (engineAvailability.testRouting) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Physical leak acceptance testing is still pending; this preview is not a hardened privacy VPN.",
                    style = MaterialTheme.typography.bodySmall,
                    color = YellowWarning
                )
            }
            if (!engineAvailability.isAvailable) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Connections remain disabled until a compatible native engine reports a live WireGuard and Magicsock data plane.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
            }
        }
    }
}
