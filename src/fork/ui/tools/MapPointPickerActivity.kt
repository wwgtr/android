package desu.inugram.ui.tools

import android.content.Context
import android.graphics.Color
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import desu.inugram.helpers.prayer.PrayerLocationHelper
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.ActionBar
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.LayoutHelper

// entiny: a plain osm map with a fixed centre pin; the stock location screen failed for some users, this one has no chat or venue logic to trip on
class MapPointPickerActivity(
    private val startLat: Double?,
    private val startLon: Double?,
    private val onPicked: (Double, Double) -> Unit,
) : BaseFragment() {
    private var map: MapView? = null

    override fun createView(context: Context): View {
        actionBar.setBackButtonImage(R.drawable.ic_ab_back)
        actionBar.setTitle(LocaleController.getString(R.string.InuPrayerSelectOnMap))
        actionBar.setActionBarMenuOnItemClick(object : ActionBar.ActionBarMenuOnItemClick() {
            override fun onItemClick(id: Int) {
                if (id == -1) finishFragment()
            }
        })

        val app = context.applicationContext
        val config = Configuration.getInstance()
        config.load(app, app.getSharedPreferences("osmdroid", Context.MODE_PRIVATE))
        config.userAgentValue = app.packageName
        config.osmdroidBasePath = java.io.File(app.cacheDir, "osmdroid").apply { mkdirs() }
        config.osmdroidTileCache = java.io.File(app.cacheDir, "osmdroid/tiles").apply { mkdirs() }

        val root = FrameLayout(context)
        val mapView = MapView(context).apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            controller.setZoom(if (startLat != null) 13.0 else 6.0)
            controller.setCenter(GeoPoint(startLat ?: 33.3152, startLon ?: 44.3661))
        }
        map = mapView
        root.addView(mapView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT.toFloat()))

        val pin = ImageView(context).apply { setImageResource(R.drawable.map_pin) }
        root.addView(pin, LayoutHelper.createFrame(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT.toFloat(), Gravity.CENTER, 0f, 0f, 0f, 42f))

        val myLocation = TextView(context).apply {
            text = LocaleController.getString(R.string.InuPrayerMyLocation)
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
            setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText))
            gravity = Gravity.CENTER
            setPadding(AndroidUtilities.dp(14f), 0, AndroidUtilities.dp(14f), 0)
            background = Theme.createRoundRectDrawable(AndroidUtilities.dp(20f), Theme.getColor(Theme.key_windowBackgroundWhite))
            setOnClickListener {
                PrayerLocationHelper.requestAuto(parentActivity) { ok ->
                    val p = desu.inugram.helpers.prayer.PrayerHelper.point()
                    if (ok && p != null) {
                        mapView.controller.animateTo(GeoPoint(p.first, p.second))
                        mapView.controller.setZoom(14.0)
                    }
                }
            }
        }
        root.addView(myLocation, LayoutHelper.createFrame(LayoutHelper.WRAP_CONTENT, 40f, Gravity.TOP or Gravity.END, 0f, 12f, 12f, 0f))

        val confirm = TextView(context).apply {
            text = LocaleController.getString(R.string.InuPrayerUseThisPoint)
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15f)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = Theme.createRoundRectDrawable(AndroidUtilities.dp(12f), Theme.getColor(Theme.key_featuredStickers_addButton))
            setOnClickListener {
                val c = mapView.mapCenter
                onPicked(c.latitude, c.longitude)
                finishFragment()
            }
        }
        root.addView(confirm, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 50f, Gravity.BOTTOM, 16f, 0f, 16f, 24f))

        val attribution = TextView(context).apply {
            text = "© OpenStreetMap"
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 10f)
            setTextColor(0xff555555.toInt())
            setBackgroundColor(0x99ffffff.toInt())
            setPadding(AndroidUtilities.dp(4f), AndroidUtilities.dp(1f), AndroidUtilities.dp(4f), AndroidUtilities.dp(1f))
        }
        root.addView(attribution, LayoutHelper.createFrame(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT.toFloat(), Gravity.BOTTOM or Gravity.START, 4f, 0f, 0f, 80f))

        fragmentView = root
        return root
    }

    override fun onResume() {
        super.onResume()
        map?.onResume()
    }

    override fun onPause() {
        super.onPause()
        map?.onPause()
    }

    override fun onFragmentDestroy() {
        map?.onDetach()
        map = null
        super.onFragmentDestroy()
    }
}
