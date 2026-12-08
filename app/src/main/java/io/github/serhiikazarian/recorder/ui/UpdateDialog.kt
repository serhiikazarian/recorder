package io.github.serhiikazarian.recorder.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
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
    val spec = updateSpec(state, actions)
    val text = spec.text
    val progress = spec.progress
    val confirm = spec.confirm
    val dismiss = spec.dismiss

    AppDialog(
        onDismissRequest = actions.cancel,
        title = spec.title,
        text = if (text == null && progress == null) {
            null
        } else {
            { UpdateText(text, progress) }
        },
        confirmButton = {
            if (confirm != null) {
                TextButton(onClick = confirm.second) {
                    Text(confirm.first, style = BodyType, fontWeight = FontWeight.SemiBold)
                }
            }
        },
        dismissButton = if (dismiss == null) {
            null
        } else {
            { NeutralButton(dismiss.first, dismiss.second) }
        },
    )
}

/** What the dialog shows for [state]. */
@Composable
private fun updateSpec(state: UpdateUi, actions: UpdateActions): Spec {
    val cancel = stringResource(R.string.action_cancel)
    val ok = stringResource(R.string.update_ok)
    return when (state) {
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
}

/**
 * The dialog's [text] and its download bar at [progress] (see [Spec.progress]), whichever are given. Full width, and
 * the bar on a line of text's height, so Checking and its answer are the same size, in the same place.
 */
@Composable
private fun UpdateText(text: String?, progress: Float?) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (text != null) Text(text, style = BodyType)
        if (progress != null) {
            val line = with(LocalDensity.current) { BodyType.lineHeight.toDp() }
            Box(Modifier.fillMaxWidth().height(line), contentAlignment = Alignment.Center) {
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
}
