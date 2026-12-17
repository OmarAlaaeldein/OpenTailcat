package com.tailcat.vpn.ui.screens.settings

import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tailcat.vpn.R
import com.tailcat.vpn.TailcatApplication
import com.tailcat.vpn.service.LockdownProbe
import com.tailcat.vpn.ui.text.asString
import com.tailcat.vpn.ui.theme.AccentMint
import com.tailcat.vpn.ui.theme.TextMuted

@Composable
internal fun AlwaysOnCard() {
    val context = LocalContext.current
    val alwaysOn by TailcatApplication.instance.tunnelController
        .alwaysOnStatus.collectAsStateWithLifecycle()
    val protected = LockdownProbe.isProtected(alwaysOn)

    SettingsNavRow(
        title = stringResource(R.string.settings_always_on_title),
        subtitle = LockdownProbe.statusText(Build.VERSION.SDK_INT, alwaysOn).asString(),
        subtitleColor = if (protected) AccentMint else TextMuted,
        value = ANDROID,
        onClick = {
            runCatching { context.startActivity(Intent(Settings.ACTION_VPN_SETTINGS)) }
        }
    )
}

/** Product name shown as the row value: the setting lives in Android's own settings. */
private const val ANDROID = "Android"
