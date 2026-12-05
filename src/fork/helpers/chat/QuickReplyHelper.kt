package desu.inugram.helpers.chat

import desu.inugram.InuConfig
import org.telegram.messenger.MessagesController
import org.telegram.messenger.UserConfig
import org.telegram.messenger.UserObject

// entiny: templates are stored as "title\u0000body" so one string set holds both without a table
object QuickReplyHelper {
    private const val SEPARATOR = '\u0000'
    const val MAX_TEMPLATES = 50

    data class Template(val title: String, val body: String) {
        fun encode(): String = title + SEPARATOR + body
    }

    @JvmStatic
    fun all(): List<Template> = InuConfig.QUICK_REPLIES.value.mapNotNull(::decode).sortedBy { it.title }

    private fun decode(raw: String): Template? {
        val index = raw.indexOf(SEPARATOR)
        if (index <= 0 || index == raw.length - 1) return null
        return Template(raw.substring(0, index), raw.substring(index + 1))
    }

    fun save(previous: Template?, title: String, body: String): Boolean {
        val cleanTitle = title.trim()
        val cleanBody = body.trim()
        if (cleanTitle.isEmpty() || cleanBody.isEmpty()) return false
        val set = InuConfig.QUICK_REPLIES.value.toMutableSet()
        previous?.let { set.remove(it.encode()) }
        if (set.size >= MAX_TEMPLATES && previous == null) return false
        set.add(Template(cleanTitle, cleanBody).encode())
        InuConfig.QUICK_REPLIES.value = set
        return true
    }

    fun remove(template: Template) {
        val set = InuConfig.QUICK_REPLIES.value.toMutableSet()
        set.remove(template.encode())
        InuConfig.QUICK_REPLIES.value = set
    }

    // entiny: placeholders resolve against the chat the text is about to be sent into
    @JvmStatic
    fun expand(account: Int, dialogId: Long, body: String): String {
        if (!body.contains('{')) return body
        val controller = MessagesController.getInstance(account)
        val name = when {
            dialogId > 0 -> controller?.getUser(dialogId)?.let { UserObject.getFirstName(it) }
            else -> controller?.getChat(-dialogId)?.title
        }.orEmpty()
        val me = UserConfig.getInstance(account).getCurrentUser()?.let { UserObject.getFirstName(it) }.orEmpty()
        val calendar = java.util.Calendar.getInstance()
        return body
            .replace("{name}", name)
            .replace("{me}", me)
            .replace("{time}", String.format(java.util.Locale.US, "%02d:%02d", calendar.get(java.util.Calendar.HOUR_OF_DAY), calendar.get(java.util.Calendar.MINUTE)))
            .replace("{date}", String.format(java.util.Locale.US, "%02d/%02d/%d", calendar.get(java.util.Calendar.DAY_OF_MONTH), calendar.get(java.util.Calendar.MONTH) + 1, calendar.get(java.util.Calendar.YEAR)))
    }

    @JvmStatic
    fun isEnabled(): Boolean = InuConfig.QUICK_REPLIES_ENABLED.value && InuConfig.QUICK_REPLIES.value.isNotEmpty()

    // entiny: "!title" typed alone in the input is replaced by that template before sending
    @JvmStatic
    fun expandShortcut(account: Int, dialogId: Long, text: CharSequence?): CharSequence? {
        if (text == null || !isEnabled()) return text
        val raw = text.toString().trim()
        if (raw.length < 2 || raw[0] != '!') return text
        val key = raw.substring(1).trim()
        val template = all().firstOrNull { it.title.equals(key, ignoreCase = true) } ?: return text
        return expand(account, dialogId, template.body)
    }
}
