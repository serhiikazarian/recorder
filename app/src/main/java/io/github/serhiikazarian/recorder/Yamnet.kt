package io.github.serhiikazarian.recorder

import android.content.Context
import java.io.Closeable
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import org.tensorflow.lite.Interpreter

/**
 * YAMNet, Google's sound recogniser (Apache-2.0), on the phone and offline: how much each of its 521 kinds of sound
 * ([labels]) is heard in a slice of sound ([YAMNET_SLICE] samples at [YAMNET_RATE], -1 to 1). The model and its names
 * come with the app, fetched when it is built (app/build.gradle.kts). Close it when done: it holds the model.
 */
internal class Yamnet private constructor(private val interpreter: Interpreter, val labels: List<String>) : Closeable {
    private val input = ByteBuffer.allocateDirect(YAMNET_SLICE * Float.SIZE_BYTES).order(ByteOrder.nativeOrder())
    private val output = ByteBuffer.allocateDirect(labels.size * Float.SIZE_BYTES).order(ByteOrder.nativeOrder())

    /** Each kind's score, 0 to 1, in [slice]. */
    fun scores(slice: FloatArray): FloatArray {
        input.rewind()
        input.asFloatBuffer().put(slice)
        output.rewind()
        interpreter.run(input, output)
        output.rewind()
        return FloatArray(labels.size).also { output.asFloatBuffer().get(it) }
    }

    /** What it hears in [sound], mono at [rate] a second, slice by slice. */
    fun hear(sound: List<FloatArray>, rate: Int): Hearing =
        Hearing(sound.flatMap { yamnetSlices(atYamnetRate(it, rate)) }.map(::scores), labels)

    override fun close() = interpreter.close()

    companion object {
        private const val TAG = "Yamnet"
        private const val MODEL = "yamnet.tflite"
        private const val LABELS = "yamnet_labels.txt"

        /** The recogniser, or null when it cannot run on this phone (logged): what needs it then goes without. */
        fun open(context: Context): Yamnet? = try {
            val model = context.assets.openFd(MODEL).use { fd ->
                FileInputStream(fd.fileDescriptor).channel.use {
                    it.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength)
                }
            }
            val labels = context.assets.open(LABELS).bufferedReader().readLines().filter { it.isNotBlank() }
            val interpreter = Interpreter(model, Interpreter.Options().setNumThreads(1))
            if (interpreter.getOutputTensor(0).numElements() == labels.size) {
                Yamnet(interpreter, labels)
            } else {
                interpreter.close()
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
         * Whether the overdub's part, [stretches] mono at [rate] a second, is clearly played, not sung
         * ([Hearing.played]); false when it cannot tell.
         */
        fun played(context: Context, stretches: List<FloatArray>, rate: Int): Boolean =
            open(context)?.use { it.hear(stretches, rate).played() } ?: false
    }
}
