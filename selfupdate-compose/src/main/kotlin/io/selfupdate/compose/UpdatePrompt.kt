package io.selfupdate.compose

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.selfupdate.android.InstallCallback
import io.selfupdate.android.SelfUpdateKit
import io.selfupdate.core.UpdateError
import io.selfupdate.core.UpdateErrorCode
import io.selfupdate.core.UpdateState

/** User actions offered by [UpdateDialog]. */
public interface UpdateActions {
    /** Download the update, or retry a failed download. */
    public fun onDownload()

    /** Install the downloaded update. */
    public fun onInstall()

    /** Cancel the running download. */
    public fun onCancelDownload()

    /** Hide the dialog for now. Never called for mandatory updates. */
    public fun onLater()

    /** Do not offer this version again. Never called for mandatory updates. */
    public fun onIgnore()
}

/**
 * Complete update UI. Place it once at the top of the app's content; it shows a dialog whenever
 * [SelfUpdateKit] has an update, and nothing otherwise. Checking is up to the host app or the
 * automatic checks.
 */
@Composable
public fun UpdatePrompt(modifier: Modifier = Modifier) {
    val state by SelfUpdateKit.stateFlow.collectAsState()
    val context = LocalContext.current
    var postponedVersion by rememberSaveable { mutableLongStateOf(-1L) }
    var needsPermission by rememberSaveable { mutableStateOf(false) }

    // The settings screen returns no result, so installation is simply attempted again.
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (SelfUpdateKit.canRequestPackageInstalls(context)) {
            needsPermission = false
            SelfUpdateKit.installUpdate()
        }
    }
    val info = state.updateInfo ?: return
    if (!info.isMandatory && info.versionCode == postponedVersion) return

    UpdateDialog(
        state = state,
        actions = object : UpdateActions {
            override fun onDownload() = SelfUpdateKit.startDownload()

            override fun onInstall() = SelfUpdateKit.installUpdate(object : InstallCallback {
                override fun onInstallerLaunched() = Unit
                override fun onInstalled() = Unit
                override fun onFailed(error: UpdateError) {
                    if (error.code == UpdateErrorCode.INSTALL_PERMISSION_REQUIRED) {
                        needsPermission = true
                        permissionLauncher.launch(SelfUpdateKit.createInstallPermissionIntent(context))
                    }
                }
            })

            override fun onCancelDownload() = SelfUpdateKit.cancelDownload()

            override fun onLater() {
                postponedVersion = info.versionCode
            }

            override fun onIgnore() {
                SelfUpdateKit.ignoreUpdate(info)
                postponedVersion = info.versionCode
            }
        },
        modifier = modifier,
        needsPermission = needsPermission,
    )
}

/**
 * Stateless update dialog for hosts that manage the flow themselves. Shows nothing for states that
 * need no user interaction. Mandatory updates cannot be dismissed.
 *
 * @param needsPermission shows a hint that the user must allow installations first.
 */
@Composable
public fun UpdateDialog(
    state: UpdateState,
    actions: UpdateActions,
    modifier: Modifier = Modifier,
    needsPermission: Boolean = false,
) {
    val info = state.updateInfo ?: return
    val optional = !info.isMandatory
    val title: Int
    var confirm: Pair<Int, () -> Unit>? = null
    var dismiss: Pair<Int, () -> Unit>? = if (optional) R.string.selfupdate_later to actions::onLater else null
    var canIgnore = false

    when (state) {
        is UpdateState.UpdateAvailable, is UpdateState.Cancelled -> {
            title = if (optional) R.string.selfupdate_title_available else R.string.selfupdate_title_required
            confirm = R.string.selfupdate_download to actions::onDownload
            canIgnore = optional
        }
        is UpdateState.DownloadQueued, is UpdateState.Downloading -> {
            title = R.string.selfupdate_title_downloading
            dismiss = R.string.selfupdate_cancel to actions::onCancelDownload
        }
        is UpdateState.Verifying -> title = R.string.selfupdate_title_downloading
        is UpdateState.ReadyToInstall, is UpdateState.Installing -> {
            title = R.string.selfupdate_title_ready
            confirm = R.string.selfupdate_install to actions::onInstall
        }
        is UpdateState.Failed -> {
            title = R.string.selfupdate_title_failed
            confirm = R.string.selfupdate_retry to actions::onDownload
        }
        is UpdateState.Idle, is UpdateState.Checking, is UpdateState.UpToDate, is UpdateState.Completed -> return
    }

    AlertDialog(
        modifier = modifier,
        onDismissRequest = { if (optional) actions.onLater() },
        title = { Text(stringResource(title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.selfupdate_version, info.versionName))
                when (state) {
                    is UpdateState.DownloadQueued -> Progress(R.string.selfupdate_waiting, -1)
                    is UpdateState.Downloading -> Progress(null, state.progressPercent)
                    is UpdateState.Verifying -> Progress(R.string.selfupdate_verifying, -1)
                    is UpdateState.Failed -> Text(stringResource(R.string.selfupdate_failed))
                    else -> if (needsPermission) {
                        Text(stringResource(R.string.selfupdate_permission))
                    } else if (info.releaseNotes.isNotBlank()) {
                        Text(
                            info.releaseNotes,
                            Modifier.heightIn(max = 240.dp).verticalScroll(rememberScrollState()),
                        )
                    }
                }
                if (canIgnore) {
                    TextButton(onClick = actions::onIgnore) { Text(stringResource(R.string.selfupdate_ignore)) }
                }
            }
        },
        confirmButton = {
            confirm?.let { (label, action) -> Button(onClick = action) { Text(stringResource(label)) } }
        },
        dismissButton = dismiss?.let { (label, action) ->
            { TextButton(onClick = action) { Text(stringResource(label)) } }
        },
    )
}

@Composable
private fun Progress(label: Int?, percent: Int) {
    if (percent >= 0) {
        LinearProgressIndicator(progress = { percent / 100f }, modifier = Modifier.fillMaxWidth())
        Text("$percent%")
    } else {
        LinearProgressIndicator(Modifier.fillMaxWidth())
        label?.let { Text(stringResource(it)) }
    }
}
