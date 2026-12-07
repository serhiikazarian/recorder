package io.github.serhiikazarian.recorder

import android.Manifest
import android.app.ActivityManager
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.MediaStore
import android.provider.Settings

/**
 * Everything the app needs allowed, asked for in one place at the first start: the microphone, the recordings an
 * earlier install made, and what the phone allows for long recordings with the screen off; and shortcuts to the
 * settings screens that change it. The recording itself runs in a microphone
 * foreground service holding a wake lock, which stock Android leaves alone; these
 * settings are about phone makers' own battery savers (ColorOS included) and about
 * the status-bar pill.
 */
data class BackgroundStatus(
    /** The microphone allowed. */
    val microphone: Boolean = true,
    /** Recordings an earlier install made may be read and changed without a prompt each time. */
    val earlier: Boolean = true,
    /**
     * The recordings folder was there at this install's first start, so it holds recordings an earlier install made:
     * [earlier] is then a step the guide points to. Without it the row stays, for recordings copied over later.
     */
    val earlierFound: Boolean = false,
    /** Notifications on: without them there is no pill and no Pause / Stop in the shade. */
    val notifications: Boolean = true,
    /** Live Updates allowed (the pill). Null below Android 16, where there is no such switch. */
    val pill: Boolean? = null,
    /** Battery optimization off for this app. */
    val unrestrictedBattery: Boolean = true,
    /** Android's own "restricted" background mode is on. */
    val backgroundRestricted: Boolean = false,
    /** The user went through the guide and pressed Done. */
    val confirmed: Boolean = true,
    /** The phone's maker, when its own battery saver needs a word in the guide ([Maker.of]). */
    val maker: Maker? = null,
) {
    /** The first setting, in the guide's order, still off: the one it points to. Null when none is known to be. */
    val next: SetupStep?
        get() = when {
            !microphone -> SetupStep.MICROPHONE
            earlierFound && !earlier -> SetupStep.EARLIER
            backgroundRestricted -> SetupStep.ACTIVITY
            !unrestrictedBattery -> SetupStep.BATTERY
            !notifications -> SetupStep.NOTIFICATIONS
            pill == false -> SetupStep.PILL
            else -> null
        }

    val allSet: Boolean get() = next == null

    val needsAttention: Boolean get() = !allSet || !confirmed
}

/** The guide's settings, in the order it lists them. */
enum class SetupStep { MICROPHONE, EARLIER, ACTIVITY, BATTERY, NOTIFICATIONS, PILL }

/**
 * Phone makers whose own battery saver can end a take while the guide shows all set: the app cannot read their
 * switches, so the guide says where they are.
 */
enum class Maker {
    SAMSUNG,
    XIAOMI,
    HUAWEI,

    /** Any other maker: a general word. */
    OTHER,
    ;

    companion object {
        /** The maker by Android's [manufacturer]; null for stock Android and ColorOS, which the guide covers. */
        fun of(manufacturer: String): Maker? = when (manufacturer.lowercase()) {
            "samsung" -> SAMSUNG
            "xiaomi", "redmi", "poco" -> XIAOMI
            "huawei", "honor" -> HUAWEI
            "google", "oneplus", "oppo", "realme" -> null
            else -> OTHER
        }
    }
}

object BackgroundSetup {
    private const val TAG = "BackgroundSetup"
    private const val PREFS = "background_setup"
    private const val KEY_CONFIRMED = "confirmed"

    /** Whether the recordings folder was there at this install's first start (see [noteFirstStart]). */
    private const val KEY_EARLIER = "earlier"

    /** Media location was asked for once ([earlierAsks]); a phone may refuse it for good, so it is not asked again. */
    private const val KEY_ASKED_LOCATION = "asked_location"

