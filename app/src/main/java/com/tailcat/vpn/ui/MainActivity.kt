package com.tailcat.vpn.ui

import android.content.Intent
import android.graphics.Color as AndroidColor
import android.os.Bundle
import android.view.Window
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tailcat.vpn.R
import com.tailcat.vpn.core.model.TunnelState
import com.tailcat.vpn.TailcatApplication
import com.tailcat.vpn.service.ExitNodeUiState
import com.tailcat.vpn.ui.screens.home.HomeScreen
import com.tailcat.vpn.ui.screens.settings.SettingsScreen
import com.tailcat.vpn.ui.screens.settings.SettingsSubScreen
import com.tailcat.vpn.ui.screens.share.ShareScreen
import com.tailcat.vpn.ui.screens.speedtest.SpeedTestScreen
import com.tailcat.vpn.ui.theme.AccentMint
import com.tailcat.vpn.ui.theme.ActiveBlue
import com.tailcat.vpn.ui.theme.BgDark
import com.tailcat.vpn.ui.theme.BorderSubtle
import com.tailcat.vpn.ui.theme.SurfaceBar
import com.tailcat.vpn.ui.theme.TailcatTheme
import com.tailcat.vpn.ui.theme.TextMuted
import com.tailcat.vpn.ui.theme.TextPrimary
import com.tailcat.vpn.ui.theme.rememberReducedMotion

/** Reference-counted coordinator so overlapping screens never clear each other's FLAG_SECURE. */
internal class SecureWindowController(private val window: Window? = null) {
    private val activeKeys = LinkedHashSet<Any>()

