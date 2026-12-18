package com.example.video

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES20
import android.opengl.GLUtils
import android.os.Build
import android.os.Environment
import android.os.SystemClock
import android.provider.MediaStore
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.view.Surface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.coroutines.coroutineContext

object Mp4VideoRenderer {

    suspend fun renderStoryboardToMp4(
        context: Context,
        storyboard: VideoStoryboard,
        aspectRatio: VideoAspectRatio,
        quality: VideoQualityPreset,
        visualSource: VideoVisualSource,
        onProgress: (progress: Float, status: String, etaSeconds: Int) -> Unit
    ): File = withContext(Dispatchers.Default) {
        val width = if (quality.useFullHd) aspectRatio.fullHdWidth else aspectRatio.hdWidth
        val height = if (quality.useFullHd) aspectRatio.fullHdHeight else aspectRatio.hdHeight
        val fps = quality.fps
        val encodeStartMs = SystemClock.elapsedRealtime()

        val outDir = File(context.filesDir, "videos").apply { mkdirs() }
        val safeName = storyboard.title
            .replace(Regex("[^a-zA-Z0-9_\\-]"), "_")
            .take(28)
            .ifBlank { "svd_video" }
        val outFile = File(outDir, "${safeName}_${System.currentTimeMillis()}.mp4")
        if (outFile.exists()) outFile.delete()

        val scenes = storyboard.scenes
        val totalSeconds = scenes.sumOf { it.durationSeconds }.coerceIn(5, 60)
        val totalFrames = totalSeconds * fps

        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(
                MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface
            )
            setInteger(MediaFormat.KEY_BIT_RATE, quality.bitrateBps)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }

        val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        val inputSurface = encoder.createInputSurface()
        encoder.start()

        val muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var trackIndex = -1
        var muxerStarted = false

        val eglHelper = EglSurfaceRenderer(inputSurface, width, height)
        val frameBitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(frameBitmap)

        val bufferInfo = MediaCodec.BufferInfo()

        try {
            eglHelper.makeCurrent()

            // Precompute scene frame ranges
            val sceneRanges = mutableListOf<Triple<VideoSceneSpec, Int, Int>>()
            var cursorFrame = 0
            scenes.forEachIndexed { idx, scene ->
                val count = if (idx == scenes.lastIndex) {
                    (totalFrames - cursorFrame).coerceAtLeast(fps)
                } else {
                    (scene.durationSeconds * fps).coerceAtLeast(fps)
                }
                sceneRanges.add(Triple(scene, cursorFrame, cursorFrame + count))
                cursorFrame += count
            }
            val actualTotalFrames = cursorFrame.coerceAtLeast(1)

            for (frameIdx in 0 until actualTotalFrames) {
                coroutineContext.ensureActive()

                val match = sceneRanges.firstOrNull { frameIdx >= it.second && frameIdx < it.third }
                    ?: sceneRanges.last()
                val (scene, startF, endF) = match
                val localProgress = ((frameIdx - startF).toFloat() / (endF - startF).coerceAtLeast(1).toFloat())
                    .coerceIn(0f, 1f)
                val globalProgress = frameIdx.toFloat() / actualTotalFrames.toFloat()

                val timeSec = frameIdx.toFloat() / fps.toFloat()
                drawSceneFrame(
                    canvas = canvas,
                    width = width,
                    height = height,
                    storyboardTitle = storyboard.title,
                    scene = scene,
                    totalScenes = scenes.size,
                    sceneProgress = localProgress,
                    globalProgress = globalProgress,
                    timeSec = timeSec,
                    use2dAnimation = visualSource == VideoVisualSource.ANIMATION_2D
                )

                val ptsNanos = frameIdx.toLong() * 1_000_000_000L / fps.toLong()
                eglHelper.drawBitmapFrame(frameBitmap, ptsNanos)

                val result = drainEncoder(encoder, muxer, bufferInfo, endOfStream = false, trackIndex = trackIndex, muxerStarted = muxerStarted)
                trackIndex = result.first
                muxerStarted = result.second

                if (frameIdx % (fps / 2).coerceAtLeast(1) == 0) {
                    val pct = (frameIdx.toFloat() / actualTotalFrames.toFloat()).coerceIn(0f, 0.98f)
                    val elapsedMs = (SystemClock.elapsedRealtime() - encodeStartMs).coerceAtLeast(1L)
                    val etaSec = if (frameIdx >= 8) {
                        val msPerFrame = elapsedMs.toDouble() / frameIdx.toDouble()
                        ((actualTotalFrames - frameIdx) * msPerFrame / 1000.0).toInt().coerceAtLeast(1)
                    } else {
                        ((actualTotalFrames - frameIdx) / fps.coerceAtLeast(1)).coerceAtLeast(2)
                    }
                    val modeTag = if (visualSource == VideoVisualSource.ANIMATION_2D) "2D Animation" else "MP4"
                    onProgress(
                        pct,
                        "Rendering $modeTag (${frameIdx + 1}/$actualTotalFrames frames • ${width}x$height)",
                        etaSec
                    )
                }
            }

            // Signal EOS
            encoder.signalEndOfInputStream()
            val finalState = drainEncoder(encoder, muxer, bufferInfo, endOfStream = true, trackIndex = trackIndex, muxerStarted = muxerStarted)
            muxerStarted = finalState.second
            onProgress(1f, "MP4 export complete", 0)
        } finally {
            runCatching { eglHelper.release() }
            runCatching { frameBitmap.recycle() }
            runCatching {
                encoder.stop()
                encoder.release()
            }
            if (muxerStarted) {
                runCatching { muxer.stop() }
            }
            runCatching { muxer.release() }
            runCatching { inputSurface.release() }
        }

