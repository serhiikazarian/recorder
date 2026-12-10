package io.github.serhiikazarian.recorder

import android.content.Context
import com.google.ai.edge.litert.Accelerator
import com.google.ai.edge.litert.CompiledModel
import com.google.ai.edge.litert.Environment
import com.google.ai.edge.litert.TensorBuffer
import com.google.android.gms.litert.LiteRt
import com.google.android.gms.tasks.Tasks
import java.io.Closeable
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * YAMNet, Google's sound recogniser (Apache-2.0), on the phone: how much each kind of sound in [labels] is heard in a
 * slice of sound ([YAMNET_SLICE] samples at [YAMNET_RATE], -1 to 1). The model and its names come with the app, fetched
 * when it is built and cut from its 521 kinds to the ones [Family] lists (app/build.gradle.kts); the engine that runs
 * it is Google Play services' own (LiteRT), which tells Google how it is used, never what it hears (PRIVACY.md).
 * Close it when done: it holds the model.
 */
internal class Yamnet private constructor(
    private val environment: Environment,
    private val model: CompiledModel,
    val labels: List<String>,
) : Closeable {
    private val inputs: List<TensorBuffer> = model.createInputBuffers()
    private val outputs: List<TensorBuffer> = model.createOutputBuffers()

    /** Each kind's score, 0 to 1, in [slice]. */
    fun scores(slice: FloatArray): FloatArray {
        inputs[0].writeFloat(slice)
        model.run(inputs, outputs)
        return outputs[0].readFloat()
    }

    /** What it hears in [sound], mono at [rate] a second, slice by slice. */
    fun hear(sound: List<FloatArray>, rate: Int): Hearing =
        Hearing(sound.flatMap { yamnetSlices(atYamnetRate(it, rate)) }.map(::scores), labels)

    override fun close() {
        (inputs + outputs).forEach { it.close() }
        model.close()
        environment.close()
    }

    companion object {
        private const val TAG = "Yamnet"

        /** Packed in the APK (where LiteRT cannot read it), unpacked to [modelFile]. */
        private const val MODEL = "yamnet.bin"
        private const val LABELS = "yamnet_labels.txt"

        /** How long Play services may take to start its engine (it may fetch it first), in seconds. */
        private const val START_WAIT_S = 10L

        /**
         * The recogniser, or null when it cannot run on this phone, as without Play services (logged): what needs it
         * then goes without. Blocking: never on the main thread.
         */
        fun open(context: Context): Yamnet? = try {
            val environment = Tasks.await(LiteRt.initialize(context), START_WAIT_S, TimeUnit.SECONDS)
            val options = CompiledModel.Options(Accelerator.CPU)
            val model = CompiledModel.create(modelFile(context).path, options, environment)
            val labels = context.assets.open(LABELS).bufferedReader().readLines().filter { it.isNotBlank() }
            val yamnet = Yamnet(environment, model, labels)
            if (yamnet.scores(FloatArray(YAMNET_SLICE)).size == labels.size) {
                yamnet
            } else {
                yamnet.close()
                Log.w(TAG, "YAMNet's answers and names differ in number")
                null
            }
        } catch (e: Exception) {
            Log.w(TAG, "YAMNet cannot run", e)
            null
        } catch (e: LinkageError) {
            Log.w(TAG, "YAMNet cannot run on this phone", e)
            null
        }

        /**
         * The model unpacked into the code cache once, whole or not at all; Android empties that cache when the app is
         * updated, so the next model is unpacked in its turn.
         */
        private fun modelFile(context: Context): File = File(context.codeCacheDir, "yamnet.tflite").also { file ->
            if (file.exists()) return@also
            val part = File.createTempFile("yamnet", null, context.codeCacheDir)
            try {
                context.assets.open(MODEL).use { from -> part.outputStream().use { from.copyTo(it) } }
                check(part.renameTo(file)) { "Could not unpack YAMNet's model" }
            } finally {
                part.delete()
            }
        }

        /** Whether the overdub's part, [stretches] mono at [rate] a second, is sung ([Hearing.sungOrPlayed]). */
        fun sungOrPlayed(context: Context, stretches: List<FloatArray>, rate: Int): Boolean? =
            open(context)?.use { it.hear(stretches, rate).sungOrPlayed() }
    }
}
