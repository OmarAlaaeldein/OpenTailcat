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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tailcat.vpn.core.dns.DnsValidationResult
import com.tailcat.vpn.core.dns.DnsValidator
import com.tailcat.vpn.data.PreferencesStorage
import com.tailcat.vpn.ui.theme.RedDegraded
import com.tailcat.vpn.ui.theme.TextSecondary

/** Expandable row editing default MTU and DNS resolver for newly paired profiles. */
@Composable
internal fun ProfileDefaultsCard(
    store: PreferencesStorage,
    mtuText: String,
    onMtuTextChange: (String) -> Unit,
    dnsText: String,
    onDnsTextChange: (String) -> Unit
) {
    var expanded by rememberSaveable { mutableStateOf(false) }

    SettingsNavRow(
        title = "New profile defaults",
        subtitle = "MTU and DNS applied to newly paired gateways",
        value = "MTU ${store.defaultMtu}",
        monoValue = true,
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
                .padding(start = 14.dp, end = 14.dp, bottom = 14.dp)
        ) {
            Text(
                text = "1280 is recommended for mobile networks and nested tunnels.",
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary
            )
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = mtuText,
                onValueChange = { input ->
                    if (input.length <= 4 && input.all(Char::isDigit)) {
                        onMtuTextChange(input)
                        input.toIntOrNull()?.takeIf { it in 1280..1500 }?.let {
                            store.defaultMtu = it
                        }
                    }
                },
                label = { Text("TUN MTU (1280–1500)") },
                supportingText = {
                    if (mtuText.toIntOrNull() !in 1280..1500) {
                        Text("Enter a value from 1280 to 1500", color = RedDegraded, fontSize = 11.sp)
                    }
                },
                isError = mtuText.toIntOrNull() !in 1280..1500,
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(Modifier.height(10.dp))
            val dnsValidation = remember(dnsText) { DnsValidator.validate(dnsText) }
            OutlinedTextField(
                value = dnsText,
                onValueChange = { input ->
                    onDnsTextChange(input)
                    if (DnsValidator.isValid(input)) {
                        store.defaultDns = input.trim()
                    }
                },
                label = { Text("Default DNS resolver IP") },
                supportingText = {
                    if (dnsValidation is DnsValidationResult.Invalid) {
                        Text(dnsValidation.reason, color = RedDegraded, fontSize = 11.sp)
                    } else {
                        Text("Default resolver for new profiles (e.g. 1.1.1.1)", color = TextSecondary, fontSize = 11.sp)
                    }
                },
                isError = dnsValidation is DnsValidationResult.Invalid,
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}
