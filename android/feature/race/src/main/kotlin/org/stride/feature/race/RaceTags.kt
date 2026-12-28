package org.stride.feature.race

/** Test tags Maestro and the tests select by (docs/design/revamp/BUILD.md); never rename one that a flow uses. */
object RaceTags {
    const val HERO = "race.hero"
    const val PREDICTION = "race.prediction"
    const val CHECKLIST = "race.checklist"
    const val OPEN_PACING = "race.open.pacing"
    const val OPEN_FUEL = "race.open.fuel"
    const val OPEN_DAY = "race.open.day"
    const val CREATE_PLAN = "race.createPlan"
    const val RECOVERY = "race.recovery"
    const val RECOVERY_OFF = "race.recovery.off"
    const val RECOVERY_ON = "race.recovery.on"

    /** The health stop that replaces every target. */
    const val STOP = "race.stop"

    /** Race day falls on a day a check-in holds: no targets. */
    const val HOLD_STOP = "race.hold.stop"

    /** A fever hold that ends before race day. */
    const val HOLD_NOTICE = "race.hold.notice"
    const val NEXT_GOAL = "race.nextGoal"

    const val PACING_TARGET = "pacing.target"
    const val PACING_USE_GOAL = "pacing.target.goal"
    const val PACING_IMPORT = "pacing.course.import"
    const val PACING_REMOVE = "pacing.course.remove"
    const val PACING_WEATHER = "pacing.weather"
    const val PACING_SAVE = "pacing.save"
    const val PACING_SHARE_TEXT = "pacing.share.text"
    const val PACING_SHARE_IMAGE = "pacing.share.image"
    const val PACING_ALL_SPLITS = "pacing.splits.all"
    const val PACING_BAND = "pacing.band"

    const val DAY_WEEK = "raceday.week"
    const val DAY_LIVE = "raceday.live"
    const val DAY_ADD = "raceday.add"
    const val DAY_EDIT = "raceday.edit"
    const val DAY_START_TIME = "raceday.startTime"
    const val DAY_SHOES = "raceday.shoes"
    const val DAY_START = "raceday.start"
    const val DAY_CORRECT = "raceday.start.correct"
    const val DAY_FINISH = "raceday.finish"
    const val DAY_SCREEN_ON = "raceday.screenOn"
    const val DAY_SIGNS = "raceday.signs"
    const val DAY_SIGN_LIST = "raceday.signs.list"

    const val FUEL_HERO = "fuel.hero"
    const val FUEL_LOG = "fuel.log"
    const val FUEL_ADD_PRODUCT = "fuel.product.add"
    const val FUEL_SAVE_AMOUNT = "fuel.log.save"

    /** One line of "what still needs doing": `race.todo.pacing_plan`. */
    fun todo(id: String) = "race.todo.$id"

    /** One answer to "how did it go?": `race.outcome.finished`. */
    fun outcome(id: String) = "race.outcome.$id"

    /** One race checklist item: `raceday.item.bib`. */
    fun item(id: String) = "raceday.item.$id"

    /** One stomach answer: `fuel.comfort.good`. */
    fun comfort(id: String) = "fuel.comfort.$id"
}
