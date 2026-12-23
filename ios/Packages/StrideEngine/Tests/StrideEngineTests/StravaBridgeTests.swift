import Foundation
import StrideEngine
import Testing

/// Strava's half of the facade (INTEG-016): the same OAuth, mapping, dedup and sweep rules core:shared's
/// StravaImportTest and StravaAuthTest check on the JVM.
@Suite struct StravaBridgeTests {
    let strava = StravaEngine.shared
    let day: Int64 = 86_400
    /// 2026-12-20T07:12:00Z.
    let start: Int64 = 1_797_750_720

    private func run(
        _ id: Int64, start: Int64, distance: Double = 10_000, source: String = "STRAVA"
    ) -> RecordedActivity {
        RecordedActivity(
            id: id, name: "Run", sport: "RUN", startEpochSec: start, timeZone: "UTC", durationSec: 3_000,
            movingTimeSec: 2_900, distanceM: distance, elevationGainM: nil, avgHr: nil, maxHr: nil, avgSpeedMps: nil,
            maxSpeedMps: nil, avgCadenceSpm: nil, calories: nil, source: source, hasStreams: false,
            isRaceFlagged: false)
    }

    @Test func consentIsReadOnlyAndTheRedirectNeedsItsState() throws {
        let url = try strava.authorizeUrl(clientId: "123", state: "s1")
        #expect(url.hasPrefix("https://www.strava.com/oauth/mobile/authorize?"))
        #expect(url.contains("redirect_uri=stride%3A%2F%2Flocalhost%2Fstrava"))
        #expect(url.contains("scope=read%2Cactivity%3Aread_all"))
        #expect(!url.contains("write"))
        #expect(try strava.redirectScheme() == "stride")
        #expect(try strava.callbackDomain() == "localhost")

        let base = "stride://localhost/strava?state=s1"
        #expect(try strava.isCallback(base))
        #expect(try !strava.isCallback("stride://today"))
        #expect(try strava.callback(base + "&code=c&scope=read,activity:read_all", expectedState: "s1") == .code("c"))
        #expect(try strava.callback(base + "&code=c&scope=read", expectedState: "s1") == .missingScope)
        #expect(try strava.callback(base + "&error=access_denied", expectedState: "s1") == .denied)
        #expect(try strava.callback(base + "&code=c&scope=activity:read", expectedState: "other") == .invalid)
        #expect(try strava.callback(base + "&code=c&scope=activity:read", expectedState: nil) == .invalid)
    }

