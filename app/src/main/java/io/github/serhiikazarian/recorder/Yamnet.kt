package io.github.serhiikazarian.recorder

import android.content.Context
import com.google.ai.edge.litert.Accelerator
import com.google.ai.edge.litert.CompiledModel
import com.google.ai.edge.litert.Environment
import com.google.ai.edge.litert.TensorBuffer
import com.google.android.gms.litert.LiteRt
import com.google.android.gms.tasks.Tasks
import java.io.Closeable
import java.util.concurrent.TimeUnit

/**
 * YAMNet, Google's sound recogniser (Apache-2.0), on the phone: how much each of its 521 kinds of sound ([labels]) is
 * heard in a slice of sound ([YAMNET_SLICE] samples at [YAMNET_RATE], -1 to 1). The model and its names come with the
 * app, fetched when it is built (app/build.gradle.kts); the engine that runs it is Google Play services' own (LiteRT),
 * which tells Google how it is used, never what it hears (PRIVACY.md). Close it when done: it holds the model.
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

    /** Whether it hears a voice or music in [slice] ([Hearing.heardNothing]): a knock or hiss is not one. */
    fun hearsSound(slice: FloatArray): Boolean = !Hearing(listOf(scores(slice)), labels).heardNothing()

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
        private const val MODEL = "yamnet.tflite"
        private const val LABELS = "yamnet_labels.txt"

        /** How long Play services may take to start its engine (it may fetch it first), in seconds. */
        private const val START_WAIT_S = 10L

        /**
         * The recogniser, or null when it cannot run on this phone, as without Play services (logged): what needs it
         * then goes without. Blocking: never on the main thread.
         */
        fun open(context: Context): Yamnet? = try {
            val environment = Tasks.await(LiteRt.initialize(context), START_WAIT_S, TimeUnit.SECONDS)
            val model = CompiledModel.create(context.assets, MODEL, CompiledModel.Options(Accelerator.CPU), environment)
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
         * What YAMNet hears in an overdub's [part] and in its [song], stretches mono at [rate] a second, in that order;
         * null when it cannot run.
         */
        fun hear(context: Context, rate: Int, part: List<FloatArray>, song: List<FloatArray>): Pair<Hearing, Hearing>? =
            open(context)?.use { yamnet -> yamnet.hear(part, rate) to yamnet.hear(song, rate) }
    }
}
