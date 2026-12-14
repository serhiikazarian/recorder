package io.github.serhiikazarian.recorder.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.serhiikazarian.recorder.BackgroundStatus
import io.github.serhiikazarian.recorder.Maker
import io.github.serhiikazarian.recorder.R
import io.github.serhiikazarian.recorder.SetupStep
import kotlinx.coroutines.delay

/** From this system font size up, a setting's button stands under its words. */
private const val STACK_FONT_SCALE = 1.5f

/** Where to tap next: its button pulses twice this soon after it shows, then again every [HINT_EVERY_MS]. */
private const val HINT_FIRST_MS = 1_500L
private const val HINT_EVERY_MS = 10_000L

/** How much a pulse grows the button, and how long each grow or shrink takes. */
private const val HINT_SCALE = 1.08f
private const val HINT_BEAT_MS = 220

/** What the guide's buttons do; kept apart from [RecorderActions] so previews stay simple. */
class BackgroundActions(
    val microphone: () -> Unit = {},
    val earlier: () -> Unit = {},
    val notifications: () -> Unit = {},
    val pill: () -> Unit = {},
    val battery: () -> Unit = {},
    val appInfo: () -> Unit = {},
    val done: () -> Unit = {},
    val dismiss: () -> Unit = {},
)

/**
 * The card at the top of the library while something is still to be allowed: its icon and one word, the whole card
 * pulsing ([hintPulse]) to be tapped.
 */
@Composable
internal fun BackgroundBanner(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val pulse = hintPulse(on = true)
    Row(
        modifier
            .padding(horizontal = 16.dp)
            .graphicsLayer {
                scaleX = pulse.value
                scaleY = pulse.value
            }
            .clip(RoundedCornerShape(28.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .clickable(onClick = onClick)
            .padding(start = 14.dp, top = 14.dp, bottom = 14.dp, end = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(52.dp)
                .clip(CircleShape)
                .drawBehind {
                    drawRect(glossyRed(size.height))
                    drawRect(sheen(size.width, size.height, 0.22f))
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_battery),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(26.dp),
            )
        }
        Spacer(Modifier.width(14.dp))
        Text(
            text = stringResource(R.string.background_banner_title),
            color = MaterialTheme.colorScheme.onSurface,
            style = NameType,
            maxLines = 1,
        )
    }
}

/** Step-by-step guide with a button per setting; each row shows whether it is already done. */
@Composable
fun BackgroundSetupDialog(status: BackgroundStatus, actions: BackgroundActions) {
    AppDialog(
        onDismissRequest = actions.dismiss,
        title = stringResource(R.string.background_title),
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(stringResource(R.string.background_intro), style = BodyType)
                SetupRows(status, actions)
            }
        },
        confirmButton = {
            TextButton(onClick = actions.done) {
                Text(stringResource(R.string.background_done), style = BodyType, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(
                onClick = actions.dismiss,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurface),
            ) {
                Text(stringResource(R.string.background_back), style = BodyType)
            }
        },
    )
}

/** The guide's settings in order, the next to do pointed out ([BackgroundStatus.next]). */
@Composable
private fun SetupRows(status: BackgroundStatus, actions: BackgroundActions) {
    // First (Serj).
    SetupRow(
        title = stringResource(R.string.background_activity_title),
        text = status.maker?.let { stringResource(makerWords(it)) },
        // ColorOS does not report its own switch, only Android's "restricted" mode.
        done = if (status.backgroundRestricted) false else null,
        onClick = actions.appInfo,
        hint = status.next == SetupStep.ACTIVITY,
    )
    SetupRow(
        title = stringResource(R.string.setup_microphone_title),
        done = status.microphone,
        onClick = actions.microphone,
        hint = status.next == SetupStep.MICROPHONE,
    )
    if (status.earlier != null) {
        SetupRow(
            title = stringResource(R.string.setup_earlier_title),
            text = stringResource(R.string.setup_earlier_text),
            done = status.earlier,
            onClick = actions.earlier,
            hint = status.next == SetupStep.EARLIER,
        )
    }
    SetupRow(
        title = stringResource(R.string.background_battery_title),
        text = stringResource(R.string.background_battery_text),
        done = status.unrestrictedBattery,
        onClick = actions.battery,
        hint = status.next == SetupStep.BATTERY,
    )
    SetupRow(
        title = stringResource(R.string.background_notifications_title),
        text = stringResource(R.string.background_notifications_text),
        done = status.notifications,
        onClick = actions.notifications,
        hint = status.next == SetupStep.NOTIFICATIONS,
    )
    if (status.pill != null) {
        SetupRow(
            title = stringResource(R.string.background_pill_title),
            text = stringResource(R.string.background_pill_text),
            done = status.pill,
            onClick = actions.pill,
            hint = status.next == SetupStep.PILL,
        )
    }
}

