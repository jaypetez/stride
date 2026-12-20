package org.stride.core.shared.plan

import kotlin.math.roundToLong
import kotlinx.datetime.LocalDate
import org.stride.core.science.model.RepeatStep
import org.stride.core.science.model.SimpleStep
import org.stride.core.science.model.StepIntensity
import org.stride.core.science.model.StepKind
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType

/**
 * Garmin FIT workout files for planned sessions (PLAN-069), the Kotlin port of packages/core/src/coach/fit-workout.ts
 * (PLAN-068). A pure encoder: the same session always gives the same bytes, and `fit-workout.json` pins them, so the
 * Android app, the CLI/API and iOS hand a watch the same file.
 *
 * Three message types, each defined once: `file_id` (workout, manufacturer development, product 0, `time_created` =
 * the session day at 00:00 UTC), `workout` (running, a name of at most 15 ASCII characters, `num_valid_steps`) and one
 * `workout_step` per leaf step, with a `repeat_until_steps_cmplt` step after each repeat block. Distances are cm,
 * times ms, pace bands custom speed targets in mm/s (`1e6 / secPerKm`); nothing is recomputed.
 */
object FitWorkout {
    /** FIT SDK profile written in the header (21.223, as `com.garmin:fit`). */
    const val PROFILE_VERSION = 21223

    /** FIT protocol 2.0. */
    const val PROTOCOL_VERSION = 0x20

    /** `manufacturer`: development. */
    const val MANUFACTURER_DEVELOPMENT = 255

    /** Longest workout name (ASCII bytes) before the terminating NUL. */
    const val MAX_NAME_LENGTH = 15

    /** Seconds between the Unix epoch and the FIT epoch (1989-12-31T00:00:00Z). */
    const val EPOCH_OFFSET_SEC = 631_065_600L

    /** The MIME type a share sheet hands over. */
    const val MIME_TYPE = "application/vnd.ant.fit"

    /** `wkt_step_duration` values written. */
    enum class Duration(val code: Int) { TIME(0), DISTANCE(1), OPEN(5), REPEAT_UNTIL_STEPS_CMPLT(6) }

    /** `wkt_step_target` values written. */
    enum class Target(val code: Int) { SPEED(0), OPEN(2) }

    /** `intensity` values written. */
    enum class Intensity(val code: Int) { ACTIVE(0), REST(1), WARMUP(2), COOLDOWN(3), RECOVERY(4) }

    /**
     * One `workout_step` in file units: [durationValue] ms for time, cm for distance, the first step's index for a
     * repeat, else null; [targetValue] the repeat count for a repeat, else 0; speeds mm/s (null without a band).
     */
    data class Step(
        val messageIndex: Int,
        val durationType: Duration,
        val durationValue: Long?,
        val targetType: Target,
        val targetValue: Long,
        val customTargetSpeedLow: Long?,
        val customTargetSpeedHigh: Long?,
        val intensity: Intensity?
    )

    /** The messages of one file, before encoding (the golden's `messages`). */
    data class Messages(
        val manufacturer: Int,
        val product: Int,
        /** FIT timestamp: seconds since the FIT epoch. */
        val timeCreated: Long,
        val name: String,
        val steps: List<Step>
    )

    /** True when the session becomes a workout file: it has steps, or it is the race. */
    fun hasWorkout(session: WorkoutSuggestion): Boolean = when (session.type) {
        WorkoutType.REST, WorkoutType.CROSS_TRAINING -> false
        WorkoutType.RACE -> true
        else -> !session.steps.isNullOrEmpty()
    }

    /**
     * The workout's name: the title in ASCII (× as x, en and em dashes as -, every other character outside 0x20-0x7E
     * dropped, runs of spaces collapsed, trimmed), at most 15 characters; the session type when nothing is left.
     */
    fun name(session: WorkoutSuggestion): String {
        val ascii = session.title
            .replace('×', 'x')
            .replace('–', '-')
            .replace('—', '-')
            .filter { it in ' '..'~' }
            .replace(SPACES, " ")
            .trim()
        val name = ascii.take(MAX_NAME_LENGTH).trim()
        return name.ifEmpty { session.type.wire() }
    }

    /** `YYYY-MM-DD-<slug>.fit`; [index] > 0 tells a second session that day apart (`-2`). */
    fun fileName(session: WorkoutSuggestion, date: String, index: Int = 0): String {
        val words = session.title.lowercase().replace('×', 'x').split(NON_SLUG).filter { it.isNotEmpty() }
        var slug = ""
        for (w in words) {
            val next = if (slug.isEmpty()) w else "$slug-$w"
            if (next.length > SLUG_MAX) break
            slug = next
        }
        if (slug.isEmpty()) slug = words.firstOrNull()?.take(SLUG_MAX)?.ifEmpty { null } ?: session.type.wire()
        return "${date.take(DATE_KEY)}-$slug${if (index > 0) "-${index + 1}" else ""}.fit"
    }

