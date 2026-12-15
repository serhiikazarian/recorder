package io.github.serhiikazarian.recorder

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Android's word that a volume changed: hidden, yet sent at once (the settings it keeps follow 0.5 s late). */
private const val VOLUME_CHANGED_ACTION = "android.media.VOLUME_CHANGED_ACTION"

/** A muted speaker counts as this quiet, so the mix's sums stay finite. */
private const val QUIETEST_DB = -60f

/**
 * Keeps an overdub's backing at the phone's volume, held under its ceiling on the speaker ([BackingTrack.playAt]), and
 * notes, for the mix, how loud the speaker plays it from the voice's frame now on ([Volume]), so its copy in the voice
 * is taken out at the loudness it had. Every press is noted, over the ceiling too: the voice hushes there. From [watch]
 * until [release], on the main thread; [service] and [scope] are the recording's.
 */
internal class SpeakerVolume(private val service: Context, private val scope: CoroutineScope) {
    /** The overdub being watched: its file, its voice and what plays under it. */
    private class Overdub(val uri: Uri, val take: WavTake?, val backing: BackingTrack?)

    /** Null while none is watched. */
    private var watched: Overdub? = null

    /** The volume last noted. */
    private var lastDb = Float.NaN

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = note()
    }

    /** Notes the volume for the overdub [uri], its voice [take] over [backing], now and at every change. */
    fun watch(uri: Uri, take: WavTake?, backing: BackingTrack?) {
        watched = Overdub(uri, take, backing)
        lastDb = Float.NaN
        ContextCompat.registerReceiver(
            service,
            receiver,
            IntentFilter(VOLUME_CHANGED_ACTION),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        note()
    }

    fun release() {
        watched ?: return
        service.unregisterReceiver(receiver)
        watched = null
    }

    private fun note() {
        val overdub = watched ?: return
        val take = overdub.take ?: return
        val audio = service.getSystemService(AudioManager::class.java)
        val index = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        val db = audio.getStreamVolumeDb(AudioManager.STREAM_MUSIC, index, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
            .coerceAtLeast(QUIETEST_DB)
        if (db == lastDb) return
        lastDb = db
        val line = MixNote.volumeLine(Volume(take.written, overdub.backing?.playAt(db) ?: db))
        scope.launch(Dispatchers.IO) { Mixdown.note(service.applicationContext, overdub.uri, line) }
    }
}
