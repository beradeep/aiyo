package com.beradeep.aiyo.ui.screens.chat

import android.util.Log
import androidx.collection.mutableIntObjectMapOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.beradeep.aiyo.domain.ApiClient
import com.beradeep.aiyo.domain.model.Conversation
import com.beradeep.aiyo.domain.model.Message
import com.beradeep.aiyo.domain.model.Model
import com.beradeep.aiyo.domain.model.Role
import com.beradeep.aiyo.domain.repository.ApiKeyRepository
import com.beradeep.aiyo.domain.repository.ChatRepository
import com.beradeep.aiyo.domain.repository.ModelRepository
import com.beradeep.aiyo.domain.repository.SettingRepository
import com.mikepenz.markdown.model.parseMarkdown
import com.mikepenz.markdown.model.parseMarkdownFlow
import com.posthog.PostHog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date
import java.util.UUID

open class ChatViewModel(
    private val apiKeyRepository: ApiKeyRepository,
    private val chatRepository: ChatRepository,
    private val modelRepository: ModelRepository,
    private val settingRepository: SettingRepository,
    private val apiClient: ApiClient
) : ViewModel() {
    private val messages = mutableStateListOf<UiMessage>()
    private val conversations = mutableStateListOf<Conversation>()

    private val _uiState = MutableStateFlow(ChatUiState.Default)

    private val messagesFlow = snapshotFlow { messages.toList() }

    private var defaultModel = Model.defaultModel
    private val postHogLog = PostHog.logger

    val uiState =
        combine(
            _uiState,
            messagesFlow,
            chatRepository.getConversationsFlow()
        ) { state, messages, conversations ->
            state.copy(
                messages = messages,
                conversations = when (_uiState.value.conversationFilter) {
                    ConversationFilter.RECENT -> conversations
                    ConversationFilter.STARRED -> conversations.filter { it.isStarred }
                }
            )
        }.onStart {
            loadApiKey()
            observeFontSizes()
            observeDefaultModel()
            fetchModels()
        }.stateIn(
            viewModelScope,
            SharingStarted.Lazily,
            ChatUiState.Default
        )

    private val preloadJobs = mutableIntObjectMapOf<Job>()
    private var responseJob: Job? = null
    private var isObservingFontSizes = false
    private var isObservingDefaultModel = false

    fun onUiEvent(chatUiEvent: ChatUiEvent) {
        when (chatUiEvent) {
            is ChatUiEvent.OnInputTextEdit -> editInputText(chatUiEvent.str)
            is ChatUiEvent.OnMessageSend -> viewModelScope.launch { sendMessage() }
            is ChatUiEvent.OnSetApiKey -> setApiKey(chatUiEvent.apiKey)
            is ChatUiEvent.OnPreloadMarkdownRequest -> preloadMarkdownForIndex(chatUiEvent.index)
            is ChatUiEvent.OnCancelPreloadMarkdownJobs -> cancelExistingPreloadJobs()
            is ChatUiEvent.OnFetchModels -> viewModelScope.launch { fetchModels() }
            is ChatUiEvent.OnModelSelected -> viewModelScope.launch { selectModel(chatUiEvent.model) }
            is ChatUiEvent.OnConversationSelected -> viewModelScope.launch {
                selectConversation(chatUiEvent.conversation)
            }

            is ChatUiEvent.OnNewChat -> newChat()
            ChatUiEvent.OnWebSearchTapped -> {
                val isEnabled = !_uiState.value.isWebSearchEnabled
                _uiState.update { it.copy(isWebSearchEnabled = isEnabled) }
                PostHog.capture(
                    event = "chat_web_search_toggled",
                    properties = mapOf("is_enabled" to isEnabled)
                )
            }

            is ChatUiEvent.OnReason -> {
                _uiState.update { it.copy(reasoningEffort = chatUiEvent.reason) }
                PostHog.capture(
                    event = "chat_reasoning_effort_selected",
                    properties = mapOf("reasoning_effort" to chatUiEvent.reason.toString())
                )
            }

            is ChatUiEvent.OnDeleteConversation -> viewModelScope.launch {
                deleteConversation(chatUiEvent.conversation)
            }

            ChatUiEvent.OnDeleteAllHistory -> viewModelScope.launch { deleteAllHistory() }

            is ChatUiEvent.OnUpdateConversation -> viewModelScope.launch {
                updateConversation(chatUiEvent.conversation)
            }

            is ChatUiEvent.OnConversationFilterSelected -> _uiState.update {
                it.copy(conversationFilter = chatUiEvent.filter)
            }

            ChatUiEvent.OnStopRequest -> {
                PostHog.capture("chat_request_cancelled")
                viewModelScope.launch {
                    stopRequest(
                        Message(UUID.randomUUID(), Role.System, "_Request interrupted by user._")
                    )
                }
            }
        }
    }

    private suspend fun stopRequest(withMessage: Message? = null) {
        responseJob?.cancelAndJoin()
        responseJob = null
        _uiState.update { it.copy(isLoadingResponse = false, streamingResponse = null) }
        val message = withMessage ?: return
        messages.add(message.toUiMessage())
        saveMessage(message)
        preloadMarkdownForIndex(messages.lastIndex)
    }

    private suspend fun updateConversation(conversation: Conversation) {
        chatRepository.updateConversation(conversation)
        _uiState.update { it.copy(selectedConversation = conversation) }
    }

    private fun editInputText(string: String) {
        _uiState.update { it.copy(inputText = string) }
    }

    private fun loadApiKey() {
        _uiState.update { it.copy(apiKey = apiKeyRepository.getApiKey()) }
    }

    private fun observeFontSizes() {
        if (isObservingFontSizes) return
        isObservingFontSizes = true

        viewModelScope.launch {
            settingRepository.getRequestFontSizeFlow().collect { fontSize ->
                _uiState.update { it.copy(requestFontSize = fontSize) }
            }
        }
        viewModelScope.launch {
            settingRepository.getResponseFontSizeFlow().collect { fontSize ->
                _uiState.update { it.copy(responseFontSize = fontSize) }
            }
        }
    }

    private fun observeDefaultModel() {
        if (isObservingDefaultModel) return
        isObservingDefaultModel = true

        viewModelScope.launch {
            modelRepository.getDefaultModelFlow().collect { model ->
                defaultModel = model
                if (_uiState.value.selectedConversation == null) {
                    _uiState.update { it.copy(selectedModel = model) }
                }
            }
        }
    }

    private fun setApiKey(key: String) {
        apiKeyRepository.setApiKey(key)
        apiClient.load()
        loadApiKey()
        if (key.isNotBlank()) {
            PostHog.capture("api_key_configured")
        }
    }

    private suspend fun sendMessage() {
        val text = uiState.value.inputText
        val isLoadingResponse = uiState.value.isLoadingResponse
        if (text.isEmpty() || isLoadingResponse) return

        if (uiState.value.selectedConversation == null) {
            createNewConversation()
        }

        val message = Message(UUID.randomUUID(), Role.User, text)
        messages.add(message.toUiMessage())
        _uiState.update { it.copy(isLoadingResponse = true) }
        saveMessage(message)
        PostHog.capture(
            event = "chat_message_sent",
            properties = mapOf(
                "model_id" to uiState.value.selectedModel.id,
                "web_search_enabled" to uiState.value.isWebSearchEnabled
            )
        )

        val apiKey = uiState.value.apiKey
        if (apiKey.isNullOrBlank()) {
            val message =
                Message(UUID.randomUUID(), Role.System, "_API key is not set or invalid._")
            messages.add(message.toUiMessage())
            saveMessage(message)
            preloadMarkdownForIndex(messages.lastIndex)
            return
        }

        _uiState.update { it.copy(inputText = "", isLoadingResponse = true) }
        responseJob = viewModelScope.launch {
            val model =
                uiState.value.selectedModel.takeIf { !uiState.value.isWebSearchEnabled }
                    ?: uiState.value.selectedModel.copy(id = uiState.value.selectedModel.id + ":online")
            val result =
                chatRepository.getChatCompletionFlow(
                    apiKey = apiKey,
                    model = model,
                    messages = messages.map(UiMessage::toMessage)
                )

            result
                .onSuccess { chunkFlow ->
                    val response = StringBuilder("")
                    chunkFlow
                        .onCompletion {
                            val content = response.toString()
                            if (content.isBlank()) {
                                _uiState.update { it.copy(streamingResponse = null) }
                                return@onCompletion
                            }
                            // Also runs when the request is stopped mid-stream: keep what
                            // streamed so far instead of dropping it. The parsed message
                            // replaces the streaming bubble within a single frame, and
                            // NonCancellable ensures the partial response is persisted.
                            val message = Message(UUID.randomUUID(), Role.Assistant, content)
                            withContext(NonCancellable + Dispatchers.Default) {
                                val markdownState = parseMarkdown(content)
                                messages.add(
                                    message.toUiMessage().copy(markdownState = markdownState)
                                )
                                _uiState.update { it.copy(streamingResponse = null) }
                                saveMessage(message)
                                PostHog.capture(
                                    event = "chat_response_completed",
                                    properties = mapOf("model_id" to model.id)
                                )
                                postHogLog.info(
                                    "chat response persisted",
                                    mapOf(
                                        "model_id" to model.id,
                                        "response_length" to content.length
                                    )
                                )
                            }
                        }
                        .collect { chunk ->
                            response.append(chunk)
                            if (response.isNotBlank()) {
                                _uiState.update {
                                    it.copy(
                                        streamingResponse = response.toString(),
                                        isLoadingResponse = false
                                    )
                                }
                            }
                        }
                }.onFailure { error ->
                    postHogLog.warn(
                        "chat completion failed",
                        mapOf("model_id" to model.id)
                    )
                    val content = "_${error.message ?: "_Oops. An unknown error occurred."}_"
                    val message = Message(UUID.randomUUID(), Role.System, content)
                    messages.add(message.toUiMessage())
                    saveMessage(message)
                    preloadMarkdownForIndex(messages.lastIndex)
                }
            _uiState.update { it.copy(streamingResponse = null, isLoadingResponse = false) }
            aiUpdateConversationTitle()
        }
        responseJob?.join()
        responseJob = null
    }

    private suspend fun aiUpdateConversationTitle() {
        if (messages.size == 2) {
            val prompt =
                Message(
                    id = UUID.randomUUID(),
                    role = Role.User,
                    content = "Set a title for the conversation in 3-4 words."
                )
            val summaryTitle =
                chatRepository.getChatCompletion(
                    apiKey = uiState.value.apiKey,
                    model = uiState.value.selectedModel,
                    messages = messages.map(UiMessage::toMessage) + prompt
                )
            summaryTitle
                .onSuccess { title ->
                    uiState.value.selectedConversation?.let { conversation ->
                        title?.let {
                            chatRepository.updateConversation(
                                conversation.copy(title = title.trim('"'))
                            )
                        }
                    }
                }
        }
    }

    private suspend fun saveMessage(message: Message) {
        uiState.value.selectedConversation?.let { conversation ->
            chatRepository.insertMessage(message, conversation.id)
        }
    }

    private fun getConversationById(conversationId: String): Conversation? {
        return conversations.find { it.id.toString() == conversationId }
    }

    private fun fetchModels() {
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(isFetchingModels = true) }
            modelRepository
                .getModels(_uiState.value.apiKey)
                .onSuccess { models ->
                    _uiState.update { it.copy(models = models) }
                    // Update selected model if it's not set or not in the list
                    val currentSelected = _uiState.value.selectedModel
                    val newSelected = if (!models.contains(currentSelected)) {
                        models.firstOrNull() ?: currentSelected
                    } else {
                        currentSelected
                    }
                    modelRepository.setDefaultModel(newSelected)
                }
            _uiState.update { it.copy(isFetchingModels = false) }
        }
    }

    private suspend fun selectModel(model: Model) {
        _uiState.update { it.copy(selectedModel = model) }
        uiState.value.selectedConversation?.let {
            updateConversation(it.copy(selectedModel = model))
        }
        PostHog.capture(
            event = "chat_model_selected",
            properties = mapOf("model_id" to model.id)
        )
    }

    private fun newChat() {
        _uiState.update { it.copy(selectedConversation = null, selectedModel = defaultModel) }
        messages.clear()
    }

    private suspend fun createNewConversation(title: String? = null) {
        cancelExistingPreloadJobs()

        val title = title ?: "Untitled: ${DateFormat.getDateTimeInstance().format(Date())}"
        val conversation =
            chatRepository.createConversation(title = title, model = uiState.value.selectedModel)
        selectConversation(conversation)
        PostHog.capture(
            event = "chat_conversation_created",
            properties = mapOf("model_id" to conversation.selectedModel.id)
        )
    }

    private suspend fun selectConversation(conversation: Conversation) {
        // Cancel existing preload jobs before switching conversations
        cancelExistingPreloadJobs()

        _uiState.update {
            it.copy(
                selectedConversation = conversation,
                selectedModel = conversation.selectedModel
            )
        }
        messages.clear()
        messages.addAll(chatRepository.getMessages(conversation.id).map { it.toUiMessage() })

        for (i in messages.indices) {
            preloadMarkdownForIndex(i)
        }
    }

    private suspend fun deleteConversation(conversation: Conversation) {
        if (_uiState.value.selectedConversation?.id == conversation.id) {
            stopRequest()
            cancelExistingPreloadJobs()
            messages.clear()
            _uiState.update { it.copy(selectedConversation = null, selectedModel = defaultModel) }
        }
        chatRepository.deleteConversation(conversation.id)
        PostHog.capture("chat_conversation_deleted")
    }

    private suspend fun deleteAllHistory() {
        val except = _uiState.value.selectedConversation?.let { listOf(it.id) } ?: emptyList()
        chatRepository.deleteAllConversations(except)
        PostHog.capture("chat_history_cleared")
    }

    private fun parseMarkdownForIndex(index: Int): Job? {
        val message = messages.getOrNull(index) ?: return null
        if (message.content.isNullOrBlank() || message.isUser) return null

        return viewModelScope.launch(Dispatchers.Default) {
            try {
                parseMarkdownFlow(message.content).distinctUntilChanged().collectLatest { state ->
                    // Check if the message still exists at this index and hasn't changed
                    val currentMessage = messages.getOrNull(index)
                    if (currentMessage?.id == message.id && currentMessage.markdownState != state) {
                        messages[index] = currentMessage.copy(markdownState = state)
                    }
                }
            } catch (e: Exception) {
                Log.w("ChatViewModel", "Error parsing markdown for index $index", e)
            }
        }
    }

    private fun preloadMarkdownForIndex(index: Int) {
        // Only create new preload job if one doesn't exist for this index
        if (preloadJobs[index] == null) {
            val preloadJob = parseMarkdownForIndex(index)
            preloadJob?.let { preloadJobs[index] = it }
        }
    }

    private fun cancelExistingPreloadJobs() {
        preloadJobs.forEach { _, job -> job.cancel() }
        preloadJobs.clear()
    }
}
