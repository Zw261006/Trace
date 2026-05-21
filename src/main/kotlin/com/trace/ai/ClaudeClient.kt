package com.trace.ai

import com.google.gson.Gson
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

/**
 * Anthropic Claude client (`POST {baseUrl}/v1/messages`).
 *
 * Different from OpenAI: uses `x-api-key` header, requires
 * `anthropic-version`, and response shape is `content[0].text`.
 */
object ClaudeClient {

    private const val ANTHROPIC_VERSION = "2023-06-01"

    private val http = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(10))
        .build()

    private val gson = Gson()

    private data class Message(val role: String, val content: String)

    private data class MsgReq(
        val model: String,
        val max_tokens: Int,
        val messages: List<Message>,
        val temperature: Double = 0.3,
    )

    private data class ContentBlock(val type: String = "", val text: String = "")
    private data class MsgResp(val content: List<ContentBlock> = emptyList())

    fun complete(baseUrl: String, apiKey: String, model: String, prompt: String): String {
        val base = baseUrl.trim().trimEnd('/')
        if (base.isEmpty()) return "未配置 Base URL，请打开 Trace 设置页填写"
        if (apiKey.isBlank()) return "未配置 API Key，请打开 Trace 设置页填写"
        if (model.isBlank()) return "未配置模型名称，请打开 Trace 设置页填写"

        val endpoint = if (base.endsWith("/v1/messages")) base
                       else "$base/v1/messages"

        val body = gson.toJson(
            MsgReq(
                model = model,
                max_tokens = 1024,
                messages = listOf(Message("user", prompt)),
            )
        )

        val req = HttpRequest.newBuilder()
            .uri(URI.create(endpoint))
            .timeout(Duration.ofSeconds(120))
            .header("Content-Type", "application/json")
            .header("x-api-key", apiKey.trim())
            .header("anthropic-version", ANTHROPIC_VERSION)
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build()

        return try {
            val resp = http.send(req, HttpResponse.BodyHandlers.ofString())
            if (resp.statusCode() !in 200..299) {
                "AI 返回错误: HTTP ${resp.statusCode()}\n${resp.body().take(500)}"
            } else {
                val parsed = gson.fromJson(resp.body(), MsgResp::class.java)
                val text = parsed.content
                    .filter { it.type == "text" }
                    .joinToString("") { it.text }
                    .trim()
                text.ifEmpty { "AI 返回为空，原始: ${resp.body().take(300)}" }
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
