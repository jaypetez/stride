package org.stride.core.database

import android.content.Context
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Migration harness (ANDF-004 / MVP-006). It proves the exported v1 schema creates
 * a valid database and that every migration reaches the next exported schema
 * (v2: RACE-010 race flag; v3: RACE-016 race results, overrides and the PR ledger; v4: PLAN-062 plan progress;
 * v5: MAP-010 GPS routes; v6: NAV-005 each run's stored intensity split; v8: RVP strength). Each future version adds a `migrate{N-1}To{N}` test here using `helper.runMigrationsAndValidate` and
 * raises [HIGHEST_TESTED_VERSION]. [everyVersionBumpShipsATestedMigration] fails
 * the build when `@Database(version = …)` is bumped without that (AUD-038).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MigrationTest {
    @get:Rule
    val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), StrideDatabase::class.java)

    @Test
    fun version1SchemaCreates() {
        helper.createDatabase("migration-test", 1).use { db ->
            db.execSQL(
                "INSERT INTO activity (id, name, sport, start_epoch_sec, local_date, time_zone, duration_sec, " +
                    "moving_time_sec, distance_m, " +
                    "elevation_gain_m, avg_hr, max_hr, avg_speed_mps, max_speed_mps, avg_cadence_spm, calories, source, has_streams) " +
                    "VALUES (1, 'Run', 'RUN', 0, '1970-01-01', NULL, 60, NULL, 100, NULL, NULL, NULL, NULL, NULL, NULL, NULL, 'GARMIN', 0)"
            )
            db.query("SELECT COUNT(*) FROM activity").use { c ->
                c.moveToFirst()
                assertEquals(1, c.getInt(0))
            }
            assertEquals(1, db.version)
        }
    }

    @Test
    fun migrate1To2() {
        helper.createDatabase(DB, 1).use { db ->
            db.execSQL(
                "INSERT INTO activity (id, name, sport, start_epoch_sec, local_date, time_zone, duration_sec, " +
                    "moving_time_sec, distance_m, " +
                    "elevation_gain_m, avg_hr, max_hr, avg_speed_mps, max_speed_mps, avg_cadence_spm, calories, source, has_streams) " +
                    "VALUES (7, 'Old run', 'RUN', 1793772300, '2026-11-04', NULL, 2885, 2798, 8012, 41, 151, 172, 2.7, 3.7, " +
                    "172, 529, 'GARMIN', 1)"
            )
        }
        // Validates the migrated schema against the exported 2.json.
        helper.runMigrationsAndValidate(DB, 2, true, StrideDatabase.MIGRATION_1_2).use { db ->
            db.query("SELECT name, distance_m, has_streams, is_race_flagged FROM activity WHERE id = 7").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals("Old run", c.getString(0))
                assertEquals(8012.0, c.getDouble(1))
                assertEquals(1, c.getInt(2))
                assertEquals(0, c.getInt(3), "pre-v2 rows are not races")
            }
            db.execSQL(
                "INSERT INTO activity (id, name, sport, start_epoch_sec, local_date, duration_sec, distance_m, source, has_streams, " +
                    "is_race_flagged) VALUES (8, 'Race', 'RUN', 0, '1970-01-01', 2600, 10000, 'GARMIN', 0, 1)"
            )
            db.query("SELECT is_race_flagged FROM activity WHERE id = 8").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(1, c.getInt(0))
            }
            assertEquals(2, db.version)
        }
    }

    @Test
    fun migrate2To3() {
        helper.createDatabase(DB_2_3, 2).use { db ->
            db.execSQL(
                "INSERT INTO activity (id, name, sport, start_epoch_sec, local_date, duration_sec, distance_m, source, has_streams, " +
                    "is_race_flagged) VALUES (9, 'City 10K', 'RUN', 1793772300, '2026-11-04', 2600, 10000, 'GARMIN', 0, 1)"
            )
        }
        // Validates the migrated schema (three new tables, their indices and foreign keys) against 3.json.
        helper.runMigrationsAndValidate(DB_2_3, 3, true, StrideDatabase.MIGRATION_2_3).use { db ->
            db.query("SELECT name, is_race_flagged FROM activity WHERE id = 9").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals("City 10K", c.getString(0))
                assertEquals(1, c.getInt(1), "existing activities survive the migration")
            }
            for (table in listOf("race_result", "race_override", "best_effort")) {
                db.query("SELECT COUNT(*) FROM $table").use { c ->
                    c.moveToFirst()
                    assertEquals(0, c.getInt(0), "$table starts empty")
                }
            }
            db.execSQL(
                "INSERT INTO race_result (activity_id, date, start_date, start_epoch_sec, name, sport, distance_m, moving_time_sec, " +
                    "elapsed_time_sec, vdot, score, is_race, reasons, detected_at) VALUES (9, '2026-11-04', '2026-11-04T08:05:00Z', " +
                    "1793772300, 'City 10K', 'RUN', 10000, 2600, 2610, 48.1, 0.95, 1, 'Marked as a race', '2026-11-05T00:00:00Z')"
            )
            db.execSQL("INSERT INTO race_override (activity_id, verdict, set_at) VALUES (9, 'rejected', '2026-11-05T00:00:00Z')")
            db.execSQL(
                "INSERT INTO best_effort (activity_id, distance, meters, time_sec, activity_name, date, start_date, start_offset_sec) " +
                    "VALUES (9, '5k', 5000, 1290.5, 'City 10K', '2026-11-04', '2026-11-04T08:05:00Z', 1300)"
            )
            db.query(
                "SELECT r.score, o.verdict, e.time_sec FROM race_result r JOIN race_override o USING (activity_id) " +
                    "JOIN best_effort e USING (activity_id)"
            ).use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(0.95, c.getDouble(0))
                assertEquals("rejected", c.getString(1))
                assertEquals(1290.5, c.getDouble(2))
            }
            assertEquals(3, db.version)
        }
    }

    @Test
    fun migrate3To4() {
        helper.createDatabase(DB_3_4, 3).use { db ->
            db.execSQL(
                "INSERT INTO activity (id, name, sport, start_epoch_sec, local_date, duration_sec, distance_m, source, has_streams, " +
                    "is_race_flagged) VALUES (11, 'Easy run', 'RUN', 1793772300, '2026-11-04', 2700, 8000, 'GARMIN', 0, 0)"
            )
            db.execSQL("INSERT INTO race_override (activity_id, verdict, set_at) VALUES (11, 'rejected', '2026-11-05T00:00:00Z')")
        }
        // Validates the migrated schema (plan progress and its overrides) against 4.json.
        helper.runMigrationsAndValidate(DB_3_4, 4, true, StrideDatabase.MIGRATION_3_4).use { db ->
            db.query("SELECT a.name, o.verdict FROM activity a JOIN race_override o ON o.activity_id = a.id WHERE a.id = 11").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals("Easy run", c.getString(0))
                assertEquals("rejected", c.getString(1), "existing rows survive the migration")
            }
            for (table in listOf("plan_progress", "plan_progress_override")) {
                db.query("SELECT COUNT(*) FROM $table").use { c ->
                    c.moveToFirst()
                    assertEquals(0, c.getInt(0), "$table starts empty")
                }
            }
            db.execSQL(
                "INSERT INTO plan_progress (plan_id, session_key, date, session_index, status, activity_id, actual_distance_m, " +
                    "actual_duration_sec, actual_pace_sec_per_km, matched_at, overridden) VALUES ('plan-1', '2026-11-04.0', " +
                    "'2026-11-04', 0, 'completed', '11', 8000, 2700, 338, '2026-11-05T00:00:00Z', 0)"
            )
            db.execSQL(
                "INSERT INTO plan_progress (plan_id, session_key, date, session_index, status, overridden) " +
                    "VALUES ('plan-1', '2026-11-05.0', '2026-11-05', 0, 'skipped', 1)"
            )
            db.execSQL(
                "INSERT INTO plan_progress_override (plan_id, session_key, action, set_at) " +
                    "VALUES ('plan-1', '2026-11-05.0', 'skipped', '2026-11-05T08:00:00Z')"
            )
            db.query(
                "SELECT p.status, p.overridden, o.action FROM plan_progress p JOIN plan_progress_override o " +
                    "USING (plan_id, session_key)"
            ).use { c ->
                assertTrue(c.moveToFirst())
                assertEquals("skipped", c.getString(0))
                assertEquals(1, c.getInt(1))
                assertEquals("skipped", c.getString(2))
            }
            db.query("SELECT actual_distance_m FROM plan_progress WHERE session_key = '2026-11-04.0'").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(8000.0, c.getDouble(0))
            }
            assertEquals(4, db.version)
        }
    }

    @Test
    fun migrate4To5() {
        helper.createDatabase(DB_4_5, 4).use { db ->
            db.execSQL(
                "INSERT INTO activity (id, name, sport, start_epoch_sec, local_date, duration_sec, distance_m, source, has_streams, " +
                    "is_race_flagged) VALUES (12, 'Park loop', 'RUN', 1793772300, '2026-11-04', 1800, 5600, 'GARMIN', 1, 0)"
            )
            db.execSQL(
                "INSERT INTO stream (activity_id, sample_count, time_sec) VALUES (12, 2, X'0000000000008040')"
            )
            db.execSQL(
                "INSERT INTO plan_progress (plan_id, session_key, date, session_index, status, overridden) " +
                    "VALUES ('plan-1', '2026-11-04.0', '2026-11-04', 0, 'completed', 0)"
            )
        }
        // Validates the migrated schema (the route table and its foreign key) against 5.json.
        helper.runMigrationsAndValidate(DB_4_5, 5, true, StrideDatabase.MIGRATION_4_5).use { db ->
            db.query("SELECT a.name, a.has_streams, s.sample_count FROM activity a JOIN stream s ON s.activity_id = a.id").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals("Park loop", c.getString(0))
                assertEquals(1, c.getInt(1))
                assertEquals(2, c.getInt(2), "existing rows survive the migration")
            }
            db.query("SELECT status FROM plan_progress WHERE plan_id = 'plan-1'").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals("completed", c.getString(0))
            }
            db.query("SELECT COUNT(*) FROM activity_route").use { c ->
                c.moveToFirst()
                assertEquals(0, c.getInt(0), "activity_route starts empty: old runs get a route when re-synced")
            }
            db.execSQL(
                "INSERT INTO activity_route (activity_id, polyline, point_count, time_sec, distance_m) " +
                    "VALUES (12, '_p~iF~ps|U_ulLnnqC', 2, X'0000000000008040', NULL)"
            )
            db.query("SELECT polyline, point_count, distance_m IS NULL FROM activity_route WHERE activity_id = 12").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals("_p~iF~ps|U_ulLnnqC", c.getString(0))
                assertEquals(2, c.getInt(1))
                assertEquals(1, c.getInt(2))
            }
            // The route goes with its activity.
            db.execSQL("PRAGMA foreign_keys = ON")
            db.execSQL("DELETE FROM activity WHERE id = 12")
            db.query("SELECT COUNT(*) FROM activity_route").use { c ->
                c.moveToFirst()
                assertEquals(0, c.getInt(0))
            }
            assertEquals(5, db.version)
        }
    }

    @Test
    fun migrate5To6() {
        helper.createDatabase(DB_5_6, 5).use { db ->
            db.execSQL(
                "INSERT INTO activity (id, name, sport, start_epoch_sec, local_date, duration_sec, distance_m, source, has_streams, " +
                    "is_race_flagged) VALUES (12, 'Park loop', 'RUN', 1793772300, '2026-11-04', 1800, 5600, 'GARMIN', 1, 0)"
            )
            db.execSQL(
                "INSERT INTO activity_metrics (activity_id, load, load_method, hr_zone_seconds, engine_version, anchors_hash) " +
                    "VALUES (12, 42.5, 'rtss', '60.0,1200.0', 6, 'h')"
            )
        }
        // Validates the migrated schema (the three new columns) against 6.json.
        helper.runMigrationsAndValidate(DB_5_6, 6, true, StrideDatabase.MIGRATION_5_6).use { db ->
            db.query(
                "SELECT load, hr_zone_seconds, engine_version, easy_sec IS NULL, moderate_sec IS NULL, hard_sec IS NULL " +
                    "FROM activity_metrics WHERE activity_id = 12"
            ).use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(42.5, c.getDouble(0), "existing rows survive the migration")
                assertEquals("60.0,1200.0", c.getString(1))
                assertEquals(6, c.getInt(2), "the old engine version makes the next recompute a full one")
                assertEquals(listOf(1, 1, 1), listOf(c.getInt(3), c.getInt(4), c.getInt(5)), "the split starts empty")
            }
            db.execSQL("UPDATE activity_metrics SET easy_sec = 1500.5, moderate_sec = 240, hard_sec = 60 WHERE activity_id = 12")
            db.query("SELECT easy_sec, moderate_sec, hard_sec FROM activity_metrics WHERE activity_id = 12").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(listOf(1500.5, 240.0, 60.0), listOf(c.getDouble(0), c.getDouble(1), c.getDouble(2)))
            }
            assertEquals(6, db.version)
        }
    }

    @Test
    fun migrate6To7() {
        helper.createDatabase(DB_6_7, 6).use { db ->
            db.execSQL("INSERT INTO daily_wellness (date, resting_hr, sleep_sec, source) VALUES ('2026-11-04', 48, 27000, 'GARMIN')")
        }
        // Validates the migrated schema (health_connect_fields) against 7.json.
        helper.runMigrationsAndValidate(DB_6_7, 7, true, StrideDatabase.MIGRATION_6_7).use { db ->
            db.query("SELECT resting_hr, sleep_sec, health_connect_fields IS NULL FROM daily_wellness WHERE date = '2026-11-04'").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(listOf(48, 27_000, 1), listOf(c.getInt(0), c.getInt(1), c.getInt(2)), "existing days stay Garmin's")
            }
            db.execSQL("UPDATE daily_wellness SET health_connect_fields = 'sleep' WHERE date = '2026-11-04'")
            assertEquals(7, db.version)
        }
    }

    /** Fuel products, log, settings and race checklists: new empty tables, nothing else touched. */
    @Test
    fun migrate7To8() {
        helper.createDatabase(DB_7_8, 7).use { db ->
            db.execSQL("INSERT INTO daily_wellness (date, resting_hr, source) VALUES ('2026-11-04', 48, 'GARMIN')")
        }
        // Validates the migrated schema against 8.json.
        helper.runMigrationsAndValidate(DB_7_8, 8, true, FUEL_MIGRATION_7_8).use { db ->
            db.execSQL("INSERT INTO fuel_product (id, name, carbs_g, created_at) VALUES ('p', 'Gel', 25, '2026-11-04T08:00:00Z')")
            db.execSQL(
                "INSERT INTO fuel_log (id, date, duration_min, planned_g, taken_g, comfort) VALUES ('l', '2026-11-04', 120, 80, 75, 'good')"
            )
            db.execSQL("INSERT INTO race_checklist (race_date, item_id, hidden) VALUES ('2026-11-08', 'bib', 0)")
            listOf(
                "daily_wellness" to 1,
                "fuel_product" to 1,
                "fuel_log" to 1,
                "fuel_settings" to 0,
                "race_checklist" to 1
            ).forEach { (table, n) ->
                db.query("SELECT COUNT(*) FROM $table").use { c ->
                    assertTrue(c.moveToFirst())
                    assertEquals(n, c.getInt(0), table)
                }
            }
            assertEquals(8, db.version)
        }
    }

    @Test
    fun migrate8To9() {
        helper.createDatabase(DB_8_9, 8).use { db ->
            db.execSQL("INSERT INTO daily_wellness (date, resting_hr, source) VALUES ('2026-11-04', 48, 'GARMIN')")
        }
        // Validates the migrated schema (self_report) against 9.json.
        helper.runMigrationsAndValidate(DB_8_9, 9, true, StrideDatabase.MIGRATION_8_9).use { db ->
            db.query("SELECT resting_hr FROM daily_wellness WHERE date = '2026-11-04'").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(48, c.getInt(0), "existing data stays")
            }
            db.query("SELECT COUNT(*) FROM self_report").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(0, c.getInt(0))
            }
            db.execSQL(
                "INSERT INTO self_report (date, energy, soreness, stress, recorded_at) " +
                    "VALUES ('2026-11-04', 3, 2, 4, '2026-11-04T06:30:00Z')"
            )
            assertEquals(9, db.version)
        }
    }

    @Test
    fun migrate9To10() {
        helper.createDatabase(DB_9_10, 9).use { db ->
            db.execSQL("INSERT INTO race_override (activity_id, verdict, set_at) VALUES (9, 'confirmed', '2026-11-05T00:00:00Z')")
        }
        // Validates the migrated schema (time trials and race conditions) against 10.json.
        helper.runMigrationsAndValidate(DB_9_10, 10, true, StrideDatabase.MIGRATION_9_10).use { db ->
            db.query("SELECT verdict FROM race_override WHERE activity_id = 9").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals("confirmed", c.getString(0), "existing rows survive the migration")
            }
            for (table in listOf("time_trial", "race_conditions")) {
                db.query("SELECT COUNT(*) FROM $table").use { c ->
                    c.moveToFirst()
                    assertEquals(0, c.getInt(0), "$table starts empty")
                }
            }
            db.execSQL(
                "INSERT INTO time_trial (id, date, distance_m, time_sec, temp_c, created_at) " +
                    "VALUES ('tt-2026-11-20-5000m-1200s', '2026-11-20', 5000, 1200, 21.5, '2026-11-20T09:00:00Z')"
            )
            db.execSQL("INSERT INTO race_conditions (activity_id, altitude_m, set_at) VALUES (9, 1600, '2026-11-20T09:00:00Z')")
            db.query("SELECT t.time_sec, t.temp_c, t.altitude_m IS NULL, c.altitude_m FROM time_trial t, race_conditions c").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(listOf(1200.0, 21.5, 1600.0), listOf(c.getDouble(0), c.getDouble(1), c.getDouble(3)))
                assertEquals(1, c.getInt(2))
            }
            assertEquals(10, db.version)
        }
    }

    @Test
    fun migrate10To11() {
        helper.createDatabase(DB_10_11, 10).use { db ->
            db.execSQL(
                "INSERT INTO activity (id, name, sport, start_epoch_sec, local_date, duration_sec, distance_m, source, has_streams, " +
                    "is_race_flagged) VALUES (12, 'Park loop', 'RUN', 1793772300, '2026-11-04', 1800, 5600, 'GARMIN', 1, 0)"
            )
        }
        // Validates the migrated schema (the run_feel table) against 11.json.
        helper.runMigrationsAndValidate(DB_10_11, 11, true, RUN_FEEL_MIGRATION_10_11).use { db ->
            db.query("SELECT name FROM activity WHERE id = 12").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals("Park loop", c.getString(0), "existing rows survive the migration")
            }
            db.query("SELECT COUNT(*) FROM run_feel").use { c ->
                c.moveToFirst()
                assertEquals(0, c.getInt(0), "the table starts empty")
            }
            db.execSQL("INSERT INTO run_feel (activity_id, effort, note, updated_at) VALUES (12, 7, NULL, '2026-11-04T10:00:00Z')")
            db.query("SELECT effort, note IS NULL FROM run_feel WHERE activity_id = 12").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(listOf(7, 1), listOf(c.getInt(0), c.getInt(1)))
            }
            assertEquals(11, db.version)
        }
    }

    @Test
    fun migrate11To12() {
        helper.createDatabase(DB_11_12, 11).use { db ->
            db.execSQL("INSERT INTO daily_wellness (date, resting_hr, sleep_sec, source) VALUES ('2026-11-04', 48, 27000, 'GARMIN')")
        }
        // Validates the migrated schema (the three strength tables) against 12.json.
        helper.runMigrationsAndValidate(DB_11_12, 12, true, STRENGTH_MIGRATION_11_12).use { db ->
            db.query("SELECT resting_hr FROM daily_wellness WHERE date = '2026-11-04'").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(48, c.getInt(0), "existing rows survive the migration")
            }
            listOf("strength_preferences", "strength_log", "strength_recorded").forEach { table ->
                db.query("SELECT COUNT(*) FROM $table").use { c ->
                    c.moveToFirst()
                    assertEquals(0, c.getInt(0), "$table starts empty")
                }
            }
            db.execSQL(
                "INSERT INTO strength_log (date, session_id, duration_sec, completed, feel, logged_at) " +
                    "VALUES ('2026-11-04', 'strength.build.none.20.a', 1100, 1, 'right', '2026-11-04T18:00:00Z')"
            )
            assertEquals(12, db.version)
        }
    }

    /** The runner's race plan: a new empty table, nothing else touched. */
    @Test
    fun migrate12To13() {
        helper.createDatabase(DB_12_13, 12).use { db ->
            db.execSQL("INSERT INTO race_checklist (race_date, item_id, hidden) VALUES ('2026-11-08', 'bib', 0)")
        }
        // Validates the migrated schema against 13.json.
        helper.runMigrationsAndValidate(DB_12_13, 13, true, RACE_PLAN_MIGRATION_12_13).use { db ->
            db.execSQL("INSERT INTO race_plan (race_date, negative_split, splits_ready) VALUES ('2026-11-08', 1, 0)")
            for (table in listOf("race_checklist", "race_plan")) {
                db.query("SELECT COUNT(*) FROM $table").use { c ->
                    assertTrue(c.moveToFirst())
                    assertEquals(1, c.getInt(0), table)
                }
            }
            assertEquals(13, db.version)
        }
    }

    /** The runner's shoes: three new empty tables, and the runs they are counted from stay. */
    @Test
    fun migrate13To14() {
        helper.createDatabase(DB_13_14, 13).use { db ->
            db.execSQL("INSERT INTO run_feel (activity_id, effort, updated_at) VALUES (12, 7, '2026-11-04T10:00:00Z')")
        }
        // Validates the migrated schema against 14.json.
        helper.runMigrationsAndValidate(DB_13_14, 14, true, SHOE_MIGRATION_13_14).use { db ->
            for (table in listOf("shoe", "shoe_default", "run_shoe")) {
                db.query("SELECT COUNT(*) FROM $table").use { c ->
                    assertTrue(c.moveToFirst())
                    assertEquals(0, c.getInt(0), "$table starts empty")
                }
            }
            db.execSQL(
                "INSERT INTO shoe (id, name, start_km, retire_limit_km, for_races, created_at) " +
                    "VALUES ('a', 'Daily pair', 0, 700, 0, '2026-11-04T10:00:00Z')"
            )
            db.execSQL("INSERT INTO run_shoe (activity_id, shoe_id) VALUES (12, 'a')")
            db.query("SELECT effort, shoe_id FROM run_feel JOIN run_shoe USING (activity_id)").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(7, c.getInt(0), "existing rows survive the migration")
                assertEquals("a", c.getString(1))
            }
            assertEquals(14, db.version)
        }
    }

    /** An installed v7 app updates straight to the newest version: one database through every later step. */
    @Test
    fun migrate7ToNewest() {
        helper.createDatabase(DB_7_NEWEST, 7).use { db ->
            db.execSQL("INSERT INTO daily_wellness (date, resting_hr, source) VALUES ('2026-11-04', 48, 'GARMIN')")
            db.execSQL("INSERT INTO race_override (activity_id, verdict, set_at) VALUES (9, 'confirmed', '2026-11-05T00:00:00Z')")
        }
        helper.runMigrationsAndValidate(DB_7_NEWEST, HIGHEST_TESTED_VERSION, true, *DatabaseHolder.MIGRATIONS).use { db ->
            db.query("SELECT resting_hr, verdict FROM daily_wellness, race_override").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(48, c.getInt(0), "existing days survive every step")
                assertEquals("confirmed", c.getString(1))
            }
            assertEquals(HIGHEST_TESTED_VERSION, db.version)
        }
    }

    @Test
    fun everyVersionBumpShipsATestedMigration() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, StrideDatabase::class.java).allowMainThreadQueries().build()
        val current = try {
            db.openHelper.readableDatabase.version
        } finally {
            db.close()
        }
        assertTrue(
            current <= HIGHEST_TESTED_VERSION,
            "StrideDatabase is at version $current but MigrationTest only covers up to $HIGHEST_TESTED_VERSION: " +
                "add a migrate${current - 1}To$current test (helper.runMigrationsAndValidate) and raise HIGHEST_TESTED_VERSION"
        )
        val testNames = javaClass.methods.filter { it.isAnnotationPresent(Test::class.java) }.map { it.name }.toSet()
        val assets = context.assets.list(StrideDatabase::class.java.name).orEmpty().toSet()
        for (version in 1..current) {
            assertTrue(
                assets.contains("$version.json"),
                "exported schema $version.json is missing from core/database/schemas"
            )
            if (version > 1) {
                assertTrue("migrate${version - 1}To$version" in testNames, "no migrate${version - 1}To$version test")
            }
        }
    }

    private companion object {
        /** Raise together with `@Database(version)` and a new `migrate{N-1}To{N}` test. */
        const val HIGHEST_TESTED_VERSION = 14

        const val DB = "migration-test-1-2"

        const val DB_2_3 = "migration-test-2-3"

        const val DB_3_4 = "migration-test-3-4"

        const val DB_4_5 = "migration-test-4-5"

        const val DB_5_6 = "migration-test-5-6"

        const val DB_6_7 = "migration-test-6-7"

        const val DB_7_8 = "migration-test-7-8"

        const val DB_8_9 = "migration-test-8-9"

        const val DB_9_10 = "migration-test-9-10"

        const val DB_10_11 = "migration-test-10-11"

        const val DB_11_12 = "migration-test-11-12"

        const val DB_12_13 = "migration-test-12-13"

        const val DB_13_14 = "migration-test-13-14"

        const val DB_7_NEWEST = "migration-test-7-newest"
    }
}
