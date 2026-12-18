package com.example.video

import android.graphics.Bitmap

enum class VideoAspectRatio(
    val label: String,
    val tag: String,
    val hdWidth: Int,
    val hdHeight: Int,
    val fullHdWidth: Int,
    val fullHdHeight: Int
) {
    LANDSCAPE_16_9(
        label = "16:9 YouTube",
        tag = "16:9",
        hdWidth = 1280,
        hdHeight = 720,
        fullHdWidth = 1920,
        fullHdHeight = 1080
    ),
    PORTRAIT_9_16(
        label = "9:16 Reels / Shorts",
        tag = "9:16",
        hdWidth = 720,
        hdHeight = 1280,
        fullHdWidth = 1080,
        fullHdHeight = 1920
    )
}

enum class VideoQualityPreset(
    val label: String,
    val bitrateBps: Int,
    val fps: Int,
    val useFullHd: Boolean
) {
    BEST_1080P(
        label = "Best Quality (1080p • 30fps)",
        bitrateBps = 8_000_000,
        fps = 30,
        useFullHd = true
    ),
    FAST_720P(
        label = "Fast HD (720p • 24fps)",
        bitrateBps = 4_000_000,
        fps = 24,
        useFullHd = false
    )
}

enum class VideoVisualSource(
    val label: String,
    val subtitle: String
) {
    ANIMATION_2D(
        label = "2D Animation Video (Free Tier • Recommended)",
        subtitle = "Animated 2D vector characters, motion graphics, particles & synced captions up to 60s"
    ),
    AI_IMAGES(
        label = "Gemini AI Scenes (Nano Banana 2.1)",
        subtitle = "Generates custom AI artwork per scene with Ken Burns motion (requires Firebase Blaze billing)"
    ),
    KINETIC_SCRIPT(
        label = "Kinetic Typography Video (Free Tier)",
        subtitle = "AI structures scenes & captions; renders bold animated typography slides on device"
    ),
    USER_PHOTOS(
        label = "Your Photos + AI Storyboard (Free Tier)",
        subtitle = "Uses your selected photos with smooth zoom/pan & AI captions"
    )
}

data class VideoSceneSpec(
    val sceneNumber: Int,
    val durationSeconds: Int,
    val headline: String,
    val captionText: String,
    val visualPrompt: String,
    val accentHex: String = "#38BDF8",
    val animationTheme: String = "ai_robot",
    val bitmap: Bitmap? = null
)

data class VideoStoryboard(
    val title: String,
    val totalDurationSeconds: Int,
    val scenes: List<VideoSceneSpec>
)

sealed interface VideoRenderState {
    data object Idle : VideoRenderState
    data class GeneratingStoryboard(
        val message: String,
        val elapsedSeconds: Int = 0,
        val estimatedRemainingSeconds: Int = 10
    ) : VideoRenderState

    data class GeneratingVisuals(
        val currentScene: Int,
        val totalScenes: Int,
        val elapsedSeconds: Int = 0,
        val estimatedRemainingSeconds: Int = 30
    ) : VideoRenderState

    data class EncodingMp4(
        val progress: Float,
        val status: String,
        val elapsedSeconds: Int = 0,
        val estimatedRemainingSeconds: Int = 20
    ) : VideoRenderState

    data class Ready(
        val filePath: String,
        val fileName: String,
        val durationSeconds: Int,
        val width: Int,
        val height: Int,
        val fileSizeBytes: Long,
        val storyboard: VideoStoryboard,
        val autoSavedToPhone: Boolean = false,
        val renderTimeMs: Long = 0L,
        val hasVoiceoverAudio: Boolean = false
    ) : VideoRenderState

    data class Error(val message: String) : VideoRenderState
}

fun estimateVideoBuildTimeText(
    durationSeconds: Int,
    quality: VideoQualityPreset,
    visualSource: VideoVisualSource
): Pair<String, String> {
    val frames = durationSeconds * quality.fps
    val encodeMinSec: Int
    val encodeMaxSec: Int
    when (visualSource) {
        VideoVisualSource.AI_IMAGES -> {
            val sceneCount = when {
                durationSeconds <= 15 -> 3
                durationSeconds <= 30 -> 5
                durationSeconds <= 45 -> 6
                else -> 8
            }
            val aiMin = sceneCount * 15
            val aiMax = sceneCount * 30
            val enc = if (quality.useFullHd) (durationSeconds * 0.9f).toInt() else (durationSeconds * 0.5f).toInt()
            encodeMinSec = aiMin + enc + 6
            encodeMaxSec = aiMax + enc + 15
        }
        VideoVisualSource.ANIMATION_2D -> {
            val mult = if (quality.useFullHd) 1.0f else 0.55f
            encodeMinSec = (durationSeconds * mult * 0.7f).toInt().coerceAtLeast(10)
            encodeMaxSec = (durationSeconds * mult * 1.4f).toInt().coerceAtLeast(18)
        }
        VideoVisualSource.KINETIC_SCRIPT, VideoVisualSource.USER_PHOTOS -> {
            val mult = if (quality.useFullHd) 0.85f else 0.45f
            encodeMinSec = (durationSeconds * mult * 0.6f).toInt().coerceAtLeast(8)
            encodeMaxSec = (durationSeconds * mult * 1.25f).toInt().coerceAtLeast(15)
        }
    }

    fun fmt(sec: Int): String = if (sec < 60) "${sec}s" else "${sec / 60}m ${sec % 60}s"
    return "${fmt(encodeMinSec)} – ${fmt(encodeMaxSec)}" to "$frames frames @ ${quality.fps}fps"
}
