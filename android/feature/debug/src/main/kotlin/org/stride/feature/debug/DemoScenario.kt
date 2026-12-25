package org.stride.feature.debug

/**
 * The debug build's demo scenarios: one synthetic athlete at different points of a marathon build. [id] is stable: it is
 * in `stride://debug/demo/<id>`, in the test tag `debug.demo.<id>` and in `DemoTarget.scenario`.
 */
enum class DemoScenario(val id: String, val title: Int, val subtitle: Int) {
    /** Week 12 of 18, race in six weeks. */
    LOADED("loaded", R.string.debug_demo_loaded, R.string.debug_demo_loaded_about),
    RACE_WEEK("race-week", R.string.debug_demo_race_week, R.string.debug_demo_race_week_about),
    RACE_DAY("race-day", R.string.debug_demo_race_day, R.string.debug_demo_race_day_about),
    LOW_READINESS("low-readiness", R.string.debug_demo_low_readiness, R.string.debug_demo_low_readiness_about),
    ILL("ill", R.string.debug_demo_ill, R.string.debug_demo_ill_about),
    JUST_RAN("just-ran", R.string.debug_demo_just_ran, R.string.debug_demo_just_ran_about),
    NEW_USER("new-user", R.string.debug_demo_new_user, R.string.debug_demo_new_user_about),
    PLAN_FINISHED("plan-finished", R.string.debug_demo_plan_finished, R.string.debug_demo_plan_finished_about)
    ;

    companion object {
        fun of(id: String?): DemoScenario? = entries.firstOrNull { it.id == id }
    }
}