    /** The session's messages, or null when it has no workout ([hasWorkout]). [date] defaults to the session's. */
    fun messages(session: WorkoutSuggestion, date: String? = null): Messages? {
        if (!hasWorkout(session)) return null
        val raw = date ?: session.date ?: throw IllegalArgumentException("FitWorkout: the session has no date")
        val day = LocalDate.parse(raw.take(DATE_KEY))
        val unixSec = day.toEpochDays().toLong() * SECONDS_PER_DAY
        val steps = mutableListOf<Step>()
        if (session.type == WorkoutType.RACE) {
            val speed = session.targetPaceSecPerKm?.takeIf { it > 0 }?.let(::speedMmPerSec)
            steps += Step(
                messageIndex = 0,
                durationType = Duration.OPEN,
                durationValue = null,
                targetType = if (speed != null) Target.SPEED else Target.OPEN,
                targetValue = 0,
                customTargetSpeedLow = speed,
                customTargetSpeedHigh = speed,
                intensity = Intensity.ACTIVE
            )
        } else {
            for (step in session.steps.orEmpty()) {
                when (step) {
                    is SimpleStep -> steps += leaf(step, steps.size)

                    is RepeatStep -> {
                        val first = steps.size
                        step.steps.forEach { steps += leaf(it, steps.size) }
                        steps += Step(
                            messageIndex = steps.size,
                            durationType = Duration.REPEAT_UNTIL_STEPS_CMPLT,
                            durationValue = first.toLong(),
                            targetType = Target.OPEN,
                            targetValue = step.repeat.toLong(),
                            customTargetSpeedLow = null,
                            customTargetSpeedHigh = null,
                            intensity = null
                        )
                    }
                }
            }
        }
        return Messages(
            manufacturer = MANUFACTURER_DEVELOPMENT,
            product = 0,
            timeCreated = unixSec - EPOCH_OFFSET_SEC,
            name = name(session),
            steps = steps
        )
    }

    /** The session as FIT bytes, or null when it has no workout. */
    fun encode(session: WorkoutSuggestion, date: String? = null): ByteArray? = messages(session, date)?.let(::encode)

    /** Encode [messages] as a FIT file: header, definitions and data, the file CRC. */
    fun encode(messages: Messages): ByteArray {
        val body = Writer()
        body.definition(0, FILE_ID_GLOBAL, FILE_ID_FIELDS)
        body.u8(0)
        body.u8(FILE_TYPE_WORKOUT)
        body.u16(messages.manufacturer.toLong())
        body.u16(messages.product.toLong())
        body.u32(messages.timeCreated)

        body.definition(1, WORKOUT_GLOBAL, WORKOUT_FIELDS)
        body.u8(1)
        body.u8(SPORT_RUNNING)
        body.u16(messages.steps.size.toLong())
        body.str(messages.name, MAX_NAME_LENGTH + 1)

        body.definition(2, WORKOUT_STEP_GLOBAL, WORKOUT_STEP_FIELDS)
        for (s in messages.steps) {
            body.u8(2)
            body.u16(s.messageIndex.toLong())
            body.u8(s.durationType.code)
            body.u32(s.durationValue ?: UINT32_INVALID)
            body.u8(s.targetType.code)
            body.u32(s.targetValue)
            body.u32(s.customTargetSpeedLow ?: UINT32_INVALID)
            body.u32(s.customTargetSpeedHigh ?: UINT32_INVALID)
            body.u8(s.intensity?.code ?: ENUM_INVALID)
        }

        val data = body.bytes()
        val out = Writer()
        out.u8(HEADER_SIZE)
        out.u8(PROTOCOL_VERSION)
        out.u16(PROFILE_VERSION.toLong())
        out.u32(data.size.toLong())
        ".FIT".forEach { out.u8(it.code) }
        val header = out.bytes()
        out.u16(crc(header).toLong())
        val withData = out.bytes() + data
        return withData + Writer().apply { u16(crc(withData).toLong()) }.bytes()
    }

    /** The FIT CRC-16 of [bytes]. */
    fun crc(bytes: ByteArray): Int {
        var crc = 0
        for (byte in bytes) {
            val b = byte.toInt() and BYTE
            var tmp = CRC_TABLE[crc and NIBBLE]
            crc = (crc shr 4) and 0x0fff
            crc = crc xor tmp xor CRC_TABLE[b and NIBBLE]
            tmp = CRC_TABLE[crc and NIBBLE]
            crc = (crc shr 4) and 0x0fff
            crc = crc xor tmp xor CRC_TABLE[(b shr 4) and NIBBLE]
        }
        return crc
    }

    /** The copy-to-watch steps (USB fallback), as the CLI prints them. */
    val INSTRUCTIONS = listOf(
        "Copy the .fit files to your Garmin watch:",
        "  1. Connect the watch over USB.",
        "  2. Copy the files into GARMIN/NewFiles (newer watches open as an MTP device: use",
        "     Android File Transfer or OpenMTP on a Mac, Explorer on Windows).",
        "  3. Unplug the watch: the workouts appear under Training > Workouts."
    )

