package com.example.overlayai.ai

import com.example.overlayai.ai.models.AiStreamEvent
import com.example.overlayai.ai.models.ApiErrorResponse
import com.example.overlayai.ai.models.ChatCompletionChunk
import com.example.overlayai.ai.models.ChatCompletionRequest
import com.example.overlayai.ai.models.ChatMessage
import com.example.overlayai.ai.models.FunctionCall
import com.example.overlayai.ai.models.FunctionDefinition
import com.example.overlayai.ai.models.ToolCall
import com.example.overlayai.ai.models.ToolDefinition
import com.example.overlayai.data.SettingsRepository
import com.jakewharton.retrofit2.converter.kotlinx.serialization.asConverterFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import retrofit2.Retrofit
import java.io.IOException
import java.util.concurrent.TimeUnit

class AiRepository(
    private val settingsRepository: SettingsRepository,
    private val toolExecutor: ToolExecutor
) {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    private val okHttpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(25, TimeUnit.SECONDS)
        .build()

    private fun createRetrofitApi(baseUrl: String): AiApi {
        val contentType = "application/json".toMediaType()
        return Retrofit.Builder()
            .baseUrl(baseUrl)
            .client(okHttpClient)
            .addConverterFactory(json.asConverterFactory(contentType))
            .build()
            .create(AiApi::class.java)
    }

    /**
     * Mengambil daftar ID model aktif langsung dari endpoint /models (Groq / OpenAI-compatible).
     */
    suspend fun fetchAvailableModels(): Result<List<String>> = withContext(Dispatchers.IO) {
        try {
            val settings = settingsRepository.getSettings()
            if (settings.apiKey.isBlank()) {
                return@withContext Result.failure(IllegalStateException("API Key belum diisi."))
            }

            val api = createRetrofitApi(settings.baseUrl)
            val response = api.getModels(authorization = "Bearer ${settings.apiKey}")

            if (response.isSuccessful) {
                val allModels = response.body()?.data.orEmpty()
                    .filter { it.id.isNotBlank() && (it.active != false) }
                    .map { it.id.trim() }

                // Saring model khusus audio/TTS (whisper, tts) agar hanya menampilkan model chat
                val chatModels = allModels.filterNot { id ->
                    val lower = id.lowercase()
                    lower.contains("whisper") || lower.contains("tts")
                }

                val finalModels = (chatModels.ifEmpty { allModels }).distinct().sorted()
                if (finalModels.isEmpty()) {
                    Result.failure(IOException("Tidak ada model aktif yang dikembalikan server."))
                } else {
                    Result.success(finalModels)
                }
            } else {
                val errBody = response.errorBody()?.string().orEmpty()
                val parsedMsg = parseErrorMessage(errBody, response.code())
                Result.failure(IOException(parsedMsg))
            }
        } catch (e: Exception) {
            Result.failure(
                IOException("Gagal mengambil daftar model: ${e.localizedMessage ?: "Periksa koneksi/URL"}")
            )
        }
    }

    /**
     * Menguji koneksi API dengan mengirim request singkat non-streaming.
     */
    suspend fun testConnection(): Result<String> = withContext(Dispatchers.IO) {
        try {
            val settings = settingsRepository.getSettings()
            if (settings.apiKey.isBlank()) {
                return@withContext Result.failure(IllegalStateException("API Key belum diisi."))
            }

            val api = createRetrofitApi(settings.baseUrl)
            val request = ChatCompletionRequest(
                model = settings.modelName,
                messages = listOf(
                    ChatMessage(role = "user", content = "Balas dengan satu kata: OK")
                ),
                tools = null,
                toolChoice = null,
                stream = false,
                maxTokens = 16
            )

            val response = api.createChatCompletion(
                authorization = "Bearer ${settings.apiKey}",
                request = request
            )

            if (response.isSuccessful) {
                val reply = response.body()?.choices?.firstOrNull()?.message?.content.orEmpty()
                Result.success("Terhubung (${settings.modelName}): ${reply.ifBlank { "OK" }}")
            } else {
                val errBody = response.errorBody()?.string().orEmpty()
                val parsedMsg = parseErrorMessage(errBody, response.code())
                Result.failure(IOException(parsedMsg))
            }
        } catch (e: Exception) {
            Result.failure(
                IOException("Gagal terhubung ke server API: ${e.localizedMessage ?: "Periksa koneksi/URL"}")
            )
        }
    }

    /**
     * Mengirim percakapan dengan SSE Streaming + dukungan Function Calling (Tools).
     */
    fun streamChat(conversationHistory: List<ChatMessage>): Flow<AiStreamEvent> = flow {
        val settings = settingsRepository.getSettings()
        if (settings.apiKey.isBlank()) {
            emit(AiStreamEvent.Error("API Key kosong. Silakan isi API Key di aplikasi Overlay AI Assistant."))
            return@flow
        }

        val fullMessages = buildList {
            add(ChatMessage(role = "system", content = buildSystemPrompt()))
            addAll(conversationHistory)
        }

        val payload = ChatCompletionRequest(
            model = settings.modelName,
            messages = fullMessages,
            tools = availableTools(),
            toolChoice = "auto",
            stream = true
        )

        val requestBodyString = json.encodeToString(payload)
        val endpointUrl = "${settings.baseUrl}chat/completions"

        val httpRequest = Request.Builder()
            .url(endpointUrl)
            .addHeader("Authorization", "Bearer ${settings.apiKey}")
            .addHeader("Accept", "text/event-stream")
            .addHeader("Content-Type", "application/json")
            .post(requestBodyString.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        var response: okhttp3.Response? = null
        try {
            response = okHttpClient.newCall(httpRequest).execute()

            if (!response.isSuccessful) {
                val errorText = response.body?.string().orEmpty()
                emit(AiStreamEvent.Error(parseErrorMessage(errorText, response.code)))
                return@flow
            }

            val body = response.body ?: run {
                emit(AiStreamEvent.Error("Respons server kosong."))
                return@flow
            }

            val source = body.source()
            val accumulatedText = StringBuilder()
            val toolCallBuilders = mutableMapOf<Int, MutableToolCallBuilder>()

            while (currentCoroutineContext().isActive && !source.exhausted()) {
                val line = source.readUtf8Line() ?: break
                if (line.isBlank() || line.startsWith(":")) continue

                if (line.startsWith("data:")) {
                    val data = line.removePrefix("data:").trim()
                    if (data == "[DONE]") break

                    val chunk = try {
                        json.decodeFromString<ChatCompletionChunk>(data)
                    } catch (_: Exception) {
                        continue
                    }

                    val choice = chunk.choices.firstOrNull() ?: continue
                    val delta = choice.delta

                    val tokenText = delta.content
                    if (!tokenText.isNullOrEmpty()) {
                        accumulatedText.append(tokenText)
                        emit(AiStreamEvent.Token(tokenText))
                    }

                    delta.toolCalls?.forEach { deltaTool ->
                        val builder = toolCallBuilders.getOrPut(deltaTool.index) {
                            MutableToolCallBuilder()
                        }
                        if (!deltaTool.id.isNullOrBlank()) {
                            builder.id = deltaTool.id
                        }
                        if (!deltaTool.type.isNullOrBlank()) {
                            builder.type = deltaTool.type
                        }
                        deltaTool.function?.name?.let { fnName ->
                            builder.functionName.append(fnName)
                        }
                        deltaTool.function?.arguments?.let { fnArgs ->
                            builder.functionArgs.append(fnArgs)
                        }
                    }
                }
            }

            if (toolCallBuilders.isNotEmpty()) {
                val firstTool = toolCallBuilders.toSortedMap().values.first().build()
                val pendingAction = toolExecutor.preparePendingAction(firstTool)
                emit(AiStreamEvent.ToolCallRequest(pendingAction))
            } else {
                emit(AiStreamEvent.Completed(accumulatedText.toString()))
            }
        } catch (e: Exception) {
            emit(
                AiStreamEvent.Error(
                    "Kesalahan jaringan/AI: ${e.localizedMessage ?: "Tidak dapat memproses respons"}"
                )
            )
        } finally {
            try {
                response?.close()
            } catch (_: Exception) {
            }
        }
    }.flowOn(Dispatchers.IO)

    private fun parseErrorMessage(rawBody: String, httpCode: Int): String {
        return try {
            val err = json.decodeFromString<ApiErrorResponse>(rawBody)
            val msg = err.error?.message
            if (!msg.isNullOrBlank()) {
                "Error API ($httpCode): $msg"
            } else {
                "Error HTTP $httpCode dari server AI."
            }
        } catch (_: Exception) {
            "Error HTTP $httpCode: ${rawBody.take(160).ifBlank { "Gagal menghubungi API" }}"
        }
    }

    private fun buildSystemPrompt(): String = """
        Kamu adalah "Overlay AI Assistant", asisten cerdas yang melayang di atas layar perangkat Android pengguna.
        Jawablah dalam bahasa Indonesia yang ringkas, jelas, dan membantu (karena ditampilkan di panel overlay kecil).

        Kamu memiliki akses ke 5 tools untuk berinteraksi dengan layar Android:
        1. get_screen_content: Membaca teks dan elemen interaktif di layar aktif saat ini.
        2. click_element: Menekan tombol atau elemen berdasarkan teks/labelnya di layar.
        3. type_text: Mengisi teks ke dalam kolom input (EditText) di layar.
        4. scroll_screen: Menggulir layar ke atas ("up") atau ke bawah ("down").
        5. open_app: Membuka aplikasi lain berdasarkan nama aplikasinya.

        Aturan penting:
        - Jika pengguna bertanya soal hal umum yang tidak membutuhkan layar, langsung jawab tanpa memanggil tool.
        - Jika pengguna meminta merangkum, mencari tombol, atau berinteraksi dengan layar saat ini namun konteks layar belum diberikan, panggil `get_screen_content` terlebih dahulu.
        - Panggil hanya satu tool paling relevan per langkah, lalu tunggu hasil eksekusinya sebelum melanjutkan.
    """.trimIndent()

    private fun availableTools(): List<ToolDefinition> = listOf(
        ToolDefinition(
            function = FunctionDefinition(
                name = "get_screen_content",
                description = "Membaca seluruh teks dan elemen tombol/input yang tampil di layar aktif saat ini.",
                parameters = buildJsonObject {
                    put("type", "object")
                    putJsonObject("properties") {}
                }
            )
        ),
        ToolDefinition(
            function = FunctionDefinition(
                name = "click_element",
                description = "Mengklik tombol, menu, atau teks yang ada di layar aktif.",
                parameters = buildJsonObject {
                    put("type", "object")
                    putJsonObject("properties") {
                        putJsonObject("text") {
                            put("type", "string")
                            put("description", "Teks persis atau sebagian teks dari elemen yang ingin diklik.")
                        }
                    }
                    putJsonArray("required") {
                        add("text")
                    }
                }
            )
        ),
        ToolDefinition(
            function = FunctionDefinition(
                name = "type_text",
                description = "Mengetikkan teks ke dalam kolom input yang ada di layar.",
                parameters = buildJsonObject {
                    put("type", "object")
                    putJsonObject("properties") {
                        putJsonObject("field_hint") {
                            put("type", "string")
                            put("description", "Label atau hint dari kolom input target (opsional).")
                        }
                        putJsonObject("text") {
                            put("type", "string")
                            put("description", "Teks yang akan dimasukkan ke kolom input.")
                        }
                    }
                    putJsonArray("required") {
                        add("text")
                    }
                }
            )
        ),
        ToolDefinition(
            function = FunctionDefinition(
                name = "scroll_screen",
                description = "Menggulir layar aktif ke atas atau ke bawah.",
                parameters = buildJsonObject {
                    put("type", "object")
                    putJsonObject("properties") {
                        putJsonObject("direction") {
                            put("type", "string")
                            putJsonArray("enum") {
                                add("up")
                                add("down")
                            }
                            put("description", "Arah gulir layar: 'up' atau 'down'.")
                        }
                    }
                    putJsonArray("required") {
                        add("direction")
                    }
                }
            )
        ),
        ToolDefinition(
            function = FunctionDefinition(
                name = "open_app",
                description = "Membuka aplikasi terpasang di Android berdasarkan namanya.",
                parameters = buildJsonObject {
                    put("type", "object")
                    putJsonObject("properties") {
                        putJsonObject("app_name") {
                            put("type", "string")
                            put("description", "Nama aplikasi yang ingin dibuka, misalnya 'WhatsApp', 'YouTube', 'Settings'.")
                        }
                    }
                    putJsonArray("required") {
                        add("app_name")
                    }
                }
            )
        )
    )

    private class MutableToolCallBuilder {
        var id: String = "call_${System.currentTimeMillis()}"
        var type: String = "function"
        val functionName = StringBuilder()
        val functionArgs = StringBuilder()

        fun build(): ToolCall = ToolCall(
            id = id,
            type = type,
            function = FunctionCall(
                name = functionName.toString(),
                arguments = functionArgs.toString()
            )
        )
    }
}
