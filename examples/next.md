# `stride next --demo`

Suggest the next workout from current form (TSB), the weekly intensity
distribution, the ACWR guardrail, and (in demo) a 10k goal. The prescription is
deterministic; only the "why" is prose.

## Command

```bash
pnpm --filter @stride/cli dev next --demo --now 2026-07-14T12:00:00Z
```

## Output

```text
Current form
  CTL 30.29 (fitness) · ATL 19.81 (fatigue) · TSB 8.17 (form)
  ACWR 0.22 (low)
  Last 7 days: 7.4 km · 100% easy / 0% hard
  Readiness 100/100 (high)
  Resting HR 50 bpm · baseline 50 bpm (normal 47–53)
  - Resting HR 50 bpm is within your normal range (30-day baseline 50 bpm, 7-day mean 50 bpm).
  - Form (TSB 8.17) is fresh enough for quality work.
  - Your recent workload is in line with your usual (ACWR not elevated).
  Goal: 10k on 2026-09-11 (59 days, build phase)

Next: Easy run (45 min)
  Duration             45 min
  Target pace          6:40/km
  Target HR zone       Z2
  Estimated load       35 TSS

  45 min at a conversational, aerobic pace.

  Why: Your last session was hard, so keep ~48h between quality days: an easy run aids recovery and preserves the 80/20 balance.

Today's plan
  Planned: Easy run (49 min), 8.6 km
  Now:     Easy run (39 min), 6.9 km
  - 5 days without running (2026-07-09 to 2026-07-13): the first week back runs at about 80% of the plan, easy only for the first 2 days. Missed volume is not made up.
  2026-07-15: Easy run (49 min), 8.6 km -> Easy run (39 min), 6.9 km
  2026-07-17: Long run (84 min), 14.8 km -> Long run (68 min), 11.8 km
  2026-07-19: 2 × (6 × 200 m R w/200 m jg) w/400 m jg, 9.8 km -> Repetition / strides (22 min), 5.6 km
  2026-07-20: Easy run + strides (63 min), 11.1 km -> Easy run (51 min), 8.8 km
  2026-07-24: Long run (93 min), 16.3 km -> Long run (83 min), 14.6 km

  Stride is for informational and educational purposes only and is not a substitute for professional medical advice. Consult a qualified healthcare provider before beginning any fitness program, especially if you have any pre-existing conditions.

  (Set ANTHROPIC_API_KEY for an LLM-written rationale.)
```

## Machine-readable (`--json`)

```bash
pnpm --filter @stride/cli dev next --demo --json --now 2026-07-14T12:00:00Z
```

```json
{
  "fitness": {
    "date": "2026-07-14",
    "ctl": 30.29,
    "atl": 19.81,
    "tsb": 8.17
  },
  "acwr": {
    "date": "2026-07-14",
    "acwr": 0.22,
    "acuteLoad": 7.19,
    "chronicLoad": 33.27,
    "flag": "low"
  },
  "weeklyDistribution": {
    "easySec": 2701,
    "moderateSec": 0,
    "hardSec": 0,
    "easyPct": 100,
    "moderatePct": 0,
    "hardPct": 0
  },
  "goal": {
    "distance": "10k",
    "name": "10k",
    "date": "2026-09-11"
  },
  "daysToRace": 59,
  "planPhase": "build",
  "readiness": {
    "score": 100,
    "level": "high",
    "reasons": [
      "Resting HR 50 bpm is within your normal range (30-day baseline 50 bpm, 7-day mean 50 bpm).",
      "Form (TSB 8.17) is fresh enough for quality work.",
      "Your recent workload is in line with your usual (ACWR not elevated)."
    ],
    "insufficientData": false
  },
  "heat": null,
  "workout": {
    "type": "easy",
    "label": "E",
    "title": "Easy run (45 min)",
    "description": "45 min at a conversational, aerobic pace.",
    "targetDistanceM": 6743,
    "targetDurationSec": 2700,
    "targetPaceSecPerKm": 400,
    "targetHrZone": 2,
    "targetTss": 35,
    "rationale": "Your last session was hard, so keep ~48h between quality days: an easy run aids recovery and preserves the 80/20 balance.",
    "disclaimer": "Stride is for informational and educational purposes only and is not a substitute for professional medical advice. Consult a qualified healthcare provider before beginning any fitness program, especially if you have any pre-existing conditions.",
    "flags": []
  },
  "planToday": {
    "date": "2026-07-14",
    "planned": [
      {
        "type": "easy",
        "label": "E",
        "title": "Easy run (49 min)",
        "description": "49 min at a conversational, aerobic pace.",
        "date": "2026-07-14",
        "targetDistanceM": 8630,
        "targetDurationSec": 2958,
        "targetPaceSecPerKm": 343,
        "targetHrZone": 2,
        "targetTss": 38,
        "rationale": "Most weekly volume should be easy (the ~80/20 principle) to build aerobic fitness while staying fresh.",
        "vdot": 48.4,
        "thresholdSpeedMps": 3.8167430798652906
      }
    ],
    "today": [
      {
        "type": "easy",
        "label": "E",
        "title": "Easy run (39 min)",
        "description": "39 min at a conversational, aerobic pace.",
        "date": "2026-07-14",
        "targetDistanceM": 6903,
        "targetDurationSec": 2366,
        "targetPaceSecPerKm": 343,
        "targetHrZone": 2,
        "targetTss": 30,
        "rationale": "Back after 5 days off: easy running only for the first 2 days.",
        "vdot": 48.4,
        "thresholdSpeedMps": 3.8167430798652906
      }
    ],
    "gap": {
      "days": 5,
      "band": "resume",
      "firstDay": "2026-07-09",
      "lastDay": "2026-07-13",
      "ongoing": true,
      "missedKeys": [
        "2026-07-10.0",
        "2026-07-12.0",
        "2026-07-13.0"
      ]
    },
    "illness": "none",
    "deferred": null,
    "deload": false,
    "halted": false,
    "reasons": [
      "5 days without running (2026-07-09 to 2026-07-13): the first week back runs at about 80% of the plan, easy only for the first 2 days. Missed volume is not made up."
    ],
    "changes": [
      {
        "date": "2026-07-14",
        "before": "Easy run (49 min), 8.6 km",
        "after": "Easy run (39 min), 6.9 km",
        "reason": "Back after 5 days off: easy running only for the first 2 days."
      }
    ],
    "vdot": null,
    "predictionWidenPct": 0,
    "checkpoint": {
      "action": "none",
      "reason": "Your race on 2026-06-28 (VDOT 47.3) was slower than the plan's 48.4; one slower result never lowers VDOT."
    }
  }
}
```

Only the first of `planToday.changes` is shown above.

The reference date drives the fitness/fatigue projection: the most recent demo
run is dated 2026-07-08, so fixing `--now` to `2026-07-14` gives fatigue (ATL)
several days to decay, which is why form (TSB) is positive. Change `--now` and
the numbers change deterministically.
