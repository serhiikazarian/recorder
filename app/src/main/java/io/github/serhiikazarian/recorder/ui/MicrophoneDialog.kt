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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.serhiikazarian.recorder.AudioInput
import io.github.serhiikazarian.recorder.R

/** Space between the dialog's rows. */
private val MicRowGap = 4.dp

/** What the Microphone dialog shows: plugged-in microphones, the choice, and the raw-sound switch. */
class MicrophoneUi(
    val inputs: List<AudioInput.Input>,
    /** Key of the chosen microphone, null for automatic. */
    val chosen: String?,
    val rawSupported: Boolean,
    val raw: Boolean,
)

/** The dialog's taps, kept apart from [RecorderActions] so pictures stay simple. */
class MicrophoneActions(
    val choose: (String?) -> Unit = {},
    val setRaw: (Boolean) -> Unit = {},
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
                setRaw = { on ->
                    AudioInput.setRaw(context, on)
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
    rawSupported = AudioInput.rawSupported(context),
    raw = AudioInput.raw(context),
)

/** ⋮ > Microphone: which microphone records, and whether the phone's voice processing is off. */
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
                Spacer(Modifier.height(8.dp))
                RawSwitch(ui, actions.setRaw)
                Hint(stringResource(R.string.mic_next_recording))
            }
        },
        confirmButton = {
            TextButton(onClick = actions.dismiss) {
                Text(stringResource(R.string.background_done), fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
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
        Text(label, fontSize = 16.sp, color = MaterialTheme.colorScheme.onSurface)
    }
}

/** On a phone without a raw path the switch is greyed out and says so, rather than pretending. */
@Composable
private fun RawSwitch(ui: MicrophoneUi, setRaw: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .toggleable(value = ui.raw, enabled = ui.rawSupported, role = Role.Switch, onValueChange = setRaw),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                stringResource(R.string.mic_raw_title),
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                stringResource(if (ui.rawSupported) R.string.mic_raw_text else R.string.mic_raw_unsupported),
                fontSize = 14.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(12.dp))
        Switch(
            checked = ui.raw,
            onCheckedChange = null,
            enabled = ui.rawSupported,
            colors = SwitchDefaults.colors(checkedTrackColor = RecordRed),
        )
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
