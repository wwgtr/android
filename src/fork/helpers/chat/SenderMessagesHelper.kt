package desu.inugram.helpers.chat

import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessagesController
import org.telegram.messenger.R
import org.telegram.tgnet.ConnectionsManager
import org.telegram.tgnet.TLRPC

// entiny: one search call per page, the server filters by sender and type; stickers and plain text have no server filter, so those pages are filtered here
object SenderMessagesHelper {
    const val PAGE_SIZE = 40
    private const val CLIENT_PAGES = 6

    enum class Category(val titleRes: Int, val iconRes: Int) {
        ALL(R.string.InuSenderFilterAll, R.drawable.msg_list),
        TEXT(R.string.InuSenderFilterText, R.drawable.msg_message),
        PHOTOS(R.string.InuSenderFilterPhotos, R.drawable.msg_photos),
        VIDEOS(R.string.InuSenderFilterVideos, R.drawable.msg_videocall),
        FILES(R.string.InuSenderFilterFiles, R.drawable.msg_folders),
        MUSIC(R.string.InuSenderFilterMusic, R.drawable.msg_filled_data_music),
        VOICE(R.string.InuSenderFilterVoice, R.drawable.msg_voicechat),
        ROUND(R.string.InuSenderFilterRound, R.drawable.msg_camera),
        GIFS(R.string.InuSenderFilterGifs, R.drawable.msg_gif),
        STICKERS(R.string.InuSenderFilterStickers, R.drawable.msg_sticker),
        LINKS(R.string.InuSenderFilterLinks, R.drawable.msg_link),
    }

    data class Page(val messages: List<MessageObject>, val nextOffsetId: Int, val exhausted: Boolean)

    private fun filterOf(category: Category): TLRPC.MessagesFilter = when (category) {
        Category.PHOTOS -> TLRPC.TL_inputMessagesFilterPhotos()
        Category.VIDEOS -> TLRPC.TL_inputMessagesFilterVideo()
        Category.FILES -> TLRPC.TL_inputMessagesFilterDocument()
        Category.MUSIC -> TLRPC.TL_inputMessagesFilterMusic()
        Category.VOICE -> TLRPC.TL_inputMessagesFilterVoice()
        Category.ROUND -> TLRPC.TL_inputMessagesFilterRoundVideo()
        Category.GIFS -> TLRPC.TL_inputMessagesFilterGif()
        Category.LINKS -> TLRPC.TL_inputMessagesFilterUrl()
        else -> TLRPC.TL_inputMessagesFilterEmpty()
    }

    private fun keep(category: Category, m: MessageObject): Boolean = when (category) {
        Category.STICKERS -> m.isSticker || m.isAnimatedSticker
        Category.TEXT -> m.messageOwner?.media == null || m.messageOwner.media is TLRPC.TL_messageMediaEmpty || m.messageOwner.media is TLRPC.TL_messageMediaWebPage
        else -> true
    }

    private fun clientFiltered(category: Category) = category == Category.STICKERS || category == Category.TEXT

    @Volatile
    var lastError: String? = null
        private set

    // entiny: members seen only through a group are "min" peers without an access hash; the search then has to name them through the message they sent
    private fun senderPeer(controller: MessagesController, peer: TLRPC.InputPeer, senderId: Long, messageId: Int): TLRPC.InputPeer? {
        if (senderId > 0) {
            val user = controller.getUser(senderId)
            if (messageId > 0 && (user == null || user.min || user.access_hash == 0L)) {
                return TLRPC.TL_inputPeerUserFromMessage().apply { this.peer = peer; msg_id = messageId; user_id = senderId }
            }
        } else if (senderId < 0) {
            val chat = controller.getChat(-senderId)
            if (messageId > 0 && (chat == null || chat.min || chat.access_hash == 0L)) {
                return TLRPC.TL_inputPeerChannelFromMessage().apply { this.peer = peer; msg_id = messageId; channel_id = -senderId }
            }
        }
        return controller.getInputPeer(senderId)
    }

