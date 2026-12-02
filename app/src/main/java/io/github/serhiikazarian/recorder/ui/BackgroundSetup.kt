package io.github.serhiikazarian.recorder.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.serhiikazarian.recorder.BackgroundStatus
import io.github.serhiikazarian.recorder.R

/** What the guide's buttons do; kept apart from [RecorderActions] so previews stay simple. */
class BackgroundActions(
    val notifications: () -> Unit = {},
    val pill: () -> Unit = {},
    val battery: () -> Unit = {},
    val appInfo: () -> Unit = {},
    val done: () -> Unit = {},
    val dismiss: () -> Unit = {},
)

/** The card at the top of the library while the phone may still cut long recordings short. */
@Composable
internal fun BackgroundBanner(status: BackgroundStatus, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier
            .padding(horizontal = 16.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(28.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .clickable(onClick = onClick)
            .padding(14.dp),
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
                tint = Color.White,
                modifier = Modifier.size(26.dp),
            )
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.background_banner_title),
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = stringResource(
                    if (status.allSet) R.string.background_banner_check else R.string.background_banner_fix,
                ),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 14.sp,
            )
        }
        Spacer(Modifier.width(8.dp))
        Text(
            text = stringResource(R.string.background_set_up),
            color = MaterialTheme.colorScheme.onSurface,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(end = 6.dp),
        )
    }
}

/** Step-by-step guide with a button per setting; each row shows whether it is already done. */
@Composable
fun BackgroundSetupDialog(status: BackgroundStatus, actions: BackgroundActions) {
    AlertDialog(
        onDismissRequest = actions.dismiss,
        title = { Text(stringResource(R.string.background_title), fontWeight = FontWeight.SemiBold) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(stringResource(R.string.background_intro), fontSize = 15.sp)
                SetupRow(
                    title = stringResource(R.string.background_battery_title),
                    text = stringResource(R.string.background_battery_text),
                    done = status.unrestrictedBattery,
                    onClick = actions.battery,
                )
                SetupRow(
                    title = stringResource(R.string.background_activity_title),
                    text = stringResource(R.string.background_activity_text),
                    // ColorOS does not report its own switch, only Android's "restricted" mode.
                    done = if (status.backgroundRestricted) false else null,
                    onClick = actions.appInfo,
                )
                SetupRow(
                    title = stringResource(R.string.background_notifications_title),
                    text = stringResource(R.string.background_notifications_text),
                    done = status.notifications,
                    onClick = actions.notifications,
                )
                if (status.pill != null) {
                    SetupRow(
                        title = stringResource(R.string.background_pill_title),
                        text = stringResource(R.string.background_pill_text),
                        done = status.pill,
                        onClick = actions.pill,
                    )
                }
                Text(
                    text = stringResource(R.string.background_lock_tip),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 14.sp,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = actions.done) {
                Text(stringResource(R.string.background_done), fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(
                onClick = actions.dismiss,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurface),
            ) {
                Text(stringResource(R.string.background_later), fontSize = 16.sp)
            }
        },
        shape = RoundedCornerShape(28.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    )
}

/**
 * One setting. [done] true shows a quiet "On"; false a button to fix it; null (the app
 * cannot tell) a button to go and check.
 */
@Composable
private fun SetupRow(title: String, text: String, done: Boolean?, onClick: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
            Text(text, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(12.dp))
        if (done == true) {
            Text(
                text = stringResource(R.string.background_on),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
            )
        } else {
            FilledTonalButton(
                onClick = onClick,
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                ),
            ) {
                Text(stringResource(if (done == false) R.string.background_turn_on else R.string.background_open))
            }
        }
    }
}