    fun status(context: Context): BackgroundStatus {
        val notifications = context.getSystemService(NotificationManager::class.java)
        val prefs = prefs(context)
        return BackgroundStatus(
            microphone = granted(context, Manifest.permission.RECORD_AUDIO),
            earlier = granted(context, Recordings.readPermission) &&
                MediaStore.canManageMedia(context) &&
                !askLocation(context),
            earlierFound = prefs.getBoolean(KEY_EARLIER, false),
            notifications = notifications.areNotificationsEnabled(),
            pill = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
                notifications.canPostPromotedNotifications()
            } else {
                null
            },
            unrestrictedBattery = context.getSystemService(PowerManager::class.java)
                .isIgnoringBatteryOptimizations(context.packageName),
            backgroundRestricted = context.getSystemService(ActivityManager::class.java)
                .isBackgroundRestricted,
            confirmed = prefs.getBoolean(KEY_CONFIRMED, false),
            maker = Maker.of(Build.MANUFACTURER),
        )
    }

    fun confirm(context: Context) {
        prefs(context).edit().putBoolean(KEY_CONFIRMED, true).apply()
    }

    /**
     * Notes, once per install, whether the recordings folder is already there: after a reinstall or on a new phone it
     * holds recordings Android counts as another app's. Blocking, briefly.
     */
    fun noteFirstStart(context: Context) {
        val prefs = prefs(context)
        if (!prefs.contains(KEY_EARLIER)) prefs.edit().putBoolean(KEY_EARLIER, Recordings.folderExists()).apply()
    }

    /**
     * What the earlier recordings' row still asks Android for: reading them, and media location once, without which
     * Media management still leaves the prompt for each rename, trim and bookmark (Android's docs).
     */
    fun earlierAsks(context: Context): Array<String> {
        val location = askLocation(context)
        if (location) prefs(context).edit().putBoolean(KEY_ASKED_LOCATION, true).apply()
        return listOfNotNull(
            Recordings.readPermission.takeUnless { granted(context, it) },
            Manifest.permission.ACCESS_MEDIA_LOCATION.takeIf { location },
        ).toTypedArray()
    }

    /** Media location is neither allowed nor asked for yet. */
    private fun askLocation(context: Context) = !granted(context, Manifest.permission.ACCESS_MEDIA_LOCATION) &&
        !prefs(context).getBoolean(KEY_ASKED_LOCATION, false)

    /** Android's Media management switch: on, changing or deleting earlier recordings needs no prompt each time. */
    fun openMediaManagement(context: Context) = launchFirst(
        context,
        Intent(Settings.ACTION_REQUEST_MANAGE_MEDIA, packageUri(context)),
        appInfo(context),
    )

    private fun granted(context: Context, permission: String) =
        context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun openNotificationSettings(context: Context) = launchFirst(
        context,
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
        appInfo(context),
    )

    /** The per-app Live Updates switch, falling back to the app's notification settings. */
    fun openPillSettings(context: Context) = launchFirst(
        context,
        Intent(Settings.ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
        appInfo(context),
    )

    /**
     * The system "Let Recorder always run in the background?" prompt. The Google Play build leaves out the
     * permission it needs, so there the list of apps' battery optimization opens instead.
     */
    fun requestUnrestrictedBattery(context: Context) {
        val list = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        val canPrompt = granted(context, Manifest.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
        if (canPrompt) {
            launchFirst(
                context,
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, packageUri(context)),
                list,
                appInfo(context),
            )
        } else {
            launchFirst(context, list, appInfo(context))
        }
    }

    /** App info, where ColorOS keeps "Battery usage" > "Allow background activity". */
    fun openAppInfo(context: Context) = launchFirst(context, appInfo(context))

    private fun appInfo(context: Context) = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri(context))

    private fun packageUri(context: Context) = Uri.fromParts("package", context.packageName, null)

    /** Phone makers drop or rename settings screens, so try each in turn. */
    private fun launchFirst(context: Context, vararg intents: Intent) {
        for (intent in intents) {
            try {
                context.startActivity(intent)
                return
            } catch (e: ActivityNotFoundException) {
                Log.w(TAG, "No screen for ${intent.action}")
            } catch (e: SecurityException) {
                Log.w(TAG, "Not allowed to open ${intent.action}", e)
            }
        }
    }
}
