package com.example.engine.video

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

data class StickmanScene(
    val title: String,
    val caption: String,
    val pose: String = "wave",       // wave, explain, think, run, celebrate, chart
    val durationSec: Float = 3.5f
)

enum class StickmanVisualStyle(
    val label: String,
    val bgColor: Int,
    val inkColor: Int,
    val accentColor: Int,
    val subtitleBgColor: Int
) {
    WHITEBOARD("Whiteboard", Color.parseColor("#FAF8F5"), Color.parseColor("#1B1926"), Color.parseColor("#E85D75"), Color.parseColor("#E61B1926")),
    CHALKBOARD("Chalkboard", Color.parseColor("#182B24"), Color.parseColor("#F5F9F6"), Color.parseColor("#FCD34D"), Color.parseColor("#CC0D1914")),
    NEON_DARK("Neon Dark", Color.parseColor("#150A21"), Color.parseColor("#F4ECFF"), Color.parseColor("#67D7F5"), Color.parseColor("#D927133B")),
    SKETCH("Minimal Sketch", Color.parseColor("#F4EFE6"), Color.parseColor("#2A241E"), Color.parseColor("#6C3CE9"), Color.parseColor("#E02A241E"))
}

/**
 * Zero-bloat, zero-Python, zero-FFmpeg On-Device Stickman Video Director Engine.
 * Inspired by kaomei/stickman-video-director — renders articulated animated stickman
 * scenes, kinetic captions, and optional Cartesia AI PCM WAV voiceover straight into
 * a real H.264/AAC .mp4 file using Android's native hardware MediaCodec + MediaMuxer.
 */
class StickmanVideoEngine {

