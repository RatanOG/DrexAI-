package com.example.ui.chat

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AppLanguage
import com.example.data.ChatMessage
import com.example.data.ChatRepository
import com.example.data.Conversation
import com.example.data.GeminiChatService
import com.example.data.PreferencesRepository
import com.example.data.ThemePreference
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

private const val TAG = "ChatViewModel"
private const val STOP_TIMEOUT_MS = 5000L

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}

sealed interface StreamingState {
    data object Idle : StreamingState
    data class Thinking(val conversationId: String) : StreamingState
    data class Streaming(val conversationId: String, val text: String) : StreamingState
    data class Error(val message: String, val retryPrompt: String? = null) : StreamingState
}

@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModel(
    private val repository: ChatRepository,
    private val geminiService: GeminiChatService,
    private val preferencesRepository: PreferencesRepository,
    private val currentUserId: String,
) : ViewModel() {

    private val _activeConversationId = MutableStateFlow<String?>(null)
    val activeConversationId: StateFlow<String?> = _activeConversationId.asStateFlow()

    private val _selectedLanguage = MutableStateFlow(AppLanguage.AUTO)
    val selectedLanguage: StateFlow<AppLanguage> = _selectedLanguage.asStateFlow()

    private val _preferredLanguage = MutableStateFlow(AppLanguage.AUTO)

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _streamingState = MutableStateFlow<StreamingState>(StreamingState.Idle)
    val streamingState: StateFlow<StreamingState> = _streamingState.asStateFlow()

    private val _actionError = MutableStateFlow<String?>(null)
    val actionError: StateFlow<String?> = _actionError.asStateFlow()

    val themePreference: StateFlow<ThemePreference> = preferencesRepository.themePreference
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            initialValue = ThemePreference.SYSTEM,
        )

    val conversationsState: StateFlow<UiState<List<Conversation>>> =
        repository.observeConversations(currentUserId)
            .map<List<Conversation>, UiState<List<Conversation>>> { UiState.Success(it) }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                val rootError = firestoreError ?: error
                Log.w(TAG, "Error observing conversations", rootError)
                emit(UiState.Error(rootError.localizedMessage ?: "Failed to load chat history."))
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
                initialValue = UiState.Loading,
            )

    val messagesState: StateFlow<UiState<List<ChatMessage>>> =
        _activeConversationId
            .flatMapLatest { convId ->
                if (convId == null) {
                    flowOf<UiState<List<ChatMessage>>>(UiState.Success(emptyList()))
                } else {
                    repository.observeMessages(currentUserId, convId)
                        .map<List<ChatMessage>, UiState<List<ChatMessage>>> { UiState.Success(it) }
                        .catch { error ->
                            val firestoreError = generateSequence(error) { it.cause }
                                .filterIsInstance<FirebaseFirestoreException>()
                                .firstOrNull()
                            if (firestoreError == null && error is CancellationException) throw error
                            val rootError = firestoreError ?: error
                            Log.w(TAG, "Error observing messages for $convId", rootError)
                            emit(
                                UiState.Error(
                                    rootError.localizedMessage ?: "Failed to load messages."
                                )
                            )
                        }
                }
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
                initialValue = UiState.Success(emptyList()),
            )

    private var activeGenerationJob: Job? = null

    init {
        viewModelScope.launch {
            preferencesRepository.defaultLanguage.collect { preferred ->
                _preferredLanguage.value = preferred
                if (_activeConversationId.value == null) {
                    _selectedLanguage.value = preferred
                }
            }
        }
    }

    fun startNewChat() {
        cancelActiveGeneration(savePartial = false)
        _activeConversationId.value = null
        _selectedLanguage.value = _preferredLanguage.value
        _streamingState.value = StreamingState.Idle
        _actionError.value = null
    }

    fun selectConversation(conversation: Conversation) {
        if (_activeConversationId.value == conversation.id) return
        cancelActiveGeneration(savePartial = false)
        _activeConversationId.value = conversation.id
        _selectedLanguage.value = conversation.resolvedLanguage()
        _streamingState.value = StreamingState.Idle
        _actionError.value = null
    }

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun setThemePreference(preference: ThemePreference) {
        viewModelScope.launch {
            preferencesRepository.setThemePreference(preference)
        }
    }

    fun setLanguage(language: AppLanguage) {
        _selectedLanguage.value = language
        _preferredLanguage.value = language
        viewModelScope.launch {
            preferencesRepository.setDefaultLanguage(language)
            val convId = _activeConversationId.value
            if (convId != null) {
                repository.updateConversationLanguage(currentUserId, convId, language)
            }
        }
    }

    fun dismissError() {
        _actionError.value = null
        if (_streamingState.value is StreamingState.Error) {
            _streamingState.value = StreamingState.Idle
        }
    }

    fun sendMessage(rawPrompt: String) {
        val prompt = rawPrompt.trim()
        if (prompt.isEmpty()) return
        if (activeGenerationJob?.isActive == true) return

        _actionError.value = null
        val language = _selectedLanguage.value
        val existingConvId = _activeConversationId.value
        val currentMessages = (messagesState.value as? UiState.Success)?.data.orEmpty()

        activeGenerationJob = viewModelScope.launch {
            try {
                val targetConvId: String
                val historyForGemini: List<ChatMessage>
                val modelSequence: Long

                if (existingConvId == null) {
                    val autoTitle = buildConversationTitle(prompt)
                    val createResult = repository.createConversationWithFirstMessage(
                        userId = currentUserId,
                        title = autoTitle,
                        language = language,
                        firstMessageText = prompt,
                    )
                    targetConvId = createResult.getOrElse { err ->
                        _streamingState.value = StreamingState.Error(
                            message = err.localizedMessage ?: "Failed to create conversation.",
                            retryPrompt = prompt,
                        )
                        return@launch
                    }
                    _activeConversationId.value = targetConvId
                    historyForGemini = emptyList()
                    modelSequence = 1L
                } else {
                    targetConvId = existingConvId
                    val nextUserSeq = (currentMessages.maxOfOrNull { it.sequence } ?: -1L) + 1L
                    val appendResult = repository.appendMessage(
                        userId = currentUserId,
                        conversationId = targetConvId,
                        role = ChatMessage.ROLE_USER,
                        text = prompt,
                        sequence = nextUserSeq,
                    )
                    if (appendResult.isFailure) {
                        val err = appendResult.exceptionOrNull()
                        _streamingState.value = StreamingState.Error(
                            message = err?.localizedMessage ?: "Failed to save your message.",
                            retryPrompt = prompt,
                        )
                        return@launch
                    }
                    historyForGemini = currentMessages
                    modelSequence = nextUserSeq + 1L
                }

                streamAndPersistModelResponse(
                    conversationId = targetConvId,
                    history = historyForGemini,
                    userPrompt = prompt,
                    language = language,
                    modelSequence = modelSequence,
                )
            } catch (e: CancellationException) {
                throw e
            }
        }
    }

    fun regenerateLastResponse() {
        if (activeGenerationJob?.isActive == true) return
        val convId = _activeConversationId.value ?: return
        val messages = (messagesState.value as? UiState.Success)?.data.orEmpty()
        val lastUserIndex = messages.indexOfLast { it.role == ChatMessage.ROLE_USER }
        if (lastUserIndex < 0) return

        val lastUserPrompt = messages[lastUserIndex].text
        val historyBeforeLastUser = messages.take(lastUserIndex)
        val nextSequence = (messages.maxOfOrNull { it.sequence } ?: 0L) + 1L
        val language = _selectedLanguage.value

        activeGenerationJob = viewModelScope.launch {
            streamAndPersistModelResponse(
                conversationId = convId,
                history = historyBeforeLastUser,
                userPrompt = lastUserPrompt,
                language = language,
                modelSequence = nextSequence,
            )
        }
    }

    fun stopGeneration() {
        cancelActiveGeneration(savePartial = true)
    }

    fun renameConversation(conversationId: String, newTitle: String) {
        val trimmed = newTitle.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            val result = repository.renameConversation(currentUserId, conversationId, trimmed)
            result.onFailure { err ->
                _actionError.value = err.localizedMessage ?: "Failed to rename conversation."
            }
        }
    }

    fun deleteConversation(conversationId: String) {
        viewModelScope.launch {
            if (_activeConversationId.value == conversationId) {
                cancelActiveGeneration(savePartial = false)
                _activeConversationId.value = null
                _streamingState.value = StreamingState.Idle
            }
            val result = repository.deleteConversation(currentUserId, conversationId)
            result.onFailure { err ->
                _actionError.value = err.localizedMessage ?: "Failed to delete conversation."
            }
        }
    }

    private suspend fun streamAndPersistModelResponse(
        conversationId: String,
        history: List<ChatMessage>,
        userPrompt: String,
        language: AppLanguage,
        modelSequence: Long,
    ) {
        _streamingState.value = StreamingState.Thinking(conversationId)
        try {
            val replyText = geminiService.streamReply(
                historyMessages = history,
                userPrompt = userPrompt,
                language = language,
                onResetAttempt = {
                    _streamingState.value = StreamingState.Thinking(conversationId)
                },
                onStreamingUpdate = { accumulated ->
                    _streamingState.value = StreamingState.Streaming(conversationId, accumulated)
                },
            )

            if (replyText.isBlank()) {
                _streamingState.value = StreamingState.Error(
                    message = "Drex AI returned an empty response. Please try again.",
                    retryPrompt = null,
                )
                return
            }

            val saveResult = repository.appendMessage(
                userId = currentUserId,
                conversationId = conversationId,
                role = ChatMessage.ROLE_MODEL,
                text = replyText,
                sequence = modelSequence,
            )
            if (saveResult.isFailure) {
                Log.e(TAG, "Failed to persist AI reply", saveResult.exceptionOrNull())
                _actionError.value = "Response received, but saving to history failed."
            }
            _streamingState.value = StreamingState.Idle
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Gemini streaming timed out", e)
            _streamingState.value = StreamingState.Error(
                message = "The request timed out. Please check your connection and try again.",
                retryPrompt = null,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Gemini generation failed", e)
            _streamingState.value = StreamingState.Error(
                message = e.localizedMessage ?: "Unable to get a response from Gemini.",
                retryPrompt = null,
            )
        }
    }

    private fun cancelActiveGeneration(savePartial: Boolean) {
        val currentStreaming = _streamingState.value
        activeGenerationJob?.cancel()
        activeGenerationJob = null
        _streamingState.value = StreamingState.Idle

        if (savePartial && currentStreaming is StreamingState.Streaming && currentStreaming.text.isNotBlank()) {
            val convId = currentStreaming.conversationId
            val partialText = currentStreaming.text
            val messages = (messagesState.value as? UiState.Success)?.data.orEmpty()
            val nextSeq = (messages.maxOfOrNull { it.sequence } ?: 0L) + 1L
            viewModelScope.launch {
                repository.appendMessage(
                    userId = currentUserId,
                    conversationId = convId,
                    role = ChatMessage.ROLE_MODEL,
                    text = partialText,
                    sequence = nextSeq,
                )
            }
        }
    }

    private fun buildConversationTitle(prompt: String): String {
        val singleLine = prompt.replace(Regex("\\s+"), " ").trim()
        return if (singleLine.length <= 48) {
            singleLine
        } else {
            singleLine.take(45).trimEnd() + "…"
        }
    }
}
