import Foundation
import StrideEngine
import SwiftUI
import Synchronization
import Testing
import UIKit

@testable import Stride

/// The store that is open, which a test can change as entering the demo does.
final class SwitchedStore: Sendable {
    private let open: Mutex<StrideStore>

    init(_ store: StrideStore) { open = Mutex(store) }

    var store: StrideStore {
        get { open.withLock { $0 } }
        set { open.withLock { $0 = newValue } }
    }
}

/// The sheet of "How did it feel?" as one window keeps it: above the layouts, and open again for what came too late.
@MainActor
@Suite("The sheet for how a run felt")
struct RunFeelSheetsTests {
    private static let clock = StrideClock.pinned(at: PlanFixture.now, zone: .gmt)

    /// The sheets over the demo's runs as the runner's own, and two runs of the last days.
    @MainActor
    private struct Made {
        let sheets: RunFeelSheets
        let checkIns: CheckInStore
        let switched: SwitchedStore
        let runs: [Int64]
        var isStopped: Bool { checkIns.summary(.real, clock: RunFeelSheetsTests.clock).stopped }
    }

    private static func made() throws -> Made {
        let rows = try StrideStore.inMemory(.real)
        try DemoMode.load(into: rows, today: PlanFixture.today, fallbackZone: .gmt)
        let months = try RunsLoader.list(context: RunsFixture.context(rows)).months
        let runs = Array(months.flatMap(\.rows).map(\.id).prefix(2))
        try #require(runs.count == 2)
        let checkIns = CheckInStore()
        let switched = SwitchedStore(rows)
        let store = RunFeelStore(store: { switched.store }, clock: clock, checkIns: checkIns)
        return Made(sheets: RunFeelSheets(store: store), checkIns: checkIns, switched: switched, runs: runs)
    }

    @Test("What is typed stays with the run until the sheet is gone")
    func draft() async throws {
        let made = try Self.made()
        let (sheets, runs) = (made.sheets, made.runs)
        await sheets.model(runs[0]).load(runs[0])
        sheets.open(runs[0])
        sheets.current?.draft.note = "Windy"
        // A new card on another layout asks for the same model and reads the answer again.
        await sheets.model(runs[0]).load(runs[0])
        #expect(sheets.isOpen && sheets.current?.draft.note == "Windy")
        await sheets.save(effort: 5, note: "Windy")
        #expect(!sheets.isOpen && sheets.saves == 1 && !sheets.dismissed())
        sheets.open(runs[1])
        #expect(sheets.current?.draft == RunFeelDraft(), "never the last run's")
    }

