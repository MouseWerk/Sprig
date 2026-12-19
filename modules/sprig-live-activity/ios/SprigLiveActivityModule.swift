import ActivityKit
import ExpoModulesCore
import UIKit

struct ActivityStateRecord: Record {
  @Field var phase: String = "focus"
  // Epoch milliseconds, as JS hands them over.
  @Field var endsAt: Double?
  @Field var startedAt: Double?
  @Field var remainingSeconds: Int = 0
  @Field var progress: Double = 0
  @Field var title: String = ""
  @Field var detail: String = ""
  @Field var staleTitle: String = ""
  // When iOS should treat the content as outdated (epoch ms).
  @Field var staleAt: Double?

  var content: SprigActivityAttributes.ContentState {
    SprigActivityAttributes.ContentState(
      phase: phase,
      endsAt: endsAt.map { Date(timeIntervalSince1970: $0 / 1000) },
      startedAt: startedAt.map { Date(timeIntervalSince1970: $0 / 1000) },
      remainingSeconds: remainingSeconds,
      progress: progress,
      title: title,
      detail: detail,
      staleTitle: staleTitle)
  }

  var activityContent: ActivityContent<SprigActivityAttributes.ContentState> {
    ActivityContent(state: content, staleDate: staleAt.map { Date(timeIntervalSince1970: $0 / 1000) })
  }
}

public class SprigLiveActivityModule: Module {
  private var terminateObserver: NSObjectProtocol?

  public func definition() -> ModuleDefinition {
    Name("SprigLiveActivity")

    OnCreate {
      // A previous run that was killed can leave its activity behind; no
      // session survives a relaunch, so clear them out.
      Task { await Self.endAll(immediately: true) }
      // Ending the app from the switcher while it is in the foreground (or
      // kept alive by ambient sounds) gives us this last chance.
      terminateObserver = NotificationCenter.default.addObserver(
        forName: UIApplication.willTerminateNotification, object: nil, queue: nil
      ) { _ in
        let done = DispatchSemaphore(value: 0)
        Task.detached {
          await Self.endAll(immediately: true)
          done.signal()
        }
        _ = done.wait(timeout: .now() + 2)
      }
    }

    OnDestroy {
      if let observer = terminateObserver {
        NotificationCenter.default.removeObserver(observer)
      }
    }

    Function("areActivitiesEnabled") { () -> Bool in
      ActivityAuthorizationInfo().areActivitiesEnabled
    }

    AsyncFunction("start") { (kind: String, name: String, state: ActivityStateRecord) async throws -> String in
      // One activity at a time: a new session replaces whatever was showing.
      await Self.endAll(immediately: true)
      let activity = try Activity.request(
        attributes: SprigActivityAttributes(kind: kind, name: name),
        content: state.activityContent,
        pushType: nil)
      return activity.id
    }

    AsyncFunction("update") { (id: String, state: ActivityStateRecord) async -> Bool in
      guard let activity = Self.find(id) else { return false }
      await activity.update(state.activityContent)
      return true
    }

    // Shows the final state for `dismissAfterSeconds` (0 = remove at once).
    AsyncFunction("end") { (id: String, state: ActivityStateRecord?, dismissAfterSeconds: Double) async -> Void in
      guard let activity = Self.find(id) else { return }
      let policy: ActivityUIDismissalPolicy = dismissAfterSeconds <= 0
        ? .immediate
        : .after(Date().addingTimeInterval(dismissAfterSeconds))
      await activity.end(state?.activityContent, dismissalPolicy: policy)
    }

    AsyncFunction("endAll") { () async -> Void in
      await Self.endAll(immediately: true)
    }
  }

  private static func find(_ id: String) -> Activity<SprigActivityAttributes>? {
    Activity<SprigActivityAttributes>.activities.first { $0.id == id }
  }

  private static func endAll(immediately: Bool) async {
    for activity in Activity<SprigActivityAttributes>.activities {
      await activity.end(nil, dismissalPolicy: immediately ? .immediate : .default)
    }
  }
}