        outFile
    }

    private fun drainEncoder(
        encoder: MediaCodec,
        muxer: MediaMuxer,
        bufferInfo: MediaCodec.BufferInfo,
        endOfStream: Boolean,
        trackIndex: Int,
        muxerStarted: Boolean
    ): Pair<Int, Boolean> {
        var currentTrack = trackIndex
        var started = muxerStarted
        val timeoutUs = if (endOfStream) 10_000L else 0L

        while (true) {
            val outIndex = encoder.dequeueOutputBuffer(bufferInfo, timeoutUs)
            when {
                outIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                    if (!endOfStream) break
                }
                outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    if (started) throw IllegalStateException("MediaCodec output format changed twice")
                    currentTrack = muxer.addTrack(encoder.outputFormat)
                    muxer.start()
                    started = true
                }
                outIndex >= 0 -> {
                    val encodedData = encoder.getOutputBuffer(outIndex)
                        ?: throw IllegalStateException("Encoder output buffer $outIndex was null")

                    if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                        bufferInfo.size = 0
                    }
                    if (bufferInfo.size != 0 && started) {
                        encodedData.position(bufferInfo.offset)
                        encodedData.limit(bufferInfo.offset + bufferInfo.size)
                        muxer.writeSampleData(currentTrack, encodedData, bufferInfo)
                    }
                    encoder.releaseOutputBuffer(outIndex, false)
                    if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        break
                    }
                }
            }
        }
        return currentTrack to started
    }

    private fun drawSceneFrame(
        canvas: Canvas,
        width: Int,
        height: Int,
        storyboardTitle: String,
        scene: VideoSceneSpec,
        totalScenes: Int,
        sceneProgress: Float,
        globalProgress: Float,
        timeSec: Float,
        use2dAnimation: Boolean
    ) {
        val accentColor = runCatching { Color.parseColor(scene.accentHex) }.getOrElse { Color.parseColor("#38BDF8") }
        val isPortrait = height > width
        val minDim = minOf(width, height).toFloat()

        // 1. Background: Bitmap, 2D Vector Animation Stage, or Kinetic Gradient
        val bmp = scene.bitmap
        if (bmp != null && !bmp.isRecycled) {
            canvas.drawColor(Color.BLACK)
            val baseScale = maxOf(
                width.toFloat() / bmp.width.toFloat(),
                height.toFloat() / bmp.height.toFloat()
            )
            // Subtle Ken Burns zoom 1.0 -> 1.09
            val zoom = 1.0f + 0.09f * sceneProgress
            val drawW = bmp.width * baseScale * zoom
            val drawH = bmp.height * baseScale * zoom
            val panSign = if (scene.sceneNumber % 2 == 0) 1f else -1f
            val dx = (width - drawW) / 2f + panSign * (drawW - width) * 0.25f * (sceneProgress - 0.5f)
            val dy = (height - drawH) / 2f
            val dst = RectF(dx, dy, dx + drawW, dy + drawH)
            canvas.drawBitmap(bmp, null, dst, Paint(Paint.FILTER_BITMAP_FLAG))

            // Cinematic bottom vignette for crisp caption legibility
            val vignette = LinearGradient(
                0f, height * 0.42f, 0f, height.toFloat(),
                intArrayOf(Color.TRANSPARENT, Color.argb(215, 7, 11, 20)),
                null,
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), Paint().apply { shader = vignette })
        } else if (use2dAnimation) {
            VectorAnimation2DEngine.drawAnimated2DSceneBackground(
                canvas = canvas,
                width = width,
                height = height,
                scene = scene,
                sceneProgress = sceneProgress,
                timeSec = timeSec,
                accentColor = accentColor
            )
        } else {
            val bgGradient = LinearGradient(
                0f, 0f, width.toFloat(), height.toFloat(),
                intArrayOf(Color.parseColor("#070B14"), Color.parseColor("#0F1B35"), Color.parseColor("#111827")),
                null,
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), Paint().apply { shader = bgGradient })

            // Subtle animated radial aura
            val auraPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = accentColor
                alpha = (38 + 20 * kotlin.math.sin(sceneProgress * Math.PI)).toInt().coerceIn(20, 70)
            }
            val cx = width * (0.25f + 0.5f * sceneProgress)
            val cy = height * 0.34f
            canvas.drawCircle(cx, cy, minDim * 0.42f, auraPaint)
        }

        val padX = width * 0.065f
        val topPad = height * 0.055f

        // 2. Top Brand & Scene Badge
        val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(170, 15, 23, 42)
        }
        val badgeTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = minDim * 0.032f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val badgeLabel = "SVD AI  •  Scene ${scene.sceneNumber}/$totalScenes"
        val badgeW = badgeTextPaint.measureText(badgeLabel) + minDim * 0.06f
        val badgeH = minDim * 0.072f
        canvas.drawRoundRect(
            RectF(padX, topPad, padX + badgeW, topPad + badgeH),
            badgeH / 2f, badgeH / 2f, badgePaint
        )
        canvas.drawText(
            badgeLabel,
            padX + minDim * 0.03f,
            topPad + badgeH * 0.66f,
            badgeTextPaint
        )

        // 3. Headline (positioned cleanly around 2D vector animation focal zone)
        val contentWidth = (width - padX * 2f).toInt().coerceAtLeast(100)
        if (bmp == null && scene.headline.isNotBlank()) {
            val headReveal = (sceneProgress / 0.14f).coerceIn(0f, 1f)
            val slideUp = (1f - headReveal) * minDim * 0.035f
            val headMaxWidth = if (use2dAnimation && !isPortrait) {
                (width * 0.46f).toInt().coerceAtLeast(120)
            } else {
                contentWidth
            }
            val headPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                alpha = (headReveal * 255).toInt().coerceIn(40, 255)
                textSize = when {
                    use2dAnimation && isPortrait -> minDim * 0.064f
                    use2dAnimation -> minDim * 0.062f
                    isPortrait -> minDim * 0.076f
                    else -> minDim * 0.068f
                }
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            }
            val headLayout = StaticLayout.Builder.obtain(
                scene.headline, 0, scene.headline.length, headPaint, headMaxWidth
            ).setAlignment(Layout.Alignment.ALIGN_NORMAL).setLineSpacing(6f, 1.1f).build()

            val baseHeadY = when {
                use2dAnimation && isPortrait -> height * 0.54f
                use2dAnimation -> height * 0.27f
                isPortrait -> height * 0.28f
                else -> height * 0.24f
            }
            val headY = baseHeadY + slideUp
            canvas.save()
            canvas.translate(padX, headY)
            headLayout.draw(canvas)
            canvas.restore()

            // Accent bar under headline
            canvas.drawRoundRect(
                RectF(padX, headY - minDim * 0.035f, padX + minDim * 0.18f * headReveal, headY - minDim * 0.02f),
                8f, 8f,
                Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accentColor }
            )
        }

        // 4. Subtitle / Narration Caption Card (supports Hindi Devanagari & English cleanly)
        val captionText = scene.captionText.ifBlank { storyboardTitle }
        val captionPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = if (isPortrait) minDim * 0.048f else minDim * 0.044f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val captionPad = minDim * 0.04f
        val captionLayout = StaticLayout.Builder.obtain(
            captionText, 0, captionText.length, captionPaint, (contentWidth - captionPad * 2).toInt().coerceAtLeast(80)
        ).setAlignment(Layout.Alignment.ALIGN_CENTER).setLineSpacing(4f, 1.15f).build()

        val cardBottom = height - height * 0.07f
        val cardTop = cardBottom - captionLayout.height - captionPad * 2f
        val cardRect = RectF(padX, cardTop, width - padX, cardBottom)
        canvas.drawRoundRect(
            cardRect,
            minDim * 0.035f,
            minDim * 0.035f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(195, 11, 16, 35) }
        )
        canvas.drawRoundRect(
            cardRect,
            minDim * 0.035f,
            minDim * 0.035f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 2.5f
                color = accentColor
                alpha = 180
            }
        )
        canvas.save()
        canvas.translate(padX + captionPad, cardTop + captionPad)
        captionLayout.draw(canvas)
        canvas.restore()

        // 5. Global Timeline Progress Bar at very bottom
        val barH = (minDim * 0.012f).coerceAtLeast(4f)
        val barY = height - barH * 2.2f
        canvas.drawRect(
            0f, barY, width.toFloat(), barY + barH,
            Paint().apply { color = Color.argb(80, 255, 255, 255) }
        )
        canvas.drawRect(
            0f, barY, width * globalProgress.coerceIn(0f, 1f), barY + barH,
            Paint().apply { color = accentColor }
        )
    }

    suspend fun saveMp4ToGallery(context: Context, sourceFile: File, title: String): Result<Uri> =
        withContext(Dispatchers.IO) {
            try {
                val displayName = "${title.replace(Regex("[^a-zA-Z0-9_\\-]"), "_").take(32)}_${System.currentTimeMillis()}.mp4"
                val values = ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, displayName)
                    put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/SVD AI")
                        put(MediaStore.Video.Media.IS_PENDING, 1)
                    }
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                    ?: return@withContext Result.failure(IllegalStateException("Could not create MediaStore entry."))

                resolver.openOutputStream(uri)?.use { out ->
                    sourceFile.inputStream().use { input ->
                        input.copyTo(out)
                    }
                } ?: return@withContext Result.failure(IllegalStateException("Could not write video stream."))

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    values.clear()
                    values.put(MediaStore.Video.Media.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                }
                Result.success(uri)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    suspend fun saveMp4ToDownloads(context: Context, sourceFile: File, title: String): Result<Uri> =
        withContext(Dispatchers.IO) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                return@withContext saveMp4ToGallery(context, sourceFile, title)
            }
            try {
                val safeTitle = title.replace(Regex("[^a-zA-Z0-9_\\-]"), "_").take(32).ifBlank { "svd_video" }
                val displayName = "${safeTitle}_${System.currentTimeMillis()}.mp4"
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, displayName)
                    put(MediaStore.Downloads.MIME_TYPE, "video/mp4")
                    put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/SVD AI")
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: return@withContext Result.failure(IllegalStateException("Could not create Download entry."))

                resolver.openOutputStream(uri)?.use { out ->
                    sourceFile.inputStream().use { input -> input.copyTo(out) }
                } ?: return@withContext Result.failure(IllegalStateException("Could not write MP4 to Downloads."))

                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                Result.success(uri)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    suspend fun saveTextToDownloads(
        context: Context,
        contentText: String,
        titlePrefix: String = "SVD_AI_Response"
    ): Result<String> = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return@withContext Result.failure(
                UnsupportedOperationException("Use 'Save As' on Android 9 or earlier.")
            )
        }
        try {
            val safeTitle = titlePrefix.replace(Regex("[^a-zA-Z0-9_\\-]"), "_").take(28).ifBlank { "SVD_AI" }
            val fileName = "${safeTitle}_${System.currentTimeMillis()}.txt"
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, "text/plain")
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/SVD AI")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: return@withContext Result.failure(IllegalStateException("Could not create Download file."))

            resolver.openOutputStream(uri)?.use { out ->
                out.write(contentText.toByteArray(Charsets.UTF_8))
            } ?: return@withContext Result.failure(IllegalStateException("Could not write file."))

            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            Result.success(fileName)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}

