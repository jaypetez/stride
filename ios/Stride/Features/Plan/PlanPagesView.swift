import StrideEngine
import SwiftUI

/// The saved plan (Android `PlanScreen`): This week, Season and Paces behind one switch. On regular width wide enough
/// for two panes the agenda of the whole plan stays beside them (IOS-060): its selection, which the arrow keys move, is
/// the day whose steps This week shows.
struct PlanPagesView: View {
    let model: PlanModel
    let saved: SavedPlan
    let page: PlanPage
    let onRebuild: () -> Void
    @Environment(\.horizontalSizeClass) private var sizeClass
    @State private var picked: PlanDayKey?
    @State private var scroll = ScrollPosition(edge: .top)
    @AccessibilityFocusState private var isOnWeekTitle: Bool

    var body: some View {
        if sizeClass == .regular {
            GeometryReader { geometry in
                if WideLayout.splits(sizeClass, width: geometry.size.width) {
                    split
                } else {
                    column(picked: nil)
                }
            }
        } else {
            column(picked: nil)
        }
    }

    private var split: some View {
        HStack(spacing: 0) {
            PlanAgendaList(view: saved.view, opensAt: shownDay, selection: selection)
                .frame(width: WideLayout.listWidth)
            Divider()
            column(picked: shownDay)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .accessibilityElement(children: .contain)
                .accessibilityIdentifier(PlanID.detail)
        }
    }

    private func column(picked: PlanDayKey?) -> some View {
        FloodlitPage(subtitle: saved.line) {
            FloodlitSwitch(
                segments: PlanSegment.allCases.map {
                    SwitchSegment(value: $0, label: $0.label, id: PlanID.segment($0))
                },
                selected: model.segment, groupLabel: PlanPageText.views
            ) { model.segment = $0 }
            switch model.segment {
            case .week:
                PlanWeekPageView(
                    saved: saved, page: page, weekNumber: picked?.week ?? model.shownWeek(of: saved),
                    isBusy: model.replanning, message: model.adaptMessage, actions: actions, picked: picked)
            case .season:
                if let season = saved.season {
                    PlanSeasonPageView(
                        season: season, page: page, onWeek: openWeek,
                        onSafety: { model.safetyOpen = true })
                }
            case .paces:
                PlanPacesPageView(model: model, saved: saved, onRebuild: onRebuild)
            }
        }
        // The three views share this page's scrolling: each opens at its top.
        .scrollPosition($scroll)
        .onChange(of: model.segment) { scroll.scrollTo(edge: .top) }
    }

    /// Opens `week` from the season, with VoiceOver on its title.
    private func openWeek(_ week: Int) {
        model.openWeek(week, of: saved)
        Task {
            // The week has to be on the page before it can take the focus.
            try? await Task.sleep(for: .milliseconds(300))
            isOnWeekTitle = true
        }
    }

    /// The day beside the agenda: the one picked while its week is still the one on show, else where that week opens.
    private var shownDay: PlanDayKey? {
        let week = model.shownWeek(of: saved)
        return picked.flatMap { $0.week == week ? $0 : nil } ?? PlanDayKey.opening(in: saved.view, week: week)
    }

    /// The agenda's day. None while Season or Paces is open, so that a tap on any day opens it in This week.
    private var selection: Binding<PlanDayKey?> {
        Binding(
            get: { model.segment == .week ? shownDay : nil },
            set: { key in
                guard let key else { return }
                picked = key
                model.openWeek(key.week, of: saved)
            })
    }

    private var actions: PlanWeekActions {
        PlanWeekActions(
            onWeek: { model.showWeek($0, of: saved) },
            onUndo: { Task { await model.undo() } },
            onCheckIn: { model.setCheckInOpen(true) },
            onSafety: { model.safetyOpen = true },
            onMark: { key, action in Task { await model.mark(key, action: action) } },
            hold: model.holdActions, titleFocus: $isOnWeekTitle)
    }
}

extension SavedPlan {
    /// The race's own name, else its distance; nil for a plan to build fitness.
    private var race: String? {
        guard !view.isBuild else { return nil }
        return page?.raceName ?? view.customDistanceText
            ?? RaceDistance(rawValue: view.distance).map(PlanText.distance) ?? view.distance
    }

    /// "10K plan", "12-week fitness plan".
    var name: String { race.map(PlanPageText.racePlan) ?? PlanPageText.fitnessPlan(view.weekCount) }

    /// "Sun 7 Mar · Goal 45:00", or how long a fitness plan runs. A race a check-in holds has no time to chase.
    var line: String? {
        if view.isBuild { return view.endDate.map { PlanPageText.until(PlanDates.day($0)) } }
        let goal = page?.hero.subject == .heldRace ? nil : view.goalTimeText.map(PlanPageText.goal)
        let parts = [view.raceDate.map { PlanDates.day($0) }, goal].compactMap { $0 }
        return parts.isEmpty ? nil : parts.joined(separator: " · ")
    }
}

/// A check-in has stopped training (Android `PausedPage`): what stopped it and what ends it, and no session, date, pace
/// or target of the plan, in place of all three pages.
struct PlanPausedView: View {
    let checkIn: CheckInSummary
    let canTakeBack: Bool
    let hasPlan: Bool
    let actions: CheckInHoldActions

    var body: some View {
        FloodlitPage {
            VStack(alignment: .leading, spacing: FloodlitSpacing.large) {
                CheckInCards(checkIn: checkIn, canTakeBack: canTakeBack, actions: actions)
                FloodlitCard(title: PlanPageText.pausedTitle) {
                    CheckInLine(hasPlan ? PlanPageText.pausedText : PlanPageText.pausedNone)
                }
            }
            .accessibilityElement(children: .contain)
            .accessibilityIdentifier(PlanID.paused)
        }
    }
}

/// Everything else the plan can do, in one menu: the calendar and the watch, a rebuild, one undo, and delete. While
/// training is stopped only delete is left.
struct PlanMenu: View {
    let saved: SavedPlan
    let today: String
    let isStopped: Bool
    let isBusy: Bool
    let context: PlanContext
    let onRebuild: () -> Void
    let onUndo: () -> Void
    let onDelete: () -> Void

    var body: some View {
        if isStopped {
            Menu {
                delete
            } label: {
                Label(PlanPageText.more, systemImage: "ellipsis.circle")
            }
            .accessibilityIdentifier(PlanExportID.menu)
        } else {
            PlanExportMenu(
                planId: saved.planId, revision: saved.revision, today: today, checkIn: saved.checkIn, context: context
            ) {
                Divider()
                // Older plans have no steps to rebuild from.
                if saved.adapt.canReplan {
                    Button(PlanPageText.rebuild, systemImage: "arrow.triangle.2.circlepath", action: onRebuild)
                        .disabled(isBusy)
                        .accessibilityIdentifier(PlanID.replanNow)
                }
                if saved.adapt.canUndo, saved.page?.changes.mayUndo == true {
                    Button(PlanPageText.undoLast, systemImage: "arrow.uturn.backward", action: onUndo)
                        .disabled(isBusy)
                        .accessibilityIdentifier(PlanID.undo)
                }
                delete
            }
        }
    }

    private var delete: some View {
        Button(PlanPageText.delete, systemImage: "trash", role: .destructive, action: onDelete)
            .accessibilityIdentifier(PlanID.delete)
    }
}
