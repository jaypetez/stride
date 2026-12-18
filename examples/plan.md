# `stride plan --demo --race 10k --weeks 8`

Generate an 8-week Daniels plan toward a 10k: phases I → II → IV, then a taper to
race day, at the VDOT resolved from the demo season's races. Every duration,
pace, HR zone, and load is computed in code, then checked by the deterministic
guardrail (ramp, rest, back-to-back-hard, long-run and intensity caps).

## Command

```bash
pnpm --filter @stride/cli dev plan --demo --race 10k --weeks 8 --now 2026-07-14T12:00:00Z
```

## Output

```text
8-week plan → 10k
  10k │ 8 weeks · 2026-07-14 → 2026-09-07 │ No goal time │ VDOT 48.0 · from 5k race · 31 days ago
  Week 1 of 8, phase I, 35 km planned, no quality sessions.

  An 8-week Daniels 10k plan: phases I → II → IV, then a progressive taper to race day.

  Phase    I           II      IV
  Planned  ▇   ▇   ▇   █   █   █   ▇   ▆
  Done     ·   ·   ·   ·   ·   ·   ·   ·
  Quality              RT  RT  TR  TI  T
  Week     1▲  2   3   4   5   6   7   8⚑
           ▲ this week · ⚑ race week · letters: quality sessions

  Paces at VDOT 48.0: E 5:45–5:07 · M 4:41 · T 4:24 · I 4:03 · R 3:44 /km
  Why this pace? https://github.com/jaypetez/stride/blob/main/docs/science/daniels.md#paces

  Week 1 [Phase I (foundation and injury prevention)] ~35.3 km · ~158 TSS
  Tue 07-14                ·  Rest day
  Wed 07-15                E  Easy run (36 min) · 6.2 km · 36 min
                              E 5:45/km
  Thu 07-16                E  Easy run (36 min) · 6.2 km · 36 min
                              E 5:45/km
  Fri 07-17                E  Easy run (36 min) · 6.2 km · 36 min
                              E 5:45/km
  Sat 07-18                E  Easy run (36 min) · 6.2 km · 36 min
                              E 5:45/km
  Sun 07-19                ·  Rest day
  Mon 07-20                E  Long run (61 min) · 10.6 km · 1h01
                              E 5:45/km

  Week 2 [Phase I (foundation and injury prevention)] ~35.3 km · ~158 TSS
  Tue 07-21                ·  Rest day
  Wed 07-22                E  Easy run (36 min) · 6.2 km · 36 min
                              E 5:45/km
  Thu 07-23                E  Easy run (36 min) · 6.2 km · 36 min
                              E 5:45/km
  Fri 07-24                E  Easy run (36 min) · 6.2 km · 36 min
                              E 5:45/km
  Sat 07-25                E  Easy run (36 min) · 6.2 km · 36 min
                              E 5:45/km
  Sun 07-26                ·  Rest day
  Mon 07-27                E  Long run (61 min) · 10.6 km · 1h01
                              E 5:45/km

  Week 3 [Phase I (foundation and injury prevention)] ~35.3 km · ~158 TSS
  Tue 07-28                ·  Rest day
  Wed 07-29                E  Easy run (36 min) · 6.2 km · 36 min
                              E 5:45/km
  Thu 07-30                E  Easy run (36 min) · 6.2 km · 36 min
                              E 5:45/km
  Fri 07-31                E  Easy run (36 min) · 6.2 km · 36 min
                              E 5:45/km
  Sat 08-01                E  Easy run (36 min) · 6.2 km · 36 min
                              E 5:45/km
  Sun 08-02                ·  Rest day
  Mon 08-03                E  Long run (61 min) · 10.6 km · 1h01
                              E 5:45/km

  Week 4 [Phase II (early quality)] ~43.3 km · ~199 TSS
  Tue 08-04                ·  Rest day
  Wed 08-05  ▂▂████████▂▂  R  8 × 200 m R w/200 m jg · 7.7 km · 39 min
                              10 min E + 4 × 20 s R w/40 s jg + 8 × 200 m R w/200 m jg + 10 min E
                              E 5:45–5:07/km · R 3:44/km
  Thu 08-06                E  Easy run + strides (43 min) · 7.4 km · 43 min
                              E 5:45/km
  Fri 08-07  ▂▂███▆▆▆▆▆▂▂  T  20 min steady T · 9.1 km · 44 min
                              10 min E + 4 × 20 s R w/40 s jg + 20 min T + 10 min E
                              E 5:45–5:07/km · T 4:24/km · R 3:44/km
  Sat 08-08                E  Easy run + strides (43 min) · 7.4 km · 43 min
                              E 5:45/km
  Sun 08-09                ·  Rest day
  Mon 08-10                E  Long run (67 min) · 11.6 km · 1h07
                              E 5:45/km

  Week 5 [Phase II (early quality)] ~43.3 km · ~199 TSS
  Tue 08-11                ·  Rest day
  Wed 08-12  ▂▂████████▂▂  R  4 × 300 m R w/300 m jg + 1 × 400 m R · 7.3 km · 37 min
                              10 min E + 4 × 20 s R w/40 s jg + 4 × 300 m R w/300 m jg + 400 m R + 10 min E
                              E 5:45–5:07/km · R 3:44/km
  Thu 08-13                E  Easy run + strides (41 min) · 7.0 km · 41 min
                              E 5:45/km
  Fri 08-14  ▂▂███▆▆▆▆▆▂▂  T  20 min steady T · 9.1 km · 44 min
                              10 min E + 4 × 20 s R w/40 s jg + 20 min T + 10 min E
                              E 5:45–5:07/km · T 4:24/km · R 3:44/km
  Sat 08-15                E  Easy run + strides (41 min) · 7.0 km · 41 min
                              E 5:45/km
  Sun 08-16                ·  Rest day
  Mon 08-17                E  Long run (74 min) · 12.8 km · 1h14
                              E 5:45/km

  Week 6 [Phase IV (final quality)] ~43.3 km · ~199 TSS
  Tue 08-18                ·  Rest day
  Wed 08-19  ▂▂███▆▆▆▆▆▂▂  T  20 min steady T · 9.1 km · 44 min
                              10 min E + 4 × 20 s R w/40 s jg + 20 min T + 10 min E
                              E 5:45–5:07/km · T 4:24/km · R 3:44/km
  Thu 08-20                E  Easy run + strides (39 min) · 6.8 km · 39 min
                              E 5:45/km
  Fri 08-21  ▂▂███████▂▂▂  R  4 × 400 m R w/400 m jg · 7.7 km · 39 min
                              10 min E + 4 × 20 s R w/40 s jg + 4 × 400 m R w/400 m jg + 10 min E
                              E 5:45–5:07/km · R 3:44/km
  Sat 08-22                E  Easy run + strides (39 min) · 6.8 km · 39 min
                              E 5:45/km
  Sun 08-23                ·  Rest day
  Mon 08-24                E  Long run (75 min) · 13.0 km · 1h15
                              E 5:45/km

  Week 7 [Phase IV (final quality)] ~35.9 km · ~167 TSS
  Tue 08-25                ·  Rest day
  Wed 08-26  ▂▂███▆▆▆▆▆▂▂  T  20 min steady T (taper: 17% less work) · 8.3 km · 41 min
                              10 min E + 4 × 20 s R w/40 s jg + 16:34 min T + 10 min E
                              E 5:45–5:07/km · T 4:24/km · R 3:44/km
  Thu 08-27                E  Easy run (31 min) · 5.3 km · 31 min
                              E 5:45/km
  Fri 08-28  ▂▂███▇▇▇▇▂▂▂  I  5-6 × 2 min H w/1 min jg (taper: 17% less work) · 7.2 km · 36 min
                              10 min E + 4 × 20 s R w/40 s jg + 4 × 2 min I w/1 min jg + 10 min E
                              E 5:45–5:07/km · I 4:03/km · R 3:44/km
  Sat 08-29                E  Easy run (31 min) · 5.3 km · 31 min
                              E 5:45/km
  Sun 08-30                ·  Rest day
  Mon 08-31                E  Long run (56 min) · 9.7 km · 56 min
                              E 5:45/km

  Week 8 [Phase IV (final quality)] ~27.3 km · ~164 TSS
  Tue 09-01                E  Easy run (21 min) · 3.7 km · 21 min
                              E 5:45/km
  Wed 09-02                ·  Rest day
  Thu 09-03  ▂▂▂▂▂▆▆▆▆▂▂▂  T  Race-week Q: 3.22 km E + 1 × 1.61 km T w/2 min jg + 1.61 km E · 6.8 km · 35 min
                              3.22 km E + 1 × 1.61 km T w/2 min jg + 1.61 km E
                              E 5:45–5:07/km · T 4:24/km
  Fri 09-04                E  Easy run (17 min) · 2.9 km · 17 min
                              E 5:45/km
  Sat 09-05                E  Easy run (13 min) · 2.2 km · 13 min
                              E 5:45/km
  Sun 09-06                E  Easy run (10 min) · 1.7 km · 10 min
                              E 5:45/km
  Mon 09-07                ⚑  Race (43 min) · 10.0 km · 43 min
                              4:17/km

!   guardrail[load.deload_cadence]: Week 4 is the 4th loading week in a row; plan a week at least 15% lighter every 4 weeks.
!   guardrail[load.z1_share]: Week 8 has 64% of running time in Z1 (easy); aim for at least 70%.

  Stride is for informational and educational purposes only and is not a substitute for professional medical advice. Consult a qualified healthcare provider before beginning any fitness program, especially if you have any pre-existing conditions.

  (Set ANTHROPIC_API_KEY for an LLM-written plan overview.)
```