private class EglSurfaceRenderer(
    private val surface: Surface,
    private val width: Int,
    private val height: Int
) {
    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var programId = 0
    private var textureId = 0
    private var posHandle = 0
    private var texHandle = 0
    private var samplerHandle = 0

    private val vertexCoords = floatArrayOf(
        -1f, -1f,
         1f, -1f,
        -1f,  1f,
         1f,  1f
    )
    private val texCoords = floatArrayOf(
        0f, 1f,
        1f, 1f,
        0f, 0f,
        1f, 0f
    )

    private val vertexBuffer: FloatBuffer = ByteBuffer.allocateDirect(vertexCoords.size * 4)
        .order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
            put(vertexCoords)
            position(0)
        }
    private val texBuffer: FloatBuffer = ByteBuffer.allocateDirect(texCoords.size * 4)
        .order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
            put(texCoords)
            position(0)
        }

    init {
        eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val version = IntArray(2)
        EGL14.eglInitialize(eglDisplay, version, 0, version, 1)

        val attribList = intArrayOf(
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            0x3142, 1, // EGL_RECORDABLE_ANDROID
            EGL14.EGL_NONE
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val numConfigs = IntArray(1)
        EGL14.eglChooseConfig(eglDisplay, attribList, 0, configs, 0, configs.size, numConfigs, 0)

        val ctxAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
        eglContext = EGL14.eglCreateContext(eglDisplay, configs[0], EGL14.EGL_NO_CONTEXT, ctxAttribs, 0)
        val surfaceAttribs = intArrayOf(EGL14.EGL_NONE)
        eglSurface = EGL14.eglCreateWindowSurface(eglDisplay, configs[0], surface, surfaceAttribs, 0)
    }

    fun makeCurrent() {
        EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)
        initGl()
    }

    private fun initGl() {
        val vsCode = """
            attribute vec4 aPosition;
            attribute vec2 aTexCoord;
            varying vec2 vTexCoord;
            void main() {
                gl_Position = aPosition;
                vTexCoord = aTexCoord;
            }
        """.trimIndent()
        val fsCode = """
            precision mediump float;
            varying vec2 vTexCoord;
            uniform sampler2D uTexture;
            void main() {
                gl_FragColor = texture2D(uTexture, vTexCoord);
            }
        """.trimIndent()

        val vs = compileShader(GLES20.GL_VERTEX_SHADER, vsCode)
        val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, fsCode)
        programId = GLES20.glCreateProgram().also {
            GLES20.glAttachShader(it, vs)
            GLES20.glAttachShader(it, fs)
            GLES20.glLinkProgram(it)
        }
        posHandle = GLES20.glGetAttribLocation(programId, "aPosition")
        texHandle = GLES20.glGetAttribLocation(programId, "aTexCoord")
        samplerHandle = GLES20.glGetUniformLocation(programId, "uTexture")

        val textures = IntArray(1)
        GLES20.glGenTextures(1, textures, 0)
        textureId = textures[0]
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glViewport(0, 0, width, height)
    }

    private fun compileShader(type: Int, code: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, code)
        GLES20.glCompileShader(shader)
        return shader
    }

    fun drawBitmapFrame(bitmap: Bitmap, ptsNanos: Long) {
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        GLES20.glUseProgram(programId)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0)
        GLES20.glUniform1i(samplerHandle, 0)

        GLES20.glEnableVertexAttribArray(posHandle)
        GLES20.glVertexAttribPointer(posHandle, 2, GLES20.GL_FLOAT, false, 0, vertexBuffer)
        GLES20.glEnableVertexAttribArray(texHandle)
        GLES20.glVertexAttribPointer(texHandle, 2, GLES20.GL_FLOAT, false, 0, texBuffer)

        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

        GLES20.glDisableVertexAttribArray(posHandle)
        GLES20.glDisableVertexAttribArray(texHandle)

        EGLExt.eglPresentationTimeANDROID(eglDisplay, eglSurface, ptsNanos)
        EGL14.eglSwapBuffers(eglDisplay, eglSurface)
    }

    fun release() {
        if (textureId != 0) GLES20.glDeleteTextures(1, intArrayOf(textureId), 0)
        if (programId != 0) GLES20.glDeleteProgram(programId)
        if (eglDisplay !== EGL14.EGL_NO_DISPLAY) {
            EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            EGL14.eglDestroySurface(eglDisplay, eglSurface)
            EGL14.eglDestroyContext(eglDisplay, eglContext)
            EGL14.eglTerminate(eglDisplay)
        }
        eglDisplay = EGL14.EGL_NO_DISPLAY
        eglContext = EGL14.EGL_NO_CONTEXT
        eglSurface = EGL14.EGL_NO_SURFACE
    }
}
