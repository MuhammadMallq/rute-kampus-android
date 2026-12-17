package id.ac.ulbi.rutekampus

import org.json.JSONArray
import org.json.JSONObject
import org.maplibre.android.geometry.LatLng
import org.maplibre.geojson.Point
import java.util.Locale
import java.util.PriorityQueue
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

data class GeoPoint(
    val lng: Double,
    val lat: Double
) {
    fun toLatLng(): LatLng = LatLng(lat, lng)
    fun toMapLibrePoint(): Point = Point.fromLngLat(lng, lat)
}

data class RoadEdge(
    val to: Int,
    val weight: Double
)

data class BuildingInfo(
    val name: String,
    val centroid: GeoPoint,
    val kategori: String?,
    val deskripsi: String?,
    val nodeIndex: Int,
    val connectorDistance: Double
)

data class RouteResult(
    val startName: String,
    val endName: String,
    val path: List<GeoPoint>,
    val totalDistanceMeters: Double,
    val isConnectedViaRoad: Boolean
) {
    val formattedDistance: String
        get() = CampusRouteEngine.formatDistance(totalDistanceMeters)

    val estimatedWalkingMinutes: Int
        get() = CampusRouteEngine.estimateWalkingMinutes(totalDistanceMeters)
}

class CampusRouteGraph(
    val roadNodes: List<GeoPoint>,
    val adjacency: List<List<RoadEdge>>,
    val buildings: Map<String, BuildingInfo>,
    val sortedBuildingNames: List<String>
) {
    fun findMatchingBuildingName(vararg candidates: String?): String? {
        for (candidate in candidates) {
            val trimmed = candidate?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            if (buildings.containsKey(trimmed)) {
                return trimmed
            }
            val caseInsensitiveMatch = sortedBuildingNames.firstOrNull {
                it.equals(trimmed, ignoreCase = true)
            }
            if (caseInsensitiveMatch != null) {
                return caseInsensitiveMatch
            }
        }
        return null
    }

    fun findRoute(startName: String, endName: String): RouteResult? {
        val start = buildings[startName] ?: return null
        val end = buildings[endName] ?: return null

        if (start.nodeIndex >= 0 && end.nodeIndex >= 0 && roadNodes.isNotEmpty()) {
            val pathIndices = dijkstra(start.nodeIndex, end.nodeIndex)
            if (pathIndices != null) {
                val roadDistance = computePathDistance(pathIndices)
                val fullPath = buildList {
                    add(start.centroid)
                    for (idx in pathIndices) {
                        add(roadNodes[idx])
                    }
                    add(end.centroid)
                }
                val totalDistance = start.connectorDistance + roadDistance + end.connectorDistance
                return RouteResult(
                    startName = start.name,
                    endName = end.name,
                    path = fullPath,
                    totalDistanceMeters = totalDistance,
                    isConnectedViaRoad = true
                )
            }
        }

        val directDistance = CampusRouteEngine.hitungJarakMeter(start.centroid, end.centroid)
        return RouteResult(
            startName = start.name,
            endName = end.name,
            path = listOf(start.centroid, end.centroid),
            totalDistanceMeters = directDistance,
            isConnectedViaRoad = false
        )
    }

    private fun dijkstra(startIndex: Int, endIndex: Int): List<Int>? {
        if (startIndex == endIndex) {
            return listOf(startIndex)
        }

        val n = roadNodes.size
        val dist = DoubleArray(n) { Double.POSITIVE_INFINITY }
        val prev = IntArray(n) { -1 }
        val visited = BooleanArray(n)

        data class NodeState(val index: Int, val distance: Double)

        val queue = PriorityQueue<NodeState>(compareBy { it.distance })
        dist[startIndex] = 0.0
        queue.add(NodeState(startIndex, 0.0))

        while (queue.isNotEmpty()) {
            val current = queue.poll() ?: break
            val u = current.index
            if (visited[u]) continue
            visited[u] = true

            if (u == endIndex) break

            for (edge in adjacency[u]) {
                if (visited[edge.to]) continue
                val newDist = dist[u] + edge.weight
                if (newDist < dist[edge.to]) {
                    dist[edge.to] = newDist
                    prev[edge.to] = u
                    queue.add(NodeState(edge.to, newDist))
                }
            }
        }

        if (dist[endIndex].isInfinite()) {
            return null
        }

        val reversed = mutableListOf<Int>()
        var cursor = endIndex
        while (cursor != -1) {
            reversed.add(cursor)
            if (cursor == startIndex) break
            cursor = prev[cursor]
        }
        if (reversed.lastOrNull() != startIndex) {
            return null
        }
        reversed.reverse()
        return reversed
    }

    private fun computePathDistance(pathIndices: List<Int>): Double {
        var sum = 0.0
        for (i in 0 until pathIndices.size - 1) {
            val u = pathIndices[i]
            val v = pathIndices[i + 1]
            val edge = adjacency[u].firstOrNull { it.to == v }
            sum += edge?.weight ?: CampusRouteEngine.hitungJarakMeter(roadNodes[u], roadNodes[v])
        }
        return sum
    }
}

