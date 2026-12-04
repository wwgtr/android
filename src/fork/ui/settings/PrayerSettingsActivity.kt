package desu.inugram.ui.settings

import android.view.View
import desu.inugram.InuConfig
import desu.inugram.SearchRegistry
import desu.inugram.helpers.InuUtils
import desu.inugram.helpers.prayer.AdhanNotifier
import desu.inugram.helpers.prayer.AdhanScheduler
import desu.inugram.helpers.prayer.PrayerHelper
import desu.inugram.helpers.prayer.PrayerTimes
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.tgnet.TLRPC
import org.telegram.ui.Components.ChatAttachAlertLocationLayout
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter
import org.telegram.ui.LocationActivity

class PrayerSettingsActivity : SettingsPageActivity() {

    override fun getTitle(): CharSequence = LocaleController.getString(R.string.InuPrayerTimes)

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter) {
        items.add(UItem.asCheck(ROW_ENABLED, LocaleController.getString(R.string.InuPrayerTimes)).also { it.checked = InuConfig.PRAYER_TIMES.value })
        items.add(UItem.asShadow(LocaleController.getString(R.string.InuPrayerTimesInfo)))

        if (!InuConfig.PRAYER_TIMES.value) return

        items.add(UItem.asHeader(LocaleController.getString(R.string.InuPrayerLocation)))
        items.add(UItem.asButton(ROW_LOCATION, LocaleController.getString(R.string.InuPrayerSelectOnMap), PrayerHelper.locationLabel()))
        items.add(UItem.asButton(ROW_METHOD, LocaleController.getString(R.string.InuPrayerMethod), methodLabel()))
        items.add(UItem.asButton(ROW_ASR, LocaleController.getString(R.string.InuPrayerAsrMethod), asrLabel()))
        items.add(UItem.asShadow(LocaleController.getString(R.string.InuPrayerMethodInfo)))

        val times = PrayerHelper.today()
        if (times != null) {
            items.add(UItem.asHeader(LocaleController.getString(R.string.InuPrayerToday)))
            for (slot in TIMETABLE) {
                items.add(
                    UItem.asButton(
                        timetableIds.getValue(slot),
                        LocaleController.getString(PrayerHelper.titleRes(slot)),
                        PrayerHelper.formatClock(times.minutesOfDay(slot)),
                    ),
                )
            }
            items.add(UItem.asShadow(null))
        }

        items.add(UItem.asHeader(LocaleController.getString(R.string.InuPrayerNotifyFor)))
        for (slot in PrayerHelper.NOTIFIABLE) {
            items.add(
                UItem.asCheck(notifyIds.getValue(slot), LocaleController.getString(PrayerHelper.titleRes(slot)))
                    .also { it.checked = PrayerHelper.notifies(slot) },
            )
        }
        items.add(UItem.asShadow(null))

        items.add(UItem.asHeader(LocaleController.getString(R.string.InuPrayerDelivery)))
        items.add(UItem.asCheck(ROW_IN_APP, LocaleController.getString(R.string.InuPrayerInApp)).also { it.checked = InuConfig.PRAYER_IN_APP.value })
        items.add(UItem.asCheck(ROW_SYSTEM, LocaleController.getString(R.string.InuPrayerSystem)).also { it.checked = InuConfig.PRAYER_SYSTEM.value })
        items.add(UItem.asButton(ROW_SOUND, LocaleController.getString(R.string.InuPrayerSound), soundLabel()))
        items.add(UItem.asCheck(ROW_VIBRATE, LocaleController.getString(R.string.InuPrayerVibrate)).also { it.checked = InuConfig.PRAYER_VIBRATE.value })
        items.add(UItem.asButton(ROW_PRE, LocaleController.getString(R.string.InuPrayerPreReminder), preLabel()))
        items.add(UItem.asShadow(LocaleController.getString(R.string.InuPrayerDeliveryInfo)))

        if (!AdhanScheduler.canScheduleExact()) {
            items.add(UItem.asShadow(LocaleController.getString(R.string.InuPrayerExactAlarmWarning)))
        }
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        when (item.id) {
            ROW_ENABLED -> {
                InuConfig.PRAYER_TIMES.value = !InuConfig.PRAYER_TIMES.value
                AdhanScheduler.reschedule()
                refreshRows()
            }

            ROW_LOCATION -> openMapPicker()
            ROW_METHOD -> cycle(InuConfig.PRAYER_METHOD, PrayerTimes.Method.entries.size)
            ROW_ASR -> cycle(InuConfig.PRAYER_ASR, PrayerTimes.Asr.entries.size)
            ROW_IN_APP -> toggle(InuConfig.PRAYER_IN_APP)
            ROW_SYSTEM -> toggle(InuConfig.PRAYER_SYSTEM)
            ROW_VIBRATE -> toggle(InuConfig.PRAYER_VIBRATE)
            ROW_SOUND -> cycle(InuConfig.PRAYER_SOUND, 3)
            ROW_PRE -> {
                val steps = intArrayOf(0, 5, 10, 15, 20, 30)
                val current = steps.indexOf(InuConfig.PRAYER_PRE_MINUTES.value).takeIf { it >= 0 } ?: 0
                InuConfig.PRAYER_PRE_MINUTES.value = steps[(current + 1) % steps.size]
                AdhanScheduler.reschedule()
                refreshRows()
            }

            else -> {
                val slot = notifyIds.entries.firstOrNull { it.value == item.id }?.key ?: return
                setNotifies(slot, !PrayerHelper.notifies(slot))
                AdhanScheduler.reschedule()
                refreshRows()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshRows()
    }

    override fun onFragmentDestroy() {
        super.onFragmentDestroy()
        AdhanNotifier.stop()
    }

    private fun refreshRows() {
        listView?.adapter?.update(true)
    }

    private fun toggle(item: InuConfig.BoolItem) {
        item.value = !item.value
        AdhanScheduler.reschedule()
        refreshRows()
    }

    private fun cycle(item: InuConfig.Item<Int>, count: Int) {
        item.value = (item.value + 1) % count
        AdhanScheduler.reschedule()
        refreshRows()
    }

    private fun setNotifies(slot: PrayerTimes.Slot, value: Boolean) {
        when (slot) {
            PrayerTimes.Slot.FAJR -> InuConfig.PRAYER_NOTIFY_FAJR.value = value
            PrayerTimes.Slot.SUNRISE -> InuConfig.PRAYER_NOTIFY_SUNRISE.value = value
            PrayerTimes.Slot.DHUHR -> InuConfig.PRAYER_NOTIFY_DHUHR.value = value
            PrayerTimes.Slot.ASR -> InuConfig.PRAYER_NOTIFY_ASR.value = value
            PrayerTimes.Slot.MAGHRIB -> InuConfig.PRAYER_NOTIFY_MAGHRIB.value = value
            PrayerTimes.Slot.ISHA -> InuConfig.PRAYER_NOTIFY_ISHA.value = value
            else -> Unit
        }
    }

    private fun methodLabel(): CharSequence = when (PrayerHelper.method()) {
        PrayerTimes.Method.JAFARI -> LocaleController.getString(R.string.InuPrayerMethodJafari)
        PrayerTimes.Method.TEHRAN -> LocaleController.getString(R.string.InuPrayerMethodTehran)
        PrayerTimes.Method.KARACHI -> LocaleController.getString(R.string.InuPrayerMethodKarachi)
        PrayerTimes.Method.MAKKAH -> LocaleController.getString(R.string.InuPrayerMethodMakkah)
        PrayerTimes.Method.EGYPT -> LocaleController.getString(R.string.InuPrayerMethodEgypt)
        PrayerTimes.Method.ISNA -> LocaleController.getString(R.string.InuPrayerMethodIsna)
        PrayerTimes.Method.MWL -> LocaleController.getString(R.string.InuPrayerMethodMwl)
    }

    private fun asrLabel(): CharSequence = when (PrayerHelper.asr()) {
        PrayerTimes.Asr.STANDARD -> LocaleController.getString(R.string.InuPrayerAsrStandard)
        PrayerTimes.Asr.HANAFI -> LocaleController.getString(R.string.InuPrayerAsrHanafi)
    }

    private fun soundLabel(): CharSequence = when (InuConfig.PRAYER_SOUND.value) {
        AdhanNotifier.SOUND_SILENT -> LocaleController.getString(R.string.InuPrayerSoundSilent)
        AdhanNotifier.SOUND_CUSTOM -> InuConfig.PRAYER_SOUND_NAME.value.ifEmpty { LocaleController.getString(R.string.InuPrayerSoundCustom) }
        else -> LocaleController.getString(R.string.InuPrayerSoundDefault)
    }

    private fun preLabel(): CharSequence {
        val minutes = InuConfig.PRAYER_PRE_MINUTES.value
        if (minutes <= 0) return LocaleController.getString(R.string.InuPrayerPreReminderOff)
        return LocaleController.formatPluralString("Minutes", minutes)
    }

    private fun openMapPicker() {
        val fragment = LocationActivity(ChatAttachAlertLocationLayout.LOCATION_TYPE_BIZ)
        PrayerHelper.point()?.let { current ->
            val initial = TLRPC.TL_channelLocation()
            val geo = TLRPC.TL_geoPoint()
            geo.lat = current.first
            geo._long = current.second
            initial.geo_point = geo
            initial.address = InuConfig.PRAYER_LOCATION_ADDRESS.value
            fragment.setInitialLocation(initial)
        }
        fragment.setDelegate { location, _, _, _, _ ->
            val geo = location?.geo ?: return@setDelegate
            val address = fragment.addressName?.takeIf { it.isNotEmpty() }
                ?: (location as? TLRPC.TL_messageMediaVenue)?.address
            PrayerHelper.setPoint(geo.lat, geo._long, address)
            refreshRows()
        }
        presentFragment(fragment)
    }

    companion object {
        private val TIMETABLE = listOf(
            PrayerTimes.Slot.IMSAK,
            PrayerTimes.Slot.FAJR,
            PrayerTimes.Slot.SUNRISE,
            PrayerTimes.Slot.DHUHR,
            PrayerTimes.Slot.ASR,
            PrayerTimes.Slot.MAGHRIB,
            PrayerTimes.Slot.ISHA,
            PrayerTimes.Slot.MIDNIGHT,
        )

        private val ROW_ENABLED = InuUtils.generateId()
        private val ROW_LOCATION = InuUtils.generateId()
        private val ROW_METHOD = InuUtils.generateId()
        private val ROW_ASR = InuUtils.generateId()
        private val ROW_IN_APP = InuUtils.generateId()
        private val ROW_SYSTEM = InuUtils.generateId()
        private val ROW_SOUND = InuUtils.generateId()
        private val ROW_VIBRATE = InuUtils.generateId()
        private val ROW_PRE = InuUtils.generateId()

        private val timetableIds: Map<PrayerTimes.Slot, Int> = TIMETABLE.associateWith { InuUtils.generateId() }
        private val notifyIds: Map<PrayerTimes.Slot, Int> = PrayerHelper.NOTIFIABLE.associateWith { InuUtils.generateId() }

        @JvmField
        val PAGE = SearchRegistry.Page(
            slug = "prayer-times",
            titleRes = R.string.InuPrayerTimes,
            iconRes = R.drawable.msg_autodelete,
            factory = ::PrayerSettingsActivity,
            entries = listOf(
                SearchRegistry.Entry("prayer-enabled", R.string.InuPrayerTimes, ROW_ENABLED),
                SearchRegistry.Entry("prayer-location", R.string.InuPrayerLocation, ROW_LOCATION),
                SearchRegistry.Entry("prayer-method", R.string.InuPrayerMethod, ROW_METHOD),
                SearchRegistry.Entry("prayer-sound", R.string.InuPrayerSound, ROW_SOUND),
                SearchRegistry.Entry("prayer-pre-reminder", R.string.InuPrayerPreReminder, ROW_PRE),
            ),
        )
    }
}
