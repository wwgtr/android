package desu.inugram.helpers.tools

// entiny: fixed hijri occasions shown in the calendar and occasion notifications
object IslamicData {
    class Occasion(val month: Int, val day: Int, val madhab: Int, val ar: String, val en: String)

    val OCCASIONS = listOf(
        Occasion(1, 1, 0, "رأس السنة الهجرية", "Islamic New Year"),
        Occasion(1, 10, 1, "ذكرى استشهاد الإمام الحسين (عاشوراء)", "Ashura, martyrdom of Imam Husayn"),
        Occasion(1, 10, 2, "يوم عاشوراء", "Day of Ashura"),
        Occasion(2, 20, 1, "زيارة الأربعين", "Arbaeen"),
        Occasion(2, 28, 1, "ذكرى وفاة النبي محمد واستشهاد الإمام الحسن", "Passing of the Prophet and martyrdom of Imam Hasan"),
        Occasion(3, 12, 2, "المولد النبوي الشريف", "Mawlid al-Nabi"),
        Occasion(3, 17, 1, "المولد النبوي الشريف ومولد الإمام الصادق", "Mawlid al-Nabi and birth of Imam al-Sadiq"),
        Occasion(6, 20, 1, "مولد السيدة فاطمة الزهراء", "Birth of Fatima al-Zahra"),
        Occasion(7, 13, 1, "مولد الإمام علي", "Birth of Imam Ali"),
        Occasion(7, 27, 0, "ذكرى الإسراء والمعراج والمبعث النبوي", "Isra and Mi'raj, the Mab'ath"),
        Occasion(8, 15, 0, "ليلة النصف من شعبان", "Mid-Sha'ban"),
        Occasion(9, 1, 0, "بداية شهر رمضان", "First of Ramadan"),
        Occasion(9, 19, 1, "ليلة القدر الأولى", "First Night of Qadr"),
        Occasion(9, 21, 1, "ذكرى استشهاد الإمام علي", "Martyrdom of Imam Ali"),
        Occasion(9, 27, 2, "ليلة القدر (المرجّحة)", "Laylat al-Qadr (likely)"),
        Occasion(10, 1, 0, "عيد الفطر", "Eid al-Fitr"),
        Occasion(12, 9, 0, "يوم عرفة", "Day of Arafah"),
        Occasion(12, 10, 0, "عيد الأضحى", "Eid al-Adha"),
        Occasion(12, 18, 1, "عيد الغدير", "Eid al-Ghadir"),
        Occasion(12, 24, 1, "يوم المباهلة", "Day of Mubahala"),
    )

    class Upcoming(val occasion: Occasion, val year: Int, val month: Int, val day: Int, val inDays: Int)

    // entiny: walks the next year of days through the tabular calendar instead of inverting it
    fun upcoming(madhab: Int, adjust: Int, days: Int = 366): List<Upcoming> {
        // entiny: occasions follow the jafari calendar
        val want = 1
        val list = OCCASIONS.filter { it.madhab == 0 || it.madhab == want }
        val out = ArrayList<Upcoming>()
        val c = java.util.Calendar.getInstance()
        for (i in 0 until days) {
            val h = desu.inugram.helpers.prayer.HijriDate.fromGregorian(c.get(java.util.Calendar.YEAR), c.get(java.util.Calendar.MONTH) + 1, c.get(java.util.Calendar.DAY_OF_MONTH), adjust)
            for (o in list) if (o.month == h.month && o.day == h.day) {
                out.add(Upcoming(o, c.get(java.util.Calendar.YEAR), c.get(java.util.Calendar.MONTH) + 1, c.get(java.util.Calendar.DAY_OF_MONTH), i))
            }
            c.add(java.util.Calendar.DAY_OF_MONTH, 1)
        }
        return out
    }
}
