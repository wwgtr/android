package desu.inugram.helpers.media

// entiny: a sticker declaring hundreds or thousands of fps used to render and cache every frame and froze the app; it now plays at most 60 frames a second and caches at most a minute of frames, at its real speed
object LottieGuard {
    private const val MAX_FPS = 60
    private const val MAX_FRAMES = 3600

    @JvmStatic
    fun step(fps: Int, frames: Int, limited: Boolean): Int {
        var step = if (limited) 2 else 1
        if (fps > MAX_FPS) step = maxOf(step, (fps + MAX_FPS - 1) / MAX_FPS)
        if (frames > 0 && frames / step > MAX_FRAMES) step = maxOf(step, (frames + MAX_FRAMES - 1) / MAX_FRAMES)
        return step.coerceIn(1, 1000)
    }
}
