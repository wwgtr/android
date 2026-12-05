package desu.inugram.helpers.chat

import android.util.Log
import desu.inugram.InuConfig
import org.json.JSONArray
import org.json.JSONObject
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessagesController
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.UserConfig
import org.telegram.tgnet.TLRPC
import java.util.UUID
import java.util.regex.Pattern

object RegexFilterHelper {
    private const val TAG = "RegexFilterHelper"

    data class FilterEntry(
        val id: String,
        val pattern: String,
        val dialogId: Long?,
        val enabled: Boolean,
        val caseInsensitive: Boolean,
        val reversed: Boolean,
        val action: Int = ACTION_BLOCK,
        val name: String = "",
        val words: Boolean = false,
        val wholeWord: Boolean = true,
        val scope: Int = SCOPE_ALL,
        val skipContacts: Boolean = false,
    )

    const val ACTION_BLOCK = 0
    const val ACTION_CLEAN = 1
    const val ACTION_BLUR = 2
    const val ACTION_MUTE = 3
    const val ACTION_ARCHIVE = 4
    const val ACTION_READ = 5
    const val ACTION_FORWARD = 6
    const val ACTION_NOTIFY = 7
    const val ACTION_BLOCK_USER = 8
    const val ACTION_DELETE_ALL = 9
    const val ACTION_KICK = 10

    @JvmField val ALL_ACTIONS = intArrayOf(ACTION_BLOCK, ACTION_BLUR, ACTION_CLEAN, ACTION_NOTIFY, ACTION_MUTE, ACTION_ARCHIVE, ACTION_READ, ACTION_FORWARD, ACTION_BLOCK_USER, ACTION_DELETE_ALL, ACTION_KICK)

    // entiny: display actions run while a message is drawn, event actions once when it arrives
    @JvmStatic
    fun isEventAction(action: Int): Boolean = action in ACTION_MUTE..ACTION_KICK

    const val SCOPE_ALL = 0
    const val SCOPE_PRIVATE = 1
    const val SCOPE_GROUPS = 2
    const val SCOPE_CHANNELS = 3

    private const val BIT_HIDE = 1
    private const val BIT_BLUR = 2

    @Volatile @JvmField var cleanVersion = 0

    private const val MATCH_CACHE_PER_DIALOG = 4_000
    private const val MATCH_CACHE_DIALOGS = 8
    private const val OLD_DEFAULT_PATTERN = "(?i)(реклама|промокод|казино|знижка|ставк|підпишись|referral|crypto|binance|buy now)"

    private data class MatchCacheEntry(val textHash: Int, val mask: Int)

