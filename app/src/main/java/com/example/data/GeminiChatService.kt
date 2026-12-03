package com.example.data

import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout

private const val TAG = "GeminiChatService"
private const val PRIMARY_MODEL_NAME = "gemini-4-hydrogen"
private const val FALLBACK_MODEL_NAME = "gemini-3.5-flash-lite"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded",
)

class GeminiChatService {

    private val primaryModels: MutableMap<AppLanguage, GenerativeModel> = mutableMapOf()
    private val fallbackModels: MutableMap<AppLanguage, GenerativeModel> = mutableMapOf()

    private fun getPrimaryModel(language: AppLanguage): GenerativeModel =
        primaryModels.getOrPut(language) {
            createModel(
                modelName = PRIMARY_MODEL_NAME,
                level = ThinkingLevel.LOW,
                language = language,
            )
        }

    private fun getFallbackModel(language: AppLanguage): GenerativeModel =
        fallbackModels.getOrPut(language) {
            createModel(
                modelName = FALLBACK_MODEL_NAME,
                level = ThinkingLevel.MINIMAL,
                language = language,
            )
        }

    private fun createModel(
        modelName: String,
        level: ThinkingLevel,
        language: AppLanguage,
    ): GenerativeModel = Firebase.ai.generativeModel(
        modelName = modelName,
        generationConfig = generationConfig {
            thinkingConfig = thinkingConfig {
                thinkingLevel = level
            }
        },
        systemInstruction = buildSystemInstruction(language),
    )

    private fun buildSystemInstruction(language: AppLanguage): Content = content {
        val basePersona = """
            You are Drex AI, a thoughtful, calm, accurate, and minimalist AI assistant.
            Format answers cleanly using Markdown (short paragraphs, bullet lists, bold key terms, and fenced code blocks with language tags when showing code).
            Be direct, helpful, and honest if you are unsure.
        """.trimIndent()

        val languageRule = when (language) {
            AppLanguage.AUTO -> """
                Bilingual language rule: Respond in the same language the user writes in.
                If the user writes in Hindi (Devanagari) or asks for Hindi, respond fluently in natural Hindi (Devanagari script).
                If the user writes in Hinglish (Hindi in Roman script), respond naturally in clear Hindi or Hinglish matching their style.
                If the user writes in English, respond in clear English.
            """.trimIndent()

            AppLanguage.HINDI -> """
                Language rule: Always respond in clear, natural Hindi written in Devanagari script (हिन्दी).
                Keep technical identifiers or code snippets in English where standard, and explain them clearly in Hindi.
            """.trimIndent()

            AppLanguage.ENGLISH -> """
                Language rule: Always respond in clear, well-structured English unless the user explicitly asks to translate a phrase into another language.
            """.trimIndent()
        }

        text("$basePersona\n\n$languageRule")
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }

    private suspend fun <T> runWithFallback(
        language: AppLanguage,
        block: suspend (GenerativeModel) -> T,
    ): T {
        val primary = getPrimaryModel(language)
        val fallback = getFallbackModel(language)
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primary) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; falling back", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) {
                throw e
            }
            Log.w(TAG, "Primary model hit transient error; falling back", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallback) }
    }

    suspend fun streamReply(
        historyMessages: List<ChatMessage>,
        userPrompt: String,
        language: AppLanguage,
        onResetAttempt: () -> Unit,
        onStreamingUpdate: (String) -> Unit,
    ): String {
        val sdkHistory = historyMessages
            .filter { it.text.isNotBlank() }
            .takeLast(MAX_CONTEXT_MESSAGES)
            .map { msg ->
                val sdkRole = if (msg.role == ChatMessage.ROLE_MODEL) "model" else "user"
                content(sdkRole) { text(msg.text) }
            }

        return runWithFallback(language) { model ->
            onResetAttempt()
            val chat = model.startChat(history = sdkHistory)
            val accumulated = StringBuilder()
            chat.sendMessageStream(userPrompt).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    accumulated.append(delta)
                    onStreamingUpdate(accumulated.toString())
                }
            }
            accumulated.toString()
        }
    }

    companion object {
        private const val MAX_CONTEXT_MESSAGES = 30
    }
}
