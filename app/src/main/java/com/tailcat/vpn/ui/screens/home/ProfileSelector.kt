package com.tailcat.vpn.ui.screens.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tailcat.vpn.core.model.GatewayProfile
import com.tailcat.vpn.ui.screens.home.components.TelemetryDisplay
import com.tailcat.vpn.ui.theme.AccentMint
import com.tailcat.vpn.ui.theme.BorderSubtle
import com.tailcat.vpn.ui.theme.RedDegraded
import com.tailcat.vpn.ui.theme.SurfaceDark
import com.tailcat.vpn.ui.theme.SurfaceElevated
import com.tailcat.vpn.ui.theme.TailcatButtons
import com.tailcat.vpn.ui.theme.TailcatShapes
import com.tailcat.vpn.ui.theme.TailcatText
import com.tailcat.vpn.ui.theme.TextMuted
import com.tailcat.vpn.ui.theme.TextPrimary
import com.tailcat.vpn.ui.theme.TextSecondary
import com.tailcat.vpn.ui.theme.panel

/** Compact gateway chip opening a clean bottom sheet to switch, inspect QR, delete, or pair. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileSelector(
    activeProfile: GatewayProfile?,
    profiles: List<GatewayProfile>,
    onSelectProfile: (GatewayProfile) -> Unit,
    onDeleteProfile: (GatewayProfile) -> Unit,
    onAddProfile: () -> Unit
) {
    var showSheet by remember { mutableStateOf(false) }
    var qrProfile by remember { mutableStateOf<GatewayProfile?>(null) }

    val shortKey = activeProfile?.let { TelemetryDisplay.shortKey(it.serverPublicKey) }.orEmpty()
    val pillLabel = when {
        activeProfile == null -> "Add gateway"
        shortKey.isNotEmpty() -> "${activeProfile.name} · $shortKey"
        else -> activeProfile.name
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .widthIn(max = 210.dp)
            .panel(TailcatShapes.Tile, fill = SurfaceDark)
            .clip(TailcatShapes.Tile)
            .semantics {
                contentDescription = if (activeProfile != null) {
                    "Profile, ${activeProfile.name}, Select"
                } else {
                    "Profile, No gateway paired, Select"
                }
            }
            .clickable(role = Role.Button) {
                if (profiles.isEmpty()) onAddProfile() else showSheet = true
            }
            .padding(start = 10.dp, end = 6.dp, top = 6.dp, bottom = 6.dp)
    ) {
        Text(
            text = pillLabel,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            softWrap = false,
            style = MaterialTheme.typography.bodySmall.copy(
                color = if (activeProfile != null) TextPrimary else AccentMint,
                fontWeight = FontWeight.Medium
            ),
            modifier = Modifier.weight(1f, fill = false)
        )
        Spacer(modifier = Modifier.width(4.dp))
        Icon(
            imageVector = if (activeProfile == null) Icons.Default.Add else Icons.Default.KeyboardArrowDown,
            contentDescription = null,
            tint = if (activeProfile == null) AccentMint else TextSecondary,
            modifier = Modifier.size(16.dp)
        )
    }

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
                    text = "Gateway profiles",
                    style = MaterialTheme.typography.titleMedium,
                    color = TextPrimary
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Select a saved gateway or pair a new token.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
                Spacer(modifier = Modifier.height(14.dp))

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .panel(TailcatShapes.Card, fill = SurfaceDark)
                ) {
                    profiles.forEachIndexed { index, profile ->
                        if (index > 0) {
                            HorizontalDivider(color = BorderSubtle, thickness = 1.dp)
                        }
                        val isSelected = profile.id == activeProfile?.id
                        val keyTag = TelemetryDisplay.shortKey(profile.serverPublicKey)
                        val regionText = profile.derpRegionId?.let { "Region $it" } ?: "Default relay"
                        val subtitle = if (keyTag.isNotEmpty()) "$regionText · key $keyTag" else regionText
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onSelectProfile(profile)
                                    showSheet = false
                                }
                                .padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 10.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = profile.name,
                                        style = MaterialTheme.typography.bodyLarge.copy(
                                            color = if (isSelected) AccentMint else TextPrimary,
                                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
                                        ),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    if (isSelected) {
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Icon(
                                            imageVector = Icons.Default.Check,
                                            contentDescription = "Selected",
                                            tint = AccentMint,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = subtitle,
                                    style = TailcatText.MonoSmall.copy(color = TextMuted),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            IconButton(
                                onClick = {
                                    qrProfile = profile
                                    showSheet = false
                                }
                            ) {
                                Icon(
                                    imageVector = Icons.Default.QrCode2,
                                    contentDescription = "Show QR code for ${profile.name}",
                                    tint = TextSecondary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            IconButton(
                                onClick = {
                                    onDeleteProfile(profile)
                                    showSheet = false
                                }
                            ) {
                                Icon(
                                    imageVector = Icons.Default.DeleteOutline,
                                    contentDescription = "Delete ${profile.name}",
                                    tint = RedDegraded,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))
                Button(
                    onClick = {
                        showSheet = false
                        onAddProfile()
                    },
                    colors = TailcatButtons.filled(),
                    shape = TailcatShapes.Control,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Add gateway")
                }
            }
        }
    }

    qrProfile?.let { profile ->
        TokenQrDialog(
            token = profile.token,
            profileName = profile.name,
            onDismiss = { qrProfile = null }
        )
    }
}

@Composable
fun DeleteProfileDialog(
    profile: GatewayProfile,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    val keyTag = TelemetryDisplay.shortKey(profile.serverPublicKey)
    val label = if (keyTag.isNotEmpty()) "${profile.name} ($keyTag)" else profile.name
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SurfaceElevated,
        title = { Text("Delete $label?", color = TextPrimary) },
        text = {
            Text(
                "The token will be removed from this device and cannot be recovered here. " +
                    "An active connection to this gateway will be disconnected.",
                color = TextSecondary
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text("Delete", color = RedDegraded, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = TextSecondary)
            }
        }
    )
}