    suspend fun renderStickmanMp4(
        outputMp4: File,
        videoTitle: String,
        scenes: List<StickmanScene>,
        style: StickmanVisualStyle = StickmanVisualStyle.WHITEBOARD,
        verticalShorts: Boolean = true,
        wavAudioFile: File? = null
    ): Result<File> = withContext(Dispatchers.Default) {
        runCatching {
            require(scenes.isNotEmpty()) { "At least one scene is required to render a video." }
            outputMp4.parentFile?.mkdirs()

            val width = if (verticalShorts) 720 else 1280
            val height = if (verticalShorts) 1280 else 720
            val fps = 24
            val frameDurationUs = 1_000_000L / fps

            // Read optional Cartesia WAV PCM payload (strip 44-byte RIFF header)
            val pcmAudioBytes: ByteArray? = wavAudioFile?.takeIf { it.exists() && it.length() > 44L }?.let { f ->
                val all = f.readBytes()
                if (all.size > 44) all.copyOfRange(44, all.size) else null
            }

            val totalDurationSec = scenes.sumOf { it.durationSec.toDouble() }.coerceIn(3.0, 60.0)
            val totalFrames = (totalDurationSec * fps).toInt().coerceAtLeast(fps * 3)

            val muxer = MediaMuxer(outputMp4.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            var videoTrack = -1
            var audioTrack = -1
            var muxerStarted = false

            val videoFormat = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, 2_800_000)
                setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }

            val videoEncoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            videoEncoder.configure(videoFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val inputSurface = videoEncoder.createInputSurface()
            videoEncoder.start()

            val hasAudio = pcmAudioBytes != null && pcmAudioBytes.isNotEmpty()
            var audioEncoder: MediaCodec? = null
            if (hasAudio) {
                val audioFormat = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, 44100, 1).apply {
                    setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                    setInteger(MediaFormat.KEY_BIT_RATE, 128_000)
                    setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
                }
                audioEncoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).apply {
                    configure(audioFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                    start()
                }
            }

            val videoBufInfo = MediaCodec.BufferInfo()
            val audioBufInfo = MediaCodec.BufferInfo()

            fun maybeStartMuxer() {
                if (!muxerStarted && videoTrack >= 0 && (!hasAudio || audioTrack >= 0)) {
                    muxer.start()
                    muxerStarted = true
                }
            }

            fun drainVideo(endOfStream: Boolean) {
                if (endOfStream) videoEncoder.signalEndOfInputStream()
                while (true) {
                    val idx = videoEncoder.dequeueOutputBuffer(videoBufInfo, 5_000)
                    when {
                        idx == MediaCodec.INFO_TRY_AGAIN_LATER -> if (!endOfStream) break
                        idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            videoTrack = muxer.addTrack(videoEncoder.outputFormat)
                            maybeStartMuxer()
                        }
                        idx >= 0 -> {
                            val outBuf = videoEncoder.getOutputBuffer(idx)
                            if (outBuf != null && (videoBufInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && videoBufInfo.size > 0 && muxerStarted) {
                                outBuf.position(videoBufInfo.offset)
                                outBuf.limit(videoBufInfo.offset + videoBufInfo.size)
                                muxer.writeSampleData(videoTrack, outBuf, videoBufInfo)
                            }
                            videoEncoder.releaseOutputBuffer(idx, false)
                            if ((videoBufInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
                        }
                    }
                }
            }

            fun drainAudio(endOfStream: Boolean) {
                val enc = audioEncoder ?: return
                while (true) {
                    val idx = enc.dequeueOutputBuffer(audioBufInfo, 3_000)
                    when {
                        idx == MediaCodec.INFO_TRY_AGAIN_LATER -> if (!endOfStream) break
                        idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            audioTrack = muxer.addTrack(enc.outputFormat)
                            maybeStartMuxer()
                        }
                        idx >= 0 -> {
                            val outBuf = enc.getOutputBuffer(idx)
                            if (outBuf != null && (audioBufInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && audioBufInfo.size > 0 && muxerStarted) {
                                outBuf.position(audioBufInfo.offset)
                                outBuf.limit(audioBufInfo.offset + audioBufInfo.size)
                                muxer.writeSampleData(audioTrack, outBuf, audioBufInfo)
                            }
                            enc.releaseOutputBuffer(idx, false)
                            if ((audioBufInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
                        }
                    }
                }
            }

            try {
                // Prime audio track first if present so muxer starts immediately on frame 1
                var audioOffset = 0
                var audioPtsUs = 0L
                val pcmChunkSize = 4096 // 2048 samples @ 44.1kHz mono ~ 46.4ms
                if (hasAudio && pcmAudioBytes != null && audioEncoder != null) {
                    val inIdx = audioEncoder.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val len = minOf(pcmChunkSize, pcmAudioBytes.size)
                        val buf = audioEncoder.getInputBuffer(inIdx)
                        buf?.clear()
                        buf?.put(pcmAudioBytes, 0, len)
                        audioEncoder.queueInputBuffer(inIdx, 0, len, 0L, 0)
                        audioOffset = len
                        audioPtsUs = (len / 2L) * 1_000_000L / 44100L
                    }
                    drainAudio(false)
                }

                // Render every frame deterministically onto hardware MediaCodec surface
                for (frame in 0 until totalFrames) {
                    val timeSec = frame.toFloat() / fps.toFloat()
                    val (scene, sceneLocalT) = resolveSceneAtTime(scenes, timeSec)

                    val canvas = inputSurface.lockCanvas(null)
                    try {
                        drawStickmanFrame(
                            canvas = canvas,
                            width = width,
                            height = height,
                            videoTitle = videoTitle,
                            scene = scene,
                            t = sceneLocalT,
                            globalTime = timeSec,
                            style = style
                        )
                    } finally {
                        inputSurface.unlockCanvasAndPost(canvas)
                    }
                    drainVideo(false)

                    // Feed synchronized audio chunks up to current video timestamp
                    if (hasAudio && pcmAudioBytes != null && audioEncoder != null) {
                        val targetUs = frame * frameDurationUs
                        while (audioOffset < pcmAudioBytes.size && audioPtsUs <= targetUs + 80_000L) {
                            val inIdx = audioEncoder.dequeueInputBuffer(5_000)
                            if (inIdx < 0) break
                            val len = minOf(pcmChunkSize, pcmAudioBytes.size - audioOffset)
                            val buf = audioEncoder.getInputBuffer(inIdx)
                            buf?.clear()
                            buf?.put(pcmAudioBytes, audioOffset, len)
                            audioEncoder.queueInputBuffer(inIdx, 0, len, audioPtsUs, 0)
                            audioOffset += len
                            audioPtsUs = (audioOffset / 2L) * 1_000_000L / 44100L
                            drainAudio(false)
                        }
                    }
                }

                // Signal EOS for audio and video
                if (hasAudio && audioEncoder != null) {
                    val inIdx = audioEncoder.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        audioEncoder.queueInputBuffer(inIdx, 0, 0, audioPtsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    }
                    drainAudio(true)
                }
                drainVideo(true)
            } finally {
                runCatching { videoEncoder.stop() }
                runCatching { videoEncoder.release() }
                runCatching { inputSurface.release() }
                runCatching { audioEncoder?.stop() }
                runCatching { audioEncoder?.release() }
                runCatching { if (muxerStarted) muxer.stop() }
                runCatching { muxer.release() }
            }

            outputMp4
        }
    }

    private fun resolveSceneAtTime(scenes: List<StickmanScene>, timeSec: Float): Pair<StickmanScene, Float> {
        var acc = 0f
        for (scene in scenes) {
            if (timeSec <= acc + scene.durationSec) {
                return scene to (timeSec - acc).coerceAtLeast(0f)
            }
            acc += scene.durationSec
        }
        return scenes.last() to 0f
    }

    private fun drawStickmanFrame(
        canvas: Canvas,
        width: Int,
        height: Int,
        videoTitle: String,
        scene: StickmanScene,
        t: Float,
        globalTime: Float,
        style: StickmanVisualStyle
    ) {
        canvas.drawColor(style.bgColor)

        val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = style.inkColor
            alpha = 18
            strokeWidth = 2f
        }
        val step = 64f
        var x = 0f
        while (x < width) {
            canvas.drawLine(x, 0f, x, height.toFloat(), gridPaint)
            x += step
        }
        var y = 0f
        while (y < height) {
            canvas.drawLine(0f, y, width.toFloat(), y, gridPaint)
            y += step
        }

        // Top pill header badge
        val headerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = style.accentColor
            alpha = 38
        }
        val pillRect = RectF(width * 0.1f, height * 0.06f, width * 0.9f, height * 0.135f)
        canvas.drawRoundRect(pillRect, 42f, 42f, headerPaint)

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = style.inkColor
            textSize = if (width < height) 36f else 42f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText(scene.title.ifBlank { videoTitle }.take(34), width / 2f, pillRect.centerY() + 13f, titlePaint)

        // Articulated animated Stickman character
        val cx = width * 0.5f
        val cy = height * 0.48f
        val bob = sin(globalTime * 4.2f) * 10f
        val inkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = style.inkColor
            strokeWidth = 14f
            strokeCap = Paint.Cap.ROUND
            this.style = Paint.Style.STROKE
        }
        val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = style.accentColor
            strokeWidth = 10f
            strokeCap = Paint.Cap.ROUND
            this.style = Paint.Style.STROKE
        }

        // Ground line
        canvas.drawLine(cx - 190f, cy + 210f, cx + 190f, cy + 210f, accentPaint)

        // Head
        val headY = cy - 110f + bob
        canvas.drawCircle(cx, headY, 54f, inkPaint)

        // Expressive eyes + smile
        val facePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = style.inkColor
            this.style = Paint.Style.FILL
        }
        canvas.drawCircle(cx - 18f, headY - 8f, 6f, facePaint)
        canvas.drawCircle(cx + 18f, headY - 8f, 6f, facePaint)
        val smileRect = RectF(cx - 22f, headY - 4f, cx + 22f, headY + 26f)
        canvas.drawArc(smileRect, 20f, 140f, false, Paint(inkPaint).apply { strokeWidth = 6f })

        // Torso
        val neckY = headY + 54f
        val hipY = cy + 85f + bob * 0.5f
        canvas.drawLine(cx, neckY, cx, hipY, inkPaint)

        // Pose-driven animated arms & legs
        val waveAngle = sin(globalTime * 8f) * 45f
        val runAngle = sin(globalTime * 10f) * 35f

        when (scene.pose.lowercase()) {
            "celebrate" -> {
                canvas.drawLine(cx, neckY + 20f, cx - 105f, neckY - 70f + waveAngle * 0.3f, inkPaint)
                canvas.drawLine(cx, neckY + 20f, cx + 105f, neckY - 70f - waveAngle * 0.3f, inkPaint)
                // Sparkles
                val r = 135f + sin(globalTime * 6f) * 14f
                for (i in 0 until 6) {
                    val a = (i * 60.0 + globalTime * 40.0) * PI / 180.0
                    val sx = cx + (cos(a) * r).toFloat()
                    val sy = headY + (sin(a) * r * 0.6f).toFloat()
                    canvas.drawCircle(sx, sy, 8f, Paint(facePaint).apply { color = style.accentColor })
                }
            }
            "think" -> {
                canvas.drawLine(cx, neckY + 20f, cx - 80f, neckY + 80f, inkPaint)
                canvas.drawLine(cx, neckY + 20f, cx + 45f, headY + 25f, inkPaint)
                // Floating idea lightbulb bubble
                val bulbX = cx + 135f
                val bulbY = headY - 65f + sin(globalTime * 5f) * 8f
                canvas.drawCircle(bulbX, bulbY, 34f, accentPaint)
                canvas.drawText("?", bulbX, bulbY + 14f, Paint(titlePaint).apply { color = style.accentColor; textSize = 44f })
            }
            "chart", "explain" -> {
                canvas.drawLine(cx, neckY + 20f, cx - 95f, neckY + 65f, inkPaint)
                canvas.drawLine(cx, neckY + 20f, cx + 125f, neckY - 15f + waveAngle * 0.2f, inkPaint)
                // Rising bar chart prop
                val baseX = cx + 120f
                val baseY = cy + 60f
                val grow = (t / 1.5f).coerceIn(0.2f, 1f)
                val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = style.accentColor; this.style = Paint.Style.FILL }
                canvas.drawRoundRect(RectF(baseX, baseY - 55f * grow, baseX + 28f, baseY), 8f, 8f, barPaint)
                canvas.drawRoundRect(RectF(baseX + 38f, baseY - 95f * grow, baseX + 66f, baseY), 8f, 8f, barPaint)
                canvas.drawRoundRect(RectF(baseX + 76f, baseY - 140f * grow, baseX + 104f, baseY), 8f, 8f, barPaint)
            }
            "run" -> {
                canvas.drawLine(cx, neckY + 20f, cx - 90f, neckY + 55f + runAngle, inkPaint)
                canvas.drawLine(cx, neckY + 20f, cx + 90f, neckY + 55f - runAngle, inkPaint)
            }
            else -> { // wave
                canvas.drawLine(cx, neckY + 20f, cx - 88f, neckY + 78f, inkPaint)
                canvas.drawLine(cx, neckY + 20f, cx + 108f, neckY - 45f + waveAngle * 0.5f, inkPaint)
            }
        }

        // Legs
        val legSwing = if (scene.pose.equals("run", true)) runAngle else sin(globalTime * 2.5f) * 8f
        canvas.drawLine(cx, hipY, cx - 64f + legSwing, cy + 205f, inkPaint)
        canvas.drawLine(cx, hipY, cx + 64f - legSwing, cy + 205f, inkPaint)

        // Kinetic Caption Pill at Bottom
        val capRect = RectF(width * 0.06f, height * 0.74f, width * 0.94f, height * 0.91f)
        val capBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = style.subtitleBgColor }
        canvas.drawRoundRect(capRect, 34f, 34f, capBgPaint)

        val capTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = if (width < height) 34f else 36f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val lines = wrapCaption(scene.caption, maxCharsPerLine = if (width < height) 28 else 48)
        var textY = capRect.centerY() - ((lines.size - 1) * 22f) + 10f
        lines.take(3).forEach { line ->
            canvas.drawText(line, width / 2f, textY, capTextPaint)
            textY += 44f
        }
    }

    private fun wrapCaption(text: String, maxCharsPerLine: Int): List<String> {
        val words = text.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
        if (words.isEmpty()) return listOf("")
        val lines = mutableListOf<String>()
        var current = StringBuilder()
        for (w in words) {
            if (current.isNotEmpty() && current.length + 1 + w.length > maxCharsPerLine) {
                lines.add(current.toString())
                current = StringBuilder(w)
            } else {
                if (current.isNotEmpty()) current.append(" ")
                current.append(w)
            }
        }
        if (current.isNotEmpty()) lines.add(current.toString())
        return lines
    }

    companion object {
        fun parseScenesJson(rawJson: String): List<StickmanScene> {
            return runCatching {
                val arr = JSONArray(rawJson)
                buildList {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        add(
                            StickmanScene(
                                title = o.optString("title", "Scene ${i + 1}"),
                                caption = o.optString("caption", o.optString("narration", "")),
                                pose = o.optString("pose", "explain"),
                                durationSec = o.optDouble("duration_sec", 3.5).toFloat().coerceIn(2f, 12f)
                            )
                        )
                    }
                }
            }.getOrDefault(emptyList())
        }
    }
}
