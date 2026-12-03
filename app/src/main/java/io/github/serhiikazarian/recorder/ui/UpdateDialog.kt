package io.github.serhiikazarian.recorder.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.serhiikazarian.recorder.R
import io.github.serhiikazarian.recorder.Release

/** Where an update stands, as the dialog shows it. */
sealed interface UpdateUi {
    data object Checking : UpdateUi
    data class UpToDate(val installed: String) : UpdateUi
    data class Available(val release: Release, val installed: String) : UpdateUi

    /** [progress] 0..1, or negative while the size is unknown. */
    data class Downloading(val release: Release, val progress: Float) : UpdateUi

    /** Downloaded, waiting for the user to let Recorder install apps. */
    data class NeedsPermission(val release: Release) : UpdateUi
    data class Failed(val message: Int) : UpdateUi
}

class UpdateActions(val update: (Release) -> Unit = {}, val allowInstall: () -> Unit = {}, val cancel: () -> Unit = {})

/** What one state of the dialog shows. A null field is left out. */
private class Spec(
    val title: String,
    val text: String? = null,
    /** 0..1, negative for a moving bar, null for none. */
    val progress: Float? = null,
    val confirm: Pair<String, () -> Unit>? = null,
    val dismiss: Pair<String, () -> Unit>? = null,
)

@Composable
fun UpdateDialog(state: UpdateUi, actions: UpdateActions) {
    val cancel = stringResource(R.string.action_cancel)
    val ok = stringResource(R.string.update_ok)
    val spec = when (state) {
        UpdateUi.Checking -> Spec(
            title = stringResource(R.string.update_checking),
            progress = -1f,
            dismiss = cancel to actions.cancel,
        )
        is UpdateUi.UpToDate -> Spec(
            title = stringResource(R.string.update_latest_title),
            text = stringResource(R.string.update_latest_text, state.installed),
            confirm = ok to actions.cancel,
        )
        is UpdateUi.Available -> Spec(
            title = stringResource(R.string.update_available_title, state.release.version),
            text = stringResource(
                R.string.update_available_text,
                state.installed,
                (state.release.sizeBytes / (1024 * 1024)).coerceAtLeast(1),
            ),
            confirm = stringResource(R.string.update_install) to { actions.update(state.release) },
            dismiss = stringResource(R.string.update_later) to actions.cancel,
        )
        is UpdateUi.Downloading -> Spec(
            title = stringResource(R.string.update_downloading, state.release.version),
            progress = state.progress,
            dismiss = cancel to actions.cancel,
        )
        is UpdateUi.NeedsPermission -> Spec(
            title = stringResource(R.string.update_permission_title),
            text = stringResource(R.string.update_permission_text),
            confirm = stringResource(R.string.action_open_settings) to actions.allowInstall,
            dismiss = cancel to actions.cancel,
        )
        is UpdateUi.Failed -> Spec(
            title = stringResource(state.message),
            text = stringResource(R.string.update_failed_text),
            confirm = ok to actions.cancel,
        )
    }
    val text = spec.text
    val progress = spec.progress
    val confirm = spec.confirm
    val dismiss = spec.dismiss

    AlertDialog(
        onDismissRequest = actions.cancel,
        title = { Text(spec.title, fontWeight = FontWeight.SemiBold) },
        text = if (text == null && progress == null) {
            null
        } else {
            {
                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    if (text != null) Text(text, fontSize = 16.sp)
                    if (progress != null) {
                        val modifier = Modifier.fillMaxWidth()
                        val color = MaterialTheme.colorScheme.onSurface
                        val track = MaterialTheme.colorScheme.surfaceContainerHighest
                        if (progress < 0f) {
                            LinearProgressIndicator(modifier = modifier, color = color, trackColor = track)
                        } else {
                            LinearProgressIndicator(
                                progress = { progress },
                                modifier = modifier,
                                color = color,
                                trackColor = track,
                                // No dot at the end of the track.
                                drawStopIndicator = {},
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (confirm != null) {
                TextButton(onClick = confirm.second) {
                    Text(confirm.first, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        },
        dismissButton = if (dismiss == null) {
            null
        } else {
            { NeutralButton(dismiss.first, dismiss.second) }
        },
        shape = RoundedCornerShape(28.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    )
}
