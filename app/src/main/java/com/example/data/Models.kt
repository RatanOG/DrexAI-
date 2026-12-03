package com.example.data

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

enum class AppLanguage(
    val code: String,
    val shortLabel: String,
    val displayLabel: String,
) {
    AUTO(code = "AUTO", shortLabel = "Auto", displayLabel = "Auto (EN / हिं)"),
    ENGLISH(code = "ENGLISH", shortLabel = "EN", displayLabel = "English"),
    HINDI(code = "HINDI", shortLabel = "हिन्दी", displayLabel = "हिन्दी");

    companion object {
        fun fromCode(raw: String?): AppLanguage =
            entries.firstOrNull { it.code == raw } ?: AUTO
    }
}

enum class ThemePreference(val code: String) {
    SYSTEM("SYSTEM"),
    LIGHT("LIGHT"),
    DARK("DARK");

    companion object {
        fun fromCode(raw: String?): ThemePreference =
            entries.firstOrNull { it.code == raw } ?: SYSTEM
    }
}

@Keep
@IgnoreExtraProperties
data class Conversation(
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "",
    val language: String = AppLanguage.AUTO.code,
    val lastMessagePreview: String = "",
    val messageCount: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
) {
    fun resolvedLanguage(): AppLanguage = AppLanguage.fromCode(language)
}

@Keep
@IgnoreExtraProperties
data class ChatMessage(
    @DocumentId val id: String = "",
    val userId: String = "",
    val conversationId: String = "",
    val role: String = ROLE_USER,
    val text: String = "",
    val sequence: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
) {
    companion object {
        const val ROLE_USER = "user"
        const val ROLE_MODEL = "model"
    }
}
