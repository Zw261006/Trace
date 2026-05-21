package com.trace.ai

import com.google.gson.Gson
import com.trace.settings.TraceSettings
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

/**
 * Thin HTTP client for a local Ollama server (`/api/generate`).
 * Reads endpoint + model from [TraceSettings] each call.
 */
object OllamaClient {

    private val http = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(5))
        .build()

    private val gson = Gson()

    private data class GenReq(
        val model: String,
        val prompt: String,
        val stream: Boolean = false,
        val options: Map<String, Any> = mapOf(
            "temperature" to 0.3,
            "num_predict" to 600,
        ),
    )

    private data class GenResp(val response: String = "")

    /** POST a prompt, return assistant text (or human-readable error string). */
    fun complete(prompt: String): String {
        val settings = TraceSettings.get()
        val endpoint = settings.ollamaUrl.trimEnd('/') + "/api/generate"
        val body = gson.toJson(GenReq(settings.ollamaModel, prompt))
        val req = HttpRequest.newBuilder()
            .uri(URI.create(endpoint))
            .timeout(Duration.ofSeconds(120))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build()

        return try {
            val resp = http.send(req, HttpResponse.BodyHandlers.ofString())
            if (resp.statusCode() != 200) {
                "Ollama 返回错误: HTTP ${resp.statusCode()}\n${resp.body()}"
            } else {
                gson.fromJson(resp.body(), GenResp::class.java).response.trim()
            }
        } catch (e: java.net.ConnectException) {
            "无法连接 Ollama，请先在本地运行: ollama serve\n详细: ${e.message}"
        } catch (e: Exception) {
            "调用 Ollama 失败: ${e.message}"
        }
    }
}