/** Where [maker]'s own battery saver keeps its switches. */
private fun makerWords(maker: Maker) = when (maker) {
    Maker.SAMSUNG -> R.string.background_samsung
    Maker.XIAOMI -> R.string.background_xiaomi
    Maker.HUAWEI -> R.string.background_huawei
    Maker.OTHER -> R.string.background_other_maker
}

/**
 * One setting, with an optional line of [text] under its [title]. [done] true shows a quiet "On"; false a button to
 * fix it; null (the app cannot tell) a button to go and check. The [hint] row, the next to do, has its button red.
 * With a large system font the button goes under the words, so they are not squeezed into a narrow column.
 */
@Composable
private fun SetupRow(title: String, done: Boolean?, onClick: () -> Unit, hint: Boolean, text: String? = null) {
    if (LocalDensity.current.fontScale >= STACK_FONT_SCALE) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SetupWords(title, text)
            SetupState(done, onClick, hint)
        }
    } else {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SetupWords(title, text, Modifier.weight(1f))
            Spacer(Modifier.width(12.dp))
            Box(Modifier.widthIn(min = stateWidth()), contentAlignment = Alignment.Center) {
                SetupState(done, onClick, hint)
            }
        }
    }
}

/** A setting's name and its optional line of explanation. */
@Composable
private fun SetupWords(title: String, text: String?, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(title, style = BodyType, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
        if (text != null) Text(text, style = NoteType, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Wide enough for the widest button or "Allowed", so every row centres its state on one vertical line. */
@Composable
private fun stateWidth(): Dp {
    val words = listOf(R.string.background_turn_on, R.string.background_open, R.string.background_on)
        .map { stringResource(it) }
    val measurer = rememberTextMeasurer()
    val style = NoteType.copy(fontWeight = FontWeight.SemiBold)
    val (allow, open, allowed) = with(LocalDensity.current) {
        words.map { measurer.measure(it, style).size.width.toDp() }
    }
    val padding = ButtonDefaults.ContentPadding
    val direction = LocalLayoutDirection.current
    val button = padding.calculateStartPadding(direction) + padding.calculateEndPadding(direction)
    return maxOf(maxOf(allow, open) + button, allowed)
}

/** A setting's quiet "On", or the button that fixes or checks it: red and pulsing when it is the [hint]. */
@Composable
private fun SetupState(done: Boolean?, onClick: () -> Unit, hint: Boolean) {
    if (done == true) {
        Text(
            text = stringResource(R.string.background_on),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = NoteType,
            fontWeight = FontWeight.SemiBold,
        )
    } else {
        val pulse = hintPulse(hint)
        FilledTonalButton(
            onClick = onClick,
            modifier = Modifier.graphicsLayer {
                scaleX = pulse.value
                scaleY = pulse.value
            },
            contentPadding = ButtonDefaults.ContentPadding, // [stateWidth] counts on it.
            colors = ButtonDefaults.filledTonalButtonColors(
                containerColor = if (hint) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHighest
                },
                contentColor = if (hint) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
            ),
        ) {
            Text(
                stringResource(if (done == false) R.string.background_turn_on else R.string.background_open),
                style = NoteType,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

/**
 * Where to tap next: a double pulse [HINT_FIRST_MS] after it shows, then every [HINT_EVERY_MS], for as long as [on].
 * Still under [reduceMotion]. Read its value in a draw or layer block, so the pulse does not recompose the row.
 */
@Composable
private fun hintPulse(on: Boolean): Animatable<Float, AnimationVector1D> {
    val scale = remember { Animatable(1f) }
    val still = reduceMotion()
    LaunchedEffect(on, still) {
        scale.snapTo(1f)
        if (!on || still) return@LaunchedEffect
        delay(HINT_FIRST_MS)
        while (true) {
            repeat(2) {
                scale.animateTo(HINT_SCALE, tween(HINT_BEAT_MS, easing = EaseInOutSoft))
                scale.animateTo(1f, tween(HINT_BEAT_MS, easing = EaseInOutSoft))
            }
            delay(HINT_EVERY_MS)
        }
    }
    return scale
}
