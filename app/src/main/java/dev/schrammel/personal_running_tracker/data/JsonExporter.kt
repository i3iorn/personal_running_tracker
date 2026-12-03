package dev.schrammel.personal_running_tracker.data

import org.json.JSONArray
import org.json.JSONObject
import dev.schrammel.personal_running_tracker.model.RunRecord

/** Versioned JSON export containing run summaries and their local route data. */
class JsonExporter {
    fun export(
        runs: List<RunRecord>,
        gpsByRun: Map<Long, List<GpsEntity>>,
        diagnostics: List<RunDiagnostic>,
        splits: List<SplitEntity>,
        events: List<RunEvent>,
    ): String {
        val runArray = JSONArray()
        runs.forEach { run ->
            runArray.put(JSONObject().apply {
                put("id", run.id)
                put("startTimestamp", run.startTimestamp)
                put("endTimestamp", run.endTimestamp)
                put("elapsedDurationSeconds", run.elapsedDurationSeconds)
                put("movingDurationSeconds", run.movingDurationSeconds)
                put("pausedDurationSeconds", run.pausedDurationSeconds)
                put("distanceMeters", run.distanceMeters)
                put("originalDistanceMeters", run.originalDistanceMeters)
                put("averagePaceSecondsPerMeter", run.averagePaceSecondsPerMeter)
                put("averageSpeedMetersPerSecond", run.averageSpeedMetersPerSecond)
                put("elevationGainMeters", run.elevationGainMeters)
                put("elevationLossMeters", run.elevationLossMeters)
                put("stepCount", run.stepCount)
                put("trackingProfile", run.trackingProfile)
                put("trackingAlgorithmVersion", run.trackingAlgorithmVersion)
                put("userAdjusted", run.userAdjusted)
                put("notes", run.notes)
                put("gps", JSONArray().apply {
                    gpsByRun[run.id].orEmpty().forEach { fix -> put(JSONObject().apply {
                        put("timestamp", fix.timestamp)
                        put("latitude", fix.latitude)
                        put("longitude", fix.longitude)
                        put("altitudeMeters", fix.altitudeMeters)
                        put("horizontalAccuracyMeters", fix.horizontalAccuracyMeters)
                        put("speedMetersPerSecond", fix.speedMetersPerSecond)
                        put("bearingDegrees", fix.bearingDegrees)
                        put("provider", fix.provider)
                    }) }
                })
                put("splits", JSONArray().apply {
                    splits.filter { it.runId == run.id }.forEach { split -> put(JSONObject().apply {
                        put("number", split.splitNumber)
                        put("distanceMeters", split.distanceMeters)
                        put("durationSeconds", split.durationSeconds)
                        put("averageSpeedMetersPerSecond", split.averageSpeedMetersPerSecond)
                        put("elevationChangeMeters", split.elevationChangeMeters)
                    }) }
                })
                put("events", JSONArray().apply {
                    events.filter { it.runId == run.id }.forEach { event -> put(JSONObject().apply {
                        put("timestamp", event.timestamp)
                        put("label", event.label)
                        put("type", event.type)
                    }) }
                })
            })
        }
        val diagnosticsArray = JSONArray()
        diagnostics.forEach { row -> diagnosticsArray.put(JSONObject().apply {
            put("runId", row.runId)
            put("batteryStartPercent", row.batteryStartPercent)
            put("batteryEndPercent", row.batteryEndPercent)
            put("batteryConsumedPercent", row.batteryConsumedPercent)
            put("batteryDurationMs", row.batteryDurationMs)
            put("gpsFixCount", row.gpsFixCount)
            put("sensorFixCount", row.sensorFixCount)
            put("fusedVsGpsDeltaMeters", row.fusedVsGpsDeltaMeters)
            put("maxAccuracyMeters", row.maxAccuracyMeters)
            put("accuracyRating", row.accuracyRating)
        }) }
        return JSONObject().apply {
            put("format", "personal-running-tracker-export")
            put("formatVersion", 1)
            put("runs", runArray)
            put("diagnostics", diagnosticsArray)
        }.toString(2)
    }
}
