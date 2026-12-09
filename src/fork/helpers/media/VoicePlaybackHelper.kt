package desu.inugram.helpers.media

import desu.inugram.InuConfig
import org.telegram.messenger.MessageObject
import org.telegram.ui.Components.VideoPlayer

// entiny: skip-silence and a volume boost for voice notes, applied as each one starts; music is left untouched so songs keep their dynamics
object VoicePlaybackHelper {
    private const val BOOST_MB = 900 // ~9 dB

    @JvmStatic
    fun apply(player: VideoPlayer, message: MessageObject?) {
        val voice = message != null && (message.isVoice || message.isRoundVideo)
        player.setSkipSilence(voice && InuConfig.VOICE_SKIP_SILENCE.value)
        player.inu_setBoostMb(if (voice && InuConfig.VOICE_BOOST.value) BOOST_MB else 0)
    }
}
