package desu.inugram.helpers.tools

import desu.inugram.helpers.chat.WordPattern
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessagesStorage
import org.telegram.tgnet.TLRPC
import java.util.Calendar

// entiny: statistics from the messages already cached on this device, nothing is fetched from the server
object ChatStatsHelper {
    private const val MAX_ROWS = 20_000

    class Stats(
        val total: Int,
        val firstDate: Int,
        val lastDate: Int,
        val bySender: List<Pair<Long, Int>>,
        val byHour: IntArray,
        val topWords: List<Pair<String, Int>>,
        val media: Int,
        val outgoing: Int,
    )

    // entiny: runs on the storage queue; callers get the result back on the same thread
    fun compute(account: Int, dialogId: Long): Stats {
        val db = MessagesStorage.getInstance(account).database
        val senders = HashMap<Long, Int>()
        val words = HashMap<String, Int>()
        val hours = IntArray(24)
        var total = 0
        var media = 0
        var outgoing = 0
        var first = Int.MAX_VALUE
        var last = 0
        val calendar = Calendar.getInstance()
        val cursor = db.queryFinalized("SELECT data FROM messages_v2 WHERE uid = ? ORDER BY date DESC LIMIT $MAX_ROWS", dialogId)
        try {
            while (cursor.next()) {
                val data = try { cursor.byteBufferValue(0) } catch (_: Throwable) { null } ?: continue
                val message = try {
                    TLRPC.Message.TLdeserialize(data, data.readInt32(false), false)
                } catch (_: Throwable) {
                    null
                } finally {
                    data.reuse()
                } ?: continue
                if (message.action != null) continue
                total++
                if (message.out) outgoing++
                val from = MessageObject.getPeerId(message.from_id).takeIf { it != 0L } ?: dialogId
                senders[from] = (senders[from] ?: 0) + 1
                if (message.media != null && message.media !is TLRPC.TL_messageMediaEmpty && message.media !is TLRPC.TL_messageMediaWebPage) media++
                if (message.date > 0) {
                    first = minOf(first, message.date)
                    last = maxOf(last, message.date)
                    calendar.timeInMillis = message.date * 1000L
                    hours[calendar.get(Calendar.HOUR_OF_DAY)]++
                }
                val text = message.message
                if (!text.isNullOrEmpty()) {
                    for (raw in text.split(Regex("[\\s\\p{Punct}،؛؟«»]+"))) {
                        val w = WordPattern.normalize(raw.lowercase())
                        if (w.length < 3 || w.all { it.isDigit() } || w in STOP) continue
                        words[w] = (words[w] ?: 0) + 1
                    }
                }
            }
        } finally {
            cursor.dispose()
        }
        return Stats(
            total,
            if (first == Int.MAX_VALUE) 0 else first,
            last,
            senders.entries.sortedByDescending { it.value }.take(15).map { it.key to it.value },
            hours,
            words.entries.sortedByDescending { it.value }.take(20).map { it.key to it.value },
            media,
            outgoing,
        )
    }

    private val STOP = setOf(
        "the", "and", "you", "for", "that", "this", "with", "are", "not", "but", "have", "was",
        "اللي", "على", "شنو", "هذا", "هاي", "هذه", "الى", "إلى", "انت", "انا", "اني", "بعد", "مال", "كان", "ماكو", "اكو",
        "عن", "من", "في", "مع", "لان", "حتى", "بس", "هسه", "يعني", "كلش", "ليش", "شلون", "وين", "هو", "هي",
    ).map { WordPattern.normalize(it) }.toSet()
}
