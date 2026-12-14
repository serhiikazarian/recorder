package io.github.serhiikazarian.recorder

/*
 * What a recording sounds like, as YAMNet hears it ([Yamnet]): its 521 kinds of sound (AudioSet's names) gathered into
 * a few tags a list can show, and whether an overdub's part is sung or played. Each kind scores 0 to 1
 * in every slice of about a second; a family scores its best kind, averaged over the slices. Pure, so tests run it.
 * The bars are first guesses, to be tuned by ear on real takes.
 */

/** YAMNet listens at this rate (Hz)... */
internal const val YAMNET_RATE = 16_000

/** ...to slices of this many samples, 0.975 s. */
internal const val YAMNET_SLICE = 15_600

/** A later slice shorter than this share of [YAMNET_SLICE] is left off; a longer one, or the first, is filled out. */
private const val SHORTEST_SLICE = 0.5

/** A voice or an instrument is a recording's tag once it scores this many times over its [Family.bar]. */
private const val OVER_BAR = 1f

/**
 * One heard at this share of its bar comes before noise or silence: a quiet part with long rests, breath on the
 * microphone between its notes, is still music or a voice.
 */
internal const val NEAR_BAR = 0.5f

/** The overdub's part is clearly sung, or clearly played, when the other scores less than this. */
private const val ABSENT = 0.1f

/** When YAMNet is unsure of an overdub's part, its pitch ([sung]) has this share of the say, YAMNet the rest. */
private const val PITCH_SAY = 0.5f

/** A recording's tag, from what it sounds like most; or [OVERDUB], never heard, an overdub's own category (Serj). */
enum class SoundTag { VOICE, MUSIC, NOISE, SILENCE, OVERDUB }

/**
 * Kinds of sound heard as one, each by its AudioSet name, the [tag] they give a recording, and how much the family
 * must score to count.
 */
internal enum class Family(val tag: SoundTag?, val bar: Float, vararg val kinds: String) {
    SPEECH(
        SoundTag.VOICE,
        0.5f,
        "Speech",
        "Child speech, kid speaking",
        "Conversation",
        "Narration, monologue",
        "Whispering",
    ),
    SINGING(
        SoundTag.VOICE, 0.2f,
        "Singing", "Choir", "Child singing", "Humming", "Rapping", "Chant", "Yodeling", "A capella", "Vocal music",
    ),
    GUITAR(
        SoundTag.MUSIC, 0.2f,
        "Guitar", "Electric guitar", "Bass guitar", "Acoustic guitar", "Steel guitar, slide guitar",
        "Tapping (guitar technique)", "Strum", "Plucked string instrument", "Banjo", "Mandolin", "Ukulele", "Sitar",
        "Zither",
    ),
    KEYS(
        SoundTag.MUSIC, 0.2f,
        "Keyboard (musical)", "Piano", "Electric piano", "Organ", "Electronic organ", "Hammond organ", "Synthesizer",
        "Harpsichord",
    ),
    DRUMS(
        SoundTag.MUSIC, 0.2f,
        "Percussion", "Drum kit", "Drum machine", "Drum", "Snare drum", "Bass drum", "Cymbal", "Hi-hat",
    ),
    STRINGS(
        SoundTag.MUSIC,
        0.2f,
        "Bowed string instrument",
        "String section",
        "Violin, fiddle",
        "Cello",
        "Double bass",
    ),
    WINDS(
        SoundTag.MUSIC, 0.2f,
        "Wind instrument, woodwind instrument", "Flute", "Saxophone", "Clarinet", "Brass instrument", "French horn",
        "Trumpet", "Trombone", "Harmonica", "Accordion", "Bagpipes",
    ),

    /** Not a tag: only for the overdub, where a whistled tune is played, not sung. */
    WHISTLING(null, 0.2f, "Whistling"),
    MUSIC(SoundTag.MUSIC, 0.3f, "Music", "Musical instrument"),
    NOISE(
        SoundTag.NOISE, 0.1f,
        "Rustle", "Rub", "Scratch", "Wind noise (microphone)", "Static", "White noise", "Pink noise", "Hum",
        "Thump, thud", "Tap", "Clicking",
    ),
    SILENCE(SoundTag.SILENCE, 0.3f, "Silence"),
}

