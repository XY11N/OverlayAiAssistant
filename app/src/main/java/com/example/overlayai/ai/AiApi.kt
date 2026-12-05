package com.example.overlayai.ai

import com.example.overlayai.ai.models.ChatCompletionRequest
import com.example.overlayai.ai.models.ChatCompletionResponse
import com.example.overlayai.ai.models.ModelsListResponse
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.POST

interface AiApi {
    @POST("chat/completions")
    suspend fun createChatCompletion(
        @Header("Authorization") authorization: String,
        @Body request: ChatCompletionRequest
    ): Response<ChatCompletionResponse>

    @GET("models")
    suspend fun getModels(
        @Header("Authorization") authorization: String
    ): Response<ModelsListResponse>
}
