import ActivityKit
import SwiftUI
import WidgetKit

// Calm green on slate, from constants/theme.ts: success green for the plant
// and progress, slate for soil and tracks. The Dynamic Island is always dark,
// so it uses the dark-theme shades.
private enum Palette {
  static let greenDark = Color(red: 0x4a / 255, green: 0xde / 255, blue: 0x80 / 255)   // #4ade80
  static let greenLight = Color(red: 0x15 / 255, green: 0x80 / 255, blue: 0x3d / 255)  // #15803d
  static let soilDark = Color(red: 0x33 / 255, green: 0x41 / 255, blue: 0x55 / 255)    // slate-700
  static let soilLight = Color(red: 0xe2 / 255, green: 0xe8 / 255, blue: 0xf0 / 255)   // slate-200
  static let wilted = Color(red: 0xa8 / 255, green: 0xa2 / 255, blue: 0x9e / 255)      // as on the focus screen

  static func green(_ scheme: ColorScheme) -> Color { scheme == .dark ? greenDark : greenLight }
  static func soil(_ scheme: ColorScheme) -> Color { scheme == .dark ? soilDark : soilLight }
}

private typealias State = SprigActivityAttributes.ContentState

private extension State {
  var isLive: Bool { endsAt != nil && (phase == "focus" || phase == "away" || phase == "break") }
  func isWilted(stale: Bool) -> Bool { phase == "wilted" || (phase == "away" && stale) }
  func headline(stale: Bool) -> String { phase == "away" && stale ? staleTitle : title }
}

private func clock(_ seconds: Int) -> String {
  let s = max(0, seconds)
  return String(format: "%d:%02d", s / 60, s % 60)
}

// Counts down on its own between updates; frozen while paused.
private struct TimerText: View {
  let state: State
  let stale: Bool

  var body: some View {
    if state.isLive, !stale, let end = state.endsAt {
      let start = min(state.startedAt ?? end, end)
      Text(timerInterval: start...end, countsDown: true, showsHours: false)
    } else if state.phase == "paused" {
      Text(clock(state.remainingSeconds))
    } else {
      Text("")
    }
  }
}

private struct ProgressBar: View {
  let state: State
  let tint: Color

  var body: some View {
    Group {
      if state.isLive, state.phase != "away", let end = state.endsAt, let start = state.startedAt, start < end {
        ProgressView(timerInterval: start...end, countsDown: false) {
          EmptyView()
        } currentValueLabel: {
          EmptyView()
        }
      } else {
        ProgressView(value: min(1, max(0, state.progress)))
      }
    }
    .tint(tint)
    .labelsHidden()
  }
}

// The plant, or a symbol where a plant would say the wrong thing.
private struct PhaseIcon: View {
  let state: State
  let stale: Bool
  let green: Color
  let soil: Color

  var body: some View {
    switch state.phase {
    case "break":
      Image(systemName: "cup.and.saucer.fill").resizable().scaledToFit().foregroundStyle(green).padding(4)
    default:
      PlantView(
        progress: state.phase == "done" ? 1 : state.progress,
        wilted: state.isWilted(stale: stale),
        color: state.isWilted(stale: stale) ? Palette.wilted : green,
        soil: soil)
    }
  }
}

private struct LockScreenView: View {
  let context: ActivityViewContext<SprigActivityAttributes>
  @Environment(\.colorScheme) private var scheme

  var body: some View {
    let state = context.state
    let stale = context.isStale
    let green = Palette.green(scheme)
    VStack(alignment: .leading, spacing: 10) {
      HStack(alignment: .center, spacing: 12) {
        PhaseIcon(state: state, stale: stale, green: green, soil: Palette.soil(scheme))
          .frame(width: 52, height: 52)
        VStack(alignment: .leading, spacing: 2) {
          Text(state.headline(stale: stale))
            .font(.headline)
            .lineLimit(1)
          Text(state.detail)
            .font(.subheadline)
            .foregroundStyle(.secondary)
            .lineLimit(1)
        }
        Spacer(minLength: 8)
        if state.phase == "paused" {
          Image(systemName: "pause.fill").foregroundStyle(.secondary)
        }
        TimerText(state: state, stale: stale)
          .font(.system(.title, design: .rounded).weight(.semibold))
          .monospacedDigit()
          .multilineTextAlignment(.trailing)
          .frame(maxWidth: 110, alignment: .trailing)
      }
      if !state.isWilted(stale: stale) && state.phase != "done" {
        ProgressBar(state: state, tint: green)
      }
    }
    .padding(16)
    .activityBackgroundTint(nil)
    .activitySystemActionForegroundColor(green)
  }
}

struct SprigLiveActivity: Widget {
  var body: some WidgetConfiguration {
    ActivityConfiguration(for: SprigActivityAttributes.self) { context in
      LockScreenView(context: context)
    } dynamicIsland: { context in
      let state = context.state
      let stale = context.isStale
      let green = Palette.greenDark
      let soil = Palette.soilDark
      return DynamicIsland {
        DynamicIslandExpandedRegion(.leading) {
          PhaseIcon(state: state, stale: stale, green: green, soil: soil)
            .frame(width: 46, height: 46)
            .padding(.leading, 4)
        }
        DynamicIslandExpandedRegion(.trailing) {
          TimerText(state: state, stale: stale)
            .font(.system(.title2, design: .rounded).weight(.semibold))
            .monospacedDigit()
            .multilineTextAlignment(.trailing)
            .foregroundStyle(green)
            .frame(maxWidth: 96, maxHeight: .infinity, alignment: .trailing)
            .padding(.trailing, 4)
        }
        DynamicIslandExpandedRegion(.center) {
          VStack(spacing: 2) {
            Text(state.headline(stale: stale))
              .font(.headline)
              .lineLimit(1)
            Text(state.detail)
              .font(.subheadline)
              .foregroundStyle(.secondary)
              .lineLimit(1)
          }
        }
        DynamicIslandExpandedRegion(.bottom) {
          if !state.isWilted(stale: stale) && state.phase != "done" {
            ProgressBar(state: state, tint: green)
              .padding(.horizontal, 8)
              .padding(.top, 4)
          }
        }
      } compactLeading: {
        PhaseIcon(state: state, stale: stale, green: green, soil: soil)
          .frame(width: 24, height: 24)
      } compactTrailing: {
        Group {
          if state.phase == "paused" {
            Image(systemName: "pause.fill")
          } else if state.isLive && !stale {
            TimerText(state: state, stale: stale)
          } else if state.isWilted(stale: stale) {
            Image(systemName: "exclamationmark")
          } else {
            Image(systemName: "checkmark")
          }
        }
        .font(.system(.body, design: .rounded).weight(.semibold))
        .monospacedDigit()
        .multilineTextAlignment(.trailing)
        .foregroundStyle(green)
        .frame(maxWidth: 48, alignment: .trailing)
      } minimal: {
        PhaseIcon(state: state, stale: stale, green: green, soil: soil)
          .frame(width: 22, height: 22)
      }
      .keylineTint(green)
    }
  }
}

@main
struct SprigActivityBundle: WidgetBundle {
  var body: some Widget {
    SprigLiveActivity()
  }
}
