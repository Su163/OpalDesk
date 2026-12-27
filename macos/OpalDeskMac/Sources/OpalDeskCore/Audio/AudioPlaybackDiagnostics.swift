import Foundation

/// Interval-only counters. The snapshot never contains sound, device identity or packet contents.
struct AudioPlaybackDiagnostics: Sendable {
    var received: UInt64 = 0
    var scheduled: UInt64 = 0
    var completed: UInt64 = 0
    var mutedSkipped: UInt64 = 0
    var unconfiguredDropped: UInt64 = 0
    var backlogDropped: UInt64 = 0
    var decodeFailed: UInt64 = 0
    var outputDropped: UInt64 = 0
    var queueEmptyTransitions: UInt64 = 0
    var discardedOnReset: UInt64 = 0
    var notifications: UInt64 = 0
    var redundantNotifications: UInt64 = 0
    var routeRebuilds: UInt64 = 0
    var routeRebuildFailures: UInt64 = 0
    var maxArrivalGapNs: UInt64 = 0
    var maxDecodeQueueWaitNs: UInt64 = 0
    var peakPending: Int = 0

    mutating func recordArrival(_ arrivalNs: UInt64, previous: UInt64?, processingNs: UInt64) {
        received += 1
        if let previous, arrivalNs >= previous {
            maxArrivalGapNs = max(maxArrivalGapNs, arrivalNs - previous)
        }
        if processingNs >= arrivalNs {
            maxDecodeQueueWaitNs = max(maxDecodeQueueWaitNs, processingNs - arrivalNs)
        }
    }

    mutating func recordSchedule(pending: Int) {
        scheduled += 1
        peakPending = max(peakPending, pending)
    }

    mutating func recordCompletion(pending: Int, muted: Bool) {
        completed += 1
        // Empty-queue transitions are an underrun indicator, not proof of an audible glitch:
        // the source may intentionally suppress quiet content.
        if pending == 0 && !muted { queueEmptyTransitions += 1 }
    }

    var hasActivity: Bool {
        received > 0 || completed > 0 || discardedOnReset > 0 || notifications > 0
    }

    func summary(pending: Int, muted: Bool) -> String {
        let nsPerMs: UInt64 = 1_000_000
        return "Audio pipeline received=\(received) scheduled=\(scheduled) completed=\(completed)"
            + " maxArrivalGapMs=\(maxArrivalGapNs / nsPerMs) maxDecodeQueueWaitMs=\(maxDecodeQueueWaitNs / nsPerMs)"
            + " pending=\(pending) peakPending=\(peakPending) queueEmpty=\(queueEmptyTransitions)"
            + " muted=\(muted) mutedSkipped=\(mutedSkipped) unconfiguredDropped=\(unconfiguredDropped)"
            + " backlogDropped=\(backlogDropped) decodeFailed=\(decodeFailed) outputDropped=\(outputDropped)"
            + " resetDiscarded=\(discardedOnReset) routeEvents=\(notifications) unchanged=\(redundantNotifications)"
            + " routeRebuilds=\(routeRebuilds) routeRebuildFailures=\(routeRebuildFailures)"
    }
}
