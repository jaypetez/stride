# Demo scenarios in the debug build

The debug app can fill itself with a made-up marathon runner's data: about 18 months of runs, cross training, races and wellness, and a saved plan with completed, partial, missed and upcoming sessions and one past adaptation. The plan comes from the real plan builder and every number from the normal recompute pipeline.

## Switch it on

- In the app: **You → Demo and debug**, pick a scenario. **Exit to my own data** (or *Exit demo* in the banner) goes back.
- By link: `adb shell am start -a android.intent.action.VIEW -d stride://debug/demo/loaded org.stride.app.debug`. In Maestro: `- openLink: "stride://debug/demo/loaded"`. It works on a fresh install, without onboarding. `stride://debug/demo/exit` leaves.

| Scenario | What it shows |
|---|---|
| `loaded` | Week 12 of 18, marathon in six weeks |
| `race-week` | Marathon in three days |
| `race-day` | Marathon today |
| `low-readiness` | Three bad nights, high resting heart rate |
| `ill` | Checked in with a fever |
| `just-ran` | Today's session is done |
| `new-user` | Three weeks of data, no plan |
| `plan-finished` | Marathon five days ago |

Data is the same for the same day and scenario, and is made again when the day changes. A scenario stays on across restarts. In a Maestro flow, wait for `plan.week.12` on the Plan tab: the plan is saved last. For `new-user`, which has no plan, wait for the data you need.

## What is kept apart

A scenario uses the demo database, a plan in memory and its own preferences file. The real database, plan, keys and preferences are not written by switching; `ScenarioIsolationTest` compares the files byte by byte. While any demo is on ("Try demo" too), "Delete all data", disconnecting Garmin and removing the coach key do nothing but say so and offer to exit: `DemoLock` refuses them in `DataEraser` and `SecretStore`, not only on screen. Before offering a new way to delete the runner's own data or keys, call `SecretStore.mayDelete()`; the shell shows the message. Saving a new key is not refused, and is kept after the demo.

Everything is in `android/feature/debug`, which only debug builds include. `checkReleaseModules` (part of `check`) fails if the release classpath contains it. The ordinary "Try demo" season (`DemoDataGenerator`) is separate and unchanged; iOS and the goldens share it.

## Add demo rows for your feature

If your lane adds a table, implement `DemoRows` (core:data, `org.stride.core.data.demo`) so it is not empty in demo mode. It runs after the activities, wellness and metrics are stored, for every scenario and for "Try demo".

```kotlin
class FuelLogDemoRows @Inject constructor() : DemoRows {
    override suspend fun load(target: DemoTarget) {
        // null is "Try demo"; the ids are in the table above.
        if (target.scenario == "new-user") return
        val runs = target.db.activityDao().allChronological().filter { it.distanceM > 20_000 }
        target.db.fuelDao().upsert(runs.map { FuelEntity(activityId = it.id, carbsG = 55) })
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class FuelDemoModule {
    @Binds @IntoSet
    abstract fun fuelRows(impl: FuelLogDemoRows): DemoRows
}
```

- Write only to `target.db`. It is empty of your rows each time, and is deleted on exit. A feature that keeps something for the demo outside the database, in a place of the demo's own, empties that here (`ChatDemoReset`: the demo's conversation and check-in), so nothing carries over to the next demo.
- Use `target.today`, not a clock, and seed any random numbers, so the same day gives the same rows.
- The plan is saved after your rows, so do not read it here.
- Invented names only.
- Add new tables to the demo by this hook only; do not change `DemoDataGenerator`.
