---
"@stride/core": minor
---

- New: a tune-up race can be moved in one step (`move_tune_up`). The week it leaves gets its training back, the week it goes to pays for it, and one undo brings the old plan back.
- A new race date that leaves no time to ease off is refused, with the nearest date that works. `newRaceMinDays`: 7 days for a 5k, 10 for a 10k, 14 for a half or a marathon.
- Up to three days earlier (`RACE_CORRECTION_MAX_DAYS`) is a correction of the same race, and is allowed inside that limit too. The three days count in total from the date the plan was built or last re-planned with room for a taper (`raceBuiltFor`, a new optional plan field). Until the race, a re-plan of a corrected plan only eases it too, or keeps its days when nothing changed. A race moved to a later day is counted from that day. The plan then only gets easier, and a held day never takes the race.
- A new name for the race changes only the name. It used to rebuild the training.
- Fixed: a new race date or distance in the last week no longer loses the race or keeps the old one, and "re-plan now" of a light race week is no longer refused because of the race's own length.
- Fixed: repairing a plan never changes a race's distance or time, or turns it into an easy run. The training next to it gives way instead.
- Taking a race off a held day leaves rest there.
- New: `runDays` for the metric tiles. With it the weekly volume counts runs alone; without it nothing changes.
