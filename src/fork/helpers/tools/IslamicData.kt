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
        // entiny: expanded jafari (shia) occasions — births and martyrdoms of the twelve imams and the ahl al-bayt on the widely observed shia dates; a few events have alternate narrations
        Occasion(1, 25, 1, "استشهاد الإمام زين العابدين (السجّاد)", "Martyrdom of Imam al-Sajjad"),
        Occasion(2, 7, 1, "مولد الإمام موسى الكاظم", "Birth of Imam al-Kadhim"),
        Occasion(2, 29, 1, "استشهاد الإمام علي الرضا (آخر صفر)", "Martyrdom of Imam al-Ridha"),
        Occasion(3, 8, 1, "استشهاد الإمام الحسن العسكري", "Martyrdom of Imam al-Askari"),
        Occasion(3, 9, 1, "عيد الزهراء (بدء إمامة الإمام المهدي)", "Eid al-Zahra"),
        Occasion(4, 8, 1, "مولد الإمام الحسن العسكري", "Birth of Imam al-Askari"),
        Occasion(5, 13, 1, "استشهاد السيدة فاطمة الزهراء (الفاطمية الأولى)", "Martyrdom of Fatima al-Zahra (first)"),
        Occasion(6, 3, 1, "استشهاد السيدة فاطمة الزهراء (الفاطمية الثانية)", "Martyrdom of Fatima al-Zahra (second)"),
        Occasion(7, 1, 1, "مولد الإمام محمد الباقر", "Birth of Imam al-Baqir"),
        Occasion(7, 3, 1, "استشهاد الإمام علي الهادي", "Martyrdom of Imam al-Hadi"),
        Occasion(7, 10, 1, "مولد الإمام محمد الجواد", "Birth of Imam al-Jawad"),
        Occasion(7, 25, 1, "استشهاد الإمام موسى الكاظم", "Martyrdom of Imam al-Kadhim"),
        Occasion(8, 1, 1, "مولد السيدة زينب", "Birth of Sayyida Zaynab"),
        Occasion(8, 3, 1, "مولد الإمام الحسين", "Birth of Imam al-Husayn"),
        Occasion(8, 4, 1, "مولد أبي الفضل العباس", "Birth of al-Abbas"),
        Occasion(8, 5, 1, "مولد الإمام زين العابدين (السجّاد)", "Birth of Imam al-Sajjad"),
        Occasion(8, 11, 1, "مولد علي الأكبر", "Birth of Ali al-Akbar"),
        Occasion(8, 15, 1, "مولد الإمام المهدي", "Birth of Imam al-Mahdi"),
        Occasion(9, 10, 1, "وفاة السيدة خديجة", "Passing of Lady Khadija"),
        Occasion(9, 15, 1, "مولد الإمام الحسن المجتبى", "Birth of Imam al-Hasan"),
        Occasion(10, 8, 1, "ذكرى هدم قبور البقيع", "Day of Sorrow (demolition of al-Baqi)"),
        Occasion(10, 25, 1, "استشهاد الإمام جعفر الصادق", "Martyrdom of Imam al-Sadiq"),
        Occasion(11, 11, 1, "مولد الإمام علي الرضا", "Birth of Imam al-Ridha"),
        Occasion(11, 29, 1, "استشهاد الإمام محمد الجواد", "Martyrdom of Imam al-Jawad"),
        Occasion(12, 7, 1, "استشهاد الإمام محمد الباقر", "Martyrdom of Imam al-Baqir"),
        Occasion(12, 15, 1, "مولد الإمام علي الهادي", "Birth of Imam al-Hadi"),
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
