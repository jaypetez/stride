import Foundation
import Observation
import StrideEngine
import SwiftUI

/// Loads one of the pages opened from Progress off the main thread (IOS-133). As ``ProgressModel``: after a new answer to
/// "How do you feel?" nothing of before it stays on the screen, two views that ask at the same event share one load, and
/// a page that comes back reads again only when something has changed.
@MainActor
@Observable
final class ReviewLoader<Page: Sendable> {
    enum Phase: Equatable {
        case loading
        /// The rows could not be read: an error with "Try again".
        case failed
        case ready
    }

    typealias Make = @Sendable (ReviewSnapshot) throws -> Page

    private(set) var phase: Phase = .loading
    private(set) var page: Page?
    /// How often the rows were read.
    @ObservationIgnored private(set) var reads = 0
    @ObservationIgnored private var shown: LoadRevision?
    /// Counts the loads, so that a slow one never replaces what a later one read.
    @ObservationIgnored private var started = 0
    @ObservationIgnored private var running: RunningLoad?
    @ObservationIgnored private var reading: Task<Result<Page, any Error>, Never>?
    @ObservationIgnored private var make: Make
    @ObservationIgnored private let source: FitnessSource

    init(source: FitnessSource, make: @escaping Make) {
        self.source = source
        self.make = make
    }

    /// Loads, or waits for a load that already runs over the same rows.
    func load() async {
        let revision = source.revision()
        if let running, running.revision == revision {
            await running.task.value
        } else {
            await start(revision)
        }
    }

    /// Loads another page, such as another week, in place of the one shown and of one that is loading.
    func load(_ make: @escaping Make) async {
        self.make = make
        await start(source.revision())
    }

    /// Loads unless what is shown is of now.
    func loadIfOld() async {
        if phase != .ready || shown != source.revision() {
            await load()
        }
    }

    /// After a failure: back to loading, then load again.
    func retry() async {
        phase = .loading
        await load()
    }

    /// Loads on the calling thread: previews and snapshot tests.
    func loadNow() {
        started += 1
        reading?.cancel()
        running = nil
        let revision = source.revision()
        let source = source
        let make = make
        apply(Result { try make(try source.reviewSnapshot()) }, revision)
    }

    private func start(_ revision: LoadRevision) async {
        started += 1
        let mine = started
        reading?.cancel()
        hide(before: revision)
        let task = Task { await read(mine, revision) }
        running = RunningLoad(revision: revision, task: task)
        await task.value
    }

    private func read(_ mine: Int, _ first: LoadRevision) async {
        var revision = first
        while mine == started {
            reads += 1
            let source = source
            let make = make
            let reading = Task.detached(priority: .userInitiated) {
                Result { try make(try source.reviewSnapshot()) }
            }
            self.reading = reading
            let result = await reading.value
            guard mine == started else { return }
            // Answered while this load ran: it may have been read under the answer before.
            let now = source.revision()
            if now.checkIn != revision.checkIn {
                hide(before: now)
                revision = now
                running?.revision = now
                continue
            }
            running = nil
            self.reading = nil
            apply(result, revision)
            return
        }
    }

    /// Takes away what was read under another answer.
    private func hide(before revision: LoadRevision) {
        guard let shown, shown.checkIn != revision.checkIn else { return }
        self.shown = nil
        page = nil
        phase = .loading
    }

    private func apply(_ result: Result<Page, any Error>, _ revision: LoadRevision) {
        switch result {
        case .success(let loaded):
            page = loaded
            shown = revision
            phase = .ready
        case .failure:
            page = nil
            shown = nil
            phase = .failed
        }
    }
}

/// A page of a ``ReviewLoader``: its content, a placeholder while it loads, or an error.
struct LoadedPage<Page: Sendable, Content: View>: View {
    let loader: ReviewLoader<Page>
    @ViewBuilder let content: (Page) -> Content

    var body: some View {
        Group {
            if let page = loader.page {
                content(page)
            } else if loader.phase == .failed {
                ErrorState(message: ProgressText.failedMessage, title: ProgressText.failedTitle) {
                    Task { await loader.retry() }
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else {
                FloodlitPage {
                    SkeletonScreen(label: ProgressText.loading)
                }
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
        .background(FloodlitColors.background.color.ignoresSafeArea())
        .navigationBarTitleDisplayMode(.inline)
    }
}
