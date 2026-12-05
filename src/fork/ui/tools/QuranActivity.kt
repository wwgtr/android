package desu.inugram.ui.tools

import android.content.Context
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import desu.inugram.helpers.islamic.QuranPlayer
import desu.inugram.ui.settings.SettingsPageActivity
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.ActionBar
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.LayoutHelper
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter

// entiny: the quran page: resume, reciter, sleep timer and daily wird on top, the 114 surahs below; a surah opens the reader with its audio
class QuranActivity : SettingsPageActivity() {
    override fun getTitle(): CharSequence = LocaleController.getString(R.string.InuQuran)

    private val refresh: () -> Unit = { listView?.adapter?.update(true) }

    override fun onFragmentCreate(): Boolean {
        QuranPlayer.listener = refresh
        return super.onFragmentCreate()
    }

    override fun onFragmentDestroy() {
        if (QuranPlayer.listener === refresh) QuranPlayer.listener = null
        super.onFragmentDestroy()
    }

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter?) {
        val playing = QuranPlayer.playingSurah
        if (playing > 0) {
            items.add(UItem.asButton(ROW_TOGGLE, if (QuranPlayer.isPlaying()) R.drawable.msg_round_pause_m else R.drawable.msg_round_play_m,
                QuranPlayer.SURAHS[playing - 1], LocaleController.getString(if (QuranPlayer.isPlaying()) R.string.InuQuranPause else R.string.InuQuranResume)))
            items.add(UItem.asButton(ROW_STOP, R.drawable.msg_close, LocaleController.getString(R.string.InuQuranStop)))
        } else if (QuranPlayer.lastSurah > 0) {
            items.add(UItem.asButton(ROW_CONTINUE, R.drawable.msg_round_play_m, LocaleController.getString(R.string.InuQuranContinue), QuranPlayer.SURAHS[QuranPlayer.lastSurah - 1]))
        }
        val r = QuranPlayer.RECITERS[QuranPlayer.reciter]
        items.add(UItem.asButton(ROW_RECITER, R.drawable.msg_voicechat, LocaleController.getString(R.string.InuQuranReciter), if (LocaleController.isRTL) r.nameAr else r.nameEn))
        items.add(UItem.asButton(ROW_SLEEP, R.drawable.menu_night_mode_24, LocaleController.getString(R.string.InuQuranSleep)))
        val target = QuranPlayer.wirdTarget
        items.add(UItem.asButton(ROW_WIRD, R.drawable.msg_calendar2, LocaleController.getString(R.string.InuQuranWird),
            if (target > 0) "${QuranPlayer.wirdToday}/$target" else LocaleController.getString(R.string.InuToolsNotSet)))
        items.add(UItem.asShadow(LocaleController.formatString(R.string.InuQuranWirdInfo, QuranPlayer.readTotal)))
        items.add(UItem.asHeader(LocaleController.getString(R.string.InuQuranSurahs)))
        QuranPlayer.SURAHS.forEachIndexed { i, name ->
            items.add(UItem.asButton(ROW_BASE + i, (i + 1).toString() + ".  " + name, if (playing == i + 1) "▶" else ""))
        }
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        val ctx = parentActivity ?: return
        when (item.id) {
            ROW_TOGGLE -> QuranPlayer.toggle()
            ROW_STOP -> QuranPlayer.stop()
            ROW_CONTINUE -> QuranPlayer.play(QuranPlayer.lastSurah, QuranPlayer.lastPosition, ::failed)
            ROW_RECITER -> AlertDialog.Builder(ctx, resourceProvider)
                .setTitle(LocaleController.getString(R.string.InuQuranReciter))
                .setItems(QuranPlayer.RECITERS.map { (if (LocaleController.isRTL) it.nameAr else it.nameEn) as CharSequence }.toTypedArray()) { _, which ->
                    QuranPlayer.reciter = which
                    refresh()
                }.show()
            ROW_SLEEP -> {
                val minutes = intArrayOf(0, 15, 30, 45, 60)
                AlertDialog.Builder(ctx, resourceProvider)
                    .setTitle(LocaleController.getString(R.string.InuQuranSleep))
                    .setItems(minutes.map { if (it == 0) LocaleController.getString(R.string.InuQuranSleepOff) else LocaleController.formatString(R.string.InuQuranSleepMinutes, it) as CharSequence }.toTypedArray()) { _, which ->
                        QuranPlayer.sleepIn(minutes[which])
                    }.show()
            }
            ROW_WIRD -> {
                val options = intArrayOf(0, 1, 2, 3, 5, 10)
                AlertDialog.Builder(ctx, resourceProvider)
                    .setTitle(LocaleController.getString(R.string.InuQuranWird))
                    .setItems(options.map { if (it == 0) LocaleController.getString(R.string.InuQuranSleepOff) else LocaleController.formatString(R.string.InuQuranWirdSurahs, it) as CharSequence }.toTypedArray()) { _, which ->
                        QuranPlayer.setWirdTarget(options[which])
                        refresh()
                    }.show()
            }
            else -> {
                val surah = item.id - ROW_BASE + 1
                if (surah in 1..114) presentFragment(QuranReaderActivity(surah))
            }
        }
    }

    private fun failed() {
        BulletinFactory.of(this).createErrorBulletin(LocaleController.getString(R.string.InuQuranFailed)).show()
    }

    companion object {
        private const val ROW_BASE = 41000
        private const val ROW_TOGGLE = 40990
        private const val ROW_STOP = 40991
        private const val ROW_CONTINUE = 40992
        private const val ROW_RECITER = 40993
        private const val ROW_SLEEP = 40994
        private const val ROW_WIRD = 40995
    }
}