    fun setSecure(key: Any, secure: Boolean) {
        if (secure) activeKeys.add(key) else activeKeys.remove(key)
        if (activeKeys.isNotEmpty()) {
            window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }
}

internal val LocalSecureWindow = staticCompositionLocalOf { SecureWindowController() }

@Composable
internal fun SecureWindowWhile(enabled: Boolean) {
    val controller = LocalSecureWindow.current
    val key = remember { Any() }
    DisposableEffect(controller, key, enabled) {
        controller.setSecure(key, enabled)
        onDispose { controller.setSecure(key, false) }
    }
}

private enum class TopTab(val route: String, @StringRes val labelRes: Int, val icon: ImageVector) {
    CONNECT("home", R.string.home_tab_connect, Icons.Default.Shield),
    SHARE("share", R.string.home_tab_share, Icons.Default.Share),
    SETTINGS("settings", R.string.home_tab_settings, Icons.Default.Settings)
}

class MainActivity : ComponentActivity() {
    /** A screen a notification asked for; consumed by the composition. */
    private val requestedScreen = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            requestedScreen.value = intent?.getStringExtra(EXTRA_SCREEN)
            intent?.removeExtra(EXTRA_SCREEN)
        }
        // Always dark: force light system-bar icons regardless of OS theme.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT)
        )

        setContent {
            TailcatTheme {
                val secureController = remember(window) { SecureWindowController(window) }
                CompositionLocalProvider(LocalSecureWindow provides secureController) {
                    var currentScreen by rememberSaveable { mutableStateOf("home") }
                    var speedTestReturnTo by rememberSaveable { mutableStateOf("home") }
                    var settingsSubScreen by rememberSaveable { mutableStateOf<String?>(null) }
                    val reducedMotion = rememberReducedMotion()

                    val exitNodeState by TailcatApplication.instance.exitNodeController.state
                        .collectAsStateWithLifecycle()
                    val isSharing = exitNodeState is ExitNodeUiState.Starting ||
                        exitNodeState is ExitNodeUiState.Sharing
                    val tunnelState by TailcatApplication.instance.tunnelController.tunnelState
                        .collectAsStateWithLifecycle()
                    val isConnected = tunnelState == TunnelState.CONNECTED ||
                        tunnelState == TunnelState.DEGRADED

                    LaunchedEffect(requestedScreen.value) {
                        requestedScreen.value?.let { wanted ->
                            if (wanted == SCREEN_SHARE) {
                                settingsSubScreen = null
                                currentScreen = wanted
                            }
                            requestedScreen.value = null
                        }
                    }

                    val showBottomBar = currentScreen != "speedtest" && settingsSubScreen == null

                    BackHandler(enabled = currentScreen != "home" || settingsSubScreen != null) {
                        when {
                            settingsSubScreen != null -> settingsSubScreen = null
                            currentScreen == "speedtest" -> currentScreen = speedTestReturnTo
                            else -> currentScreen = "home"
                        }
                    }

                    Scaffold(
                        containerColor = BgDark,
                        contentWindowInsets = WindowInsets(0, 0, 0, 0),
                        bottomBar = {
                            if (showBottomBar) {
                                TailcatBottomBar(
                                    currentRoute = currentScreen,
                                    isSharing = isSharing,
                                    isConnected = isConnected,
                                    onSelect = { route ->
                                        settingsSubScreen = null
                                        currentScreen = route
                                    }
                                )
                            }
                        }
                    ) { outerPadding ->
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(BgDark)
                                .padding(outerPadding)
                        ) {
                            AnimatedContent(
                                targetState = currentScreen,
                                transitionSpec = {
                                    if (reducedMotion) {
                                        EnterTransition.None togetherWith ExitTransition.None
                                    } else {
                                        fadeIn(tween(140)) togetherWith fadeOut(tween(90))
                                    }
                                },
                                label = "screen"
                            ) { screen ->
                                when (screen) {
                                    "home" -> HomeScreen(
                                        onNavigateToSettings = {
                                            settingsSubScreen = null
                                            currentScreen = "settings"
                                        },
                                        onNavigateToApps = {
                                            settingsSubScreen = SettingsSubScreen.APPS.name
                                            currentScreen = "settings"
                                        },
                                        onNavigateToCountries = {
                                            settingsSubScreen = SettingsSubScreen.COUNTRIES.name
                                            currentScreen = "settings"
                                        },
                                        onNavigateToSpeedTest = {
                                            speedTestReturnTo = "home"
                                            currentScreen = "speedtest"
                                        },
                                        onNavigateToShare = { currentScreen = "share" }
                                    )
                                    "share" -> ShareScreen()
                                    "settings" -> SettingsScreen(
                                        activeSubScreen = settingsSubScreen?.let {
                                            runCatching { SettingsSubScreen.valueOf(it) }.getOrNull()
                                        },
                                        onSubScreenChange = { sub -> settingsSubScreen = sub?.name },
                                        onNavigateToSpeedTest = {
                                            speedTestReturnTo = "settings"
                                            currentScreen = "speedtest"
                                        }
                                    )
                                    "speedtest" -> SpeedTestScreen(
                                        onNavigateBack = { currentScreen = speedTestReturnTo }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        requestedScreen.value = intent.getStringExtra(EXTRA_SCREEN)
        intent.removeExtra(EXTRA_SCREEN)
    }

    override fun onResume() {
        super.onResume()
        TailcatApplication.instance.tunnelController.onUiResumed()
    }

    companion object {
        /** Intent extra naming the screen to open. Only known screens are honoured. */
        const val EXTRA_SCREEN = "screen"
        const val SCREEN_SHARE = "share"
    }
}

@Composable
private fun TailcatBottomBar(
    currentRoute: String,
    isSharing: Boolean,
    isConnected: Boolean,
    onSelect: (String) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(SurfaceBar)
            .windowInsetsPadding(WindowInsets.navigationBars)
    ) {
        HorizontalDivider(color = BorderSubtle, thickness = 0.5.dp)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TopTab.entries.forEach { tab ->
                val isSelected = currentRoute == tab.route
                val isActive = (tab == TopTab.CONNECT && isConnected) ||
                    (tab == TopTab.SHARE && isSharing)
                val iconTint = when {
                    isActive -> ActiveBlue
                    isSelected -> AccentMint
                    else -> TextMuted
                }
                val labelTint = if (isSelected) TextPrimary else TextMuted
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                    modifier = Modifier
                        .weight(1f)
                        .height(54.dp)
                        .semantics { selected = isSelected }
                        .clickable(role = Role.Tab) { onSelect(tab.route) }
                        .padding(horizontal = 4.dp)
                ) {
                    Box {
                        Icon(
                            imageVector = tab.icon,
                            contentDescription = null,
                            tint = iconTint,
                            modifier = Modifier.size(19.dp)
                        )
                        if (tab == TopTab.SHARE && isSharing) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .align(Alignment.TopEnd)
                                    .background(ActiveBlue, CircleShape)
                            )
                        }
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = stringResource(tab.labelRes),
                        color = labelTint,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        softWrap = false
                    )
                }
            }
        }
    }
}
