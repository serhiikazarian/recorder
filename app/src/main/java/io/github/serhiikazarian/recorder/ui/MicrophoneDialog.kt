package io.github.serhiikazarian.recorder.ui

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.unit.dp
import io.github.serhiikazarian.recorder.AudioInput
import io.github.serhiikazarian.recorder.R
import io.github.serhiikazarian.recorder.WavTake

/** Space between the dialog's rows. */
private val MicRowGap = 4.dp

/** Space above and below the WAV switch, setting it apart from the microphones. */
private val WavRowPadding = 8.dp

/** How strongly a switch the phone cannot honour is drawn, as Material draws a disabled one. */
private const val DISABLED_ALPHA = 0.38f

/** What the Microphone options dialog shows: plugged-in microphones, the choice, and whether takes are WAV. */
class MicrophoneUi(
    val inputs: List<AudioInput.Input>,
    /** Key of the chosen microphone, null for automatic. */
    val chosen: String?,
    val wav: Boolean = false,
    /** False on a phone that cannot record WAV at all: the switch is greyed out. */
    val wavPossible: Boolean = true,
)

/** The dialog's taps, kept apart from [RecorderActions] so pictures stay simple. */
class MicrophoneActions(
    val choose: (String?) -> Unit = {},
    val wav: (Boolean) -> Unit = {},
    val dismiss: () -> Unit = {},
)

/** The dialog on live settings: the list follows microphones being plugged in and out while it is open. */
@Composable
fun MicrophoneSettings(onDismiss: () -> Unit) {
    val context = LocalContext.current
    var ui by remember { mutableStateOf(micUi(context)) }
    DisposableEffect(context) {
        val audio = context.getSystemService(AudioManager::class.java)
        val callback = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) {
                ui = micUi(context)
            }

            override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) {
                ui = micUi(context)
            }
        }
        audio.registerAudioDeviceCallback(callback, null)
        onDispose { audio.unregisterAudioDeviceCallback(callback) }
    }
    MicrophoneDialog(
        ui = ui,
        actions = remember {
            MicrophoneActions(
                choose = { key ->
                    AudioInput.choose(context, key)
                    ui = micUi(context)
                },
                wav = { on ->
                    AudioInput.setWav(context, on)
                    ui = micUi(context)
                },
                dismiss = onDismiss,
            )
        },
    )
}

private fun micUi(context: Context) = MicrophoneUi(
    inputs = AudioInput.inputs(context),
    chosen = AudioInput.chosenKey(context),
    wav = AudioInput.wav(context),
    wavPossible = WavTake.supported(),
)

/** ⋮ > Microphone options: which microphone records, and whether as WAV. */
@Composable
fun MicrophoneDialog(ui: MicrophoneUi, actions: MicrophoneActions) {
    AppDialog(
        onDismissRequest = actions.dismiss,
        title = stringResource(R.string.mic_title),
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(MicRowGap),
            ) {
                MicChoice(stringResource(R.string.mic_automatic), ui.chosen == null) { actions.choose(null) }
                ui.inputs.forEach { input ->
                    MicChoice(input.label, ui.chosen == input.key) { actions.choose(input.key) }
                }
                // A chosen microphone that is unplugged now: still chosen, used again once it is back.
                if (ui.chosen != null && ui.inputs.none { it.key == ui.chosen }) {
                    Hint(stringResource(R.string.mic_unplugged))
                } else if (ui.inputs.isEmpty()) {
                    Hint(stringResource(R.string.mic_none))
                }
                WavSwitch(ui.wav, ui.wavPossible, actions.wav)
                if (!ui.wavPossible) Hint(stringResource(R.string.mic_no_wav))
                Hint(stringResource(R.string.mic_next_recording))
            }
        },
        confirmButton = {
            TextButton(onClick = actions.dismiss) {
                Text(stringResource(R.string.background_done), style = BodyType, fontWeight = FontWeight.SemiBold)
            }
        },
    )
}

@Composable
private fun MicChoice(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .selectable(selected = selected, onClick = onClick, role = Role.RadioButton),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(
            selected = selected,
            onClick = null,
            colors = RadioButtonDefaults.colors(selectedColor = MaterialTheme.colorScheme.onSurface),
        )
        Spacer(Modifier.width(12.dp))
        Text(label, style = BodyType, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun WavSwitch(on: Boolean, possible: Boolean, onChange: (Boolean) -> Unit) {
    val haptics = LocalHapticFeedback.current
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = WavRowPadding)
            .toggleable(value = on, enabled = possible, role = Role.Switch) {
                haptics.toggle(on = it)
                onChange(it)
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(R.string.mic_wav),
            Modifier.weight(1f),
            style = BodyType,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (possible) 1f else DISABLED_ALPHA),
        )
        Switch(checked = on, onCheckedChange = null, enabled = possible)
    }
}

@Composable
private fun Hint(text: String) {
    // Balanced lines, so a hint never ends with one word alone on its last line.
    Text(
        text,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = NoteType.copy(lineBreak = LineBreak.Paragraph),
    )
}
