package com.example.ui.chat

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.ChatAiRepository
import com.example.data.ChatHistoryRepository
import com.example.model.AssistantStyle
import com.example.model.ChatConversation
import com.example.model.ChatMessage
import com.example.model.MessageRole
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
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

sealed interface HistoryState {
    data object Loading : HistoryState
    data class Ready(val conversations: List<ChatConversation>) : HistoryState
    data class Error(val message: String) : HistoryState
}

sealed interface MessagesState {
    data object Idle : MessagesState
    data object Loading : MessagesState
    data class Ready(val messages: List<ChatMessage>) : MessagesState
    data class Error(val message: String) : MessagesState
}

data class ChatScreenUiState(
    val historyState: HistoryState = HistoryState.Loading,
    val messagesState: MessagesState = MessagesState.Idle,
    val activeConversationId: String? = null,
    val activeConversationTitle: String? = null,
    val selectedStyle: AssistantStyle = AssistantStyle.BALANCED,
    val inputText: String = "",
    val isGenerating: Boolean = false,
    val streamingText: String = "",
    val pendingUserPrompt: String? = null,
    val errorMessage: String? = null,
    val retryPrompt: String? = null,
    val snackbarMessage: String? = null
)

@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModel(
    private val historyRepository: ChatHistoryRepository,
    private val aiRepository: ChatAiRepository,
    private val currentUserId: String
) : ViewModel() {

    private val _activeConversationId = MutableStateFlow<String?>(null)
    private val _selectedStyle = MutableStateFlow(AssistantStyle.BALANCED)
    private val _inputText = MutableStateFlow("")
    private val _generationState = MutableStateFlow(GenerationState())
    private val _snackbarMessage = MutableStateFlow<String?>(null)

    private var hasAutoRestoredLatest = false
    private var generationJob: Job? = null

    private data class GenerationState(
        val isGenerating: Boolean = false,
        val streamingText: String = "",
        val pendingUserPrompt: String? = null,
        val errorMessage: String? = null,
        val retryPrompt: String? = null
    )

    private val historyFlow: StateFlow<HistoryState> = historyRepository
        .observeConversations(currentUserId)
        .map<List<ChatConversation>, HistoryState> { conversations ->
            if (!hasAutoRestoredLatest && _activeConversationId.value == null && conversations.isNotEmpty()) {
                hasAutoRestoredLatest = true
                val latest = conversations.first()
                _activeConversationId.value = latest.id
                _selectedStyle.value = AssistantStyle.fromId(latest.styleId)
            } else if (!hasAutoRestoredLatest) {
                hasAutoRestoredLatest = true
            }
            HistoryState.Ready(conversations)
        }
        .catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            val rootError = firestoreError ?: error
            Log.w(TAG, "Error observing conversations", rootError)
            emit(HistoryState.Error(rootError.localizedMessage ?: "Failed to load saved chats."))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = HistoryState.Loading
        )

    private val messagesFlow: StateFlow<MessagesState> = _activeConversationId
        .flatMapLatest { conversationId ->
            if (conversationId.isNullOrBlank()) {
                flowOf(MessagesState.Idle)
            } else {
                historyRepository.observeMessages(currentUserId, conversationId)
                    .map<List<ChatMessage>, MessagesState> { MessagesState.Ready(it) }
                    .catch { error ->
                        val firestoreError = generateSequence(error) { it.cause }
                            .filterIsInstance<FirebaseFirestoreException>()
                            .firstOrNull()
                        if (firestoreError == null && error is CancellationException) throw error
                        val rootError = firestoreError ?: error
                        Log.w(TAG, "Error observing messages for $conversationId", rootError)
                        emit(
                            MessagesState.Error(
                                rootError.localizedMessage ?: "Failed to load messages."
                            )
                        )
                    }
            }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = MessagesState.Idle
        )

    val uiState: StateFlow<ChatScreenUiState> = combine(
        historyFlow,
        messagesFlow,
        _activeConversationId,
        _selectedStyle,
        combine(_inputText, _generationState, _snackbarMessage) { input, gen, snack ->
            Triple(input, gen, snack)
        }
    ) { history, messages, activeId, style, extras ->
        val (input, gen, snack) = extras
        val activeTitle = (history as? HistoryState.Ready)
            ?.conversations
            ?.firstOrNull { it.id == activeId }
            ?.title
        ChatScreenUiState(
            historyState = history,
            messagesState = messages,
            activeConversationId = activeId,
            activeConversationTitle = activeTitle,
            selectedStyle = style,
            inputText = input,
            isGenerating = gen.isGenerating,
            streamingText = gen.streamingText,
            pendingUserPrompt = gen.pendingUserPrompt,
            errorMessage = gen.errorMessage,
            retryPrompt = gen.retryPrompt,
            snackbarMessage = snack
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
        initialValue = ChatScreenUiState()
    )

    fun onInputChanged(value: String) {
        _inputText.value = value
    }

    fun clearSnackbar() {
        _snackbarMessage.value = null
    }

    fun showSnackbar(message: String) {
        _snackbarMessage.value = message
    }

    fun dismissError() {
        _generationState.update { it.copy(errorMessage = null, retryPrompt = null) }
    }

    fun startNewChat() {
        cancelGenerationInternal()
        hasAutoRestoredLatest = true
        _activeConversationId.value = null
        _generationState.value = GenerationState()
    }

    fun selectConversation(conversation: ChatConversation) {
        if (conversation.id == _activeConversationId.value) return
        cancelGenerationInternal()
        hasAutoRestoredLatest = true
        _activeConversationId.value = conversation.id
        _selectedStyle.value = AssistantStyle.fromId(conversation.styleId)
        _generationState.value = GenerationState()
    }

    fun selectStyle(style: AssistantStyle) {
        _selectedStyle.value = style
        val activeId = _activeConversationId.value ?: return
        viewModelScope.launch {
            historyRepository.updateConversationStyle(currentUserId, activeId, style)
                .onFailure { err ->
                    _snackbarMessage.value = err.localizedMessage ?: "Could not save style preference."
                }
        }
    }

    fun sendStarterPrompt(prompt: String, suggestedStyle: AssistantStyle) {
        _selectedStyle.value = suggestedStyle
        submitPrompt(rawPrompt = prompt, styleOverride = suggestedStyle)
    }

    fun sendCurrentInput() {
        val text = _inputText.value.trim()
        if (text.isEmpty()) return
        _inputText.value = ""
        submitPrompt(rawPrompt = text, styleOverride = null)
    }

    fun retryLastPrompt() {
        val prompt = _generationState.value.retryPrompt ?: return
        submitPrompt(rawPrompt = prompt, styleOverride = null, skipUserMessagePersistence = true)
    }

    fun stopGenerating() {
        val activeId = _activeConversationId.value
        val partialText = _generationState.value.streamingText.trim()
        val style = _selectedStyle.value
        cancelGenerationInternal()

        if (activeId != null && partialText.isNotEmpty()) {
            viewModelScope.launch {
                historyRepository.appendMessage(
                    userId = currentUserId,
                    conversationId = activeId,
                    role = MessageRole.ASSISTANT,
                    text = partialText,
                    style = style
                )
            }
        }
    }

    fun deleteConversation(conversationId: String) {
        if (conversationId == _activeConversationId.value) {
            cancelGenerationInternal()
            _activeConversationId.value = null
            _generationState.value = GenerationState()
        }
        viewModelScope.launch {
            historyRepository.deleteConversation(currentUserId, conversationId)
                .onSuccess {
                    _snackbarMessage.value = "Conversation deleted"
                }
                .onFailure { err ->
                    _snackbarMessage.value = err.localizedMessage ?: "Failed to delete conversation."
                }
        }
    }

    private fun cancelGenerationInternal() {
        generationJob?.cancel()
        generationJob = null
        _generationState.update {
            it.copy(
                isGenerating = false,
                streamingText = "",
                pendingUserPrompt = null
            )
        }
    }

    private fun submitPrompt(
        rawPrompt: String,
        styleOverride: AssistantStyle?,
        skipUserMessagePersistence: Boolean = false
    ) {
        val prompt = rawPrompt.trim()
        if (prompt.isEmpty() || _generationState.value.isGenerating) return

        val style = styleOverride ?: _selectedStyle.value
        val priorMessages = (messagesFlow.value as? MessagesState.Ready)?.messages.orEmpty()
        val existingConversationId = _activeConversationId.value

        generationJob = viewModelScope.launch {
            _generationState.value = GenerationState(
                isGenerating = true,
                streamingText = "",
                pendingUserPrompt = if (skipUserMessagePersistence) null else prompt,
                errorMessage = null,
                retryPrompt = null
            )

            // 1. Ensure conversation exists and persist the user's message to Firestore
            val targetConversationId: String = if (skipUserMessagePersistence && existingConversationId != null) {
                existingConversationId
            } else if (existingConversationId == null) {
                val createResult = historyRepository.createConversationWithFirstMessage(
                    userId = currentUserId,
                    userText = prompt,
                    style = style
                )
                val createdId = createResult.getOrElse { err ->
                    _generationState.value = GenerationState(
                        isGenerating = false,
                        errorMessage = err.localizedMessage ?: "Could not save your message to Firestore.",
                        retryPrompt = prompt
                    )
                    return@launch
                }
                hasAutoRestoredLatest = true
                _activeConversationId.value = createdId
                createdId
            } else {
                val appendResult = historyRepository.appendMessage(
                    userId = currentUserId,
                    conversationId = existingConversationId,
                    role = MessageRole.USER,
                    text = prompt,
                    style = style
                )
                if (appendResult.isFailure) {
                    val err = appendResult.exceptionOrNull()
                    _generationState.value = GenerationState(
                        isGenerating = false,
                        errorMessage = err?.localizedMessage ?: "Could not save your message to Firestore.",
                        retryPrompt = prompt
                    )
                    return@launch
                }
                existingConversationId
            }

            // Clear optimistic pending prompt once written (snapshot listener now displays it)
            _generationState.update { it.copy(pendingUserPrompt = null) }

            // 2. Stream AI response from Gemini 3.8 Flash with realistic 60s timeout
            val accumulated = StringBuilder()
            try {
                // Exclude duplicate trailing user prompt if retrying an already-saved turn
                val contextHistory = if (skipUserMessagePersistence && priorMessages.lastOrNull()?.role == MessageRole.USER) {
                    priorMessages.dropLast(1)
                } else {
                    priorMessages
                }

                withTimeout(AI_TIMEOUT_MILLIS) {
                    aiRepository.streamReply(
                        priorMessages = contextHistory,
                        userPrompt = prompt,
                        style = style
                    ).collect { chunk ->
                        accumulated.append(chunk)
                        _generationState.update {
                            it.copy(streamingText = accumulated.toString())
                        }
                    }
                }

                val finalReply = accumulated.toString().trim()
                if (finalReply.isEmpty()) {
                    _generationState.value = GenerationState(
                        isGenerating = false,
                        errorMessage = "Lumen returned an empty response. Please try again.",
                        retryPrompt = prompt
                    )
                    return@launch
                }

                // 3. Persist completed assistant reply to Firestore
                val saveReplyResult = historyRepository.appendMessage(
                    userId = currentUserId,
                    conversationId = targetConversationId,
                    role = MessageRole.ASSISTANT,
                    text = finalReply,
                    style = style
                )

                if (saveReplyResult.isFailure) {
                    val err = saveReplyResult.exceptionOrNull()
                    _generationState.value = GenerationState(
                        isGenerating = false,
                        streamingText = finalReply,
                        errorMessage = err?.localizedMessage ?: "Reply generated, but failed to save to history.",
                        retryPrompt = null
                    )
                } else {
                    _generationState.value = GenerationState(isGenerating = false)
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "AI streaming timed out after 60s", e)
                _generationState.value = GenerationState(
                    isGenerating = false,
                    errorMessage = "Response timed out after 60 seconds. Please try again.",
                    retryPrompt = prompt
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Firebase AI generation failed", e)
                _generationState.value = GenerationState(
                    isGenerating = false,
                    errorMessage = e.localizedMessage ?: "Something went wrong while generating a reply.",
                    retryPrompt = prompt
                )
            }
        }
    }

    private companion object {
        const val TAG = "ChatViewModel"
        const val STOP_TIMEOUT_MILLIS = 5000L
        const val AI_TIMEOUT_MILLIS = 60_000L
    }
}
