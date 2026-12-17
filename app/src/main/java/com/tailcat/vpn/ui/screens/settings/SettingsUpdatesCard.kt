package com.tailcat.vpn.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tailcat.vpn.BuildConfig
import com.tailcat.vpn.R
import com.tailcat.vpn.core.update.LatestRelease
import com.tailcat.vpn.ui.text.asString
import com.tailcat.vpn.ui.text.ltr
import com.tailcat.vpn.ui.theme.AccentMint
import com.tailcat.vpn.ui.theme.BorderSubtle
import com.tailcat.vpn.ui.theme.SurfaceElevated
import com.tailcat.vpn.ui.theme.TailcatButtons
import com.tailcat.vpn.ui.theme.TailcatShapes
import com.tailcat.vpn.ui.theme.TextMuted
import com.tailcat.vpn.ui.theme.TextPrimary
import com.tailcat.vpn.ui.theme.TextSecondary
import com.tailcat.vpn.ui.theme.YellowWarning

/** Single compact Settings row opening a bottom sheet for checking/installing GitHub updates. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsUpdatesCard(
    viewModel: SettingsViewModel
) {
    val context = LocalContext.current
    val state by viewModel.updateState.collectAsStateWithLifecycle()
    val release = when (val current = state) {
        is UpdateState.Available -> current.release
        is UpdateState.Downloading -> current.release
        is UpdateState.Ready -> current.release
        else -> null
    }
    var showSheet by rememberSaveable { mutableStateOf(false) }
    var showNotes by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(release) {
        if (release == null) showNotes = false
    }

    val installedVersion = ltr(BuildConfig.VERSION_NAME)
    val rowValue = when (val s = state) {
        is UpdateState.Idle -> stringResource(R.string.update_row_check)
        is UpdateState.Checking -> stringResource(R.string.update_row_checking)
        is UpdateState.UpToDate -> stringResource(R.string.update_row_up_to_date)
        is UpdateState.Available -> ltr(s.release.normalizedVersion())
        is UpdateState.Downloading -> stringResource(R.string.update_percent, (s.fraction * 100).toInt())
        is UpdateState.Ready -> stringResource(R.string.update_install)
        is UpdateState.Error -> stringResource(R.string.common_retry)
    }
    val rowValueColor = when (state) {
        is UpdateState.Available, is UpdateState.Ready, is UpdateState.UpToDate -> AccentMint
        is UpdateState.Error -> YellowWarning
        else -> TextSecondary
    }

    SettingsNavRow(
        title = stringResource(R.string.update_title),
        subtitle = stringResource(R.string.update_row_subtitle, installedVersion),
        value = rowValue,
        valueColor = rowValueColor,
        onClick = { showSheet = true }
    )

    if (showNotes && release != null) {
        ReleaseNotesDialog(
            version = release.normalizedVersion(),
            notes = release.notes,
            onDismiss = { showNotes = false }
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
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp)
            ) {
                Text(
                    text = stringResource(R.string.update_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = TextPrimary
                )
                Spacer(Modifier.height(6.dp))

                when (val s = state) {
                    is UpdateState.Idle -> {
                        Text(
                            text = stringResource(R.string.update_installed_version, installedVersion),
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                        Spacer(Modifier.height(14.dp))
                        ActionRow {
                            Button(
                                onClick = { viewModel.checkForUpdate() },
                                colors = TailcatButtons.filled(),
                                shape = TailcatShapes.Control,
                                contentPadding = ActionButtonPadding,
                                modifier = Modifier.weight(1.35f).height(44.dp)
                            ) { ActionLabel(stringResource(R.string.update_check_for_update)) }
                            OutlinedButton(
                                onClick = { viewModel.openReleasePage(context) },
                                colors = TailcatButtons.outlined(),
                                border = TailcatButtons.outlinedBorder(),
                                shape = TailcatShapes.Control,
                                contentPadding = ActionButtonPadding,
                                modifier = Modifier.weight(0.9f).height(44.dp)
                            ) { ActionLabel(stringResource(R.string.update_releases)) }
                        }
                    }
                    is UpdateState.Checking -> {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 8.dp)) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = AccentMint
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(stringResource(R.string.update_checking_github), style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                        }
                    }
                    is UpdateState.UpToDate -> {
                        Text(
                            text = stringResource(R.string.update_up_to_date_version, ltr(s.current)),
                            style = MaterialTheme.typography.bodySmall,
                            color = AccentMint
                        )
                        Spacer(Modifier.height(14.dp))
                        ActionRow {
                            OutlinedButton(
                                onClick = { viewModel.resetUpdate() },
                                colors = TailcatButtons.outlined(),
                                border = TailcatButtons.outlinedBorder(),
                                shape = TailcatShapes.Control,
                                contentPadding = ActionButtonPadding,
                                modifier = Modifier.weight(1.25f).height(44.dp)
                            ) { ActionLabel(stringResource(R.string.update_check_again)) }
                            OutlinedButton(
                                onClick = { viewModel.openReleasePage(context) },
                                colors = TailcatButtons.outlined(),
                                border = TailcatButtons.outlinedBorder(),
                                shape = TailcatShapes.Control,
                                contentPadding = ActionButtonPadding,
                                modifier = Modifier.weight(0.95f).height(44.dp)
                            ) { ActionLabel(stringResource(R.string.update_releases)) }
                        }
                    }
                    is UpdateState.Available -> {
                        Text(
                            text = stringResource(
                                R.string.update_available,
                                ltr(s.release.normalizedVersion()),
                                installedVersion
                            ),
                            style = MaterialTheme.typography.bodySmall.copy(
                                color = AccentMint,
                                fontWeight = FontWeight.Medium
                            )
                        )
                        ReleaseNotesAction(s.release) { showNotes = true }
                        Spacer(Modifier.height(12.dp))
                        ActionRow {
                            Button(
                                onClick = { viewModel.downloadUpdate(context) },
                                colors = TailcatButtons.filled(),
                                shape = TailcatShapes.Control,
                                contentPadding = ActionButtonPadding,
                                modifier = Modifier.weight(1f).height(44.dp)
                            ) { ActionLabel(stringResource(R.string.update_download)) }
                            OutlinedButton(
                                onClick = { viewModel.openReleasePage(context) },
                                colors = TailcatButtons.outlined(),
                                border = TailcatButtons.outlinedBorder(),
                                shape = TailcatShapes.Control,
                                contentPadding = ActionButtonPadding,
                                modifier = Modifier.weight(1f).height(44.dp)
                            ) { ActionLabel(stringResource(R.string.update_github)) }
                            OutlinedButton(
                                onClick = { viewModel.resetUpdate() },
                                colors = TailcatButtons.outlined(),
                                border = TailcatButtons.outlinedBorder(),
                                shape = TailcatShapes.Control,
                                contentPadding = ActionButtonPadding,
                                modifier = Modifier.weight(1f).height(44.dp)
                            ) { ActionLabel(stringResource(R.string.update_dismiss)) }
                        }
                    }
                    is UpdateState.Downloading -> {
                        LinearProgressIndicator(
                            progress = { s.fraction },
                            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                            color = AccentMint,
                            trackColor = BorderSubtle
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = stringResource(
                                R.string.update_downloading,
                                ltr(s.release.normalizedVersion()),
                                (s.fraction * 100).toInt()
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                        ReleaseNotesAction(s.release) { showNotes = true }
                    }
                    is UpdateState.Ready -> {
                        Text(
                            text = stringResource(R.string.update_ready, ltr(s.release.normalizedVersion())),
                            style = MaterialTheme.typography.bodySmall,
                            color = TextPrimary
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = stringResource(R.string.update_install_permission_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = TextMuted
                        )
                        ReleaseNotesAction(s.release) { showNotes = true }
                        Spacer(Modifier.height(12.dp))
                        ActionRow {
                            Button(
                                onClick = { viewModel.openInstall(context) },
                                colors = TailcatButtons.filled(),
                                shape = TailcatShapes.Control,
                                contentPadding = ActionButtonPadding,
                                modifier = Modifier.weight(1f).height(44.dp)
                            ) { ActionLabel(stringResource(R.string.update_install)) }
                            OutlinedButton(
                                onClick = { viewModel.resetUpdate() },
                                colors = TailcatButtons.outlined(),
                                border = TailcatButtons.outlinedBorder(),
                                shape = TailcatShapes.Control,
                                contentPadding = ActionButtonPadding,
                                modifier = Modifier.weight(1f).height(44.dp)
                            ) { ActionLabel(stringResource(R.string.common_cancel)) }
                        }
                    }
                    is UpdateState.Error -> {
                        Text(
                            text = s.message.asString(),
                            style = MaterialTheme.typography.bodySmall,
                            color = YellowWarning
                        )
                        Spacer(Modifier.height(14.dp))
                        ActionRow {
                            OutlinedButton(
                                onClick = { viewModel.checkForUpdate() },
                                colors = TailcatButtons.outlined(),
                                border = TailcatButtons.outlinedBorder(),
                                shape = TailcatShapes.Control,
                                contentPadding = ActionButtonPadding,
                                modifier = Modifier.weight(1f).height(44.dp)
                            ) { ActionLabel(stringResource(R.string.common_retry)) }
                            OutlinedButton(
                                onClick = { viewModel.openReleasePage(context) },
                                colors = TailcatButtons.outlined(),
                                border = TailcatButtons.outlinedBorder(),
                                shape = TailcatShapes.Control,
                                contentPadding = ActionButtonPadding,
                                modifier = Modifier.weight(1f).height(44.dp)
                            ) { ActionLabel(stringResource(R.string.update_releases)) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReleaseNotesAction(release: LatestRelease, onRead: () -> Unit) {
    if (release.notes.isBlank()) return
    Spacer(Modifier.height(10.dp))
    OutlinedButton(
        onClick = onRead,
        colors = TailcatButtons.outlined(),
        border = TailcatButtons.outlinedBorder(),
        shape = TailcatShapes.Control,
        modifier = Modifier.fillMaxWidth().height(42.dp)
    ) {
        ActionLabel(stringResource(R.string.update_release_notes))
    }
}

private val ActionButtonPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)

@Composable
private fun ActionRow(content: @Composable RowScope.() -> Unit) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth()
    ) { content() }
}

@Composable
private fun ActionLabel(text: String) {
    Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis, softWrap = false)
}
