package org.stride.core.shared.coach

import org.stride.core.model.CheckInSymptom
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.coach.RedFlagInput
import org.stride.core.science.coach.classifyIllness
import org.stride.core.science.coach.describesInjury
import org.stride.core.science.coach.detectRedFlags
import org.stride.core.science.coach.shouldHalt

/**
 * What the safety screen found in the runner's own words. Anything but [CLEAR] is answered on the phone with fixed text
 * and sent to nobody.
 */
enum class ChatScreening {
    CLEAR,

    /** A cardiac or other STOP red flag: training advice stops. */
    HALT,

    /** An illness the check-in knows (cold, fever, stomach). */
    ILLNESS,

    /** Pain, injury or soreness: general advice only, never a diagnosis. */
    PAIN
}

/**
 * [symptom] is the check-in it stands for (null for [ChatScreening.CLEAR] and [ChatScreening.PAIN]); [messages] are the
 * safety layer's own sentences.
 */
data class ChatScreen(val result: ChatScreening, val symptom: CheckInSymptom? = null, val messages: List<String> = emptyList())

/** Screens the runner's [text] with the existing safety layer (Safety.kt). Runs before anything is sent. */
fun screenChatText(text: String): ChatScreen {
    val flags = detectRedFlags(RedFlagInput(text = text))
    val messages = flags.map { it.message }
    if (shouldHalt(flags)) return ChatScreen(ChatScreening.HALT, CheckInSymptom.CARDIAC, messages)
    return when (classifyIllness(text)) {
        IllnessKind.CARDIAC -> ChatScreen(ChatScreening.HALT, CheckInSymptom.CARDIAC, messages)

        IllnessKind.SYSTEMIC -> ChatScreen(ChatScreening.ILLNESS, CheckInSymptom.SYSTEMIC, messages)

        IllnessKind.ABOVE_NECK -> ChatScreen(ChatScreening.ILLNESS, CheckInSymptom.ABOVE_NECK, messages)

        // "I twisted my ankle" names no pain, and is no question to send either.
        IllnessKind.NONE -> if (flags.isEmpty() && !describesInjury(text)) {
            ChatScreen(ChatScreening.CLEAR)
        } else {
            ChatScreen(ChatScreening.PAIN, null, messages)
        }
    }
}
