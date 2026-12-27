# Android revamp: issues

GitHub Project: [Stride · Android revamp](https://github.com/users/jaypetez/projects/40). Source: `tools/factory/src/backlog/rvp.ts`; edit that file, not the issue bodies. This table is a snapshot of keys and issue numbers.

## RVP-E1 Trust fixes ([#1115](https://github.com/jaypetez/stride/issues/1115), MVP)

| Key | Issue | Title | Priority | Size | Depends on |
|---|---|---|---|---|---|
| RVP-001 | [#1069](https://github.com/jaypetez/stride/issues/1069) | Never lose the saved plan: corruption handler, kept copy, and export | high | M | - |
| RVP-002 | [#1070](https://github.com/jaypetez/stride/issues/1070) | Give the coach today's adapted session, not the saved plan | high | S | - |
| RVP-003 | [#1071](https://github.com/jaypetez/stride/issues/1071) | Make the coach number check aware of units | high | S | - |
| RVP-004 | [#1072](https://github.com/jaypetez/stride/issues/1072) | Score hikes and walks by heart rate, not running pace | high | M | - |
| RVP-005 | [#1073](https://github.com/jaypetez/stride/issues/1073) | Fix the contrast of the plan's today row | high | XS | - |
| RVP-006 | [#1074](https://github.com/jaypetez/stride/issues/1074) | Stop downloading the same failed FIT files on every sync | medium | S | - |

## RVP-E2 Design system v2 ([#1116](https://github.com/jaypetez/stride/issues/1116), MVP)

| Key | Issue | Title | Priority | Size | Depends on |
|---|---|---|---|---|---|
| RVP-010 | [#1075](https://github.com/jaypetez/stride/issues/1075) | Add the Floodlit tokens beside the old ones | high | M | - |
| RVP-011 | [#1076](https://github.com/jaypetez/stride/issues/1076) | Add the scoreboard type scale and one label style | high | S | RVP-010 |
| RVP-012 | [#1077](https://github.com/jaypetez/stride/issues/1077) | Build the Floodlit component set | high | L | RVP-010, RVP-011 |
| RVP-013 | [#1078](https://github.com/jaypetez/stride/issues/1078) | Add motion and haptics with a reduce-motion path | medium | M | RVP-010 |
| RVP-014 | [#1079](https://github.com/jaypetez/stride/issues/1079) | Redraw the charts: lanes, direct labels, scrubbing, split bars | medium | L | RVP-010, RVP-011 |
| RVP-015 | [#1085](https://github.com/jaypetez/stride/issues/1085) | Give the light theme its own design pass | low | M | RVP-012, RVP-021, RVP-032, RVP-040 |

## RVP-E3 Today, session page and widget ([#1117](https://github.com/jaypetez/stride/issues/1117), MVP)

| Key | Issue | Title | Priority | Size | Depends on |
|---|---|---|---|---|---|
| RVP-020 | [#1080](https://github.com/jaypetez/stride/issues/1080) | Move Android Today onto the shared screen model | high | M | - |
| RVP-021 | [#1082](https://github.com/jaypetez/stride/issues/1082) | Rebuild Today around one hero: today's session | high | M | RVP-012, RVP-020, RVP-022 |
| RVP-022 | [#1081](https://github.com/jaypetez/stride/issues/1081) | Add the session page: steps, paces, why, and every action | high | M | RVP-012 |
| RVP-023 | [#1086](https://github.com/jaypetez/stride/issues/1086) | Add a Today home-screen widget | medium | M | RVP-022 |
| RVP-024 | [#1087](https://github.com/jaypetez/stride/issues/1087) | Add launcher shortcuts and notification actions | medium | S | RVP-022 |

## RVP-E4 Plan and race ([#1118](https://github.com/jaypetez/stride/issues/1118), MVP)

| Key | Issue | Title | Priority | Size | Depends on |
|---|---|---|---|---|---|
| RVP-030 | [#1088](https://github.com/jaypetez/stride/issues/1088) | Open Plan on this week, with Season and Paces beside it | high | M | RVP-005, RVP-012, RVP-022 |
| RVP-031 | [#1089](https://github.com/jaypetez/stride/issues/1089) | Edit the saved plan: move sessions, block days, change the race | high | L | RVP-001, RVP-030 |
| RVP-032 | [#1083](https://github.com/jaypetez/stride/issues/1083) | Add a race page: countdown, honest range, what is left to do | high | M | RVP-012 |
| RVP-033 | [#1090](https://github.com/jaypetez/stride/issues/1090) | Port race-day pacing: course file, hills, heat and a pace band | medium | L | RVP-032 |
| RVP-034 | [#1091](https://github.com/jaypetez/stride/issues/1091) | Add race week and race-day mode | medium | M | RVP-021, RVP-033 |
| RVP-035 | [#1092](https://github.com/jaypetez/stride/issues/1092) | Plan tune-up races inside a marathon build | medium | L | RVP-031 |
| RVP-036 | [#1093](https://github.com/jaypetez/stride/issues/1093) | Add a recovery block after the race | medium | M | RVP-032 |
| RVP-037 | [#1094](https://github.com/jaypetez/stride/issues/1094) | Log a time trial on Android | low | S | RVP-030 |

## RVP-E5 Runs, progress, You and onboarding ([#1119](https://github.com/jaypetez/stride/issues/1119), MVP)

| Key | Issue | Title | Priority | Size | Depends on |
|---|---|---|---|---|---|
| RVP-040 | [#1084](https://github.com/jaypetez/stride/issues/1084) | Make the route the hero of a run | medium | M | RVP-012 |
| RVP-041 | [#1095](https://github.com/jaypetez/stride/issues/1095) | Score a run against its session, step by step | high | L | RVP-022 |
| RVP-042 | [#1096](https://github.com/jaypetez/stride/issues/1096) | Add a durability trend for long runs | medium | M | RVP-014 |
| RVP-043 | [#1097](https://github.com/jaypetez/stride/issues/1097) | Add the weekly review page | medium | M | RVP-012 |
| RVP-044 | [#1098](https://github.com/jaypetez/stride/issues/1098) | Split You into sub-pages | low | M | RVP-012 |
| RVP-045 | [#1100](https://github.com/jaypetez/stride/issues/1100) | Ask for the goal in onboarding and offer Health Connect | medium | M | RVP-012, RVP-071 |

## RVP-E6 Readiness, load, fuel and strength ([#1120](https://github.com/jaypetez/stride/issues/1120), MVP)

| Key | Issue | Title | Priority | Size | Depends on |
|---|---|---|---|---|---|
| RVP-050 | [#1101](https://github.com/jaypetez/stride/issues/1101) | Readiness v2: several signals, each against your normal | high | L | RVP-012 |
| RVP-051 | [#1102](https://github.com/jaypetez/stride/issues/1102) | Separate total load from running load | medium | L | RVP-004 |
| RVP-052 | [#1103](https://github.com/jaypetez/stride/issues/1103) | Build the fuelling and gut-training engine | medium | M | - |
| RVP-053 | [#1104](https://github.com/jaypetez/stride/issues/1104) | Add the fuelling page and the two-tap fuel log | medium | M | RVP-022, RVP-052 |
| RVP-054 | [#1105](https://github.com/jaypetez/stride/issues/1105) | Schedule strength and mobility around hard days | medium | L | RVP-022, RVP-030 |
| RVP-055 | [#1106](https://github.com/jaypetez/stride/issues/1106) | Add a pain check-in that eases the plan | medium | M | - |

## RVP-E7 Coach ([#1121](https://github.com/jaypetez/stride/issues/1121), MVP)

| Key | Issue | Title | Priority | Size | Depends on |
|---|---|---|---|---|---|
| RVP-060 | [#1107](https://github.com/jaypetez/stride/issues/1107) | Put the coach one tap away and keep its answers | medium | S | RVP-002 |
| RVP-061 | [#1108](https://github.com/jaypetez/stride/issues/1108) | Let the runner ask the coach questions | medium | L | RVP-002, RVP-003, RVP-060 |

## RVP-E8 Demo mode and test infrastructure ([#1122](https://github.com/jaypetez/stride/issues/1122), MVP)

| Key | Issue | Title | Priority | Size | Depends on |
|---|---|---|---|---|---|
| RVP-070 | [#1109](https://github.com/jaypetez/stride/issues/1109) | Add a rich demo mode for debug builds | high | M | - |
| RVP-071 | [#1099](https://github.com/jaypetez/stride/issues/1099) | Make Maestro and benchmark journeys select by id | high | S | - |
| RVP-072 | [#1110](https://github.com/jaypetez/stride/issues/1110) | Commit a generated Baseline Profile for the new screens | medium | S | RVP-021, RVP-030, RVP-040, RVP-071 |

## RVP-E9 Later ideas and other platforms ([#1123](https://github.com/jaypetez/stride/issues/1123), Next)

| Key | Issue | Title | Priority | Size | Depends on |
|---|---|---|---|---|---|
| RVP-080 | [#1111](https://github.com/jaypetez/stride/issues/1111) | Bring the revamp to iPhone and iPad (the final check; the work is in `IOS-E12` and `IOS-E13`) | medium | M | RVP-021, RVP-030, RVP-032 and the IOS items |
| RVP-081 | [#1112](https://github.com/jaypetez/stride/issues/1112) | Bring the revamp to the web dashboard | low | L | RVP-021, RVP-032, RVP-050 |
| RVP-082 | [#1113](https://github.com/jaypetez/stride/issues/1113) | Track shoe mileage on Android | low | M | - |
| RVP-083 | [#1114](https://github.com/jaypetez/stride/issues/1114) | Support goals other than a race, and a streak that respects rest | low | L | RVP-031 |
