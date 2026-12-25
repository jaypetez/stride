package org.stride.core.model

/** The "neck check" answers of the illness check-in (PLAN-064). */
enum class CheckInSymptom {
    /** No symptoms. */
    NONE,

    /** Head cold above the neck, no fever. */
    ABOVE_NECK,

    /** Fever, chest, body aches or stomach symptoms (below the neck). */
    SYSTEMIC,

    /** Chest pain, dizziness, fainting or palpitations: a red flag, coaching halts. */
    CARDIAC
}

/** One day the check-in changed: the session before and after, and why. */
data class CheckInChange(val date: String, val before: String, val after: String, val reason: String)

/**
 * What an illness check-in did to today's plan (PLAN-064). Read-only: the plan is never changed by it. When [halted] the
 * safety layer stopped coaching: [reasons] hold the STOP message and the clinician referral, and there is no plan.
 */
data class CheckInOutcome(
    val symptom: CheckInSymptom,
    val halted: Boolean,
    /** Why, most important first (plain sentences from core:science). */
    val reasons: List<String>,
    /** The per-day changes from today on. */
    val changes: List<CheckInChange>,
    /** Today's session titles after the rules; empty when halted or on a rest day. */
    val today: List<String>
)
