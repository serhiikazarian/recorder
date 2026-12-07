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
import android.provider.Settings
import android.util.Log

/**
 * What the phone allows for long recordings with the screen off, and shortcuts to the
 * settings screens that change it. The recording itself runs in a microphone
 * foreground service holding a wake lock, which stock Android leaves alone; these
 * settings are about phone makers' own battery savers (ColorOS included) and about
 * the status-bar pill.
 */
data class BackgroundStatus(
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
) {
    val allSet: Boolean
        get() = notifications && pill != false && unrestrictedBattery && !backgroundRestricted

    val needsAttention: Boolean get() = !allSet || !confirmed
}

object BackgroundSetup {
    private const val TAG = "BackgroundSetup"
    private const val PREFS = "background_setup"
    private const val KEY_CONFIRMED = "confirmed"

    fun status(context: Context): BackgroundStatus {
        val notifications = context.getSystemService(NotificationManager::class.java)
        return BackgroundStatus(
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
            confirmed = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_CONFIRMED, false),
        )
    }

    fun confirm(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_CONFIRMED, true).apply()
    }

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
        val canPrompt = context.checkSelfPermission(Manifest.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS) ==
            PackageManager.PERMISSION_GRANTED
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
