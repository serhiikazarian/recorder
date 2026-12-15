package io.github.serhiikazarian.recorder

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioRecordingMonitor
import android.media.AudioTimestamp
import android.os.Handler
import android.os.Looper
import android.os.Process
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.thread
import kotlin.concurrent.withLock
import kotlinx.coroutines.Job

/** How much sound is read and written at a time, in milliseconds: at most this much is lost to a kill. */
private const val CHUNK_MS = 50

/** At most this many reads clear the sound heard between [WavTake.open] and [WavTake.start]. */
private const val MAX_CLEARING_READS = 64

/** How long Stop waits for the last chunk to reach the file. */
private const val STOP_WAIT_MS = 1_000L

/**
 * Records 16-bit sound at [rate] into a WAV raw take ([Takes.wavFile]): a header, then every sample as it comes
 * in, written straight to the file. MediaRecorder cannot write WAV, so this reads the microphone itself, on a thread of
 * its own. Main thread, apart from that thread.
 */
class WavTake private constructor(private val record: AudioRecord, private val channels: Int, private val rate: Int) {
    private val peak = AtomicInteger()
    private val lock = ReentrantLock()

    /** Wakes the pump when a pause ends. */
    private val wake = lock.newCondition()

    @Volatile private var running = false

    @Volatile private var paused = false
    private var pump: Thread? = null

    /** Done once the pump has closed the file, the last of its sound in it; null before [start]. */
    @Volatile var closed: Job? = null
        private set

    /** Frames written into the file so far. */
    @Volatile var written = 0L
        private set

    /**
     * The file's frame that the microphone's first frame since it last started is, or would be: what it counts its
     * timestamps from ([heard]). Before the file's start for the first run, by what was let go there.
     */
    @Volatile private var runStart = 0L

    /**
     * Starts writing into [file], from this moment: the microphone already listens ([open]), and what it heard while
     * the file was being made is let go, so an overdub's backing stays in step. [onError], on the main thread, hears
     * that the microphone or the storage failed; [onRerouted], that the take goes on from the phone's own microphone.
     */
    fun start(file: File, onError: () -> Unit, onRerouted: () -> Unit) {
        val out = FileOutputStream(file)
        try {
            out.write(wavHeader(rate, channels, 0))
        } catch (e: Exception) {
            out.close()
            throw e
        }
        val heard = ByteArray(rate * CHUNK_MS / 1000 * channels * 2)
        var reads = 0
        while (reads++ < MAX_CLEARING_READS) {
            // Let go of it: heard before the take began.
            val read = record.read(heard, 0, heard.size, AudioRecord.READ_NON_BLOCKING)
            if (read <= 0) break
            runStart -= read / (channels * 2)
        }
        running = true
        val done = Job().also { closed = it }
        pump = thread(name = "wav-take") {
            try {
                pump(out, onError, onRerouted)
            } finally {
                done.complete()
            }
        }
    }

    fun pause() {
        // Under the lock, so the pump's switch to the phone's microphone never starts it again behind a pause.
        lock.withLock {
            paused = true
            record.stop()
        }
    }

    fun resume() {
        record.startRecording()
        check(record.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "The microphone did not resume" }
        lock.withLock {
            // The pump waits, so nothing was read since the start: the microphone counts from here.
            runStart = written
            paused = false
            wake.signalAll()
        }
    }

    /**
     * When a frame of the file was heard: the frame, from the run it is in ([Heard.from]), and the moment, on the
     * [System.nanoTime] clock, it reached the microphone. Null until the phone can tell, soon after each start.
     */
    fun heard(): Heard? {
        val stamp = AudioTimestamp()
        if (record.getTimestamp(stamp, AudioTimestamp.TIMEBASE_MONOTONIC) != AudioRecord.SUCCESS) return null
        val start = runStart
        return Heard(start.coerceAtLeast(0), start + stamp.framePosition, stamp.nanoTime)
    }

    /** The file's frame [frame] reached the microphone at [nanoTime]; its run began at the file's frame [from]. */
    class Heard(val from: Long, val frame: Long, val nanoTime: Long)

    /** Its microphone's state as Android tells it, for [RecordingService]'s watch on it being silenced. */
    val monitor: AudioRecordingMonitor get() = record

    /** The loudest sample since the last call, 0 to 32767, as MediaRecorder.getMaxAmplitude gives. */
    fun maxAmplitude(): Int = peak.getAndSet(0)

    /**
     * Stops, waits a moment for the last sound to reach the file, and lets the microphone go. Safe to call more than
     * once. A storage slower than that still writes on: whoever reads the raw take waits for [closed].
     */
    fun release() {
        lock.withLock {
            running = false
            wake.signalAll()
            // Under the lock, so the pump's switch to the phone's microphone never starts it again behind a stop.
            try {
                record.stop()
            } catch (e: IllegalStateException) {
                // Never started.
            }
        }
        val pump = pump
        this.pump = null
        pump?.join(STOP_WAIT_MS)
        // A read still stuck past the wait lets go of the microphone itself, once it returns ([pump]).
        if (pump?.isAlive != true) record.release()
    }