object CampusRouteEngine {

    private const val EARTH_RADIUS_METERS = 6371000.0
    private const val NODE_SNAP_TOLERANCE_METERS = 14.0
    private const val WALKING_SPEED_METERS_PER_MIN = 75.0

    fun hitungJarakMeter(p1: GeoPoint, p2: GeoPoint): Double {
        val dLat = Math.toRadians(p2.lat - p1.lat)
        val dLng = Math.toRadians(p2.lng - p1.lng)
        val lat1 = Math.toRadians(p1.lat)
        val lat2 = Math.toRadians(p2.lat)
        val a = sin(dLat / 2.0).pow(2) + cos(lat1) * cos(lat2) * sin(dLng / 2.0).pow(2)
        val c = 2.0 * atan2(sqrt(a), sqrt(1.0 - a))
        return EARTH_RADIUS_METERS * c
    }

    fun hitungCentroid(outerRing: JSONArray): GeoPoint? {
        val rawLength = outerRing.length()
        if (rawLength == 0) return null

        var effectiveLength = rawLength
        if (rawLength > 1) {
            val first = parseCoord(outerRing.optJSONArray(0))
            val last = parseCoord(outerRing.optJSONArray(rawLength - 1))
            if (first != null && last != null && first.lng == last.lng && first.lat == last.lat) {
                effectiveLength = rawLength - 1
            }
        }

        var sumLng = 0.0
        var sumLat = 0.0
        var count = 0
        for (i in 0 until effectiveLength) {
            val pt = parseCoord(outerRing.optJSONArray(i)) ?: continue
            sumLng += pt.lng
            sumLat += pt.lat
            count++
        }
        if (count == 0) return null
        return GeoPoint(sumLng / count, sumLat / count)
    }

    fun formatDistance(totalDistanceMeters: Double): String {
        return if (totalDistanceMeters >= 1000.0) {
            String.format(Locale.US, "%.2f km", totalDistanceMeters / 1000.0)
        } else {
            "${Math.round(totalDistanceMeters)} meter"
        }
    }

    fun estimateWalkingMinutes(totalDistanceMeters: Double): Int {
        return max(1, (totalDistanceMeters / WALKING_SPEED_METERS_PER_MIN).roundToInt())
    }

