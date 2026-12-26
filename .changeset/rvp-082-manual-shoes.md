---
"@stride/core": minor
"@stride/schemas": minor
---

Shoes can be kept without Strava gear (RVP-082). `countShoeRuns` puts each run in the shoe picked for it, or in the one that was the default when it started, `changeDefaultShoe` changes the default without moving older runs, and `deleteDefaultShoe` ends it with a deleted shoe. A `Shoe` can have a `startKm`, the distance it had when it was added. Android's new Shoes page uses the Kotlin twin; Strava shoes work as before.