    /**
     * Reads the microphone and writes what it hears, unbuffered, so a kill loses at most one chunk. The first time the
     * microphone fails (an external one pulled out), the take goes on from the phone's own.
     */
    private fun pump(out: FileOutputStream, onError: () -> Unit, onRerouted: () -> Unit) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        val buffer = ByteArray(rate * CHUNK_MS / 1000 * channels * 2)
        var rerouted = false
        try {
            out.use {
                while (running) {
                    if (paused) {
                        lock.withLock { while (paused && running) wake.await() }
                        continue
                    }
                    val read = record.read(buffer, 0, buffer.size)
                    if (read > 0) {
                        it.write(buffer, 0, read)
                        written += read / (channels * 2)
                        peak.accumulateAndGet(peakOf(buffer, read)) { a, b -> maxOf(a, b) }
                    } else if (read < 0 && running && !paused) {
                        if (rerouted || !toPhone()) error("The microphone failed: $read")
                        Log.w(TAG, "The microphone failed ($read): going on with the phone's own")
                        rerouted = true
                        Handler(Looper.getMainLooper()).post(onRerouted)
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "WAV take stopped", e)
            if (running) Handler(Looper.getMainLooper()).post { onError() }
        } finally {
            if (!running) record.release()
        }
    }

    /** Lets go of the chosen microphone and starts the phone's own; false when it will not, or the take is ending. */
    private fun toPhone(): Boolean = try {
        lock.withLock {
            if (!running) return@withLock false
            record.setPreferredDevice(null)
            record.stop()
            if (!paused) record.startRecording()
            // A new run of the microphone, counted from here, as after a pause ([heard]).
            runStart = written
            paused || record.recordingState == AudioRecord.RECORDSTATE_RECORDING
        }
    } catch (e: Exception) {
        Log.w(TAG, "The phone's own microphone would not start", e)
        false
    }

    companion object {
        private const val TAG = "WavTake"

        /** Samples a second, for the .m4a takes too; an overdub may ask for its backing's ([Mixdown.voiceRate]). */
        const val RATE = 48_000

        /** Whether this phone can record WAV at all, in stereo or mono; asks without opening the microphone. */
        fun supported(): Boolean = intArrayOf(AudioFormat.CHANNEL_IN_STEREO, AudioFormat.CHANNEL_IN_MONO).any {
            AudioRecord.getMinBufferSize(RATE, it, AudioFormat.ENCODING_PCM_16BIT) > 0
        }

        /**
         * A recorder from [source] with [channels] (2 or 1) at [rate], on [device] if given, already listening;
         * throws if the phone refuses it. [start] or [release] must follow.
         * The caller has checked the microphone permission.
         */
        @SuppressLint("MissingPermission")
        fun open(source: Int, channels: Int, device: AudioDeviceInfo?, rate: Int): WavTake {
            val mask = if (channels == 2) AudioFormat.CHANNEL_IN_STEREO else AudioFormat.CHANNEL_IN_MONO
            val min = AudioRecord.getMinBufferSize(rate, mask, AudioFormat.ENCODING_PCM_16BIT)
            check(min > 0) { "No $channels-channel WAV here" }
            val record = AudioRecord.Builder()
                .setAudioSource(source)
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(rate)
                        .setChannelMask(mask)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .build(),
                )
                // A second of room, so a slow moment of the storage never drops sound.
                .setBufferSizeInBytes(maxOf(min, rate * channels * 2))
                .build()
            if (record.state != AudioRecord.STATE_INITIALIZED) {
                record.release()
                error("The phone refused a $channels-channel WAV")
            }
            device?.let { record.setPreferredDevice(it) }
            // Started here, once: some phones build a recorder they then will not start, and another way can still
            // be chosen now, before the take's file is named .wav. It goes on listening into [start], since a second
            // start of the microphone held the screen still for a moment (2.43).
            try {
                record.startRecording()
                check(record.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "The phone would not start it" }
            } catch (e: Exception) {
                record.release()
                throw e
            }
            return WavTake(record, channels, rate)
        }

        /**
         * A recorder, if the phone gives one: from the best microphone path it allows ([AudioInput.sources]), stereo
         * first, then mono, at [rate] or else at [RATE]. Null when it refuses them all.
         */
        fun openBest(context: Context, music: Boolean, rate: Int): WavTake? {
            val device = AudioInput.chosenDevice(context)
            // An overdub's 44.1 kHz the phone refuses is asked again at its own 48 kHz: the mix converts the backing.
            for (tried in listOf(rate, RATE).distinct()) {
                for (source in AudioInput.sources(context, music)) {
                    for (channels in intArrayOf(2, 1)) {
                        try {
                            return open(source, channels, device, tried)
                        } catch (e: Exception) {
                            Log.w(TAG, "WAV refused from source $source with $channels channel(s) at $tried Hz", e)
                        }
                    }
                }
            }
            return null
        }
    }
}