Each day shows its quality letter, distance and time, then its steps and pace
ranges; quality days also get a block glyph of the session's shape. The
`guardrail[…]` lines are warnings: they are reported, and the plan is still valid.

## Machine-readable (`--json`)

`--json` emits the full plan with every day and session. It is large (all 8
weeks × 7 days), so only the first two days of week 1 are shown here to illustrate the shape — note that
each session carries computed `targetPaceSecPerKm`, `targetHrZone`, `targetTss`,
and `targetDistanceM`:

```bash
pnpm --filter @stride/cli dev plan --demo --race 10k --weeks 8 --json --now 2026-07-14T12:00:00Z
```

```json
{
  "plan": {
    "id": "plan-2026-07-14-8w",
    "createdAt": "2026-07-14T12:00:00Z",
    "methodology": "daniels",
    "goal": {
      "distance": "10k",
      "name": "10k"
    },
    "startDate": "2026-07-14",
    "endDate": "2026-09-07",
    "summary": "An 8-week Daniels 10k plan: phases I → II → IV, then a progressive taper to race day.",
    "weeks": [
      {
        "weekNumber": 1,
        "phase": "base",
        "danielsPhase": "I",
        "focus": "Phase I, foundation and injury prevention: easy running and strides build the base; no quality yet.",
        "days": [
          {
            "day": 1,
            "date": "2026-07-14",
            "sessions": [
              {
                "type": "rest",
                "title": "Rest day",
                "description": "Full rest. Recovery is when adaptation happens.",
                "date": "2026-07-14",
                "targetDurationSec": 0,
                "targetTss": 0,
                "rationale": "Rest lets fitness consolidate and keeps the week safe.",
                "vdot": 48,
                "thresholdSpeedMps": 3.7912060331389625
              }
            ]
          },
          {
            "day": 2,
            "date": "2026-07-15",
            "sessions": [
              {
                "type": "easy",
                "label": "E",
                "title": "Easy run (36 min)",
                "description": "36 min at a conversational, aerobic pace.",
                "date": "2026-07-15",
                "targetDistanceM": 6179,
                "targetDurationSec": 2132,
                "targetPaceSecPerKm": 345,
                "targetHrZone": 2,
                "targetTss": 27,
                "rationale": "Most weekly volume should be easy (the ~80/20 principle) to build aerobic fitness while staying fresh.",
                "vdot": 48,
                "thresholdSpeedMps": 3.7912060331389625
              }
            ]
          }
        ],
        "targetTss": 158,
        "targetDistanceKm": 35.3
      }
    ]
  },
  "validation": {
    "valid": true,
    "violations": [
      {
        "rule": "load.deload_cadence",
        "severity": "warning",
        "evidence": "weak",
        "weekNumber": 4,
        "message": "Week 4 is the 4th loading week in a row; plan a week at least 15% lighter every 4 weeks."
      },
      {
        "rule": "load.z1_share",
        "severity": "warning",
        "evidence": "weak",
        "weekNumber": 8,
        "message": "Week 8 has 64% of running time in Z1 (easy); aim for at least 70%."
      }
    ],
    "repaired": false
  },
  "disclaimer": "Stride is for informational and educational purposes only and is not a substitute for professional medical advice. Consult a qualified healthcare provider before beginning any fitness program, especially if you have any pre-existing conditions.",
  "flags": [],
  "seed": {
    "weeklyMinutes": 185.1,
    "longestRunMin": 96,
    "vdot": 48.4,
    "runCount": 14
  },
  "goalAssessment": {
    "estimate": true,
    "rating": null,
    "reason": "The goal race has no goal time to rate."
  }
}
```

## Guardrail in action

Without an `ANTHROPIC_API_KEY` the plan is the Daniels builder's own, validated
(and repaired when needed) in code: `validation.valid` is true and the two entries
in `violations` are warnings. With a key, the LLM only picks among the sessions the
code offers for each quality slot and writes the prose; code rebuilds each chosen
session, the same guardrail validates the result, and a choice that fails is dropped
(see [ADR 0003](../docs/adr/0003-option-a-plan-generation.md)). Either way the
numbers are computed in code, never by the model.
