package com.tailcat.vpn.ui.screens.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tailcat.vpn.R
import com.tailcat.vpn.TailcatApplication
import com.tailcat.vpn.core.dns.DnsValidationResult
import com.tailcat.vpn.core.dns.DnsValidator
import com.tailcat.vpn.core.model.DnsPolicy
import com.tailcat.vpn.core.model.TunnelState
import com.tailcat.vpn.ui.text.UiText
import com.tailcat.vpn.ui.text.asString
import com.tailcat.vpn.ui.text.ltrContent
import com.tailcat.vpn.ui.text.toUiText
import com.tailcat.vpn.ui.text.uiText
import com.tailcat.vpn.ui.theme.AccentMint
import com.tailcat.vpn.ui.theme.BorderSubtle
import com.tailcat.vpn.ui.theme.RedDegraded
import com.tailcat.vpn.ui.theme.SurfaceElevated
import com.tailcat.vpn.ui.theme.TailcatButtons
import com.tailcat.vpn.ui.theme.TailcatShapes
import com.tailcat.vpn.ui.theme.TextPrimary
import com.tailcat.vpn.ui.theme.TextSecondary

/** Flat row opening a bottom sheet to edit resolver IP and DNS policy for the active profile. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ActiveProfileDnsCard(app: TailcatApplication) {
    val store = app.preferencesStore
    val activeProfile by app.profileRepository.activeProfile.collectAsStateWithLifecycle()
    var showSheet by rememberSaveable { mutableStateOf(false) }

    var activeDnsText by remember(activeProfile?.id) {
        mutableStateOf(activeProfile?.customDns ?: store.defaultDns)
    }
    var activePolicy by remember(activeProfile?.id) {
        mutableStateOf(activeProfile?.dnsPolicy ?: DnsPolicy.PROFILE_RESOLVER)
    }
    var activeDnsMessage by remember { mutableStateOf<UiText?>(null) }
    var activeDnsIsError by remember { mutableStateOf(false) }

    val policySummary = when (activeProfile?.dnsPolicy) {
        DnsPolicy.FORCED_RESOLVER -> stringResource(R.string.settings_dns_policy_forced_short)
        DnsPolicy.PROFILE_RESOLVER -> stringResource(R.string.settings_dns_policy_profile_short)
        null -> stringResource(R.string.settings_dns_no_gateway)
    }

    SettingsNavRow(
        title = stringResource(R.string.settings_dns_title),
        subtitle = if (activeProfile != null) "${activeProfile!!.name} · $policySummary" else policySummary,
        value = activeProfile?.customDns,
        monoValue = true,
        onClick = {
            activeDnsMessage = null
            activeDnsIsError = false
            showSheet = true
        }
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
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp)
            ) {
                Text(
                    text = stringResource(R.string.settings_dns_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = TextPrimary
                )
                Spacer(Modifier.height(4.dp))
                if (activeProfile == null) {
                    Text(
                        text = stringResource(R.string.settings_dns_pair_first),
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                } else {
                    Text(
                        text = stringResource(R.string.settings_dns_applies_to, activeProfile!!.name),
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                    Spacer(Modifier.height(14.dp))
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
                        label = { Text(stringResource(R.string.settings_dns_resolver_ip)) },
                        supportingText = {
                            if (activeDnsValidation is DnsValidationResult.Invalid) {
                                Text(activeDnsValidation.reason.asString(), color = RedDegraded, fontSize = 11.sp)
                            }
                        },
                        textStyle = LocalTextStyle.current.ltrContent(),
                        isError = activeDnsValidation is DnsValidationResult.Invalid,
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(6.dp))
                    listOf(
                        DnsPolicy.PROFILE_RESOLVER to stringResource(R.string.settings_dns_policy_profile),
                        DnsPolicy.FORCED_RESOLVER to stringResource(R.string.settings_dns_policy_forced)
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
                                .padding(vertical = 4.dp)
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
                            Text(label, style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Button(
                        enabled = activeDnsValidation is DnsValidationResult.Valid,
                        colors = TailcatButtons.filled(),
                        shape = TailcatShapes.Control,
                        modifier = Modifier.fillMaxWidth().height(46.dp),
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
                                        uiText(R.string.settings_dns_saved_reconnect)
                                    } else {
                                        uiText(R.string.settings_dns_saved_for, activeProfile!!.name)
                                    }
                                },
                                onFailure = { it.toUiText(R.string.settings_dns_save_failed) }
                            )
                        }
                    ) {
                        Text(stringResource(R.string.settings_dns_save), maxLines = 1, overflow = TextOverflow.Ellipsis, softWrap = false)
                    }
                    activeDnsMessage?.let { msg ->
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = msg.asString(),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (activeDnsIsError) RedDegraded else AccentMint
                        )
                    }
                }
            }
        }
    }
}
