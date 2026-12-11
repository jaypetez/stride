import Foundation
import Testing

@testable import Stride

/// MAP-003: the "Hide start and finish" setting has the engine's four choices and wording, defaults to Off and
/// reads an unknown stored value as Off.
@Suite("Route privacy trim")
struct RouteTrimSettingTests {
    private func setting() throws -> RouteTrimSetting {
        let defaults = try #require(UserDefaults(suiteName: "RouteTrimSettingTests-\(UUID().uuidString)"))
        return RouteTrimSetting(defaults: defaults)
    }

    @Test("Same title and choices as web and Android")
    func wording() {
        #expect(RouteTrimSetting.title == "Hide start and finish")
        #expect(RouteTrimSetting.choices.map(\.label) == ["Off", "200 m", "500 m", "1 km"])
        #expect(RouteTrimSetting.choices.map(\.metres) == [0, 200, 500, 1000])
    }

    @Test("Off by default, a choice is kept, anything else reads as Off")
    func storage() throws {
        let trim = try setting()
        #expect(trim.metres == 0)
        trim.metres = 500
        #expect(trim.metres == 500)
        trim.defaults.set(300, forKey: RouteTrimSetting.storageKey)
        #expect(trim.metres == 0)
    }
}
