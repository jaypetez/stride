import StrideEngine
import SwiftUI

/// Plan → Paces (IOS-127, Android `PlanPacesPage`): what each pace is and when to run it, where the fitness score comes
/// from, the same paces on a hot day, and time trials. It lays out the engine's text and works nothing out (ADR 0012).
/// While a check-in stops training the plan has no pages, so none of this is shown.
struct PlanPacesPageView: View {
    let model: PlanModel
    let saved: SavedPlan
    let onRebuild: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: FloodlitSpacing.large) {
            if let paces = model.paces(of: saved) {
                PlanPacesCard(paces: paces)
            } else {
                EmptyState(title: PlanPageText.noPaces, message: PlanPageText.noPacesText)
            }
            if let fitness = saved.fitness {
                FloodlitCard(title: PlanPacesText.fitnessTitle) {
                    CheckInLine(PlanPacesText.fitness(fitness))
                    if let paces = saved.paces, paces.vdotText != fitness.vdotText {
                        CheckInLine(PlanPacesText.planScore(paces.vdotText), isQuiet: true)
                    }
                    MethodsLink(.vdot)
                }
                .accessibilityElement(children: .contain)
                .accessibilityIdentifier(PlanPacesID.fitness)
            }
            if saved.paces != nil {
                PlanHeatCard(model: model, weather: model.paces(of: saved)?.weather)
            }
            PlanTrialsSection(
                model: model, trials: model.snapshot?.trials ?? [],
                onRebuild: saved.adapt.canReplan ? onRebuild : nil)
        }
        // Full screen, as the check-in: the text around an iPad form sheet is out of VoiceOver's reach.
        .fullScreenCover(isPresented: isFormOpen) {
            if let form = model.pacing.form, let snapshot = model.snapshot {
                TimeTrialSheet(form: form, today: snapshot.today, units: snapshot.units, model: model)
            }
        }
    }

    private var isFormOpen: Binding<Bool> {
        Binding(
            get: { model.pacing.form != nil && model.snapshot?.isStopped == false },
            set: { if !$0 { model.closeTrial() } })
    }
}

/// The five paces, slow to fast.
struct PlanPacesCard: View {
    let paces: PlanPaces

    var body: some View {
        FloodlitCard(title: PlanPacesText.title, subtitle: PlanPacesText.subtitle(paces.vdotText)) {
            VStack(alignment: .leading, spacing: FloodlitSpacing.large) {
                ForEach(paces.rows, id: \.zone) { row in
                    PlanPaceRow(row: row, unit: paces.unit, isByFeel: paces.weather?.heat.status == .tooHot)
                }
            }
            MethodsLink(.paces)
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(PlanPacesID.card)
    }
}

/// One pace: its name and range, where it sits next to the rest, and how it should feel. VoiceOver reads it as one.
struct PlanPaceRow: View {
    let row: PlanPace
    let unit: String
    /// Too hot to run by pace.
    let isByFeel: Bool