    private class BoundedCache(private val maxSize: Int) : LinkedHashMap<Int, MatchCacheEntry>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, MatchCacheEntry>?) = size > maxSize
    }

    private val lock = Any()
    @Volatile private var globalFilters: List<FilterEntry>? = null
    @Volatile private var chatFilters: Map<Long, List<FilterEntry>>? = null
    @Volatile private var exclusions: Map<Long, Set<String>>? = null
    private val compiledPatterns = HashMap<String, Pattern?>()
    private val matchCache = object : LinkedHashMap<Long, BoundedCache>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, BoundedCache>?): Boolean = size > MATCH_CACHE_DIALOGS
    }

    @JvmStatic
    fun isEnabled(): Boolean = InuConfig.REGEX_FILTER_ENABLED.value

    @JvmStatic
    fun getMode(): Int = InuConfig.REGEX_FILTER_MODE.value

    @JvmStatic
    fun isMessageFiltered(messageObject: MessageObject?): Boolean = matchMask(messageObject) and BIT_HIDE != 0

    @JvmStatic
    fun isMessageBlurred(messageObject: MessageObject?): Boolean = matchMask(messageObject) and BIT_BLUR != 0

    private fun matchMask(messageObject: MessageObject?): Int {
        if (!isEnabled() || messageObject?.messageOwner == null) return 0
        val msgText = messageObject.messageText
        val caption = messageObject.caption
        val hasText = !msgText.isNullOrEmpty()
        val hasCaption = !caption.isNullOrEmpty()

        // entiny: cheap hash check before entity scan — cache miss pays the extractLinkUrls cost
        val quickHash = 31 * (if (hasText) msgText.hashCode() else 0) + (if (hasCaption) caption.hashCode() else 0) +
            (if (InuConfig.REGEX_FILTER_BUTTONS.value) 17 else 0)
        val dialogId = messageObject.dialogId
        synchronized(lock) {
            matchCache[dialogId]?.get(messageObject.id)?.let {
                if (it.textHash == quickHash) return it.mask
            }
        }

        val linkUrls = extractLinkUrls(messageObject.messageOwner)
        val buttonText = extractButtonText(messageObject.messageOwner)
        val hasLinks = !linkUrls.isNullOrEmpty()
        if (!hasText && !hasCaption && !hasLinks && buttonText == null) {
            synchronized(lock) { matchCache.getOrPut(dialogId) { BoundedCache(MATCH_CACHE_PER_DIALOG) }[messageObject.id] = MatchCacheEntry(quickHash, 0) }
            return 0
        }
        val text = buildString {
            if (hasText) append(msgText).append('\n')
            if (hasCaption) append(caption).append('\n')
            if (hasLinks) append(linkUrls)
            if (buttonText != null) append(buttonText)
        }
        val result = matches(text, dialogId, messageObject)
        synchronized(lock) {
            matchCache.getOrPut(dialogId) { BoundedCache(MATCH_CACHE_PER_DIALOG) }[messageObject.id] = MatchCacheEntry(quickHash, result)
        }
        return result
    }

    // entiny: include masked link urls and preview targets so domain filters match markdown links
    private fun extractLinkUrls(message: TLRPC.Message): String? {
        val urls = LinkedHashSet<String>()
        message.entities?.forEach { entity ->
            if (entity is TLRPC.TL_messageEntityTextUrl && !entity.url.isNullOrEmpty()) {
                urls.add(entity.url)
            }
        }
        (MessageObject.getMedia(message) as? TLRPC.TL_messageMediaWebPage)?.webpage?.url?.let {
            if (it.isNotEmpty()) urls.add(it)
        }
        return if (urls.isEmpty()) null else urls.joinToString("\n")
    }

    private fun extractButtonText(message: TLRPC.Message): String? {
        if (!InuConfig.REGEX_FILTER_BUTTONS.value) return null
        val rows = (message.reply_markup as? TLRPC.TL_replyInlineMarkup)?.rows ?: return null
        val out = StringBuilder()
        for (row in rows) for (button in row.buttons) {
            button.text?.let { out.append(it).append('\n') }
            @Suppress("DEPRECATION")
            button.url?.let { out.append(it).append('\n') }
        }
        return if (out.isEmpty()) null else out.toString()
    }

    private fun matches(text: CharSequence, dialogId: Long, messageObject: MessageObject): Int {
        ensureLoaded()
        var mask = 0
        for (filter in candidates(dialogId)) {
            val bit = when (filter.action) {
                ACTION_BLOCK -> BIT_HIDE
                ACTION_BLUR -> BIT_BLUR
                else -> continue
            }
            if (mask and bit != 0) continue
            if (!inScope(filter, messageObject)) continue
            if (isMatch(filter, text)) mask = mask or bit
            if (mask == BIT_HIDE or BIT_BLUR) break
        }
        return mask
    }

    private fun candidates(dialogId: Long): List<FilterEntry> {
        val excludedIds = exclusions!![dialogId].orEmpty()
        return chatFilters!![dialogId].orEmpty() + globalFilters!!.filter { it.id !in excludedIds }
    }

    // entiny: chat filters already name their chat, scope and the contact skip only narrow global ones
    private fun inScope(filter: FilterEntry, messageObject: MessageObject): Boolean {
        val account = messageObject.currentAccount
        val controller = MessagesController.getInstance(account)
        if (filter.dialogId == null && filter.scope != SCOPE_ALL) {
            val dialogId = messageObject.dialogId
            val ok = when (filter.scope) {
                SCOPE_PRIVATE -> dialogId > 0
                SCOPE_GROUPS -> dialogId < 0 && controller.getChat(-dialogId)?.let { !org.telegram.messenger.ChatObject.isChannelAndNotMegaGroup(it) } == true
                SCOPE_CHANNELS -> dialogId < 0 && controller.getChat(-dialogId)?.let { org.telegram.messenger.ChatObject.isChannelAndNotMegaGroup(it) } == true
                else -> true
            }
            if (!ok) return false
        }
        if (filter.skipContacts) {
            val fromId = messageObject.fromChatId
            if (fromId > 0 && controller.getUser(fromId)?.contact == true) return false
        }
        return true
    }

    // entiny: event actions run once per arriving message, never while scrolling history
    @JvmStatic
    fun onNewMessage(messageObject: MessageObject, account: Int) {
        if (!isEnabled() || messageObject.isOutOwner || messageObject.messageOwner == null) return
        ensureLoaded()
        val events = candidates(messageObject.dialogId).filter { it.enabled && isEventAction(it.action) }
        if (events.isEmpty()) return
        val text = buildString {
            messageObject.messageText?.let { append(it).append('\n') }
            messageObject.caption?.let { append(it) }
        }
        if (text.isBlank()) return
        for (filter in events) {
            if (!inScope(filter, messageObject)) continue
            if (isMatch(filter, text)) RuleActionHelper.run(account, messageObject, filter)
        }
    }


    private fun isMatch(filter: FilterEntry, text: CharSequence): Boolean {
        if (!filter.enabled) return false
        val pattern = getCompiledPattern(filter) ?: return false
        val matched = try {
            pattern.matcher(text).find()
        } catch (e: Exception) {
            false
        }
        return if (filter.reversed) !matched else matched
    }

    private fun getCompiledPattern(filter: FilterEntry): Pattern? {
        synchronized(lock) {
            if (compiledPatterns.containsKey(filter.id)) return compiledPatterns[filter.id]
        }
        val flags = if (filter.caseInsensitive) Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE else 0
        val compiled = if (filter.words) WordPattern.compile(filter.pattern, filter.wholeWord, filter.caseInsensitive) else try {
            Pattern.compile(filter.pattern, flags)
        } catch (e: Exception) {
            Log.e(TAG, "invalid regex pattern: ${filter.pattern}", e)
            null
        }
        synchronized(lock) { compiledPatterns[filter.id] = compiled }
        return compiled
    }

    fun cleanPatterns(dialogId: Long): List<Pattern> {
        ensureLoaded()
        val excludedIds = exclusions!![dialogId].orEmpty()
        val out = ArrayList<Pattern>()
        for (filter in chatFilters!![dialogId].orEmpty() + globalFilters!!.filter { it.id !in excludedIds }) {
            if (!filter.enabled || filter.action != ACTION_CLEAN) continue
            getCompiledPattern(filter)?.let { out.add(it) }
        }
        return out
    }

    @JvmStatic
    fun getGlobalFilters(): List<FilterEntry> {
        ensureLoaded()
        return globalFilters!!
    }

    @JvmStatic
    fun getChatFilters(dialogId: Long): List<FilterEntry> {
        ensureLoaded()
        return chatFilters!![dialogId].orEmpty()
    }

    @JvmStatic
    fun getFilter(id: String): FilterEntry? {
        ensureLoaded()
        return globalFilters!!.find { it.id == id } ?: chatFilters!!.values.flatten().find { it.id == id }
    }

    @JvmStatic
    @JvmOverloads
    fun addFilter(pattern: String, dialogId: Long?, caseInsensitive: Boolean = true, reversed: Boolean = false, action: Int = ACTION_BLOCK, name: String = "", words: Boolean = false, wholeWord: Boolean = true, scope: Int = SCOPE_ALL, skipContacts: Boolean = false): FilterEntry {
        ensureLoaded()
        val entry = FilterEntry(UUID.randomUUID().toString(), pattern, dialogId, true, caseInsensitive, reversed, action, name, words, wholeWord, scope, skipContacts)
        saveAll(allFilters() + entry)
        return entry
    }

    class Check(val pattern: Pattern?, val error: String?, val matchesEmpty: Boolean)

    fun check(pattern: String, caseInsensitive: Boolean): Check {
        val flags = if (caseInsensitive) Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE else 0
        return try {
            val compiled = Pattern.compile(pattern, flags)
            Check(compiled, null, compiled.matcher("").find())
        } catch (e: java.util.regex.PatternSyntaxException) {
            Check(null, if (e.index >= 0) "${e.description} (${e.index})" else e.description, false)
        } catch (e: Exception) {
            Check(null, e.message ?: "?", false)
        }
    }

    @JvmStatic
    fun setEnabled(id: String, enabled: Boolean) {
        ensureLoaded()
        saveAll(allFilters().map { if (it.id == id) it.copy(enabled = enabled) else it })
    }

    @JvmStatic
    fun updateFilter(id: String, pattern: String, enabled: Boolean, caseInsensitive: Boolean, reversed: Boolean, action: Int = ACTION_BLOCK, name: String = "", words: Boolean = false, wholeWord: Boolean = true, scope: Int = SCOPE_ALL, skipContacts: Boolean = false) {
        ensureLoaded()
        val updated = allFilters().map {
            if (it.id == id) it.copy(pattern = pattern, enabled = enabled, caseInsensitive = caseInsensitive, reversed = reversed, action = action, name = name, words = words, wholeWord = wholeWord, scope = scope, skipContacts = skipContacts) else it
        }
        saveAll(updated)
    }

    @JvmStatic
    fun removeFilter(id: String) {
        ensureLoaded()
        saveAll(allFilters().filterNot { it.id == id })
        removeExclusionsForFilter(id)
    }

    private fun allFilters(): List<FilterEntry> = globalFilters!! + chatFilters!!.values.flatten()

    @JvmStatic
    fun exportJson(): String {
        ensureLoaded()
        val filtersArr = JSONArray()
        for (entry in allFilters()) filtersArr.put(entryToJson(entry))
        val exclusionsArr = JSONArray()
        for ((dialogId, filterIds) in exclusions!!) {
            for (filterId in filterIds) {
                exclusionsArr.put(JSONObject().apply {
                    put("dialogId", dialogId)
                    put("filterId", filterId)
                })
            }
        }
        return JSONObject().apply {
            put("filters", filtersArr)
            put("exclusions", exclusionsArr)
        }.toString()
    }

    @JvmStatic
    fun importJson(json: String): Int {
        ensureLoaded()
        return try {
            val root = JSONObject(json)
            val filtersArr = root.optJSONArray("filters") ?: JSONArray()
            val exclusionsArr = root.optJSONArray("exclusions") ?: JSONArray()
            val idRemap = HashMap<String, String>()
            val imported = ArrayList<FilterEntry>()
            for (i in 0 until filtersArr.length()) {
                val obj = filtersArr.getJSONObject(i)
                val oldId = obj.optString("id")
                val newId = UUID.randomUUID().toString()
                if (oldId.isNotEmpty()) idRemap[oldId] = newId
                imported.add(
                    FilterEntry(
                        id = newId,
                        pattern = obj.optString("pattern"),
                        dialogId = if (obj.isNull("dialogId")) null else obj.optLong("dialogId"),
                        enabled = obj.optBoolean("enabled", true),
                        caseInsensitive = obj.optBoolean("caseInsensitive", true),
                        reversed = obj.optBoolean("reversed", false),
                        action = obj.optInt("action", ACTION_BLOCK),
                        name = obj.optString("name"),
                        words = obj.optBoolean("words", false),
                        wholeWord = obj.optBoolean("wholeWord", true),
                        scope = obj.optInt("scope", SCOPE_ALL),
                        skipContacts = obj.optBoolean("skipContacts", false),
                    )
                )
            }
            if (imported.isEmpty()) return 0
            saveAll(allFilters() + imported)
            val currentExclusions = HashMap(exclusions!!.mapValues { HashSet(it.value) })
            for (i in 0 until exclusionsArr.length()) {
                val obj = exclusionsArr.getJSONObject(i)
                val dialogId = obj.optLong("dialogId")
                val newFilterId = idRemap[obj.optString("filterId")] ?: continue
                currentExclusions.getOrPut(dialogId) { HashSet() }.add(newFilterId)
            }
            saveExclusions(currentExclusions)
            imported.size
        } catch (e: Exception) {
            Log.e(TAG, "failed to import regex filters", e)
            0
        }
    }

    @JvmStatic
    fun isExcluded(dialogId: Long, filterId: String): Boolean {
        ensureLoaded()
        return exclusions!![dialogId]?.contains(filterId) == true
    }

    @JvmStatic
    fun setExcluded(dialogId: Long, filterId: String, excluded: Boolean) {
        ensureLoaded()
        val current = HashMap(exclusions!!.mapValues { HashSet(it.value) })
        val set = current.getOrPut(dialogId) { HashSet() }
        if (excluded) set.add(filterId) else set.remove(filterId)
        saveExclusions(current)
    }

    private fun removeExclusionsForFilter(filterId: String) {
        ensureLoaded()
        val current = HashMap(exclusions!!.mapValues { HashSet(it.value) })
        val iterator = current.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            entry.value.remove(filterId)
            if (entry.value.isEmpty()) iterator.remove()
        }
        saveExclusions(current)
    }

    private fun ensureLoaded() {
        if (globalFilters != null && chatFilters != null && exclusions != null) return
        synchronized(lock) {
            if (globalFilters != null && chatFilters != null && exclusions != null) return
            val parsed = parseFilters(InuConfig.REGEX_FILTERS_JSON.value)
            // entiny: drop the aggressive default filter older builds created for everyone
            val all = parsed.filter { it.pattern != OLD_DEFAULT_PATTERN }
            if (all.size != parsed.size) InuConfig.REGEX_FILTERS_JSON.value = JSONArray().apply { all.forEach { put(entryToJson(it)) } }.toString()
            globalFilters = all.filter { it.dialogId == null }
            chatFilters = all.filter { it.dialogId != null }.groupBy { it.dialogId!! }
            exclusions = parseExclusions(InuConfig.REGEX_FILTER_EXCLUSIONS_JSON.value)
        }
    }

    private fun parseFilters(raw: String): List<FilterEntry> {
        val list = ArrayList<FilterEntry>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                list.add(
                    FilterEntry(
                        id = obj.optString("id").ifEmpty { UUID.randomUUID().toString() },
                        pattern = obj.optString("pattern"),
                        dialogId = if (obj.isNull("dialogId")) null else obj.optLong("dialogId"),
                        enabled = obj.optBoolean("enabled", true),
                        caseInsensitive = obj.optBoolean("caseInsensitive", true),
                        reversed = obj.optBoolean("reversed", false),
                        action = obj.optInt("action", ACTION_BLOCK),
                        name = obj.optString("name"),
                        words = obj.optBoolean("words", false),
                        wholeWord = obj.optBoolean("wholeWord", true),
                        scope = obj.optInt("scope", SCOPE_ALL),
                        skipContacts = obj.optBoolean("skipContacts", false),
                    )
                )
            }
        } catch (e: Exception) {
            Log.e(TAG, "failed to parse regex filters", e)
        }
        return list
    }

    private fun entryToJson(entry: FilterEntry): JSONObject = JSONObject().apply {
        put("id", entry.id)
        put("pattern", entry.pattern)
        put("dialogId", entry.dialogId ?: JSONObject.NULL)
        put("enabled", entry.enabled)
        put("caseInsensitive", entry.caseInsensitive)
        put("reversed", entry.reversed)
        if (entry.action != ACTION_BLOCK) put("action", entry.action)
        if (entry.name.isNotEmpty()) put("name", entry.name)
        if (entry.words) put("words", true)
        if (!entry.wholeWord) put("wholeWord", false)
        if (entry.scope != SCOPE_ALL) put("scope", entry.scope)
        if (entry.skipContacts) put("skipContacts", true)
    }

    private fun parseExclusions(raw: String): Map<Long, Set<String>> {
        val map = HashMap<Long, HashSet<String>>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val dialogId = obj.optLong("dialogId")
                val filterId = obj.optString("filterId")
                if (filterId.isEmpty()) continue
                map.getOrPut(dialogId) { HashSet() }.add(filterId)
            }
        } catch (e: Exception) {
            Log.e(TAG, "failed to parse regex filter exclusions", e)
        }
        return map
    }

    private fun saveAll(entries: List<FilterEntry>) {
        val arr = JSONArray()
        for (entry in entries) arr.put(entryToJson(entry))
        InuConfig.REGEX_FILTERS_JSON.value = arr.toString()
        synchronized(lock) {
            globalFilters = entries.filter { it.dialogId == null }
            chatFilters = entries.filter { it.dialogId != null }.groupBy { it.dialogId!! }
            compiledPatterns.clear()
            matchCache.clear()
            cleanVersion++
            BlockedMessagesHelper.invalidateVisible()
        }
        notifyChanged()
    }

    private fun saveExclusions(map: Map<Long, Set<String>>) {
        val arr = JSONArray()
        for ((dialogId, filterIds) in map) {
            for (filterId in filterIds) {
                arr.put(JSONObject().apply {
                    put("dialogId", dialogId)
                    put("filterId", filterId)
                })
            }
        }
        InuConfig.REGEX_FILTER_EXCLUSIONS_JSON.value = arr.toString()
        synchronized(lock) {
            exclusions = map
            matchCache.clear()
            cleanVersion++
            BlockedMessagesHelper.invalidateVisible()
        }
        notifyChanged()
    }

    fun notifyChanged() {
        cleanVersion++
        BlockedMessagesHelper.notifyChanged(UserConfig.selectedAccount)
        BlockedMessagesHelper.refreshOpenChats()
        NotificationCenter.getInstance(UserConfig.selectedAccount).postNotificationName(
            NotificationCenter.updateInterfaces,
            MessagesController.UPDATE_MASK_ALL,
        )
    }
}