    @Test func formsAndTokens() throws {
        #expect(
            try strava.tokenForm(clientId: "123", clientSecret: "abc", code: "c d")
                == "client_id=123&client_secret=abc&code=c%20d&grant_type=authorization_code")
        #expect(
            try strava.refreshForm(clientId: "123", clientSecret: "abc", refreshToken: "r")
                == "client_id=123&client_secret=abc&refresh_token=r&grant_type=refresh_token")
        #expect(try strava.deauthorizeForm(accessToken: "a") == "access_token=a")
        let tokens = try #require(
            try strava.decodeTokens(
                #"{"access_token":"a","refresh_token":"r","expires_at":100,"athlete":{"firstname":"Ana"}}"#,
                previousName: nil))
        #expect(tokens == StravaTokens(accessToken: "a", refreshToken: "r", expiresAtEpochSec: 100, athleteName: "Ana"))
        #expect(tokens.description == "StravaTokens(expiresAt=100)")
        #expect(try strava.decodeTokens(#"{"message":"Bad Request"}"#, previousName: nil) == nil)
        #expect(try strava.needsRefresh(tokens, now: 0))
        #expect(try !strava.needsRefresh(tokens, now: -10_000))
        #expect(try strava.isValidClientId("12345"))
        #expect(try !strava.isValidClientId("abc"))
        #expect(try strava.isValidClientSecret(String(repeating: "fake", count: 10)))
        #expect(try !strava.isValidClientSecret("short"))
    }

    @Test func aPageMapsRunsAndSkipsWhatItCannotRead() throws {
        let page = try strava.activityPage(
            """
            [{"id": 42, "name": "Morning Run", "sport_type": "Run", "start_date": "2026-12-20T07:12:00Z",
              "start_date_local": "2026-12-20T08:12:00Z", "timezone": "(GMT+01:00) Europe/Paris", "distance": 10012.4,
              "moving_time": 2950, "elapsed_time": 3010, "average_speed": 3.394, "average_cadence": 86.0},
             {"id": 3, "name": "No start"}]
            """)
        #expect(page.itemCount == 2)
        #expect(page.skipped == 1)
        let a = try #require(page.activities.first)
        #expect(a.source == "STRAVA")
        #expect(a.sport == "RUN")
        #expect(a.timeZone == "Europe/Paris")
        #expect(a.avgCadenceSpm == 172)
        #expect(try strava.stravaId(of: a.id) == 42)
        #expect(try strava.viewOnStravaUrl(a)?.absoluteString == "https://www.strava.com/activities/42")
        #expect(try strava.viewOnStravaUrl(run(1, start: start, source: "GARMIN")) == nil)
        #expect(try strava.activityPage("").itemCount == 0)
        #expect(throws: EngineError.self) { try strava.activityPage(#"{"message":"x"}"#) }

        let streams = try #require(
            try strava.streams(
                #"{"time":{"data":[0,10]},"heartrate":{"data":[140,150]}}"#, activityId: a.id, isRun: true))
        #expect(streams.timeSec == [0, 10])
        #expect(streams.heartRate == [140, 150])
        #expect(try strava.streams(#"{"heartrate":{"data":[1]}}"#, activityId: a.id, isRun: true) == nil)
    }

    @Test func anyOtherSourceWinsAndTheWindowKeepsSevenDays() throws {
        let garmin = run(7, start: start, distance: 10_000, source: "GARMIN")
        let strava1 = run(-1, start: start + 30, distance: 10_050)
        #expect(try strava.duplicateOf(strava1, among: [garmin]) == 7)
        #expect(try strava.duplicateOf(run(-2, start: start + 3_600), among: [garmin]) == nil)
        #expect(try strava.replacedBy([garmin], stored: [strava1]) == [-1])

        let now = start + 30 * day
        #expect(try strava.listAfter(cursor: nil, now: now, windowDays: 180) == now - 180 * day)
        #expect(try strava.listAfter(cursor: now - day, now: now, windowDays: 180) == now - 7 * day)
        #expect(try strava.nextCursor(previous: 5, fetched: [run(-1, start: 9)]) == 9)
        #expect(try strava.wantsStreams(run(-1, start: now - day), now: now))
        #expect(try !strava.wantsStreams(run(-1, start: now - 8 * day), now: now))
        let stored = [run(-1, start: now - day), run(-2, start: now - 2 * day)]
        #expect(try strava.gone(stored: stored, fetched: [stored[0]], after: now - 7 * day) == [-2])
    }

    @Test func theSweepKeepsEachDaysLoadOnly() throws {
        let now = start + 10 * day
        let old = run(-1, start: start)
        let recent = run(-2, start: now - day)
        let garmin = run(3, start: start, source: "GARMIN")
        #expect(try strava.expiredIds([old, recent, garmin], now: now) == [-1])
        let swept = try strava.sweep(
            existing: [
                SweptDayLoad(date: "2026-12-20", load: 10, durationSec: 100, distanceM: 1_000, method: "duration")
            ],
            expired: [old], loads: [StravaActivityLoad(activityId: -1, load: 55, method: "trimp")], zone: "UTC")
        #expect(
            swept == [
                SweptDayLoad(date: "2026-12-20", load: 65, durationSec: 3_000, distanceM: 11_000, method: "trimp")
            ])
    }

    @Test func theCoachNeverSeesStravaData() throws {
        #expect(try strava.coachWithholds(run(-1, start: start)))
        #expect(try !strava.coachWithholds(run(1, start: start, source: "GARMIN")))
        #expect(try strava.coachWithholdsHistory(hasStravaActivities: false, hasSweptLoads: true))
        #expect(try !strava.coachWithholdsHistory(hasStravaActivities: false, hasSweptLoads: false))
    }
}
