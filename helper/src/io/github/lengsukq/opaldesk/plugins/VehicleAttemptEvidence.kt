package io.github.lengsukq.opaldesk.plugins

import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionConnector.State

/** Records only observed, bounded facts for one attempt, never peer or network identifiers. */
internal class VehicleAttemptEvidence {
    enum class NetworkRequest { NONE, WIFI, DIRECT, WIRED }
    enum class LocalStop { NONE, REQUEST, SERVICE_DESTROYED }
    enum class Selection { NONE, MANUAL, NEARBY, RETRY }

    data class Report(
        val last: State, val stage: String, val selection: Selection, val candidates: Int,
        val networkRequest: NetworkRequest, val localStop: LocalStop,
    ) {
        fun fields() = "selection=$selection atSelect=$candidates networkRequest=$networkRequest localStop=$localStop"
    }

    private var report = Report(State.CLOSED, "", Selection.NONE, 0, NetworkRequest.NONE, LocalStop.NONE)
    private var finished = false

    @Synchronized fun stage(state: State, detail: String) {
        if (!finished) report = report.copy(last = state, stage = projectionStageForLog(detail))
    }

    @Synchronized fun selected(count: Int, selection: Selection) {
        if (!finished) report = report.copy(selection = selection, candidates = count.coerceIn(0, 999))
    }

    @Synchronized fun requested(value: NetworkRequest) {
        if (!finished) report = report.copy(networkRequest = value)
    }

    @Synchronized fun stopping(value: LocalStop) {
        if (!finished) report = report.copy(localStop = value)
    }

    @Synchronized fun finish(): Report {
        finished = true
        return report
    }
}
