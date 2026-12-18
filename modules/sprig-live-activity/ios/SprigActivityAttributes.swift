import ActivityKit
import Foundation

// The Live Activity's data model. ActivityKit matches the app's and the
// widget extension's copies by type name and Codable shape, so this file
// exists twice, byte for byte: here and in
// modules/sprig-live-activity/ios/SprigActivityAttributes.swift
// (__tests__/live-activity.test.ts keeps the two in sync).
//
// Display text is localised in JS (constants/translations.ts) and sent
// along, because the extension has no access to the app's language choice.
public struct SprigActivityAttributes: ActivityAttributes {
  public struct ContentState: Codable, Hashable {
    // focus | paused | away | break | done | wilted
    public var phase: String
    // Live countdown target; nil shows `remainingSeconds` frozen (paused).
    public var endsAt: Date?
    // When the current countdown started, for the progress bar.
    public var startedAt: Date?
    public var remainingSeconds: Int
    // 0...1 plant growth at the last update.
    public var progress: Double
    public var title: String
    public var detail: String
    // Shown once the content went stale (away: the grace period ran out).
    public var staleTitle: String
  }

  // focus | break
  public var kind: String
  public var name: String
}
