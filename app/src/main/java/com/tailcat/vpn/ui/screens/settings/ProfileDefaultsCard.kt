package com.tailcat.vpn.ui.screens.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tailcat.vpn.R
import com.tailcat.vpn.core.dns.DnsValidationResult
import com.tailcat.vpn.core.dns.DnsValidator
import com.tailcat.vpn.data.PreferencesStorage
import com.tailcat.vpn.ui.text.asString
import com.tailcat.vpn.ui.text.ltr
import com.tailcat.vpn.ui.text.ltrContent
import com.tailcat.vpn.ui.theme.RedDegraded
import com.tailcat.vpn.ui.theme.SurfaceElevated
import com.tailcat.vpn.ui.theme.TextPrimary
import com.tailcat.vpn.ui.theme.TextSecondary

// MTU bounds and the example resolver are technical values: they stay in Latin digits.
private const val MIN_MTU = 1280
private const val MAX_MTU = 1500
private const val EXAMPLE_DNS = "1.1.1.1"

/** Flat row opening a bottom sheet to edit default MTU and DNS for newly paired profiles. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ProfileDefaultsCard(
    store: PreferencesStorage,
    mtuText: String,
    onMtuTextChange: (String) -> Unit,
    dnsText: String,
    onDnsTextChange: (String) -> Unit
) {
    var showSheet by rememberSaveable { mutableStateOf(false) }

    SettingsNavRow(
        title = stringResource(R.string.settings_defaults_title),
        subtitle = stringResource(R.string.settings_defaults_subtitle),
        value = stringResource(R.string.settings_defaults_mtu_value, store.defaultMtu.toString()),
        monoValue = true,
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
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp)
            ) {
                Text(
                    text = stringResource(R.string.settings_defaults_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = TextPrimary
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.settings_defaults_mtu_hint, ltr(MIN_MTU.toString())),
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
                Spacer(Modifier.height(14.dp))
                OutlinedTextField(
                    value = mtuText,
                    onValueChange = { input ->
                        if (input.length <= 4 && input.all(Char::isDigit)) {
                            onMtuTextChange(input)
                            input.toIntOrNull()?.takeIf { it in MIN_MTU..MAX_MTU }?.let {
                                store.defaultMtu = it
                            }
                        }
                    },
                    label = {
                        Text(
                            stringResource(
                                R.string.settings_defaults_mtu_label,
                                ltr(MIN_MTU.toString()),
                                ltr(MAX_MTU.toString())
                            )
                        )
                    },
                    supportingText = {
                        if (mtuText.toIntOrNull() !in MIN_MTU..MAX_MTU) {
                            Text(
                                stringResource(
                                    R.string.settings_defaults_mtu_error,
                                    ltr(MIN_MTU.toString()),
                                    ltr(MAX_MTU.toString())
                                ),
                                color = RedDegraded,
                                fontSize = 11.sp
                            )
                        }
                    },
                    isError = mtuText.toIntOrNull() !in MIN_MTU..MAX_MTU,
                    textStyle = LocalTextStyle.current.ltrContent(),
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
                    label = { Text(stringResource(R.string.settings_defaults_dns_label)) },
                    supportingText = {
                        if (dnsValidation is DnsValidationResult.Invalid) {
                            Text(dnsValidation.reason.asString(), color = RedDegraded, fontSize = 11.sp)
                        } else {
                            Text(
                                stringResource(R.string.settings_defaults_dns_hint, ltr(EXAMPLE_DNS)),
                                color = TextSecondary,
                                fontSize = 11.sp
                            )
                        }
                    },
                    textStyle = LocalTextStyle.current.ltrContent(),
                    isError = dnsValidation is DnsValidationResult.Invalid,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}
