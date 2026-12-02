package io.github.serhiikazarian.recorder

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle

/**
 * Invisible activity behind the widget's record button. It starts the recording
 * and closes at once, so the home screen never visibly changes. If the microphone
 * permission is still missing, it opens the app to ask for it.
 */
class QuickRecordActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            Recorder.start(this)
        } else {
            startActivity(
                Intent(this, MainActivity::class.java)
                    .setAction(Recorder.ACTION_START)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }
}
