---
"@stride/core": minor
---

- A run that cannot be lined up with its planned steps says "Could not compare" instead of a verdict: with totals only, or when lost GPS hides half of the faster parts. A step hidden by a hole in the recording is left out of the count.
- Rides and other sports in place of runs count as a break from running from three days on, so the plan eases the return. It never adds load. A ride does not end such a break, and the fitness it cost is taken off once.
- At most two strength sessions a week; a stored preference of three is read as two.
- New: `durabilityRunsMissing`, how many comparable long runs a trend still needs.