    fun parseGeoJson(rawJson: String): CampusRouteGraph? {
        val root = JSONObject(rawJson)
        val features = root.optJSONArray("features") ?: return null
        if (features.length() == 0) return null

        val roadNodes = mutableListOf<GeoPoint>()
        val adjacency = mutableListOf<MutableList<RoadEdge>>()

        fun getOrCreateNode(point: GeoPoint): Int {
            for (i in roadNodes.indices) {
                if (hitungJarakMeter(roadNodes[i], point) <= NODE_SNAP_TOLERANCE_METERS) {
                    return i
                }
            }
            roadNodes.add(point)
            adjacency.add(mutableListOf())
            return roadNodes.lastIndex
        }

        fun addLineString(coords: JSONArray) {
            if (coords.length() < 2) return
            for (i in 0 until coords.length() - 1) {
                val p1 = parseCoord(coords.optJSONArray(i)) ?: continue
                val p2 = parseCoord(coords.optJSONArray(i + 1)) ?: continue
                val u = getOrCreateNode(p1)
                val v = getOrCreateNode(p2)
                if (u == v) continue

                val weight = hitungJarakMeter(roadNodes[u], roadNodes[v])
                if (adjacency[u].none { it.to == v }) {
                    adjacency[u].add(RoadEdge(v, weight))
                }
                if (adjacency[v].none { it.to == u }) {
                    adjacency[v].add(RoadEdge(u, weight))
                }
            }
        }

        data class RawBuilding(
            val name: String,
            val centroid: GeoPoint,
            val kategori: String?,
            val deskripsi: String?
        )

        val rawBuildings = linkedMapOf<String, RawBuilding>()

        for (i in 0 until features.length()) {
            val feature = features.optJSONObject(i) ?: continue
            val geometry = feature.optJSONObject("geometry") ?: continue
            val type = geometry.optString("type")
            val coordinates = geometry.optJSONArray("coordinates") ?: continue

            when (type) {
                "LineString" -> addLineString(coordinates)
                "MultiLineString" -> {
                    for (j in 0 until coordinates.length()) {
                        val line = coordinates.optJSONArray(j) ?: continue
                        addLineString(line)
                    }
                }
                "Polygon", "MultiPolygon" -> {
                    val props = feature.optJSONObject("properties")
                    val buildingName = props.readNonBlankString("Gedung")
                        ?: props.readNonBlankString("nama")
                        ?: continue

                    val outerRing = if (type == "Polygon") {
                        coordinates.optJSONArray(0)
                    } else {
                        coordinates.optJSONArray(0)?.optJSONArray(0)
                    } ?: continue

                    val centroid = hitungCentroid(outerRing) ?: continue
                    if (!rawBuildings.containsKey(buildingName)) {
                        rawBuildings[buildingName] = RawBuilding(
                            name = buildingName,
                            centroid = centroid,
                            kategori = props.readNonBlankString("kategori"),
                            deskripsi = props.readNonBlankString("deskripsi")
                        )
                    }
                }
            }
        }

        if (rawBuildings.isEmpty()) return null

        val buildings = linkedMapOf<String, BuildingInfo>()
        for ((name, raw) in rawBuildings) {
            var nearestIdx = -1
            var nearestDist = Double.POSITIVE_INFINITY
            for (idx in roadNodes.indices) {
                val dist = hitungJarakMeter(raw.centroid, roadNodes[idx])
                if (dist < nearestDist) {
                    nearestDist = dist
                    nearestIdx = idx
                }
            }
            buildings[name] = BuildingInfo(
                name = name,
                centroid = raw.centroid,
                kategori = raw.kategori,
                deskripsi = raw.deskripsi,
                nodeIndex = nearestIdx,
                connectorDistance = if (nearestIdx >= 0) nearestDist else 0.0
            )
        }

        val sortedNames = buildings.keys.sortedWith(String.CASE_INSENSITIVE_ORDER)
        return CampusRouteGraph(
            roadNodes = roadNodes,
            adjacency = adjacency,
            buildings = buildings,
            sortedBuildingNames = sortedNames
        )
    }

    private fun parseCoord(coordArray: JSONArray?): GeoPoint? {
        if (coordArray == null || coordArray.length() < 2) return null
        val lng = coordArray.optDouble(0, Double.NaN)
        val lat = coordArray.optDouble(1, Double.NaN)
        if (lng.isNaN() || lat.isNaN()) return null
        return GeoPoint(lng = lng, lat = lat)
    }

    private fun JSONObject?.readNonBlankString(key: String): String? {
        if (this == null || !has(key) || isNull(key)) return null
        val value = optString(key, "").trim()
        return value.takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
    }
}