    @JvmStatic
    fun load(account: Int, dialogId: Long, senderId: Long, messageId: Int, category: Category, offsetId: Int, onResult: (Page?) -> Unit) {
        val controller = MessagesController.getInstance(account)
        val peer = controller.getInputPeer(dialogId)
        val from = peer?.let { senderPeer(controller, it, senderId, messageId) }
        lastError = null
        if (peer == null || from == null) {
            lastError = "PEER"
            onResult(null)
            return
        }
        if (historyFallback.contains(dialogId to senderId)) {
            loadHistory(account, peer, senderId, category, offsetId, onResult)
            return
        }
        val collected = ArrayList<MessageObject>()
        fun page(offset: Int, round: Int) {
            val request = TLRPC.TL_messages_search()
            request.peer = peer
            request.q = ""
            request.from_id = from
            request.flags = request.flags or 1
            request.filter = filterOf(category)
            request.limit = PAGE_SIZE
            request.offset_id = offset
            ConnectionsManager.getInstance(account).sendRequest(request) { response, error ->
                // entiny: everything after the reply runs on the main thread inside a try, a throw here used to leave the page stuck on loading forever
                AndroidUtilities.runOnUIThread {
                    try {
                        val messages = response as? TLRPC.messages_Messages
                        if (messages == null) {
                            // entiny: some servers answer INPUT_FILTER_INVALID for a sender search; the history is then walked and filtered on the device
                            if (collected.isEmpty()) {
                                historyFallback.add(dialogId to senderId)
                                loadHistory(account, peer, senderId, category, offset, onResult)
                            } else {
                                lastError = error?.text ?: "EMPTY"
                                onResult(Page(ArrayList(collected), offset, true))
                            }
                            return@runOnUIThread
                        }
                        controller.putUsers(messages.users, false)
                        controller.putChats(messages.chats, false)
                        val objects = messages.messages.mapNotNull { msg ->
                            runCatching { MessageObject(account, msg, false, false) }.getOrNull()
                        }
                        val next = messages.messages.lastOrNull()?.id ?: offset
                        val exhausted = messages.messages.size < PAGE_SIZE
                        collected.addAll(objects.filter { runCatching { keep(category, it) }.getOrDefault(false) })
                        if (clientFiltered(category) && !exhausted && collected.size < PAGE_SIZE / 2 && round + 1 < CLIENT_PAGES) {
                            page(next, round + 1)
                        } else {
                            onResult(Page(ArrayList(collected), next, exhausted))
                        }
                    } catch (e: Throwable) {
                        org.telegram.messenger.FileLog.e(e)
                        lastError = e.javaClass.simpleName
                        onResult(if (collected.isEmpty()) null else Page(ArrayList(collected), offset, true))
                    }
                }
            }
        }
        page(offsetId, 0)
    }

    private val historyFallback = java.util.Collections.synchronizedSet(HashSet<Pair<Long, Long>>())

    private fun keepLocal(category: Category, m: MessageObject): Boolean = when (category) {
        Category.ALL -> true
        Category.TEXT, Category.STICKERS -> keep(category, m)
        Category.PHOTOS -> m.isPhoto
        Category.VIDEOS -> m.isVideo && !m.isGif && !m.isRoundVideo
        Category.MUSIC -> m.isMusic
        Category.VOICE -> m.isVoice
        Category.ROUND -> m.isRoundVideo
        Category.GIFS -> m.isGif
        Category.FILES -> m.document != null && !m.isMusic && !m.isVoice && !m.isVideo && !m.isGif && !m.isRoundVideo && !m.isSticker && !m.isAnimatedSticker
        Category.LINKS -> m.messageOwner?.media is TLRPC.TL_messageMediaWebPage ||
            m.messageOwner?.entities?.any { it is TLRPC.TL_messageEntityUrl || it is TLRPC.TL_messageEntityTextUrl } == true
    }

    private fun loadHistory(account: Int, peer: TLRPC.InputPeer, senderId: Long, category: Category, offsetId: Int, onResult: (Page?) -> Unit) {
        val controller = MessagesController.getInstance(account)
        val collected = ArrayList<MessageObject>()
        fun page(offset: Int, round: Int) {
            val req = TLRPC.TL_messages_getHistory().apply {
                this.peer = peer
                offset_id = offset
                limit = 100
            }
            ConnectionsManager.getInstance(account).sendRequest(req) { response, error ->
                AndroidUtilities.runOnUIThread {
                    try {
                        val res = response as? TLRPC.messages_Messages
                        if (res == null) {
                            lastError = error?.text ?: "EMPTY"
                            onResult(if (collected.isEmpty()) null else Page(ArrayList(collected), offset, true))
                            return@runOnUIThread
                        }
                        controller.putUsers(res.users, false)
                        controller.putChats(res.chats, false)
                        for (msg in res.messages) {
                            val obj = runCatching { MessageObject(account, msg, false, false) }.getOrNull() ?: continue
                            if (obj.fromChatId == senderId && runCatching { keepLocal(category, obj) }.getOrDefault(false)) collected.add(obj)
                        }
                        val next = res.messages.lastOrNull()?.id ?: offset
                        val exhausted = res.messages.size < 100
                        if (!exhausted && collected.size < PAGE_SIZE && round < 25) page(next, round + 1)
                        else onResult(Page(ArrayList(collected), next, exhausted))
                    } catch (e: Throwable) {
                        org.telegram.messenger.FileLog.e(e)
                        lastError = e.javaClass.simpleName
                        onResult(if (collected.isEmpty()) null else Page(ArrayList(collected), offset, true))
                    }
                }
            }
        }
        page(offsetId, 0)
    }
}