    var body: some View {
        SideBySide(spacing: FloodlitSpacing.medium) {
            ZoneBadge(letter: row.zone, zoneIndex: row.zoneIndex)
            VStack(alignment: .leading, spacing: FloodlitSpacing.xSmall) {
                SideBySide(alignment: .firstTextBaseline) {
                    CheckInLine(PlanPacesText.zone(row.zone), weight: .semiBold)
                    Text(value)
                        .font(StrideFont.display(NumeralScale.row))
                        .foregroundStyle(FloodlitColors.text.color)
                        .ownHeight()
                }
                lane
                CheckInLine(PlanPacesText.feel(row.zone), isQuiet: true)
                CheckInLine(detail, isQuiet: true)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(
            [PlanPacesText.zone(row.zone), value, PlanPacesText.feel(row.zone), detail].joined(separator: ", ")
        )
        .accessibilityIdentifier(PlanPacesID.pace(row.zone))
    }

    /// The pace to run now: slowed for the heat when one is entered, and none when it is too hot.
    var value: String {
        isByFeel ? PlanPacesText.byFeel : UnitText.unbroken("\(row.inHeat ?? row.range) \(unit)")
    }

    private var detail: String {
        isByFeel || row.inHeat != nil ? PlanPacesText.usual(row.range) : row.per400
    }

    /// The pace's place between the slowest and the fastest; decorative, the numbers say the same.
    private var lane: some View {
        GeometryReader { geometry in
            let width = geometry.size.width
            let span = max((row.to - row.from) * width, PlanChartSize.laneMinWidth)
            ZStack(alignment: .leading) {
                Capsule().fill(FloodlitColors.track.color)
                Capsule()
                    .fill(planZoneColor(row.zoneIndex))
                    .frame(width: span)
                    .offset(x: min(row.from * width, width - span))
            }
        }
        .frame(height: FloodlitSpacing.small)
        .accessibilityHidden(true)
    }
}

/// "Running in the heat?": the day's temperature and dew point slow every pace above, never the other way.
struct PlanHeatCard: View {
    let model: PlanModel
    let weather: PaceWeather?

    var body: some View {
        FloodlitCard {
            Toggle(isOn: Binding(get: { model.pacing.weather != nil }, set: { model.setHeat($0) })) {
                VStack(alignment: .leading, spacing: FloodlitSpacing.xxSmall) {
                    CheckInLine(PlanPacesText.heatTitle, weight: .semiBold)
                    CheckInLine(PlanPacesText.heatText, isQuiet: true)
                }
            }
            .tint(FloodlitColors.action.color)
            .frame(minHeight: Spacing.step10)
            .accessibilityIdentifier(PlanPacesID.heatSwitch)
            if let weather {
                DegreeStepper(
                    title: PlanPacesText.temperature, value: weather.tempText, less: PlanPacesText.cooler,
                    more: PlanPacesText.warmer,
                    onLess: weather.canCool ? { model.moveWeather(warmer: -1) } : nil,
                    onMore: weather.canWarm ? { model.moveWeather(warmer: 1) } : nil)
                DegreeStepper(
                    title: PlanPacesText.dewPoint, value: weather.dewPointText, less: PlanPacesText.drier,
                    more: PlanPacesText.damper,
                    onLess: weather.canDry ? { model.moveWeather(damper: -1) } : nil,
                    onMore: weather.canDampen ? { model.moveWeather(damper: 1) } : nil)
                CheckInLine(PlanPacesText.dewPointHint, isQuiet: true)
                VStack(alignment: .leading, spacing: FloodlitSpacing.xxSmall) {
                    CheckInLine(weather.heat.statusText, weight: .semiBold)
                    CheckInLine(weather.heat.note)
                }
                .accessibilityElement(children: .combine)
                .accessibilityIdentifier(PlanPacesID.heatResult)
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(PlanPacesID.heat)
        .onChange(of: weather?.heat.statusText) { _, status in
            if let status { model.announce(status) }
        }
    }
}

/// A temperature with a button on each side; one is off at its limit.
struct DegreeStepper: View {
    let title: String
    let value: String
    let less: String
    let more: String
    let onLess: (() -> Void)?
    let onMore: (() -> Void)?

    var body: some View {
        SideBySide(alignment: .center) {
            CheckInLine(title)
            HStack(spacing: FloodlitSpacing.small) {
                button(less, icon: "minus", action: onLess)
                Text(value)
                    .font(StrideFont.display(NumeralScale.row))
                    .foregroundStyle(FloodlitColors.text.color)
                    .frame(minWidth: Spacing.step10)
                    .accessibilityLabel("\(title), \(value)")
                button(more, icon: "plus", action: onMore)
            }
        }
    }

    private func button(_ label: String, icon: String, action: (() -> Void)?) -> some View {
        Button {
            action?()
        } label: {
            GlyphImage(.system(icon), size: 18)
                .foregroundStyle((action == nil ? FloodlitColors.textMuted : FloodlitColors.action).color)
                .frame(minWidth: Spacing.step10, minHeight: Spacing.step10)
                .background(FloodlitColors.control.color, in: Circle())
                .contentShape(Circle())
        }
        .buttonStyle(.floodlitPress)
        .disabled(action == nil)
        .accessibilityLabel(label)
        .accessibilityValue(value)
    }
}

/// The time trials logged so far, a button for another, and what the last change did, which stays until the next one.
struct PlanTrialsSection: View {
    let model: PlanModel
    let trials: [LoggedTimeTrial]
    /// Rebuilds the plan; nil when it cannot be rebuilt.
    let onRebuild: (() -> Void)?

    var body: some View {
        FloodlitCard(title: PlanPacesText.trials) {
            CheckInLine(PlanPacesText.trialsText, isQuiet: true)
            if let notice = model.pacing.notice {
                noticeView(notice)
            }
            ForEach(trials) { trial in
                row(trial)
            }
            StrideButton(PlanPacesText.add, icon: .system("stopwatch"), kind: .tonal) { model.openTrial() }
                .accessibilityIdentifier(PlanPacesID.add)
        }
        .accessibilityElement(children: .contain)
    }

    private func noticeView(_ notice: TimeTrialNotice) -> some View {
        VStack(alignment: .leading, spacing: FloodlitSpacing.xSmall) {
            CheckInLine(PlanPacesText.notice(notice), weight: .semiBold)
                .accessibilityIdentifier(PlanPacesID.notice)
            switch notice {
            case .saved:
                if let onRebuild {
                    StrideButton(PlanPacesText.rebuild, kind: .text, action: onRebuild)
                        .accessibilityIdentifier(PlanPacesID.rebuild)
                }
            case .changed, .removed:
                StrideButton(PlanPacesText.undo, kind: .text) { Task { await model.undoTrial() } }
                    .accessibilityIdentifier(PlanPacesID.undo)
            case .failed:
                EmptyView()
            }
        }
    }

    private func row(_ logged: LoggedTimeTrial) -> some View {
        let day = PlanDates.day(logged.trial.date)
        return SideBySide(alignment: .center) {
            VStack(alignment: .leading, spacing: FloodlitSpacing.xxSmall) {
                CheckInLine(PlanPacesText.line(logged.text), weight: .semiBold)
                CheckInLine(day, isQuiet: true)
            }
            .accessibilityElement(children: .combine)
            HStack(spacing: FloodlitSpacing.small) {
                button("pencil", PlanPacesText.changeLabel(logged.text.distance, day)) {
                    model.openTrial(logged.trial)
                }
                .accessibilityIdentifier(PlanPacesID.change(logged.id))
                button("trash", PlanPacesText.removeLabel(logged.text.distance, day)) {
                    Task { await model.removeTrial(logged.trial) }
                }
                .accessibilityIdentifier(PlanPacesID.remove(logged.id))
            }
        }
    }

    private func button(_ icon: String, _ label: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            GlyphImage(.system(icon), size: 20)
                .foregroundStyle(FloodlitColors.action.color)
                .frame(minWidth: Spacing.step10, minHeight: Spacing.step10)
                .contentShape(Rectangle())
        }
        .buttonStyle(.floodlitPress)
        .accessibilityLabel(label)
    }
}
