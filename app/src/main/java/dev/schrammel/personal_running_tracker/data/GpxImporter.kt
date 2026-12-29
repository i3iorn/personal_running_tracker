package dev.schrammel.personal_running_tracker.data

import dev.schrammel.personal_running_tracker.model.GpsObservation
import dev.schrammel.personal_running_tracker.model.RunRecord
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.NodeList
import java.io.StringReader
import org.xml.sax.InputSource
import java.time.Instant
import java.time.format.DateTimeFormatter
import dev.schrammel.personal_running_tracker.domain.gps.GpxSmoother

class GpxImporter {

    companion object {
        /** Refuse absurd GPX inputs before parsing (DoS guard). */
        const val MAX_XML_CHARS = 10_000_000
    }

    data class ImportResult(
        val run: RunRecord,
        val gpsObservations: List<GpsObservation>,
    )

    fun importGpx(
        xmlContent: String,
        maxPoints: Int = 100_000,
        maxXmlChars: Long = MAX_XML_CHARS.toLong(),
        maxImportMb: Int = 10,
        runId: Long = System.currentTimeMillis(),
        smoothTrack: Boolean = false,
        smoothingWindowMs: Long = 30_000L,
        smoothingStddevMs: Long = 10_000L,
    ): ImportResult {
        val sizeMb = xmlContent.length / 1_000_000.0
        if (sizeMb > maxImportMb.toDouble()) {
            throw IllegalArgumentException("GPX file too large ($sizeMb MB > $maxImportMb MB)")
        }
        if (xmlContent.length > maxXmlChars) {
            throw IllegalArgumentException("GPX XML too large (limit ${maxXmlChars / 1_000_000} MB)")
        }
        val factory = DocumentBuilderFactory.newInstance()
        // Hardened against XXE / external entity attacks on untrusted input
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        factory.isNamespaceAware = true
        factory.isXIncludeAware = false
        factory.isExpandEntityReferences = false
        val builder = factory.newDocumentBuilder()
        val doc = builder.parse(InputSource(StringReader(xmlContent)))

        val observations = mutableListOf<GpsObservation>()
        val trkpts = doc.getElementsByTagName("trkpt")

        var runName = "Imported Run"
        var startTimestamp = 0L
        var endTimestamp = 0L
        var totalDistance = 0.0

        for (i in 0 until trkpts.getLength()) {
            val node = trkpts.item(i) as Element
            val lat = (node.attributes.getNamedItem("lat")?.nodeValue)?.toDouble() ?: 0.0
            val lon = (node.attributes.getNamedItem("lon")?.nodeValue)?.toDouble() ?: 0.0
            require(lat in -90.0..90.0) { "Invalid latitude $lat" }
            require(lon in -180.0..180.0) { "Invalid longitude $lon" }
            val elevationText = node.attributes.getNamedItem("ele")?.nodeValue
                ?: node.attributes.getNamedItem("elevation")?.nodeValue
                ?: node.getElementsByTagName("ele").item(0)?.textContent?.trim()
            val ele = elevationText?.toDoubleOrNull() ?: 0.0

            // Support time as attribute (our exporter format) or child element (standard GPX)
            val timeAttr = node.attributes.getNamedItem("time")?.nodeValue
            val timeChild = node.getElementsByTagName("time").item(0)
            val timeStr = timeAttr ?: timeChild?.textContent?.trim() ?: ""
            val timestamp = parseGpxTime(timeStr) ?: System.currentTimeMillis()

            if (startTimestamp == 0L || timestamp < startTimestamp) {
                startTimestamp = timestamp
            }
            if (timestamp > endTimestamp) {
                endTimestamp = timestamp
            }

            val obs = GpsObservation(
                runId = runId,
                timestamp = timestamp,
                latitude = lat,
                longitude = lon,
                altitudeMeters = ele,
                horizontalAccuracyMeters = 5.0f,
                verticalAccuracyMeters = 10.0f,
                speedMetersPerSecond = 0.0f,
                bearingDegrees = 0.0f,
                provider = "GPX_IMPORT",
                measurementQuality = 1,
            )
            observations.add(obs)
        }

        val rawDistance = calculateDistance(observations)
        // Optional Gaussian smoothing of the imported track (project rule: raw GPS rows
        // remain stored unchanged; smoothing only feeds the derived distance).
        val smoothedCoordinates: List<Pair<Double, Double>> =
            if (smoothTrack && observations.size >= 2) {
                val entities = observations.map { obs ->
                    GpsEntity(
                        runId = obs.runId,
                        timestamp = obs.timestamp,
                        latitude = obs.latitude,
                        longitude = obs.longitude,
                        altitudeMeters = obs.altitudeMeters,
                        horizontalAccuracyMeters = obs.horizontalAccuracyMeters,
                        verticalAccuracyMeters = obs.verticalAccuracyMeters,
                        speedMetersPerSecond = obs.speedMetersPerSecond,
                        bearingDegrees = obs.bearingDegrees,
                        provider = obs.provider,
                        measurementQuality = obs.measurementQuality,
                    )
                }
                val smoothed = GpxSmoother.smooth(entities, smoothingWindowMs, smoothingStddevMs)
                smoothed.map { it.latitude to it.longitude }
            } else {
                emptyList()
            }
        val smoothedDistance = if (smoothedCoordinates.size >= 2) {
            var total = 0.0
            var prev: Pair<Double, Double>? = null
            for (p in smoothedCoordinates) {
                if (prev != null) {
                    total += haversineDistance(prev.first, prev.second, p.first, p.second)
                }
                prev = p
            }
            total
        } else 0.0
        // Sanity guard identical to RunFinalizer: fall back to raw distance when the
        // smoothed result is implausible.
        totalDistance = if (smoothedDistance > 0.0 && rawDistance > 0.0 &&
            smoothedDistance <= rawDistance * 2.0
        ) smoothedDistance else rawDistance

        val run = RunRecord(
            id = runId,
            startTimestamp = startTimestamp,
            endTimestamp = endTimestamp,
            elapsedDurationSeconds = (endTimestamp - startTimestamp) / 1000,
            movingDurationSeconds = (endTimestamp - startTimestamp) / 1000,
            pausedDurationSeconds = 0L,
            distanceMeters = totalDistance,
            originalDistanceMeters = totalDistance,
            averagePaceSecondsPerMeter = if (totalDistance > 0) (endTimestamp - startTimestamp).toDouble() / 1000.0 / totalDistance else 0.0,
            averageSpeedMetersPerSecond = if ((endTimestamp - startTimestamp) > 0) totalDistance / ((endTimestamp - startTimestamp).toDouble() / 1000.0) else 0.0,
            elevationGainMeters = 0.0,
            elevationLossMeters = 0.0,
            stepCount = 0L,
            trackingProfile = "balanced",
            trackingAlgorithmVersion = "gpx_import_1.0",
            userAdjusted = false,
            notes = "Imported from GPX: $runName",
            createdAt = System.currentTimeMillis(),
            modifiedAt = System.currentTimeMillis(),
        )

        return ImportResult(run = run, gpsObservations = observations)
    }

    private fun parseGpxTime(timeStr: String): Long? {
        return try {
            Instant.from(DateTimeFormatter.ISO_INSTANT.parse(timeStr)).toEpochMilli()
        } catch (_: Exception) {
            null
        }
    }

    private fun calculateDistance(observations: List<GpsObservation>): Double {
        if (observations.size < 2) return 0.0
        var total = 0.0
        for (i in 1 until observations.size) {
            total += haversineDistance(
                observations[i - 1].latitude, observations[i - 1].longitude,
                observations[i].latitude, observations[i].longitude,
            )
        }
        return total
    }

    private fun haversineDistance(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val R = 6371000.0
        val phi1 = Math.toRadians(lat1)
        val phi2 = Math.toRadians(lat2)
        val deltaPhi = Math.toRadians(lat2 - lat1)
        val deltaLambda = Math.toRadians(lon2 - lon1)
        val a = Math.sin(deltaPhi / 2) * Math.sin(deltaPhi / 2) +
                Math.cos(phi1) * Math.cos(phi2) *
                Math.sin(deltaLambda / 2) * Math.sin(deltaLambda / 2)
        val c = 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a))
        return R * c
    }
}