private val VOICES = listOf(Family.SPEECH, Family.SINGING)
private val INSTRUMENTS = listOf(Family.GUITAR, Family.KEYS, Family.DRUMS, Family.STRINGS, Family.WINDS)

/** What an overdub's part is played on: an instrument, or a whistle. */
private val PLAYS = INSTRUMENTS + Family.WHISTLING

/** What YAMNet heard in a recording: each [Family]'s score, averaged over its slices. */
internal class Hearing(scores: List<FloatArray>, labels: List<String>) {
    private val of: Map<Family, Float> = Family.entries.associateWith { family ->
        val kinds = family.kinds.map(labels::indexOf).filter { it >= 0 }
        if (scores.isEmpty() || kinds.isEmpty()) 0f else scores.map { s -> kinds.maxOf { s[it] } }.average().toFloat()
    }

    operator fun get(family: Family): Float = of.getValue(family)

    /**
     * What the recording sounds like most: a voice first, then an instrument, each the family furthest over its bar;
     * then music; then a voice or an instrument near its bar ([NEAR_BAR]); then noise or silence. When nothing is
     * clear, the best guess: the tagged family nearest its bar (Serj: "if Yamnet is not sure make it use its best
     * guess"). Null only when nothing was heard. Its [Family.tag] is the recording's tag.
     */
    fun family(): Family? = over(VOICES) ?: over(INSTRUMENTS)
        ?: Family.MUSIC.takeIf { this[it] >= it.bar }
        ?: over(VOICES + INSTRUMENTS, NEAR_BAR)
        ?: listOf(Family.NOISE, Family.SILENCE).firstOrNull { this[it] >= it.bar }
        ?: Family.entries.filter { it.tag != null && this[it] > 0f }.maxByOrNull { this[it] / it.bar }

    /**
     * How played the overdub's part is, 0 sung to 1 played: 0 when a voice is over its bar, as for a tag, and no
     * instrument or whistle is there; 1 the other way round. When not clear (a song's copy left in it, say), in
     * between: voice against instrument, each by how near its bar, [sungByPitch] as much ([PITCH_SAY]), so one
     * wrong guess costs part of the step, not all of it (Serj's pick: "Blend by what YAMNet heard").
     */
    fun played(sungByPitch: () -> Boolean): Float = when {
        over(VOICES) != null && PLAYS.maxOf { this[it] } < ABSENT -> 0f
        over(PLAYS) != null && VOICES.maxOf { this[it] } < ABSENT -> 1f
        else -> {
            val voice = VOICES.maxOf { this[it] / it.bar }
            val plays = PLAYS.maxOf { this[it] / it.bar }
            val heard = if (voice + plays > 0f) plays / (voice + plays) else 0.5f
            heard * (1 - PITCH_SAY) + if (sungByPitch()) 0f else PITCH_SAY
        }
    }

    /**
     * Nothing sung or played in an overdub's part: no voice, instrument, whistle or music over its bar, or over
     * [share] of it.
     */
    fun heardNothing(share: Float = OVER_BAR): Boolean =
        over(VOICES, share) == null &&
            over(PLAYS, share) == null &&
            this[Family.MUSIC] < Family.MUSIC.bar * share

    private fun over(families: List<Family>, share: Float = OVER_BAR): Family? =
        families.maxBy { this[it] / it.bar }.takeIf { this[it] >= it.bar * share }
}

/** [sound], mono at [rate] a second, at [YAMNET_RATE]: each new sample the average of the ones it stands for. */
internal fun atYamnetRate(sound: FloatArray, rate: Int): FloatArray {
    if (rate == YAMNET_RATE) return sound
    val step = rate.toDouble() / YAMNET_RATE
    return FloatArray((sound.size / step).toInt()) { i ->
        val from = (i * step).toInt()
        val to = ((i + 1) * step).toInt().coerceIn(from + 1, sound.size)
        var sum = 0f
        for (j in from until to) sum += sound[j]
        sum / (to - from)
    }
}

/** [sound], at [YAMNET_RATE], cut into YAMNet's slices; a short end is filled out with silence or left off. */
internal fun yamnetSlices(sound: FloatArray): List<FloatArray> = (sound.indices step YAMNET_SLICE)
    .filter { it == 0 || sound.size - it >= YAMNET_SLICE * SHORTEST_SLICE }
    .map { from -> FloatArray(YAMNET_SLICE) { sound.getOrElse(from + it) { 0f } } }
