package id.ac.ulbi.rutekampus

import android.os.Bundle
import android.view.ViewGroup
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updateLayoutParams
import okhttp3.OkHttpClient
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.module.http.HttpRequestUtil
import org.maplibre.geojson.Feature
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.tan

class MainActivity : AppCompatActivity() {

    private lateinit var mapView: MapView
    private lateinit var tvTileInfo: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        MapLibre.getInstance(this)
        configureMapLibreHttpClient()

        setContentView(R.layout.activity_main)

        tvTileInfo = findViewById(R.id.tvTileInfo)
        applyTopInsetToBadge()

        mapView = findViewById(R.id.mapView)
        mapView.onCreate(savedInstanceState)

        mapView.getMapAsync { map ->
            setupMap(map)
        }
    }

    private fun configureMapLibreHttpClient() {
        val httpClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val requestWithUserAgent = chain.request().newBuilder()
                    .header("User-Agent", USER_AGENT)
                    .build()
                chain.proceed(requestWithUserAgent)
            }
            .build()
        HttpRequestUtil.setOkHttpClient(httpClient)
    }

    private fun applyTopInsetToBadge() {
        val baseMarginPx = resources.displayMetrics.density.let { (12 * it).toInt() }
        ViewCompat.setOnApplyWindowInsetsListener(tvTileInfo) { view, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                topMargin = baseMarginPx + systemBars.top
                marginStart = baseMarginPx + systemBars.left
            }
            insets
        }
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

        map.setStyle(Style.Builder().fromUri(STYLE_URI)) {
            map.addOnMapClickListener { latLng ->
                handleMapClick(map, latLng)
            }
        }
    }

    private fun handleMapClick(map: MapLibreMap, latLng: LatLng): Boolean {
        val screenPoint = map.projection.toScreenLocation(latLng)
        val features = map.queryRenderedFeatures(screenPoint, "poi", "bangunan-fill")
        val feature = features.firstOrNull() ?: return false

        val title = feature.readTextProperty("nama")
            ?: feature.readTextProperty("Gedung")
            ?: return false

        val details = buildList {
            feature.readTextProperty("kategori")?.let { add("Kategori: $it") }
            feature.readTextProperty("deskripsi")?.let { add("Deskripsi: $it") }
        }.joinToString("\n")

        AlertDialog.Builder(this)
            .setTitle(title)
            .apply {
                if (details.isNotEmpty()) {
                    setMessage(details)
                }
            }
            .setPositiveButton(android.R.string.ok, null)
            .show()

        return true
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
        return raw.trim().takeIf { it.isNotEmpty() }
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
        super.onDestroy()
        mapView.onDestroy()
    }

    companion object {
        private const val USER_AGENT = "RuteKampusULBI-714240062/1.0"
        private const val STYLE_URI = "asset://style.json"
        private val INITIAL_TARGET = LatLng(-6.8733345, 107.5759695)
        private const val INITIAL_ZOOM = 17.0
        private const val MIN_ZOOM = 14.0
        private const val MAX_ZOOM = 22.0
    }
}

