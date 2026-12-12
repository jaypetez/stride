# FIT goldens

The FIT parser's **parity contract** (IOS-031): what Android's parser reads
from each committed FIT fixture, which the iOS parser must reproduce.

Both apps split parsing the same way:

| Step | Android | iOS |
|---|---|---|
| Read the record, lap and session messages | `core:garmin` `FitParser` with the FIT Java SDK (`com.garmin:fit`) | `ios/Stride/Garmin/Fit/FitReader` with the FIT Swift SDK (`garmin/fit-swift-sdk`), same profile version |
| Map them to laps and streams (field precedence, units, missing and out-of-order data) | `core:shared` `FitActivityMapper` | the same Kotlin code, through the `StrideEngine` facade (`fitActivity`) |

The fixtures are synthetic files in
[`android/core/garmin/src/test/resources/fit`](../../android/core/garmin/src/test/resources/fit),
written by `SyntheticFit` (`FitParserTest.committedSampleMatchesGenerator`,
`-Pstride.writeFitFixtures=true`). Each JSON file holds `cases`: an `input`
(a `fixture`, or a `text`, optionally cut to `prefixBytes`; the `activityId`
and `fallbackIsRun`) and either the parsed `output` (laps, streams with
`null` for a missing sample, positions in degrees) or the `error` kind
(`empty`, `notFit`, `corrupt`, `noRecords`).

Written by `android/core/garmin` `FitGoldenTest`, which also fails on a stale
file in `pnpm check:android`. **Do not edit by hand:**

```sh
./android/gradlew -p android :core:garmin:test -PupdateGoldens=true   # regenerate
./android/gradlew -p android :core:garmin:test                        # compare (CI)
```

The iOS app's `FitParserTests` (`ios/StrideTests/Garmin/Fit`, the `iOS`
workflow) parses every case and compares numbers within 1e-6 relative: the
Java SDK reads some fields as 32-bit floats, the Swift SDK as doubles.
