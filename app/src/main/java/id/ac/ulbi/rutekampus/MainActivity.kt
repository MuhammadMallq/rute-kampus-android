package id.ac.ulbi.rutekampus

import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updateLayoutParams
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.module.http.HttpRequestUtil
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import java.io.IOException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.tan

class MainActivity : AppCompatActivity() {

    private lateinit var rootContainer: FrameLayout
    private lateinit var mapView: MapView
    private lateinit var tvTileInfo: TextView
    private lateinit var btnToggleRoute: Button
    private lateinit var routePanelCard: LinearLayout
    private lateinit var spinnerStart: Spinner
    private lateinit var spinnerEnd: Spinner
    private lateinit var btnSwap: Button
    private lateinit var btnShowRoute: Button
    private lateinit var btnReset: Button
    private lateinit var tvRouteStatus: TextView

    private lateinit var okHttpClient: OkHttpClient
    private val networkExecutor: ExecutorService = Executors.newSingleThreadExecutor()

    @Volatile
    private var activeGeoJsonCall: Call? = null

    private var mapLibreMap: MapLibreMap? = null
    private var loadedStyle: Style? = null
    private var routeGraph: CampusRouteGraph? = null
    private var geoJsonLoadFailed = false

    private var systemInsetTop = 0
    private var systemInsetBottom = 0
    private var systemInsetLeft = 0
    private var systemInsetRight = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        MapLibre.getInstance(this)
        okHttpClient = buildHttpClient()
        HttpRequestUtil.setOkHttpClient(okHttpClient)

        setContentView(R.layout.activity_main)

        bindViews()
        applyWindowInsets()
        setupRoutePanelControls()
        initEmptySpinners()

        mapView.onCreate(savedInstanceState)
        mapView.getMapAsync { map ->
            mapLibreMap = map
            setupMap(map)
        }

