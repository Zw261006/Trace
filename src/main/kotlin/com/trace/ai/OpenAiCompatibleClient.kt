package com.trace.ai

import com.google.gson.Gson
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

/**
 * Generic OpenAI-compatible client (`POST {baseUrl}/chat/completions`).
 * Used for OpenAI itself, DeepSeek, Groq, SiliconFlow, Together, OpenRouter,
 * Moonshot, 智谱 etc. — they all speak the same protocol.
 *
 * Configuration is passed explicitly so callers can route different
 * providers to their own URL/Key/Model.
 */
object OpenAiCompatibleClient {

    private val http = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(10))
        .build()

    private val gson = Gson()

    private data class Message(val role: String, val content: String)

    private data class ChatReq(
        val model: String,
        val messages: List<Message>,
        val stream: Boolean = false,
        val temperature: Double = 0.3,
        val max_tokens: Int = 600,
    )

    private data class Choice(val message: Message? = null)
    private data class ChatResp(val choices: List<Choice> = emptyList())

    fun complete(baseUrl: String, apiKey: String, model: String, prompt: String): String {
        val base = baseUrl.trim().trimEnd('/')
        if (base.isEmpty()) return "未配置 Base URL，请打开 Trace 设置页填写"
        if (apiKey.isBlank()) return "未配置 API Key，请打开 Trace 设置页填写"
        if (model.isBlank()) return "未配置模型名称，请打开 Trace 设置页填写"

        val endpoint = if (base.endsWith("/chat/completions")) base
                       else "$base/chat/completions"

        val body = gson.toJson(
            ChatReq(
                model = model,
                messages = listOf(Message("user", prompt)),
            )
        )

        val req = HttpRequest.newBuilder()
            .uri(URI.create(endpoint))
            .timeout(Duration.ofSeconds(120))
            .header("Content-Type", "application/json")
            .header("Authorization", "Bearer ${apiKey.trim()}")
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build()

        return try {
            val resp = http.send(req, HttpResponse.BodyHandlers.ofString())
            if (resp.statusCode() !in 200..299) {
                "AI 返回错误: HTTP ${resp.statusCode()}\n${resp.body().take(500)}"
            } else {
                val parsed = gson.fromJson(resp.body(), ChatResp::class.java)
                parsed.choices.firstOrNull()?.message?.content?.trim()
                    ?: "AI 返回为空，原始: ${resp.body().take(300)}"
            }
        } catch (e: java.net.ConnectException) {
            "无法连接 $endpoint\n详细: ${e.message}"
        } catch (e: java.net.http.HttpTimeoutException) {
            "请求超时（120s），换个更快的模型或检查网络"
        } catch (e: Exception) {
            "调用 AI 失败: ${e.message}"
        }
    }
}