// entiny: one surah as uthmani text with numbered ayahs, a play button for its audio and "mark as read" for the wird
class QuranReaderActivity(private val surah: Int) : BaseFragment() {
    private var textView: TextView? = null

    override fun createView(context: Context): View {
        actionBar.setBackButtonImage(R.drawable.ic_ab_back)
        actionBar.setTitle(QuranPlayer.SURAHS[surah - 1])
        actionBar.setActionBarMenuOnItemClick(object : ActionBar.ActionBarMenuOnItemClick() {
            override fun onItemClick(id: Int) {
                when (id) {
                    -1 -> finishFragment()
                    1 -> QuranPlayer.play(surah) { BulletinFactory.of(this@QuranReaderActivity).createErrorBulletin(LocaleController.getString(R.string.InuQuranFailed)).show() }
                    2 -> {
                        QuranPlayer.markRead()
                        BulletinFactory.of(this@QuranReaderActivity).createSimpleBulletin(R.raw.done, LocaleController.getString(R.string.InuQuranMarked)).show()
                    }
                }
            }
        })
        val menu = actionBar.createMenu()
        menu.addItem(1, R.drawable.msg_round_play_m)
        menu.addItem(2, R.drawable.msg_select)
        val root = FrameLayout(context)
        root.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite))
        val scroll = ScrollView(context)
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(AndroidUtilities.dp(20f), AndroidUtilities.dp(16f), AndroidUtilities.dp(20f), AndroidUtilities.dp(40f))
        }
        val tv = TextView(context).apply {
            setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText))
            textSize = 22f
            setLineSpacing(AndroidUtilities.dp(10f).toFloat(), 1f)
            gravity = Gravity.CENTER
            textDirection = View.TEXT_DIRECTION_RTL
            typeface = Typeface.SERIF
            setTextIsSelectable(true)
            text = LocaleController.getString(R.string.Loading)
        }
        textView = tv
        column.addView(tv)
        scroll.addView(column)
        root.addView(scroll, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT.toFloat()))
        fragmentView = root
        QuranPlayer.loadText(surah) { ayahs ->
            textView?.text = ayahs?.mapIndexed { i, a -> "$a ﴿${i + 1}﴾" }?.joinToString("  ")
                ?: LocaleController.getString(R.string.InuQuranFailed)
        }
        return root
    }
}