    private fun leaf(step: SimpleStep, index: Int): Step {
        val byDistance = step.distanceM != null
        val band = step.paceRange
        return Step(
            messageIndex = index,
            durationType = if (byDistance) Duration.DISTANCE else Duration.TIME,
            durationValue = if (byDistance) {
                jsRound((step.distanceM ?: 0.0) * CM_PER_M)
            } else {
                jsRound((step.durationSec ?: 0.0) * MS_PER_S)
            },
            targetType = if (band != null) Target.SPEED else Target.OPEN,
            targetValue = 0,
            customTargetSpeedLow = band?.let { speedMmPerSec(it.slowSecPerKm) },
            customTargetSpeedHigh = band?.let { speedMmPerSec(it.fastSecPerKm) },
            intensity = intensityOf(step)
        )
    }

    private fun intensityOf(step: SimpleStep): Intensity = if (step.intensity == StepIntensity.REST) {
        Intensity.REST
    } else {
        when (step.kind) {
            StepKind.WARMUP -> Intensity.WARMUP
            StepKind.COOLDOWN -> Intensity.COOLDOWN
            StepKind.RECOVERY -> Intensity.RECOVERY
            StepKind.WORK, StepKind.STEADY -> Intensity.ACTIVE
        }
    }

    private fun speedMmPerSec(secPerKm: Double): Long = jsRound(MM_PER_KM / secPerKm)

    /** `Math.round` as JavaScript does it (halves up), so the bytes match the TypeScript encoder. */
    private fun jsRound(x: Double): Long = kotlin.math.floor(x + 0.5).toLong()

    private fun WorkoutType.wire(): String = name.lowercase()

    private class Writer {
        private val out = ArrayList<Byte>()

        fun u8(v: Int) {
            out += (v and BYTE).toByte()
        }

        fun u16(v: Long) {
            u8((v and 0xff).toInt())
            u8(((v shr 8) and 0xff).toInt())
        }

        fun u32(v: Long) {
            u16(v and 0xffff)
            u16((v shr 16) and 0xffff)
        }

        fun str(s: String, size: Int) {
            for (i in 0 until size) u8(if (i < s.length) s[i].code else 0)
        }

        fun definition(local: Int, global: Int, fields: List<Triple<Int, Int, Int>>) {
            u8(DEFINITION_HEADER or local)
            u8(0)
            u8(0)
            u16(global.toLong())
            u8(fields.size)
            for ((num, code, size) in fields) {
                u8(num)
                u8(size)
                u8(code)
            }
        }

        fun bytes(): ByteArray = out.toByteArray()
    }

    private val SPACES = Regex(" +")
    private val NON_SLUG = Regex("[^a-z0-9]+")
    private const val SLUG_MAX = 40
    private const val DATE_KEY = 10
    private const val SECONDS_PER_DAY = 86_400L
    private const val CM_PER_M = 100.0
    private const val MS_PER_S = 1000.0
    private const val MM_PER_KM = 1_000_000.0
    private const val HEADER_SIZE = 14
    private const val FILE_TYPE_WORKOUT = 5
    private const val SPORT_RUNNING = 1
    private const val DEFINITION_HEADER = 0x40
    private const val UINT32_INVALID = 0xffffffffL
    private const val ENUM_INVALID = 0xff
    private const val BYTE = 0xff
    private const val NIBBLE = 0xf
    private const val FILE_ID_GLOBAL = 0
    private const val WORKOUT_GLOBAL = 26
    private const val WORKOUT_STEP_GLOBAL = 27

    // (field number, base type, size)
    private const val ENUM = 0x00
    private const val UINT16 = 0x84
    private const val UINT32 = 0x86
    private const val STRING = 0x07
    private val FILE_ID_FIELDS = listOf(Triple(0, ENUM, 1), Triple(1, UINT16, 2), Triple(2, UINT16, 2), Triple(4, UINT32, 4))
    private val WORKOUT_FIELDS = listOf(Triple(4, ENUM, 1), Triple(6, UINT16, 2), Triple(8, STRING, MAX_NAME_LENGTH + 1))
    private val WORKOUT_STEP_FIELDS = listOf(
        Triple(254, UINT16, 2),
        Triple(1, ENUM, 1),
        Triple(2, UINT32, 4),
        Triple(3, ENUM, 1),
        Triple(4, UINT32, 4),
        Triple(5, UINT32, 4),
        Triple(6, UINT32, 4),
        Triple(7, ENUM, 1)
    )
    private val CRC_TABLE = intArrayOf(
        0x0000, 0xcc01, 0xd801, 0x1400, 0xf001, 0x3c00, 0x2800, 0xe401,
        0xa001, 0x6c00, 0x7800, 0xb401, 0x5000, 0x9c01, 0x8801, 0x4400
    )
}
