package com.example.engine.video

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Direct REST client for Cartesia AI Text-to-Speech (Sonic-2) — fast ElevenLabs alternative.
 * Generates 16-bit PCM WAV voiceover files directly on Android with zero SDK bloat.
 */
class CartesiaTtsClient {

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .build()

    suspend fun synthesizeWav(
        apiKey: String,
        transcript: String,
        outputWavFile: File,
        voiceId: String = DEFAULT_VOICE_ID,
        modelId: String = "sonic-2"
    ): Result<File> = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim()
        if (cleanKey.isBlank()) {
            return@withContext Result.failure(IllegalStateException("Cartesia API key is not configured"))
        }
        if (transcript.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Transcript cannot be empty"))
        }

        runCatching {
            val payload = JSONObject().apply {
                put("model_id", modelId)
                put("transcript", transcript.take(3500))
                put("voice", JSONObject().apply {
                    put("mode", "id")
                    put("id", voiceId.ifBlank { DEFAULT_VOICE_ID })
                })
                put("output_format", JSONObject().apply {
                    put("container", "wav")
                    put("encoding", "pcm_s16le")
                    put("sample_rate", 44100)
                })
            }

            val req = Request.Builder()
                .url("https://api.cartesia.ai/tts/bytes")
                .header("Authorization", "Bearer $cleanKey")
                .header("X-API-Key", cleanKey)
                .header("Cartesia-Version", "2024-06-10")
                .header("Content-Type", "application/json")
                .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val err = resp.body?.string().orEmpty().take(300)
                    throw IllegalStateException("Cartesia TTS HTTP ${resp.code}: $err")
                }
                val bytes = resp.body?.bytes()
                    ?: throw IllegalStateException("Empty audio response from Cartesia")
                outputWavFile.parentFile?.mkdirs()
                outputWavFile.writeBytes(bytes)
                outputWavFile
            }
        }
    }

    companion object {
        // Default expressive narrator voice (Sonic-2 English narrator)
        const val DEFAULT_VOICE_ID = "a0e99841-438c-4a64-b679-ae501e7d6091"
        const val SECRET_REF_CARTESIA = "integration_cartesia_api_key"
    }
}
