package desu.inugram.helpers.media

import desu.inugram.InuConfig
import org.telegram.messenger.FileLog
import org.telegram.messenger.MediaController
import org.telegram.messenger.SendMessagesHelper

// entiny: photos go out at 2560 px with a finer jpeg, and voice notes use the chosen opus profile; the voice-tuned profiles stay small on long notes because silence costs almost nothing
object MediaQuality {
    @JvmStatic
    fun applyPhotoHd(media: java.util.ArrayList<SendMessagesHelper.SendingMediaInfo>?) {
        if (media == null || !InuConfig.ALWAYS_SEND_PHOTOS_HD.value) return
        for (info in media) if (!info.isVideo && info.searchImage == null) info.highQuality = true
    }

    @JvmStatic
    fun hdJpegQuality(): Int = if (InuConfig.ALWAYS_SEND_PHOTOS_HD.value) 93 else 87

    // entiny: each profile is bitrate, application (1 voip, 0 audio), dtx, complexity
    private val PROFILES = arrayOf(
        intArrayOf(30 * 1024, 0, 0, -1),
        intArrayOf(32_000, 1, 0, 10),
        intArrayOf(24_000, 1, 1, 10),
        intArrayOf(48_000, 0, 0, 10),
        intArrayOf(64_000, 0, 0, 10),
    )

    @Volatile
    private var applied = -1

    @JvmStatic
    fun applyVoice() {
        val index = InuConfig.VOICE_QUALITY.value.coerceIn(0, PROFILES.size - 1)
        if (index == applied) return
        val p = PROFILES[index]
        try {
            MediaController.inu_voiceProfile(p[0], p[1], p[2], p[3])
            applied = index
        } catch (e: Throwable) {
            FileLog.e(e)
        }
    }
}