        loadCampusGeoJsonAsync()
    }

    private fun buildHttpClient(): OkHttpClient {
        return OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                val requestWithUserAgent = chain.request().newBuilder()
                    .header("User-Agent", USER_AGENT)
                    .build()
                chain.proceed(requestWithUserAgent)
            }
            .build()
    }

    private fun bindViews() {
        rootContainer = findViewById(R.id.rootContainer)
        mapView = findViewById(R.id.mapView)
        tvTileInfo = findViewById(R.id.tvTileInfo)
        btnToggleRoute = findViewById(R.id.btnToggleRoute)
        routePanelCard = findViewById(R.id.routePanelCard)
        spinnerStart = findViewById(R.id.spinnerStart)
        spinnerEnd = findViewById(R.id.spinnerEnd)
        btnSwap = findViewById(R.id.btnSwap)
        btnShowRoute = findViewById(R.id.btnShowRoute)
        btnReset = findViewById(R.id.btnReset)
        tvRouteStatus = findViewById(R.id.tvRouteStatus)
    }

    private fun applyWindowInsets() {
        val baseMarginPx = dpToPx(12)
        ViewCompat.setOnApplyWindowInsetsListener(rootContainer) { _, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            systemInsetTop = systemBars.top
            systemInsetBottom = systemBars.bottom
            systemInsetLeft = systemBars.left
            systemInsetRight = systemBars.right

            tvTileInfo.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                topMargin = baseMarginPx + systemBars.top
                marginStart = baseMarginPx + systemBars.left
            }

            btnToggleRoute.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                topMargin = baseMarginPx + systemBars.top
                marginEnd = baseMarginPx + systemBars.right
            }

            routePanelCard.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                bottomMargin = baseMarginPx + systemBars.bottom
                marginStart = baseMarginPx + systemBars.left
                marginEnd = baseMarginPx + systemBars.right
            }

            insets
        }
        ViewCompat.requestApplyInsets(rootContainer)
    }

    private fun setupRoutePanelControls() {
        btnToggleRoute.setOnClickListener {
            val shouldShow = routePanelCard.visibility != View.VISIBLE
            setRoutePanelVisible(shouldShow)
        }

        btnSwap.setOnClickListener {
            val startPos = spinnerStart.selectedItemPosition
            val endPos = spinnerEnd.selectedItemPosition
            spinnerStart.setSelection(endPos)
            spinnerEnd.setSelection(startPos)

            val newStart = spinnerStart.selectedItemPosition
            val newEnd = spinnerEnd.selectedItemPosition
            if (newStart > 0 && newEnd > 0 && newStart != newEnd) {
                calculateAndShowRoute()
            } else {
                updateStatusFromCurrentSelection()
            }
        }

        btnShowRoute.setOnClickListener {
            calculateAndShowRoute()
        }

        btnReset.setOnClickListener {
            resetRouteAndSelections()
        }
    }

    private fun setRoutePanelVisible(visible: Boolean) {
        routePanelCard.visibility = if (visible) View.VISIBLE else View.GONE
        btnToggleRoute.text = if (visible) "Tutup" else "Rute"
    }

    private fun initEmptySpinners() {
        val startAdapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_item,
            listOf(PLACEHOLDER_START)
        ).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        val endAdapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_item,
            listOf(PLACEHOLDER_END)
        ).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        spinnerStart.adapter = startAdapter
        spinnerEnd.adapter = endAdapter
    }

    private fun populateBuildingSpinners(buildingNames: List<String>) {
        val startItems = listOf(PLACEHOLDER_START) + buildingNames
        val endItems = listOf(PLACEHOLDER_END) + buildingNames

        val startAdapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_item,
            startItems
        ).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        val endAdapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_item,
            endItems
        ).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }

        spinnerStart.adapter = startAdapter
        spinnerEnd.adapter = endAdapter
    }

    private fun setupMap(map: MapLibreMap) {
        map.setMinZoomPreference(MIN_ZOOM)
        map.setMaxZoomPreference(MAX_ZOOM)
        map.cameraPosition = CameraPosition.Builder()
            .target(INITIAL_TARGET)
            .zoom(INITIAL_ZOOM)
            .build()

        updateTileInfoLabel(map)

        map.addOnCameraMoveListener {
            updateTileInfoLabel(map)
        }
        map.addOnCameraIdleListener {
            updateTileInfoLabel(map)
        }

        map.setStyle(Style.Builder().fromUri(STYLE_URI)) { style ->
            if (isDestroyed || isFinishing) return@setStyle
            loadedStyle = style
            setupRouteLayers(style)

            map.addOnMapClickListener { latLng ->
                handleMapClick(map, latLng)
            }
        }
    }

    private fun setupRouteLayers(style: Style) {
        if (style.getSource(ROUTE_SOURCE_ID) == null) {
            style.addSource(GeoJsonSource(ROUTE_SOURCE_ID))
        }

        if (style.getLayer(ROUTE_CASING_LAYER_ID) == null) {
            style.addLayer(
                LineLayer(ROUTE_CASING_LAYER_ID, ROUTE_SOURCE_ID).withProperties(
                    PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                    PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                    PropertyFactory.lineColor("#1e3a8a"),
                    PropertyFactory.lineWidth(8f),
                    PropertyFactory.lineOpacity(0.5f)
                )
            )
        }

        if (style.getLayer(ROUTE_CORE_LAYER_ID) == null) {
            style.addLayer(
                LineLayer(ROUTE_CORE_LAYER_ID, ROUTE_SOURCE_ID).withProperties(
                    PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                    PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                    PropertyFactory.lineColor("#2563eb"),
                    PropertyFactory.lineWidth(5f),
                    PropertyFactory.lineOpacity(0.95f)
                )
            )
        }

        if (style.getLayer(ROUTE_DASH_LAYER_ID) == null) {
            style.addLayer(
                LineLayer(ROUTE_DASH_LAYER_ID, ROUTE_SOURCE_ID).withProperties(
                    PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                    PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                    PropertyFactory.lineColor("#93c5fd"),
                    PropertyFactory.lineWidth(2f),
                    PropertyFactory.lineDasharray(arrayOf(3f, 4f)),
                    PropertyFactory.lineOpacity(1f)
                )
            )
        }

        if (style.getSource(ROUTE_MARKERS_SOURCE_ID) == null) {
            style.addSource(GeoJsonSource(ROUTE_MARKERS_SOURCE_ID))
        }

        if (style.getLayer(ROUTE_MARKERS_LAYER_ID) == null) {
            style.addLayer(
                CircleLayer(ROUTE_MARKERS_LAYER_ID, ROUTE_MARKERS_SOURCE_ID).withProperties(
                    PropertyFactory.circleRadius(9f),
                    PropertyFactory.circleColor(
                        Expression.match(
                            Expression.get("type"),
                            Expression.literal("start"),
                            Expression.color(Color.parseColor("#10b981")),
                            Expression.literal("end"),
                            Expression.color(Color.parseColor("#ef4444")),
                            Expression.color(Color.parseColor("#2563eb"))
                        )
                    ),
                    PropertyFactory.circleStrokeWidth(3f),
                    PropertyFactory.circleStrokeColor("#ffffff")
                )
            )
        }
    }

    private fun loadCampusGeoJsonAsync() {
        tvRouteStatus.text = "⏳ Memuat data rute kampus..."
        networkExecutor.execute {
            val graph = fetchGraphFromUrl(PRIMARY_GEOJSON_URL)
                ?: fetchGraphFromUrl(FALLBACK_GEOJSON_URL)

            runOnUiThread {
                if (isDestroyed || isFinishing) return@runOnUiThread

                if (graph != null) {
                    routeGraph = graph
                    geoJsonLoadFailed = false
                    populateBuildingSpinners(graph.sortedBuildingNames)
                    tvRouteStatus.text =
                        "✅ Siap menavigasi ${graph.sortedBuildingNames.size} gedung via polyline jalan"
                } else {
                    geoJsonLoadFailed = true
                    tvRouteStatus.text =
                        "⚠️ Gagal memuat data rute kampus. Periksa koneksi internet Anda."
                }
            }
        }
    }

    private fun fetchGraphFromUrl(url: String): CampusRouteGraph? {
        val request = Request.Builder().url(url).build()
        val call = okHttpClient.newCall(request)
        activeGeoJsonCall = call
        return try {
            call.execute().use { response ->
                if (!response.isSuccessful) return null
                val body = response.body?.string()?.trim()
                if (body.isNullOrEmpty()) return null
                CampusRouteEngine.parseGeoJson(body)
            }
        } catch (_: IOException) {
            null
        } catch (_: Exception) {
            null
        } finally {
            if (activeGeoJsonCall === call) {
                activeGeoJsonCall = null
            }
        }
    }

    private fun calculateAndShowRoute() {
        val graph = routeGraph
        if (graph == null) {
            tvRouteStatus.text = if (geoJsonLoadFailed) {
                "⚠️ Data rute kampus gagal dimuat."
            } else {
                "⏳ Data rute kampus masih dimuat, tunggu sebentar..."
            }
            return
        }

        val startPos = spinnerStart.selectedItemPosition
        val endPos = spinnerEnd.selectedItemPosition
        if (startPos <= 0 || endPos <= 0) {
            tvRouteStatus.text = "⚠️ Pilih titik berangkat dan titik tujuan terlebih dahulu."
            return
        }

        val startName = spinnerStart.selectedItem as? String ?: return
        val endName = spinnerEnd.selectedItem as? String ?: return
        if (startName == endName) {
            tvRouteStatus.text = "⚠️ Titik berangkat dan titik tujuan tidak boleh sama."
            return
        }

        val result = graph.findRoute(startName, endName)
        if (result == null) {
            tvRouteStatus.text = "⚠️ Rute tidak ditemukan untuk gedung yang dipilih."
            return
        }

        val style = loadedStyle
        val map = mapLibreMap
        if (style == null || map == null) {
            tvRouteStatus.text = "⏳ Peta belum selesai dimuat, silakan coba lagi."
            return
        }

        renderRouteOnMap(style, result)
        zoomCameraToRoute(map, result.path)

        val modeNote = if (result.isConnectedViaRoad) "" else " (jalur langsung)"
        tvRouteStatus.text = buildString {
            append("${result.startName} → ${result.endName}$modeNote\n")
            append("Jarak Tempuh: ${result.formattedDistance}\n")
            append("Waktu Jalan Kaki: ~${result.estimatedWalkingMinutes} Menit")
        }
    }

    private fun renderRouteOnMap(style: Style, result: RouteResult) {
        val linePoints = result.path.map { it.toMapLibrePoint() }
        val lineFeature = Feature.fromGeometry(LineString.fromLngLats(linePoints))
        style.getSourceAs<GeoJsonSource>(ROUTE_SOURCE_ID)
            ?.setGeoJson(FeatureCollection.fromFeature(lineFeature))

        val startFeature = Feature.fromGeometry(result.path.first().toMapLibrePoint()).apply {
            addStringProperty("type", "start")
        }
        val endFeature = Feature.fromGeometry(result.path.last().toMapLibrePoint()).apply {
            addStringProperty("type", "end")
        }
        style.getSourceAs<GeoJsonSource>(ROUTE_MARKERS_SOURCE_ID)
            ?.setGeoJson(FeatureCollection.fromFeatures(arrayOf(startFeature, endFeature)))
    }

    private fun zoomCameraToRoute(map: MapLibreMap, path: List<GeoPoint>) {
        val uniquePoints = mutableListOf<LatLng>()
        for (geoPoint in path) {
            val latLng = geoPoint.toLatLng()
            val alreadyExists = uniquePoints.any { existing ->
                abs(existing.latitude - latLng.latitude) < 1e-7 &&
                    abs(existing.longitude - latLng.longitude) < 1e-7
            }
            if (!alreadyExists) {
                uniquePoints.add(latLng)
            }
        }

        if (uniquePoints.isEmpty()) return

        if (uniquePoints.size == 1) {
            map.animateCamera(
                CameraUpdateFactory.newLatLngZoom(uniquePoints.first(), 18.5),
                700
            )
            return
        }

        val boundsBuilder = LatLngBounds.Builder()
        uniquePoints.forEach { boundsBuilder.include(it) }
        val bounds = boundsBuilder.build()

        val padHorizontal = dpToPx(44) + maxOf(systemInsetLeft, systemInsetRight)
        val padTop = systemInsetTop + dpToPx(72)
        val panelHeight = if (routePanelCard.visibility == View.VISIBLE) {
            if (routePanelCard.height > 0) routePanelCard.height else dpToPx(260)
        } else {
            0
        }
        val padBottom = systemInsetBottom + panelHeight + dpToPx(36)

        val paddingArray = intArrayOf(padHorizontal, padTop, padHorizontal, padBottom)
        val targetCamera = map.getCameraForLatLngBounds(bounds, paddingArray)
        if (targetCamera != null) {
            val clampedZoom = min(targetCamera.zoom, MAX_ROUTE_ZOOM)
            val clampedCamera = CameraPosition.Builder(targetCamera)
                .zoom(clampedZoom)
                .build()
            map.animateCamera(CameraUpdateFactory.newCameraPosition(clampedCamera), 700)
        } else {
            map.animateCamera(
                CameraUpdateFactory.newLatLngBounds(
                    bounds,
                    padHorizontal,
                    padTop,
                    padHorizontal,
                    padBottom
                ),
                700
            )
        }
    }

    private fun resetRouteAndSelections() {
        loadedStyle?.let { style ->
            val emptyCollection = FeatureCollection.fromFeatures(emptyArray())
            style.getSourceAs<GeoJsonSource>(ROUTE_SOURCE_ID)?.setGeoJson(emptyCollection)
            style.getSourceAs<GeoJsonSource>(ROUTE_MARKERS_SOURCE_ID)?.setGeoJson(emptyCollection)
        }

        spinnerStart.setSelection(0)
        spinnerEnd.setSelection(0)

        val graph = routeGraph
        tvRouteStatus.text = when {
            graph != null ->
                "✅ Siap menavigasi ${graph.sortedBuildingNames.size} gedung via polyline jalan"
            geoJsonLoadFailed ->
                "⚠️ Gagal memuat data rute kampus. Periksa koneksi internet Anda."
            else ->
                "⏳ Memuat data rute kampus..."
        }
    }

    private fun updateStatusFromCurrentSelection() {
        val graph = routeGraph
        if (graph == null) {
            tvRouteStatus.text = if (geoJsonLoadFailed) {
                "⚠️ Gagal memuat data rute kampus. Periksa koneksi internet Anda."
            } else {
                "⏳ Memuat data rute kampus..."
            }
            return
        }

        val startPos = spinnerStart.selectedItemPosition
        val endPos = spinnerEnd.selectedItemPosition
        val startName = spinnerStart.selectedItem as? String
        val endName = spinnerEnd.selectedItem as? String

        tvRouteStatus.text = when {
            startPos > 0 && endPos > 0 && startName == endName ->
                "⚠️ Titik berangkat dan titik tujuan tidak boleh sama ($startName)."
            startPos > 0 && endPos > 0 ->
                "📍 $startName → $endName\nTekan \"Tampilkan Rute\" untuk menghitung jalur."
            startPos > 0 ->
                "📍 Titik Berangkat: $startName\nPilih titik tujuan untuk menampilkan rute."
            endPos > 0 ->
                "🏁 Titik Tujuan: $endName\nPilih titik berangkat untuk menampilkan rute."
            else ->
                "✅ Siap menavigasi ${graph.sortedBuildingNames.size} gedung via polyline jalan"
        }
    }

    private fun handleMapClick(map: MapLibreMap, latLng: LatLng): Boolean {
        val screenPoint = map.projection.toScreenLocation(latLng)
        val features = map.queryRenderedFeatures(screenPoint, "poi", "bangunan-fill")
        val feature = features.firstOrNull() ?: return false

        val gedungProp = feature.readTextProperty("Gedung")
        val namaProp = feature.readTextProperty("nama")
        val title = gedungProp ?: namaProp ?: return false

        val details = buildList {
            feature.readTextProperty("kategori")?.let { add("Kategori: $it") }
            feature.readTextProperty("deskripsi")?.let { add("Deskripsi: $it") }
        }.joinToString("\n")

        val matchedBuilding = routeGraph?.findMatchingBuildingName(gedungProp, namaProp)

        val dialogBuilder = AlertDialog.Builder(this)
            .setTitle(title)
            .apply {
                if (details.isNotEmpty()) {
                    setMessage(details)
                }
            }

        if (matchedBuilding != null) {
            dialogBuilder
                .setPositiveButton("Titik Berangkat") { _, _ ->
                    selectSpinnerItem(spinnerStart, matchedBuilding)
                    setRoutePanelVisible(true)
                    updateStatusFromCurrentSelection()
                }
                .setNegativeButton("Titik Tujuan") { _, _ ->
                    selectSpinnerItem(spinnerEnd, matchedBuilding)
                    setRoutePanelVisible(true)
                    updateStatusFromCurrentSelection()
                }
                .setNeutralButton("Tutup", null)
        } else {
            dialogBuilder.setPositiveButton(android.R.string.ok, null)
        }

        dialogBuilder.show()
        return true
    }

    private fun selectSpinnerItem(spinner: Spinner, buildingName: String) {
        val adapter = spinner.adapter ?: return
        for (i in 1 until adapter.count) {
            val item = adapter.getItem(i) as? String
            if (item == buildingName) {
                spinner.setSelection(i)
                return
            }
        }
    }

    private fun updateTileInfoLabel(map: MapLibreMap) {
        val position = map.cameraPosition
        val target = position.target ?: INITIAL_TARGET
        val z = floor(position.zoom).toInt().coerceIn(0, 22)
        val n = 2.0.pow(z.toDouble())
        val maxTileIndex = (n.toInt() - 1).coerceAtLeast(0)

        val x = floor((target.longitude + 180.0) / 360.0 * n)
            .toInt()
            .coerceIn(0, maxTileIndex)

        val clampedLat = target.latitude.coerceIn(-85.05112878, 85.05112878)
        val latRad = clampedLat * PI / 180.0
        val y = floor((1.0 - ln(tan(latRad) + 1.0 / cos(latRad)) / PI) / 2.0 * n)
            .toInt()
            .coerceIn(0, maxTileIndex)

        tvTileInfo.text = "VMT 714240062 — z/x/y: $z/$x/$y"
    }

    private fun Feature.readTextProperty(key: String): String? {
        val element = getProperty(key) ?: return null
        if (element.isJsonNull) return null
        val raw = if (element.isJsonPrimitive) element.asString else element.toString()
        val trimmed = raw.trim()
        return trimmed.takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
    }

    private fun dpToPx(dp: Int): Int {
        return (dp * resources.displayMetrics.density).toInt()
    }

    override fun onStart() {
        super.onStart()
        mapView.onStart()
    }

    override fun onResume() {
        super.onResume()
        mapView.onResume()
    }

    override fun onPause() {
        super.onPause()
        mapView.onPause()
    }

    override fun onStop() {
        super.onStop()
        mapView.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        mapView.onSaveInstanceState(outState)
    }

    @Deprecated("Deprecated in Java")
    override fun onLowMemory() {
        super.onLowMemory()
        mapView.onLowMemory()
    }

    override fun onDestroy() {
        activeGeoJsonCall?.cancel()
        networkExecutor.shutdownNow()
        mapView.onDestroy()
        super.onDestroy()
    }

    companion object {
        private const val USER_AGENT = "RuteKampusULBI-714240062/1.0"
        private const val STYLE_URI = "asset://style.json"
        private const val PRIMARY_GEOJSON_URL =
            "https://muhammadmallq.github.io/Geo.JSON/NavigasiPedia.geojson"
        private const val FALLBACK_GEOJSON_URL =
            "https://muhammadmallq.github.io/Geo.JSON/714240062.geojson"

        private val INITIAL_TARGET = LatLng(-6.8733345, 107.5759695)
        private const val INITIAL_ZOOM = 17.0
        private const val MIN_ZOOM = 14.0
        private const val MAX_ZOOM = 22.0
        private const val MAX_ROUTE_ZOOM = 19.0

        private const val ROUTE_SOURCE_ID = "route-source"
        private const val ROUTE_CASING_LAYER_ID = "route-casing"
        private const val ROUTE_CORE_LAYER_ID = "route-core"
        private const val ROUTE_DASH_LAYER_ID = "route-dash"
        private const val ROUTE_MARKERS_SOURCE_ID = "route-markers-source"
        private const val ROUTE_MARKERS_LAYER_ID = "route-markers-layer"

        private const val PLACEHOLDER_START = "-- Pilih Titik Berangkat --"
        private const val PLACEHOLDER_END = "-- Pilih Titik Tujuan --"
    }
}