    @Test("Save and then Close at once: the question opens the sheet again", arguments: [true, false])
    func closedBeforeTheResult(isGoneFirst: Bool) async throws {
        let made = try Self.made()
        let (sheets, runs) = (made.sheets, made.runs)
        sheets.open(runs[0])
        let saving = Task { await sheets.save(effort: nil, note: "I fainted") }
        sheets.close()
        if isGoneFirst { sheets.dismissed() }
        await saving.value
        if !isGoneFirst { #expect(!sheets.isOpen && sheets.dismissed()) }
        #expect(sheets.isOpen && sheets.current?.asking != nil)
        #expect(made.isStopped)

        await sheets.answer(had: false)
        #expect(!sheets.isOpen && !made.isStopped)
        #expect(!sheets.dismissed())
    }

    @Test("A question that was seen and closed does not come back")
    func seen() async throws {
        let made = try Self.made()
        let (sheets, runs) = (made.sheets, made.runs)
        sheets.open(runs[0])
        await sheets.save(effort: nil, note: "I fainted")
        #expect(sheets.isOpen && sheets.current?.asking != nil)
        sheets.close()
        #expect(!sheets.dismissed() && !sheets.isOpen)
        sheets.open(runs[0])
        #expect(sheets.current?.asking == nil && made.isStopped)
    }

    @Test("The question about one run waits for the sheet of another")
    func anotherRun() async throws {
        let made = try Self.made()
        let (sheets, runs) = (made.sheets, made.runs)
        sheets.open(runs[0])
        let saving = Task { await sheets.save(effort: nil, note: "I fainted") }
        await Task.yield()
        sheets.close()
        sheets.dismissed()
        sheets.open(runs[1])
        sheets.current?.draft.note = "Windy"
        await saving.value
        #expect(sheets.run == runs[1] && sheets.current?.draft.note == "Windy", "nothing typed is taken away")
        sheets.close()
        #expect(sheets.dismissed())
        #expect(sheets.run == runs[0] && sheets.isOpen && sheets.current?.asking != nil)
    }

    @Test("After Delete all data nothing typed is left, also not of a save that was still running")
    func forgetAll() async throws {
        let made = try Self.made()
        let (sheets, runs) = (made.sheets, made.runs)
        sheets.open(runs[0])
        await sheets.save(effort: 11, note: "Zebra crossing")
        #expect(sheets.current?.unsaved?.note == "Zebra crossing")
        let saving = Task { await sheets.save(effort: nil, note: "I fainted") }
        await Task.yield()
        sheets.forgetAll()
        await saving.value
        #expect(!sheets.isOpen && sheets.run == nil && !sheets.dismissed())
        sheets.open(runs[0])
        #expect(sheets.isOpen && sheets.current?.hasNews == false && sheets.current?.unsaved == nil)
        #expect(sheets.current?.draft == RunFeelDraft())
    }

    @Test("What was typed in the demo is not there for the runner's own run of the same id")
    func theOtherSide() async throws {
        let made = try Self.made()
        let (sheets, runs) = (made.sheets, made.runs)
        sheets.open(runs[0])
        await sheets.save(effort: 11, note: "Zebra crossing")
        sheets.close()
        sheets.dismissed()
        sheets.forgetOtherSide()
        #expect(sheets.model(runs[0]).unsaved != nil, "still the same side")
        made.switched.store = try StrideStore.inMemory(.demo)
        sheets.forgetOtherSide()
        #expect(sheets.model(runs[0]).unsaved == nil && sheets.forgotten == 1)
    }

    /// A large iPhone that is turned, or an iPad window that is made wider: the tab bar goes and the sidebar comes.
    @Test("The shell keeps the open sheet when its layout changes")
    func survivesTheSizeClass() async throws {
        let navigation = AppNavigation()
        let controller = UIHostingController(rootView: NavigationShell(navigation: navigation))
        controller.traitOverrides.horizontalSizeClass = .compact
        let scene = try #require(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let window = UIWindow(windowScene: scene)
        window.rootViewController = controller
        window.makeKeyAndVisible()
        defer { window.isHidden = true }
        controller.view.layoutIfNeeded()

        navigation.runFeel.open(1)
        navigation.runFeel.current?.draft.note = "Windy"
        for _ in 0..<500 where controller.presentedViewController == nil {
            try await Task.sleep(for: .milliseconds(10))
        }
        let sheet = try #require(controller.presentedViewController)
        #expect(Self.holds(UITabBarController.self, in: controller), "the tab bar before")
        #expect(!Self.holds(UISplitViewController.self, in: controller))
        controller.traitOverrides.horizontalSizeClass = .regular
        controller.view.layoutIfNeeded()
        for _ in 0..<500 where !Self.holds(UISplitViewController.self, in: controller) {
            try await Task.sleep(for: .milliseconds(10))
        }
        #expect(Self.holds(UISplitViewController.self, in: controller), "the sidebar after")
        #expect(!Self.holds(UITabBarController.self, in: controller))
        // Long enough for a sheet that belonged to the old layout to go.
        try await Task.sleep(for: .seconds(2))
        #expect(controller.presentedViewController === sheet && !sheet.isBeingDismissed)
        #expect(navigation.runFeel.isOpen && navigation.runFeel.current?.draft.note == "Windy")
    }

    /// Whether a controller of `kind` is shown in `controller`; what is presented over it does not count.
    private static func holds(_ kind: UIViewController.Type, in controller: UIViewController) -> Bool {
        controller.children.contains { $0.isKind(of: kind) || holds(kind, in: $0) }
    }

    @Test("Each save that fails is said, a second one too")
    func failures() async throws {
        let made = try Self.made()
        let (sheets, runs) = (made.sheets, made.runs)
        sheets.open(runs[0])
        for count in 1...2 {
            await sheets.save(effort: 11, note: nil)
            #expect(sheets.failures == count && sheets.isOpen && sheets.current?.failed == true)
        }
    }
}
