package io.github.serhiikazarian.recorder

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaRecorder

/** Which microphone a recording listens to. Read when a recording starts, so a change applies to the next one. */
object AudioInput {
    private const val PREFS = "audio_input"
    private const val KEY_DEVICE = "device"
    private const val KEY_MUSIC = "music"
    private const val KEY_WAV = "wav"

    /** Raw sound's switch, kept on phones that had 1.82-1.89; see [forgetRawSound]. */
    private const val KEY_RETIRED_RAW = "raw"

    /** External inputs a recorder can be pointed at. Bluetooth is left out: it needs call mode, at call quality. */
    private val EXTERNAL_TYPES = setOf(
        AudioDeviceInfo.TYPE_WIRED_HEADSET,
        AudioDeviceInfo.TYPE_USB_DEVICE,
        AudioDeviceInfo.TYPE_USB_HEADSET,
        AudioDeviceInfo.TYPE_USB_ACCESSORY,
        AudioDeviceInfo.TYPE_LINE_ANALOG,
        AudioDeviceInfo.TYPE_LINE_DIGITAL,
    )

    /** ⋮ > Music mode: recording music rather than speech (see [RecordingService]). */
    fun music(context: Context): Boolean = prefs(context).getBoolean(KEY_MUSIC, false)

    fun setMusic(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(KEY_MUSIC, on).apply()
    }

    /**
     * ⋮ > Microphone options > WAV: takes are recorded as uncompressed WAV rather than .m4a (see [WavTake]). Never on
     * a phone that cannot record WAV at all: there the switch is greyed out.
     */
    fun wav(context: Context): Boolean = prefs(context).getBoolean(KEY_WAV, false) && WavTake.supported()

    fun setWav(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(KEY_WAV, on).apply()
    }

    /**
     * The microphone paths to try for a take, best first; the usual one always last, so a take always has one. Music
     * mode's come first, each without the phone's noise reduction and automatic volume: the untouched one where the
     * phone offers it and [untouched] allows, then the one meant for speech recognition, which leaves both out too
     * and records some 18 dB louder (Android's set levels: -40 against -22 dBFS at 90 dB SPL).
     */
    fun sources(context: Context, music: Boolean, untouched: Boolean = true): List<Int> = buildList {
        if (music) {
            val offered = audio(context).getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED)
            if (untouched && offered == "true") add(MediaRecorder.AudioSource.UNPROCESSED)
            add(MediaRecorder.AudioSource.VOICE_RECOGNITION)
        }
        add(MediaRecorder.AudioSource.MIC)
    }

    /** Forgets the Raw sound switch (1.82-1.89), replaced by music mode: nothing reads it any more. */
    fun forgetRawSound(context: Context) {
        prefs(context).edit().remove(KEY_RETIRED_RAW).apply()
    }

    /** External microphones plugged in now, by name. */
    fun inputs(context: Context): List<Input> = audio(context).getDevices(AudioManager.GET_DEVICES_INPUTS)
        .filter { it.type in EXTERNAL_TYPES }
        .map { Input(key(it), label(context, it)) }
        .distinctBy { it.key }

    /** The chosen key, or null for the phone's own choice. */
    fun chosenKey(context: Context): String? = prefs(context).getString(KEY_DEVICE, null)

    fun choose(context: Context, key: String?) {
        prefs(context).edit().putString(KEY_DEVICE, key).apply()
    }

    /** The chosen microphone if it is plugged in now; null leaves the phone to choose. */
    fun chosenDevice(context: Context): AudioDeviceInfo? {
        val key = chosenKey(context) ?: return null
        return audio(context).getDevices(AudioManager.GET_DEVICES_INPUTS).firstOrNull { key(it) == key }
    }

    /** Survives unplugging and plugging back in, where the device id changes. */
    private fun key(device: AudioDeviceInfo) = "${device.type}|${device.productName}|${device.address}"

    private fun label(context: Context, device: AudioDeviceInfo): String {
        val name = device.productName?.toString()?.trim().orEmpty()
        return when (device.type) {
            AudioDeviceInfo.TYPE_WIRED_HEADSET -> context.getString(R.string.mic_wired)
            else -> name.ifEmpty { context.getString(R.string.mic_usb) }
        }
    }

    private fun audio(context: Context) = context.getSystemService(AudioManager::class.java)

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    data class Input(val key: String, val label: String)
}
