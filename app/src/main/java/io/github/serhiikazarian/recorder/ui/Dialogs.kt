package io.github.serhiikazarian.recorder.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import io.github.serhiikazarian.recorder.R
import io.github.serhiikazarian.recorder.Recordings

// Extra room between a dialog's two buttons, so Cancel stands apart from the main one (Serj, 2.40).
private val DismissGap = 12.dp

/**
 * The app's dialogs: rounded, on the raised surface colour, and following the back swipe before
 * they close (see [BackPreview]).
 */
@Composable
internal fun AppDialog(
    title: String,
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    text: (@Composable () -> Unit)? = null,
    dismissButton: (@Composable () -> Unit)? = null,
) {
    val back = remember { BackPreview(leaves = true) }
    AlertDialog(
        onDismissRequest = onDismissRequest,
        modifier = back.modifier,
        title = {
            // Composed inside the dialog's own window, where its back gestures arrive.
            back.Follow(onBack = onDismissRequest)
            Text(title, style = HeadingType)
        },
        text = text,
        confirmButton = confirmButton,
        dismissButton = dismissButton?.let { button -> { Box(Modifier.padding(end = DismissGap)) { button() } } },
        shape = RoundedCornerShape(28.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    )
}

@Composable
internal fun ConfirmDialog(
    title: String,
    text: String,
    confirm: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AppDialog(
        onDismissRequest = onDismiss,
        title = title,
        text = { Text(text, style = BodyType) },
        confirmButton = {
            MainButton(confirm, onConfirm)
        },
        dismissButton = { NeutralButton(stringResource(R.string.action_cancel), onDismiss) },
    )
}

@Composable
internal fun RenameDialog(initial: String, onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    // Saveable, so what was typed survives turning the phone.
    var value by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(initial, TextRange(0, initial.length)))
    }
    val focus = remember { FocusRequester() }
    val clean = Recordings.sanitize(value.text)
    LaunchedEffect(Unit) { focus.requestFocus() }

    AppDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.rename_title),
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focus),
                singleLine = true,
                label = { Text(stringResource(R.string.rename_hint)) },
                shape = RoundedCornerShape(16.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = MaterialTheme.colorScheme.onSurface,
                    focusedLabelColor = MaterialTheme.colorScheme.onSurface,
                    cursorColor = MaterialTheme.colorScheme.onSurface,
                ),
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Sentences,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(onDone = { if (clean.isNotEmpty()) onConfirm(clean) }),
            )
        },
        confirmButton = {
            MainButton(stringResource(R.string.action_save), { onConfirm(clean) }, enabled = clean.isNotEmpty())
        },
        dismissButton = { NeutralButton(stringResource(R.string.action_cancel), onDismiss) },
    )
}

@Composable
fun MicPermissionDialog(onDismiss: () -> Unit, onOpenSettings: () -> Unit) {
    ConfirmDialog(
        title = stringResource(R.string.mic_permission_title),
        text = stringResource(R.string.mic_permission_text),
        confirm = stringResource(R.string.action_open_settings),
        onConfirm = onOpenSettings,
        onDismiss = onDismiss,
    )
}

/** A dialog's main button: the step it's for, in bold. */
@Composable
internal fun MainButton(label: String, onClick: () -> Unit, enabled: Boolean = true) {
    TextButton(onClick = onClick, enabled = enabled) {
        Text(label, style = BodyType, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
internal fun NeutralButton(label: String, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurface),
    ) {
        Text(label, style = BodyType)
    }
}
