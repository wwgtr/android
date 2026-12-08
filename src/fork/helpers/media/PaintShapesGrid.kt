package desu.inugram.helpers.media

import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.ActionBarPopupWindow
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.LayoutHelper
import org.telegram.ui.Components.Paint.Brush
import org.telegram.ui.Components.Paint.PersistColorPalette

// entiny: the shape menu of the photo and video editor as a grid, so the added geometric shapes fit on screen; a long press anywhere switches outline and fill like the stock list did
object PaintShapesGrid {
    private const val COLUMNS = 4

    fun interface Pick {
        fun onPick(shape: Brush.Shape, icon: Int)
    }

    @JvmStatic
    fun build(layout: ActionBarPopupWindow.ActionBarPopupWindowLayout, account: Int, resources: Theme.ResourcesProvider?, pick: Pick): Boolean {
        return try {
            val context = layout.context
            val palette = PersistColorPalette.getInstance(account)
            val color = Theme.getColor(Theme.key_actionBarDefaultSubmenuItem, resources)
            val icons = ArrayList<Pair<ImageView, Brush.Shape>>()
            fun refresh() {
                val fill = palette.fillShapes
                for ((view, shape) in icons) view.setImageResource(if (fill) shape.filledIconRes else shape.iconRes)
            }
            val grid = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            val shapes = Brush.Shape.SHAPES_LIST
            var row: LinearLayout? = null
            shapes.forEachIndexed { i, shape ->
                if (i % COLUMNS == 0) {
                    row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
                    grid.addView(row, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT))
                }
                val cell = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    background = Theme.createRadSelectorDrawable(Theme.getColor(Theme.key_listSelector, resources), 8, 8)
                }
                val image = ImageView(context).apply {
                    scaleType = ImageView.ScaleType.CENTER
                    colorFilter = PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN)
                }
                icons.add(image to shape)
                cell.addView(image, LayoutHelper.createLinear(28, 28, Gravity.CENTER_HORIZONTAL))
                cell.addView(TextView(context).apply {
                    text = shape.shapeName
                    setTextColor(color)
                    setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11f)
                    gravity = Gravity.CENTER
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                }, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 2f, 4f, 2f, 0f))
                cell.setOnClickListener {
                    pick.onPick(shape, if (palette.fillShapes) shape.filledIconRes else shape.iconRes)
                }
                cell.setOnLongClickListener {
                    palette.toggleFillShapes()
                    refresh()
                    true
                }
                row!!.addView(cell, LayoutHelper.createLinear(74, 64))
            }
            refresh()
            layout.addView(grid, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT))
            layout.addView(TextView(context).apply {
                text = LocaleController.getString(R.string.InuPaintFillHint)
                setTextColor(Theme.multAlpha(color, 0.6f))
                setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12f)
                gravity = Gravity.CENTER
                setPadding(AndroidUtilities.dp(8f), AndroidUtilities.dp(6f), AndroidUtilities.dp(8f), AndroidUtilities.dp(4f))
            }, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT))
            true
        } catch (e: Throwable) {
            org.telegram.messenger.FileLog.e(e)
            false
        }
    }
}
