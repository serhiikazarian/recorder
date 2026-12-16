package io.github.serhiikazarian.recorder.ui

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

// The app's text sizes, largest first. Every Text takes one of them; weight and colour are set where it is used.
// They grow on the theme's plain text (its font, spacing and line placement), which most of the app showed before.
private val Plain = Typography().bodyLarge

/** The library's title over the list. */
val TitleType =
    Plain.copy(fontSize = 40.sp, lineHeight = 46.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.8).sp)

/** A dialog's title and the selection bar's count. */
val HeadingType = Plain.copy(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold)

/** A recording's name, the setup banner's title, the timer's Record. */
val NameType = Plain.copy(fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold)

/** Plain text: a dialog's text and buttons, menu items, choices. */
val BodyType = Plain.copy(fontSize = 16.sp, lineHeight = 22.sp)

/** Supporting text, mostly grey: lengths, day labels, hints, the recording's state. */
val NoteType = Plain.copy(fontSize = 14.sp, lineHeight = 20.sp)

/** Small print: the seek bar's times, the dial's unit and Other, the trim flag. */
val SmallType = Plain.copy(fontSize = 13.sp, lineHeight = 18.sp)

/** The speed pill's number, a step under the times beside it (Serj: "a little bit smaller"). */
val PillType = Plain.copy(fontSize = 11.sp, lineHeight = 15.sp)

/** How far apart the recording's state word spreads its capitals. */
val StateSpacing = 2.2.sp

/** How close the big timer's digits sit. */
val TimerSpacing = (-2).sp

/** Digits of equal width, so a running clock does not shift as it counts; add it to a style with `merge`. */
val Digits = TextStyle(fontFeatureSettings = "tnum")
