package org.stride.core.ui.feel

import androidx.annotation.StringRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.stride.core.designsystem.component.LeanShape
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.designsystem.theme.StrideTone
import org.stride.core.designsystem.theme.StrideTone.Caution
import org.stride.core.designsystem.theme.StrideTone.Critical
import org.stride.core.designsystem.theme.StrideTone.Positive
import org.stride.core.designsystem.theme.markColor
import org.stride.core.designsystem.theme.rememberStrideHaptics
import org.stride.core.designsystem.theme.textColor
import org.stride.core.science.wellness.SelfReport
import org.stride.core.ui.R

/** The three questions, each answered 1 to 5. More energy is good; more soreness or stress is not. */
enum class FeelQuestion(val id: String, @StringRes val label: Int, val words: Int, internal val moreIsBetter: Boolean) {
    Energy("energy", R.string.feel_energy, R.array.feel_energy_words, true),
    Soreness("soreness", R.string.feel_soreness, R.array.feel_soreness_words, false),
    Stress("stress", R.string.feel_stress, R.array.feel_stress_words, false)
    ;

    /** How an answer reads, for its colour; the word beside it says the same. */
    internal fun tone(answer: Int): StrideTone = when (if (moreIsBetter) answer else FEEL_STEPS + 1 - answer) {
        1 -> Critical
        2 -> Caution
        else -> Positive
    }
}

/** The word for [answer] ("Very sore"). */
@Composable
fun FeelQuestion.word(answer: Int): String = stringArrayResource(words)[answer - 1]

/** Test tag of one answer: `feel.energy.4`. */
fun feelTag(question: FeelQuestion, answer: Int): String = "feel.${question.id}.$answer"

private const val FEEL_STEPS = 5

/**
 * The 10-second self-report: three rows of five leaning bars. It saves by itself, with a haptic: once when the third
 * question is answered, then on every change. [report] is today's stored answers, null before.
 */
@Composable
fun SelfReportForm(report: SelfReport?, onSave: (energy: Int, soreness: Int, stress: Int) -> Unit, modifier: Modifier = Modifier) {
    val haptics = rememberStrideHaptics()
    // 0 is "not answered yet".
    var energy by rememberSaveable(report) { mutableIntStateOf(report?.energy ?: 0) }
    var soreness by rememberSaveable(report) { mutableIntStateOf(report?.soreness ?: 0) }
    var stress by rememberSaveable(report) { mutableIntStateOf(report?.stress ?: 0) }

    fun answered() {
        if (energy > 0 && soreness > 0 && stress > 0) {
            haptics.confirm()
            onSave(energy, soreness, stress)
        } else {
            haptics.tick()
        }
    }
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        FeelScale(FeelQuestion.Energy, energy) {
            energy = it
            answered()
        }
        FeelScale(FeelQuestion.Soreness, soreness) {
            soreness = it
            answered()
        }
        FeelScale(FeelQuestion.Stress, stress) {
            stress = it
            answered()
        }
    }
}

/** One question: its label, the word for the answer, and five bars that fill up to it. One radio group for TalkBack. */
@Composable
private fun FeelScale(question: FeelQuestion, answer: Int, modifier: Modifier = Modifier, onAnswer: (Int) -> Unit) {
    val label = stringResource(question.label)
    val words = stringArrayResource(question.words)
    val tone = question.tone(answer)
    Column(modifier = modifier.fillMaxWidth()) {
        // The bars below say the same, one by one.
        Row(modifier = Modifier.clearAndSetSemantics {}, verticalAlignment = Alignment.CenterVertically) {
            Text(text = label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Text(
                text = if (answer > 0) words[answer - 1] else stringResource(R.string.feel_tap),
                style = MaterialTheme.typography.labelLarge,
                color = if (answer > 0) tone.textColor() else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth().selectableGroup().semantics { contentDescription = label },
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.Bottom
        ) {
            for (step in 1..FEEL_STEPS) {
                val spoken = stringResource(R.string.feel_answer, label, step, words[step - 1])
                FeelBar(
                    height = BAR_BASE + BAR_STEP * step,
                    color = if (step <= answer) tone.markColor() else MaterialTheme.colorScheme.surfaceContainerHighest,
                    modifier = Modifier
                        .weight(1f)
                        .height(TARGET)
                        .clip(MaterialTheme.shapes.extraSmall)
                        .selectable(selected = step == answer, role = Role.RadioButton) { onAnswer(step) }
                        .testTag(feelTag(question, step))
                        .semantics { contentDescription = spoken }
                )
            }
        }
    }
}

@Composable
private fun FeelBar(height: Dp, color: Color, modifier: Modifier = Modifier) {
    val fill by animateColorAsState(color, StrideTheme.motion.effects(), label = "feel")
    Box(modifier = modifier, contentAlignment = Alignment.BottomCenter) {
        Box(Modifier.fillMaxWidth().height(height).clip(LeanShape).background(fill))
    }
}

private val TARGET = 48.dp
private val BAR_BASE = 10.dp
private val BAR_STEP = 6.dp
