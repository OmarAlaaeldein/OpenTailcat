package com.tailcat.vpn.ui.screens.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tailcat.vpn.TailcatApplication
import com.tailcat.vpn.core.dns.DnsValidationResult
import com.tailcat.vpn.core.dns.DnsValidator
import com.tailcat.vpn.core.model.DnsPolicy
import com.tailcat.vpn.core.model.TunnelState
import com.tailcat.vpn.ui.theme.AccentMint
import com.tailcat.vpn.ui.theme.BorderSubtle
import com.tailcat.vpn.ui.theme.RedDegraded
import com.tailcat.vpn.ui.theme.TailcatButtons
import com.tailcat.vpn.ui.theme.TailcatShapes
import com.tailcat.vpn.ui.theme.TextMuted
import com.tailcat.vpn.ui.theme.TextSecondary

/** Expandable row editing resolver and DNS policy for the active profile. */
@Composable
internal fun ActiveProfileDnsCard(app: TailcatApplication) {
    val store = app.preferencesStore
    val activeProfile by app.profileRepository.activeProfile.collectAsStateWithLifecycle()
    var expanded by rememberSaveable { mutableStateOf(false) }

    var activeDnsText by remember(activeProfile?.id) {
        mutableStateOf(activeProfile?.customDns ?: store.defaultDns)
    }
    var activePolicy by remember(activeProfile?.id) {
        mutableStateOf(activeProfile?.dnsPolicy ?: DnsPolicy.PROFILE_RESOLVER)
    }
    var activeDnsMessage by remember { mutableStateOf<String?>(null) }
    var activeDnsIsError by remember { mutableStateOf(false) }

    val policySummary = when (activeProfile?.dnsPolicy) {
        DnsPolicy.FORCED_RESOLVER -> "Forced resolver"
        DnsPolicy.PROFILE_RESOLVER -> "Profile resolver"
        null -> "No gateway paired"
    }

    SettingsNavRow(
        title = "Gateway DNS",
        subtitle = if (activeProfile != null) "${activeProfile!!.name} · $policySummary" else policySummary,
        value = activeProfile?.customDns,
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
            if (activeProfile == null) {
                Text(
                    text = "Pair a gateway profile on the Connect tab first.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
            } else {
                val activeDnsValidation = remember(activeDnsText) {
                    DnsValidator.validate(activeDnsText)
                }
                OutlinedTextField(
                    value = activeDnsText,
                    onValueChange = {
                        activeDnsText = it
                        activeDnsMessage = null
                        activeDnsIsError = false
                    },
                    label = { Text("Resolver IP") },
                    supportingText = {
                        if (activeDnsValidation is DnsValidationResult.Invalid) {
                            Text(activeDnsValidation.reason, color = RedDegraded, fontSize = 11.sp)
                        }
                    },
                    isError = activeDnsValidation is DnsValidationResult.Invalid,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(6.dp))
                listOf(
                    DnsPolicy.PROFILE_RESOLVER to "Profile resolver",
                    DnsPolicy.FORCED_RESOLVER to "Forced resolver"
                ).forEach { (policy, label) ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectable(
                                selected = activePolicy == policy,
                                role = Role.RadioButton,
                                onClick = {
                                    activePolicy = policy
                                    activeDnsMessage = null
                                    activeDnsIsError = false
                                }
                            )
                            .padding(vertical = 2.dp)
                    ) {
                        RadioButton(
                            selected = activePolicy == policy,
                            onClick = null,
                            colors = RadioButtonDefaults.colors(
                                selectedColor = AccentMint,
                                unselectedColor = BorderSubtle
                            )
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(label, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                    }
                }
                Spacer(Modifier.height(8.dp))
                Button(
                    enabled = activeDnsValidation is DnsValidationResult.Valid,
                    colors = TailcatButtons.filled(),
                    shape = TailcatShapes.Control,
                    modifier = Modifier.fillMaxWidth().height(42.dp),
                    onClick = {
                        val result = app.profileRepository.updateProfileDns(
                            profileId = activeProfile!!.id,
                            customDns = activeDnsText,
                            dnsPolicy = activePolicy
                        )
                        activeDnsIsError = result.isFailure
                        activeDnsMessage = result.fold(
                            onSuccess = {
                                val reconnect = app.tunnelController.tunnelState.value != TunnelState.DISCONNECTED
                                if (reconnect) {
                                    "DNS saved. Reconnect to apply the new resolver."
                                } else {
                                    "DNS saved for ${activeProfile!!.name}."
                                }
                            },
                            onFailure = { it.message ?: "Could not save DNS settings" }
                        )
                    }
                ) {
                    Text("Save profile DNS", maxLines = 1, overflow = TextOverflow.Ellipsis, softWrap = false)
                }
                activeDnsMessage?.let { msg ->
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (activeDnsIsError) RedDegraded else AccentMint
                    )
                }
            }
        }
    }
}
