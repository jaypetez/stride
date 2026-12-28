import Foundation
import GRDB
import StrideEngine

// Time trials between the store and the engine (IOS-127, Android `RaceInputsRepository`).

extension TimeTrial {
    init(_ record: TimeTrialRecord) {
        self.init(
            id: record.id, date: record.date, distanceM: record.distanceM, timeSec: record.timeSec,
            altitudeM: record.altitudeM, tempC: record.tempC, dewPointC: record.dewPointC)
    }
}

extension TimeTrialRecord {
    init(_ trial: TimeTrial, createdAt: String) {
        self.init(
            id: trial.id, date: trial.date, distanceM: trial.distanceM, timeSec: trial.timeSec,
            altitudeM: trial.altitudeM, tempC: trial.tempC, dewPointC: trial.dewPointC, createdAt: createdAt)
    }
}

extension StrideStore {
    /// What the runner typed in that their fitness score is worked out from.
    func vdotInputs() throws -> VdotUserInputs {
        let conditions = try raceConditions().map { row in
            (
                String(row.activityId),
                RaceConditions(altitudeM: row.altitudeM, tempC: row.tempC, dewPointC: row.dewPointC)
            )
        }
        return VdotUserInputs(
            timeTrials: try timeTrials().map(TimeTrial.init),
            raceConditions: Dictionary(conditions, uniquingKeysWith: { first, _ in first }))
    }

    /// Stores `trial` in place of the one with `oldId`, in one step. False, and nothing changes, when `trial` is another
    /// one already stored. Undo is the same call the other way round.
    func replaceTimeTrial(_ oldId: String, with trial: TimeTrial, now: String) throws -> Bool {
        try write { db in
            if trial.id != oldId, try TimeTrialRecord.exists(db, key: trial.id) { return false }
            let created = try TimeTrialRecord.fetchOne(db, key: oldId)?.createdAt ?? now
            _ = try TimeTrialRecord.deleteOne(db, key: oldId)
            try TimeTrialRecord(trial, createdAt: created).save(db)
            return true
        }
    }
}
