package com.tailcat.vpn.ui.screens.settings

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
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.tailcat.vpn.BuildConfig
import com.tailcat.vpn.ui.theme.TextMuted
import com.tailcat.vpn.ui.theme.TextPrimary
import com.tailcat.vpn.ui.theme.TextSecondary

@Composable
internal fun AboutCard() {
    var showLicenses by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 12.dp)
    ) {
        Text(
            text = "OpenTailcat · v${BuildConfig.VERSION_NAME}",
            style = MaterialTheme.typography.bodyMedium.copy(
                color = TextPrimary,
                fontWeight = FontWeight.Medium
            )
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = "Copyright © 2026 Omar Alaaeldein",
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = "Apache License 2.0 · Gateway tokens are encrypted on this device.",
            style = MaterialTheme.typography.bodySmall,
            color = TextMuted
        )
    }
    SettingsRowDivider()
    SettingsNavRow(
        title = "Open-source licenses",
        subtitle = "Go and Android third-party notices",
        onClick = { showLicenses = true }
    )

    if (showLicenses) {
        LicensesDialog(onDismiss = { showLicenses = false })
    }
}
