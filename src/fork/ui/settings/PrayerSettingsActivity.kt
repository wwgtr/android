package desu.inugram.ui.settings

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.view.View
import desu.inugram.InuConfig
import desu.inugram.SearchRegistry
import desu.inugram.helpers.InuUtils
import desu.inugram.helpers.prayer.AdhanNotifier
import desu.inugram.helpers.prayer.AdhanScheduler
import desu.inugram.helpers.prayer.HijriDate
import desu.inugram.helpers.prayer.PrayerHelper
import desu.inugram.helpers.prayer.PrayerLocationHelper
import desu.inugram.helpers.prayer.PrayerTimes
import org.telegram.messenger.FileLog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.ui.Cells.TextCell
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter

class PrayerSettingsActivity : SettingsPageActivity() {

    override fun getTitle(): CharSequence = LocaleController.getString(R.string.InuPrayerTimes)

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter?) {
        items.add(UItem.asCheck(ROW_ENABLED, LocaleController.getString(R.string.InuPrayerTimes)).also { it.checked = InuConfig.PRAYER_TIMES.value })
        items.add(UItem.asShadow(LocaleController.getString(R.string.InuPrayerTimesInfo)))
        if (!InuConfig.PRAYER_TIMES.value) return

        val auto = PrayerLocationHelper.isAuto()
        items.add(UItem.asHeader(LocaleController.getString(R.string.InuPrayerLocation)))
        items.add(UItem.asRadio(ROW_LOC_AUTO, LocaleController.getString(R.string.InuPrayerLocationAuto)).also { it.checked = auto })
        items.add(
            UItem.asRadio(ROW_LOC_MAP, LocaleController.getString(R.string.InuPrayerSelectOnMap), if (!auto) PrayerHelper.locationLabel() else null)
                .also { it.checked = !auto && PrayerHelper.hasLocation() },
        )
        if (!auto) mapButton()?.let { items.add(UItem.asCustom(it)) }
        items.add(UItem.asShadow(LocaleController.getString(if (auto) R.string.InuPrayerLocationAutoInfo else R.string.InuPrayerLocationMapInfo)))

        val jafari = PrayerHelper.isJafari()
        items.add(UItem.asHeader(LocaleController.getString(R.string.InuPrayerMadhab)))
        items.add(UItem.asRadio(ROW_MADHAB_JAFARI, LocaleController.getString(R.string.InuPrayerMadhabJafari)).also { it.checked = jafari })
        items.add(UItem.asRadio(ROW_MADHAB_SUNNI, LocaleController.getString(R.string.InuPrayerMadhabSunni)).also { it.checked = !jafari })
        items.add(UItem.asShadow(null))

        items.add(UItem.asHeader(LocaleController.getString(R.string.InuPrayerMethod)))
        val current = PrayerHelper.method()
        for (method in PrayerHelper.methodsForMadhab()) {
            items.add(UItem.asRadio(methodIds.getValue(method), methodLabel(method)).also { it.checked = method == current })
        }
        if (!jafari) {
            items.add(UItem.asShadow(null))
            items.add(UItem.asHeader(LocaleController.getString(R.string.InuPrayerAsrMethod)))
            val asr = PrayerHelper.asr()
            items.add(UItem.asRadio(ROW_ASR_STANDARD, LocaleController.getString(R.string.InuPrayerAsrStandard)).also { it.checked = asr == PrayerTimes.Asr.STANDARD })
            items.add(UItem.asRadio(ROW_ASR_HANAFI, LocaleController.getString(R.string.InuPrayerAsrHanafi)).also { it.checked = asr == PrayerTimes.Asr.HANAFI })
        }
        items.add(UItem.asShadow(LocaleController.getString(if (jafari) R.string.InuPrayerMadhabJafariInfo else R.string.InuPrayerMadhabSunniInfo)))

        desu.inugram.helpers.prayer.HmomenPrayerSource.refresh { refreshRows() }
        val times = PrayerHelper.today()
        if (times != null) {
            items.add(UItem.asHeader(LocaleController.getString(R.string.InuPrayerToday)))
            if (InuConfig.HIJRI_DATE.value) {
                val hijri = HijriDate.today(InuConfig.HIJRI_ADJUST.value)
                items.add(UItem.asButton(ROW_HIJRI, LocaleController.getString(R.string.InuHijriDate), HijriDate.format(hijri, LocaleController.isRTL)))
            }
            for (slot in timetable(jafari)) {
                items.add(UItem.asButton(timetableIds.getValue(slot), LocaleController.getString(PrayerHelper.titleRes(slot)), PrayerHelper.formatClock(times.minutesOfDay(slot))))
            }
            val source = if (desu.inugram.helpers.prayer.HmomenPrayerSource.isOnline()) R.string.InuPrayerSourceOnline else R.string.InuPrayerSourceLocal
            items.add(UItem.asShadow(LocaleController.getString(source)))
        }

        items.add(UItem.asHeader(LocaleController.getString(R.string.InuPrayerNotifyFor)))
        for (slot in PrayerHelper.NOTIFIABLE) {
            items.add(UItem.asCheck(notifyIds.getValue(slot), LocaleController.getString(PrayerHelper.titleRes(slot))).also { it.checked = PrayerHelper.notifies(slot) })
        }
        items.add(UItem.asShadow(null))

        items.add(UItem.asHeader(LocaleController.getString(R.string.InuPrayerDelivery)))
        items.add(UItem.asCheck(ROW_IN_APP, LocaleController.getString(R.string.InuPrayerInApp)).also { it.checked = InuConfig.PRAYER_IN_APP.value })
        items.add(UItem.asCheck(ROW_SYSTEM, LocaleController.getString(R.string.InuPrayerSystem)).also { it.checked = InuConfig.PRAYER_SYSTEM.value })
        items.add(UItem.asButton(ROW_SOUND, LocaleController.getString(R.string.InuPrayerSound), soundLabel()))
        if (InuConfig.PRAYER_SOUND.value == AdhanNotifier.SOUND_CUSTOM) {
            items.add(UItem.asButton(ROW_SOUND_FILE, LocaleController.getString(R.string.InuPrayerAdhanFile), InuConfig.PRAYER_SOUND_NAME.value.ifEmpty { notSet() }))
            items.add(UItem.asButton(ROW_FAJR_FILE, LocaleController.getString(R.string.InuPrayerFajrFile), InuConfig.PRAYER_FAJR_SOUND_NAME.value.ifEmpty { LocaleController.getString(R.string.InuPrayerFajrFileSame) }))
        }
        items.add(UItem.asCheck(ROW_VIBRATE, LocaleController.getString(R.string.InuPrayerVibrate)).also { it.checked = InuConfig.PRAYER_VIBRATE.value })
        items.add(UItem.asButton(ROW_PRE, LocaleController.getString(R.string.InuPrayerPreReminder), minutesLabel(InuConfig.PRAYER_PRE_MINUTES.value)))
        items.add(UItem.asShadow(LocaleController.getString(R.string.InuPrayerDeliveryInfo)))

        val ramadan = InuConfig.PRAYER_RAMADAN.value
        items.add(UItem.asHeader(LocaleController.getString(R.string.InuRamadan)))
        items.add(UItem.asRadio(ROW_RAMADAN_OFF, LocaleController.getString(R.string.InuRamadanOff)).also { it.checked = ramadan == PrayerHelper.RAMADAN_OFF })
        items.add(UItem.asRadio(ROW_RAMADAN_AUTO, LocaleController.getString(R.string.InuRamadanAuto)).also { it.checked = ramadan == PrayerHelper.RAMADAN_AUTO })
        items.add(UItem.asRadio(ROW_RAMADAN_ALWAYS, LocaleController.getString(R.string.InuRamadanAlways)).also { it.checked = ramadan == PrayerHelper.RAMADAN_ALWAYS })
        if (ramadan != PrayerHelper.RAMADAN_OFF) {
            items.add(UItem.asButton(ROW_SUHOOR, LocaleController.getString(R.string.InuRamadanSuhoor), minutesLabel(InuConfig.PRAYER_SUHOOR_MINUTES.value)))
        }
        items.add(UItem.asShadow(LocaleController.getString(R.string.InuRamadanInfo)))

        items.add(UItem.asHeader(LocaleController.getString(R.string.InuHadithSection)))
        items.add(UItem.asCheck(ROW_HADITH, LocaleController.getString(R.string.InuHadithDaily)).also { it.checked = InuConfig.DAILY_HADITH.value })
        if (InuConfig.DAILY_HADITH.value) {
            items.add(UItem.asButton(ROW_HADITH_SLOT, LocaleController.getString(R.string.InuHadithBefore), LocaleController.getString(PrayerHelper.titleRes(hadithSlot()))))
            items.add(UItem.asButton(ROW_HADITH_LEAD, LocaleController.getString(R.string.InuHadithLead), LocaleController.formatPluralString("Minutes", InuConfig.HADITH_LEAD_MINUTES.value)))
        }
        items.add(UItem.asShadow(LocaleController.getString(R.string.InuHadithInfo)))

        if (!AdhanScheduler.canScheduleExact()) {
            items.add(UItem.asShadow(LocaleController.getString(R.string.InuPrayerExactAlarmWarning)))
        }
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        when (item.id) {
            ROW_ENABLED -> {
                InuConfig.PRAYER_TIMES.value = !InuConfig.PRAYER_TIMES.value
                AdhanScheduler.reschedule()
            }

            ROW_LOC_AUTO -> requestAutoLocation()
            ROW_LOC_MAP -> openMapPicker()
            ROW_MADHAB_JAFARI -> PrayerHelper.setMadhab(PrayerHelper.MADHAB_JAFARI)
            ROW_MADHAB_SUNNI -> PrayerHelper.setMadhab(PrayerHelper.MADHAB_SUNNI)
            ROW_ASR_STANDARD -> setAsr(PrayerTimes.Asr.STANDARD)
            ROW_ASR_HANAFI -> setAsr(PrayerTimes.Asr.HANAFI)
            ROW_IN_APP -> toggle(InuConfig.PRAYER_IN_APP)
            ROW_SYSTEM -> toggle(InuConfig.PRAYER_SYSTEM)
            ROW_VIBRATE -> toggle(InuConfig.PRAYER_VIBRATE)
            ROW_SOUND -> cycle(InuConfig.PRAYER_SOUND, 3)
            ROW_SOUND_FILE -> pickSound(REQ_SOUND)
            ROW_FAJR_FILE -> pickSound(REQ_FAJR)
            ROW_PRE -> step(InuConfig.PRAYER_PRE_MINUTES, intArrayOf(0, 5, 10, 15, 20, 30))
            ROW_SUHOOR -> step(InuConfig.PRAYER_SUHOOR_MINUTES, intArrayOf(0, 15, 30, 45, 60, 90))
            ROW_RAMADAN_OFF -> setRamadan(PrayerHelper.RAMADAN_OFF)
            ROW_RAMADAN_AUTO -> setRamadan(PrayerHelper.RAMADAN_AUTO)
            ROW_RAMADAN_ALWAYS -> setRamadan(PrayerHelper.RAMADAN_ALWAYS)
            ROW_HADITH -> { toggle(InuConfig.DAILY_HADITH); refreshRows() }
            ROW_HADITH_SLOT -> { cycleHadithSlot(); refreshRows() }
            ROW_HADITH_LEAD -> step(InuConfig.HADITH_LEAD_MINUTES, intArrayOf(5, 10, 15, 20, 30))
            else -> {
                methodIds.entries.firstOrNull { it.value == item.id }?.key?.let {
                    PrayerHelper.setMethod(it)
                    return
                }
                val slot = notifyIds.entries.firstOrNull { it.value == item.id }?.key ?: return
                setNotifies(slot, !PrayerHelper.notifies(slot))
                AdhanScheduler.reschedule()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        PrayerLocationHelper.refreshSilently()
        refreshRows()
    }

    override fun onFragmentDestroy() {
        super.onFragmentDestroy()
        AdhanNotifier.stop()
    }

    private fun refreshRows() {
        listView?.adapter?.update(true)
    }

    private fun requestAutoLocation() {
        if (!PrayerLocationHelper.isLocationServiceOn()) {
            val ctx = parentActivity ?: return
            AlertDialog.Builder(ctx, resourceProvider)
                .setTitle(LocaleController.getString(R.string.InuPrayerLocationAuto))
                .setMessage(LocaleController.getString(R.string.InuPrayerGpsOff))
                .setPositiveButton(LocaleController.getString(R.string.InuPrayerGpsOpen)) { _, _ ->
                    runCatching { ctx.startActivity(Intent(android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }
                }
                .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
                .show()
            return
        }
        runCatching { BulletinFactory.of(this).createSimpleBulletin(R.raw.info, LocaleController.getString(R.string.InuPrayerLocating)).show() }
        PrayerLocationHelper.requestAuto(parentActivity) { ok ->
            if (ok) {
                runCatching { BulletinFactory.of(this).createSimpleBulletin(R.raw.done, LocaleController.getString(R.string.InuPrayerLocated)).show() }
                desu.inugram.helpers.prayer.HmomenPrayerSource.refresh(force = true) { refreshRows() }
            } else {
                showError(LocaleController.getString(R.string.InuPrayerLocationAutoFailed))
            }
            refreshRows()
        }
    }

    // entiny: a direct click listener, so the map opens even if the list never dispatches the row click
    private fun mapButton(): View? {
        val ctx = context ?: return null
        return TextCell(ctx, resourceProvider).apply {
            setTextAndIcon(LocaleController.getString(R.string.InuPrayerChangeOnMap), R.drawable.msg_location, false)
            background = Theme.getSelectorDrawable(false)
            setOnClickListener { openMapPicker() }
        }
    }

    // entiny: every failure surfaces as a bulletin, a silent no-op on this row already cost a debugging round
    private fun openMapPicker() {
        try {
            val start = PrayerHelper.point()
            presentFragment(desu.inugram.ui.tools.MapPointPickerActivity(start?.first, start?.second) { lat, lon ->
                PrayerLocationHelper.useManual()
                PrayerHelper.setPoint(lat, lon, null)
                PrayerLocationHelper.describe(lat, lon)
                refreshRows()
            })
        } catch (e: Throwable) {
            FileLog.e(e)
            showError(LocaleController.getString(R.string.InuPrayerMapFailed) + "\n" + (e.message ?: e.javaClass.simpleName))
        }
    }

    private fun showError(text: String) {
        runCatching { BulletinFactory.of(this).createErrorBulletin(text).show() }
    }

    private fun pickSound(request: Int) {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "audio/*"
        }
        runCatching { startActivityForResult(intent, request) }
            .onFailure { showError(LocaleController.getString(R.string.ErrorOccurred)) }
    }

    override fun onActivityResultFragment(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode != REQ_SOUND && requestCode != REQ_FAJR) return
        if (resultCode != Activity.RESULT_OK) return
        val uri = data?.data ?: return
        val ctx = context ?: parentActivity ?: return
        // entiny: without the persisted grant the file is unreadable once the app restarts
        runCatching { ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        val name = displayName(uri) ?: uri.lastPathSegment.orEmpty()
        if (requestCode == REQ_SOUND) {
            InuConfig.PRAYER_SOUND_URI.value = uri.toString()
            InuConfig.PRAYER_SOUND_NAME.value = name
        } else {
            InuConfig.PRAYER_FAJR_SOUND_URI.value = uri.toString()
            InuConfig.PRAYER_FAJR_SOUND_NAME.value = name
        }
        refreshRows()
    }

    private fun displayName(uri: Uri): String? = runCatching {
        context?.contentResolver?.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()

    private fun toggle(item: InuConfig.BoolItem) {
        item.value = !item.value
        AdhanScheduler.reschedule()
    }

    private fun cycle(item: InuConfig.Item<Int>, count: Int) {
        item.value = (item.value + 1) % count
        AdhanScheduler.reschedule()
    }

    private fun step(item: InuConfig.Item<Int>, steps: IntArray) {
        val index = steps.indexOf(item.value).takeIf { it >= 0 } ?: 0
        item.value = steps[(index + 1) % steps.size]
        AdhanScheduler.reschedule()
    }

    private fun setAsr(asr: PrayerTimes.Asr) {
        InuConfig.PRAYER_ASR.value = asr.ordinal
        AdhanScheduler.reschedule()
    }

    private fun setRamadan(mode: Int) {
        InuConfig.PRAYER_RAMADAN.value = mode
        AdhanScheduler.reschedule()
    }

    private val HADITH_SLOTS = listOf(
        PrayerTimes.Slot.FAJR, PrayerTimes.Slot.SUNRISE, PrayerTimes.Slot.DHUHR,
        PrayerTimes.Slot.ASR, PrayerTimes.Slot.MAGHRIB, PrayerTimes.Slot.ISHA,
    )

    private fun hadithSlot(): PrayerTimes.Slot =
        PrayerTimes.Slot.entries.getOrNull(InuConfig.HADITH_SLOT.value)?.takeIf { it in HADITH_SLOTS } ?: PrayerTimes.Slot.FAJR

    private fun cycleHadithSlot() {
        val index = HADITH_SLOTS.indexOf(hadithSlot()).takeIf { it >= 0 } ?: 0
        InuConfig.HADITH_SLOT.value = HADITH_SLOTS[(index + 1) % HADITH_SLOTS.size].ordinal
        AdhanScheduler.reschedule()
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

    // entiny: sunni maghrib is sunset itself and jafari keeps midnight as the end of isha, so the table follows the madhab
    private fun timetable(jafari: Boolean): List<PrayerTimes.Slot> = buildList {
        add(PrayerTimes.Slot.IMSAK)
        add(PrayerTimes.Slot.FAJR)
        add(PrayerTimes.Slot.SUNRISE)
        add(PrayerTimes.Slot.DHUHR)
        add(PrayerTimes.Slot.ASR)
        if (jafari) add(PrayerTimes.Slot.SUNSET)
        add(PrayerTimes.Slot.MAGHRIB)
        add(PrayerTimes.Slot.ISHA)
        if (jafari) add(PrayerTimes.Slot.MIDNIGHT)
    }

    private fun methodLabel(method: PrayerTimes.Method): CharSequence = LocaleController.getString(
        when (method) {
            PrayerTimes.Method.JAFARI -> R.string.InuPrayerMethodJafari
            PrayerTimes.Method.TEHRAN -> R.string.InuPrayerMethodTehran
            PrayerTimes.Method.KARACHI -> R.string.InuPrayerMethodKarachi
            PrayerTimes.Method.MAKKAH -> R.string.InuPrayerMethodMakkah
            PrayerTimes.Method.EGYPT -> R.string.InuPrayerMethodEgypt
            PrayerTimes.Method.ISNA -> R.string.InuPrayerMethodIsna
            PrayerTimes.Method.MWL -> R.string.InuPrayerMethodMwl
        },
    )

    private fun soundLabel(): CharSequence = LocaleController.getString(
        when (InuConfig.PRAYER_SOUND.value) {
            AdhanNotifier.SOUND_SILENT -> R.string.InuPrayerSoundSilent
            AdhanNotifier.SOUND_CUSTOM -> R.string.InuPrayerSoundCustom
            else -> R.string.InuPrayerSoundDefault
        },
    )

    private fun minutesLabel(minutes: Int): CharSequence =
        if (minutes <= 0) LocaleController.getString(R.string.InuPrayerPreReminderOff) else LocaleController.formatPluralString("Minutes", minutes)

    private fun notSet(): String = LocaleController.getString(R.string.InuPrayerLocationNotSet)

    companion object {
        private const val REQ_SOUND = 4181
        private const val REQ_FAJR = 4182

        private val ROW_ENABLED = InuUtils.generateId()
        private val ROW_LOC_AUTO = InuUtils.generateId()
        private val ROW_LOC_MAP = InuUtils.generateId()
        private val ROW_MADHAB_JAFARI = InuUtils.generateId()
        private val ROW_MADHAB_SUNNI = InuUtils.generateId()
        private val ROW_ASR_STANDARD = InuUtils.generateId()
        private val ROW_ASR_HANAFI = InuUtils.generateId()
        private val ROW_HIJRI = InuUtils.generateId()
        private val ROW_IN_APP = InuUtils.generateId()
        private val ROW_SYSTEM = InuUtils.generateId()
        private val ROW_SOUND = InuUtils.generateId()
        private val ROW_SOUND_FILE = InuUtils.generateId()
        private val ROW_FAJR_FILE = InuUtils.generateId()
        private val ROW_VIBRATE = InuUtils.generateId()
        private val ROW_PRE = InuUtils.generateId()
        private val ROW_RAMADAN_OFF = InuUtils.generateId()
        private val ROW_RAMADAN_AUTO = InuUtils.generateId()
        private val ROW_RAMADAN_ALWAYS = InuUtils.generateId()
        private val ROW_SUHOOR = InuUtils.generateId()
        private val ROW_HADITH = InuUtils.generateId()
        private val ROW_HADITH_SLOT = InuUtils.generateId()
        private val ROW_HADITH_LEAD = InuUtils.generateId()

        private val timetableIds: Map<PrayerTimes.Slot, Int> = PrayerTimes.Slot.entries.associateWith { InuUtils.generateId() }
        private val notifyIds: Map<PrayerTimes.Slot, Int> = PrayerHelper.NOTIFIABLE.associateWith { InuUtils.generateId() }
        private val methodIds: Map<PrayerTimes.Method, Int> = PrayerTimes.Method.entries.associateWith { InuUtils.generateId() }

        @JvmField
        val PAGE = SearchRegistry.Page(
            slug = "prayer-times",
            titleRes = R.string.InuPrayerTimes,
            iconRes = R.drawable.msg_autodelete,
            factory = ::PrayerSettingsActivity,
            entries = listOf(
                SearchRegistry.Entry("prayer-enabled", R.string.InuPrayerTimes, ROW_ENABLED),
                SearchRegistry.Entry("prayer-location", R.string.InuPrayerLocation, ROW_LOC_MAP),
                SearchRegistry.Entry("prayer-madhab", R.string.InuPrayerMadhab, ROW_MADHAB_JAFARI),
                SearchRegistry.Entry("prayer-sound", R.string.InuPrayerSound, ROW_SOUND),
                SearchRegistry.Entry("prayer-ramadan", R.string.InuRamadan, ROW_RAMADAN_AUTO),
            ),
        )
    }
}
