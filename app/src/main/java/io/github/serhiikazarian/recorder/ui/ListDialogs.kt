package io.github.serhiikazarian.recorder.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.Saver
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import io.github.serhiikazarian.recorder.R
import io.github.serhiikazarian.recorder.Recording

/** The one dialog the list can have open, by recording id, so it stays open when the phone is turned. */
internal sealed interface ListDialog {
    data class Rename(val id: Long) : ListDialog
    data class Trim(val id: Long) : ListDialog
    data class Delete(val ids: Set<Long>) : ListDialog
}

internal val ListDialogSaver = Saver<ListDialog?, LongArray>(
    save = { dialog ->
        when (dialog) {
            null -> null
            is ListDialog.Rename -> longArrayOf(0, dialog.id)
            is ListDialog.Trim -> longArrayOf(1, dialog.id)
            is ListDialog.Delete -> longArrayOf(2) + dialog.ids.toLongArray()
        }
    },
    restore = { saved ->
        when (saved[0]) {
            0L -> ListDialog.Rename(saved[1])
            1L -> ListDialog.Trim(saved[1])
            else -> ListDialog.Delete(saved.drop(1).toSet())
        }
    },
)

/** The open [dialog], if any, about recordings in [list]; nothing if they have gone meanwhile. */
@Composable
internal fun ListDialogs(
    dialog: ListDialog?,
    list: List<Recording>,
    playback: PlaybackUi,
    actions: RecorderActions,
    onClose: () -> Unit,
    onDeleted: (Set<Long>) -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    when (dialog) {
        null -> Unit
        is ListDialog.Trim -> list.find { it.id == dialog.id }?.let { recording ->
            TrimDialog(recording, playback, actions, onDismiss = onClose)
        }
        is ListDialog.Rename -> list.find { it.id == dialog.id }?.let { recording ->
            RenameDialog(
                initial = recording.name,
                onConfirm = { name ->
                    onClose()
                    if (name != recording.name) actions.rename(recording, name)
                },
                onDismiss = onClose,
            )
        }
        is ListDialog.Delete -> list.filter { it.id in dialog.ids }.takeIf { it.isNotEmpty() }?.let { doomed ->
            val single = doomed.singleOrNull()
            ConfirmDialog(
                title = if (single != null) {
                    stringResource(R.string.delete_title)
                } else {
                    pluralStringResource(R.plurals.delete_many_title, doomed.size, doomed.size)
                },
                text = if (single != null) {
                    stringResource(R.string.delete_text, single.name)
                } else {
                    stringResource(R.string.delete_many_text)
                },
                confirm = stringResource(R.string.action_delete),
                onConfirm = {
                    onClose()
                    haptics.performHapticFeedback(HapticFeedbackType.SegmentTick) // A light tick as the rows go.
                    onDeleted(doomed.mapTo(HashSet()) { it.id })
                    actions.delete(doomed)
                },
                onDismiss = onClose,
            )
        }
    }
}
