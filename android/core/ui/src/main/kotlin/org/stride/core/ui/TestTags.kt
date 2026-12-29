package org.stride.core.ui

/**
 * The test tags Maestro (`android/maestro`), the benchmarks (`android/benchmarks`) and the app's journey tests select
 * by. They are resource ids on a device: the shell and onboarding set `testTagsAsResourceId`, and so must every dialog
 * and bottom sheet, which are windows of their own. What each one marks, and what a rebuilt screen must keep:
 * docs/design/revamp/TESTTAGS.md.
 */
object TestTags {
    // The shell.
    const val NAV_TODAY = "nav.today"
    const val NAV_PLAN = "nav.plan"
    const val NAV_PROGRESS = "nav.progress"
    const val NAV_YOU = "nav.you"
    const val DEMO_BANNER = "demo.banner"

    /** The dialog that refuses to delete the runner's own data in a demo, and its way out of the demo. */
    const val DEMO_LOCKED = "demo.locked"
    const val DEMO_LOCKED_EXIT = "demo.locked.exit"

    // Onboarding: one tag per step on its content, then its controls.
    const val ONBOARDING_WELCOME = "onboarding.step.welcome"
    const val ONBOARDING_SOURCE = "onboarding.step.source"
    const val ONBOARDING_PROFILE = "onboarding.step.profile"
    const val ONBOARDING_HEALTH = "onboarding.step.parq"
    const val ONBOARDING_DISCLAIMER = "onboarding.step.disclaimer"
    const val ONBOARDING_GOAL = "onboarding.step.goal"
    const val ONBOARDING_FINISH = "onboarding.step.finish"
    const val ONBOARDING_NEXT = "onboarding.next"
    const val ONBOARDING_ACCEPT = "onboarding.accept"
    const val ONBOARDING_DEMO = "onboarding.demo"
    const val ONBOARDING_BACK = "onboarding.back"
    const val ONBOARDING_CONNECT = "onboarding.connect"
    const val ONBOARDING_IMPORT = "onboarding.import"
    const val ONBOARDING_PLAN = "onboarding.plan"
    const val ONBOARDING_TODAY = "onboarding.today"
    const val PROFILE_NAME = "profile.name"
    const val PROFILE_BIRTH_YEAR = "profile.birthYear"
    const val PROFILE_RACE_DATE = "profile.raceDate"
    const val PROFILE_SAVE = "profile.save"

    // Today.
    const val TODAY_READY = "today.ready"
    const val TODAY_SESSION = "today.session"
    const val TODAY_CHECK_IN = "today.checkin"

    // The check-in sheet (Today, Plan, `stride://today/checkin`).
    const val CHECK_IN_SHEET = "checkin.sheet"
    const val CHECK_IN_SUBMIT = "checkin.submit"
    const val CHECK_IN_STOP = "checkin.stop"
    const val CHECK_IN_CLOSE = "checkin.close"
    const val CHECK_IN_SIGN = "checkin.sign"
    const val CHECK_IN_SIGN_YES = "checkin.sign.yes"
    const val CHECK_IN_SIGN_NO = "checkin.sign.no"

    // The card for a check-in that still holds.
    const val CHECK_IN_HOLD = "checkin.hold"
    const val CHECK_IN_CLEARED = "checkin.hold.cleared"
    const val CHECK_IN_TAKE_BACK = "checkin.hold.takeback"
    const val CHECK_IN_DELETE = "checkin.hold.delete"
    const val CHECK_IN_CONFIRM = "checkin.hold.confirm"
    const val CHECK_IN_AGAIN = "checkin.hold.again"
    const val CHECK_IN_UNSAVED = "checkin.unsaved"
    const val CHECK_IN_SAVE = "checkin.unsaved.save"

    /** Deletes every saved answer that can be deleted, in force or not. */
    const val CHECK_IN_DELETE_ALL = "checkin.delete.all"

    /** The kept pain answer's card, on Today and on the plan. */
    const val PAIN_HOLD = "checkin.pain.hold"
    const val PAIN_APPLY = "checkin.pain.hold.apply"
    const val PAIN_AGAIN = "checkin.pain.hold.again"
    const val PAIN_DELETE = "checkin.pain.hold.delete"

    // Plan.
    const val PLAN_SCREEN = "plan.screen"
    const val PLAN_MESSAGE = "plan.message"
    const val PLAN_CREATE = "plan.create"
    const val PLAN_CHANGES = "plan.changes"
    const val PLAN_REPLAN = "plan.replan"
    const val PLAN_UNDO = "plan.undo"
    const val PLAN_CHECK_IN = "plan.checkin"
    const val PLAN_MARK_DONE = "plan.mark.done"
    const val PLAN_DELETE = "plan.delete"
    const val PLAN_DELETE_CONFIRM = "plan.delete.confirm"

    // Progress and a run.
    const val PROGRESS_OVERVIEW = "progress.overview"
    const val RUNS_LIST = "progress.runs"
    const val RUN_ROW = "progress.runs.row"
    const val RECORDS_LIST = "progress.records"
    const val RUN_DETAIL = "run.detail"
    const val RUN_LOAD = "run.load"
    const val RUN_SPLITS = "run.splits"

    // You.
    const val YOU_SCREEN = "you.screen"
    const val YOU_PROFILE = "you.profile"
    const val YOU_GOAL = "you.goal"
    const val YOU_ATTENTION = "you.attention"
    const val YOU_CONNECTIONS = "you.connections"
    const val YOU_APPEARANCE = "you.appearance"
    const val YOU_NOTIFICATIONS = "you.notifications"
    const val YOU_COACH = "you.coach"
    const val YOU_STRENGTH = "you.strength"
    const val YOU_SHOES = "you.shoes"
    const val YOU_DATA = "you.data"
    const val YOU_METHODS = "you.methods"
    const val YOU_ABOUT = "you.about"
    const val YOU_DELETE = "you.delete"
    const val YOU_DELETE_CONFIRM = "you.delete.confirm"
    const val YOU_DELETE_CANCEL = "you.delete.cancel"

    /** One source on onboarding's second step: `onboarding.source.demo`. */
    fun onboardingSource(name: String): String = "onboarding.source.${name.lowercase()}"

    /** One race distance of the goal form: `profile.race.half`. */
    fun profileRace(name: String): String = "profile.race.${name.lowercase()}"

    /** One check-in answer: `checkin.option.cardiac`. */
    fun checkInOption(name: String): String = "checkin.option.${name.lowercase()}"

    /** One week of the plan: `plan.week.3`. */
    fun planWeek(number: Int): String = "plan.week.$number"

    /** The actions button of a session on [date]: `plan.session.2026-12-24.actions`. */
    fun sessionActions(date: String): String = "plan.session.$date.actions"

    /** The status of a session on [date]: `plan.session.2026-12-24.completed`. */
    fun sessionStatus(date: String, status: String): String = "plan.session.$date.${status.lowercase()}"
}
