package com.example.ui.chat

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PermanentDrawerSheet
import androidx.compose.material3.PermanentNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.auth.signOutUser
import com.example.data.AppLanguage
import com.example.data.ChatMessage
import com.example.data.Conversation
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    viewModel: ChatViewModel,
    userEmail: String?,
    onSignedOut: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val conversationsState by viewModel.conversationsState.collectAsStateWithLifecycle()
    val activeConversationId by viewModel.activeConversationId.collectAsStateWithLifecycle()
    val messagesState by viewModel.messagesState.collectAsStateWithLifecycle()
    val streamingState by viewModel.streamingState.collectAsStateWithLifecycle()
    val selectedLanguage by viewModel.selectedLanguage.collectAsStateWithLifecycle()
    val themePreference by viewModel.themePreference.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val actionError by viewModel.actionError.collectAsStateWithLifecycle()

    var inputText by rememberSaveable { mutableStateOf("") }
    var renameTarget by remember { mutableStateOf<Conversation?>(null) }
    var renameInput by remember { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<Conversation?>(null) }

    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val clipboardManager = LocalClipboardManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val context = LocalContext.current
    val credentialManager = remember(context) { CredentialManager.create(context) }

    val copiedMessageEn = stringResource(R.string.copied)
    val copiedMessageHi = stringResource(R.string.copied_hi)

    val copyToClipboard: (String) -> Unit = { text ->
        clipboardManager.setText(AnnotatedString(text))
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(
                if (selectedLanguage == AppLanguage.HINDI) copiedMessageHi else copiedMessageEn
            )
        }
    }

    val activeConversationTitle = remember(conversationsState, activeConversationId) {
        val list = (conversationsState as? UiState.Success)?.data.orEmpty()
        list.firstOrNull { it.id == activeConversationId }?.title
    }

    BackHandler(enabled = drawerState.isOpen) {
        scope.launch { drawerState.close() }
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val isExpanded = maxWidth >= 840.dp

        val sidebarContent: @Composable () -> Unit = {
            ChatHistorySidebar(
                conversationsState = conversationsState,
                activeConversationId = activeConversationId,
                searchQuery = searchQuery,
                language = selectedLanguage,
                themePreference = themePreference,
                userEmail = userEmail,
                onSearchChange = viewModel::updateSearchQuery,
                onNewChat = {
                    viewModel.startNewChat()
                    if (!isExpanded) scope.launch { drawerState.close() }
                },
                onSelectConversation = { conv ->
                    viewModel.selectConversation(conv)
                    if (!isExpanded) scope.launch { drawerState.close() }
                },
                onRequestRename = { conv ->
                    renameTarget = conv
                    renameInput = conv.title
                },
                onRequestDelete = { conv ->
                    deleteTarget = conv
                },
                onSelectTheme = viewModel::setThemePreference,
                onSignOut = {
                    signOutUser(
                        credentialManager = credentialManager,
                        scope = scope,
                        onSignOutComplete = onSignedOut,
                    )
                },
            )
        }

        val chatPane: @Composable () -> Unit = {
            ChatMainPane(
                isExpanded = isExpanded,
                activeConversationId = activeConversationId,
                activeConversationTitle = activeConversationTitle,
                messagesState = messagesState,
                streamingState = streamingState,
                selectedLanguage = selectedLanguage,
                actionError = actionError,
                inputText = inputText,
                snackbarHostState = snackbarHostState,
                onInputChange = { inputText = it },
                onOpenDrawer = {
                    keyboardController?.hide()
                    scope.launch { drawerState.open() }
                },
                onNewChat = {
                    keyboardController?.hide()
                    viewModel.startNewChat()
                },
                onSelectLanguage = viewModel::setLanguage,
                onSend = {
                    val prompt = inputText
                    inputText = ""
                    keyboardController?.hide()
                    viewModel.sendMessage(prompt)
                },
                onStarterPrompt = { prompt ->
                    inputText = ""
                    keyboardController?.hide()
                    viewModel.sendMessage(prompt)
                },
                onStop = viewModel::stopGeneration,
                onCopyText = copyToClipboard,
                onRegenerate = viewModel::regenerateLastResponse,
                onDismissError = viewModel::dismissError,
                onRetryError = { retryPrompt ->
                    viewModel.dismissError()
                    if (retryPrompt != null) {
                        viewModel.sendMessage(retryPrompt)
                    } else {
                        viewModel.regenerateLastResponse()
                    }
                },
            )
        }

        if (isExpanded) {
            PermanentNavigationDrawer(
                drawerContent = {
                    PermanentDrawerSheet(
                        drawerContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        windowInsets = WindowInsets(0, 0, 0, 0),
                    ) {
                        sidebarContent()
                    }
                },
                content = chatPane,
            )
        } else {
            ModalNavigationDrawer(
                drawerState = drawerState,
                drawerContent = {
                    ModalDrawerSheet(
                        drawerContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        windowInsets = WindowInsets(0, 0, 0, 0),
                    ) {
                        sidebarContent()
                    }
                },
                content = chatPane,
            )
        }
    }

    renameTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text(stringResource(R.string.rename_chat)) },
            text = {
                OutlinedTextField(
                    value = renameInput,
                    onValueChange = { renameInput = it.take(120) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("rename_chat_input"),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.renameConversation(target.id, renameInput)
                        renameTarget = null
                    },
                    enabled = renameInput.isNotBlank(),
                ) {
                    Text(stringResource(R.string.save))
                }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }

    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text(stringResource(R.string.delete_chat)) },
            text = { Text(stringResource(R.string.delete_chat_confirm)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteConversation(target.id)
                        deleteTarget = null
                    },
                ) {
                    Text(
                        text = stringResource(R.string.delete),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChatMainPane(
    isExpanded: Boolean,
    activeConversationId: String?,
    activeConversationTitle: String?,
    messagesState: UiState<List<ChatMessage>>,
    streamingState: StreamingState,
    selectedLanguage: AppLanguage,
    actionError: String?,
    inputText: String,
    snackbarHostState: SnackbarHostState,
    onInputChange: (String) -> Unit,
    onOpenDrawer: () -> Unit,
    onNewChat: () -> Unit,
    onSelectLanguage: (AppLanguage) -> Unit,
    onSend: () -> Unit,
    onStarterPrompt: (String) -> Unit,
    onStop: () -> Unit,
    onCopyText: (String) -> Unit,
    onRegenerate: () -> Unit,
    onDismissError: () -> Unit,
    onRetryError: (String?) -> Unit,
) {
    val listState = rememberLazyListState()
    val isGenerating = streamingState is StreamingState.Thinking || streamingState is StreamingState.Streaming

    val messages = (messagesState as? UiState.Success)?.data.orEmpty()
    val streamingText = (streamingState as? StreamingState.Streaming)
        ?.takeIf { it.conversationId == activeConversationId }
        ?.text
    val isThinkingForCurrent = (streamingState as? StreamingState.Thinking)
        ?.conversationId == activeConversationId

    LaunchedEffect(messages.size, streamingText?.length, isThinkingForCurrent) {
        val totalItems = messages.size + (if (streamingText != null || isThinkingForCurrent) 1 else 0)
        if (totalItems > 0) {
            listState.animateScrollToItem(totalItems - 1)
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            Column {
                CenterAlignedTopAppBar(
                    colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background,
                        titleContentColor = MaterialTheme.colorScheme.onBackground,
                    ),
                    navigationIcon = {
                        if (!isExpanded) {
                            IconButton(
                                onClick = onOpenDrawer,
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("open_history_drawer_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Menu,
                                    contentDescription = stringResource(R.string.open_menu),
                                )
                            }
                        }
                    },
                    title = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            DrexEmblem(size = 24.dp, cornerRadius = 7.dp)
                            Text(
                                text = activeConversationTitle?.takeIf { it.isNotBlank() }
                                    ?: stringResource(R.string.app_name),
                                style = MaterialTheme.typography.titleLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    },
                    actions = {
                        LanguageSelectorPill(
                            selectedLanguage = selectedLanguage,
                            onSelectLanguage = onSelectLanguage,
                        )
                        IconButton(
                            onClick = onNewChat,
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("new_chat_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Add,
                                contentDescription = stringResource(R.string.new_chat),
                            )
                        }
                    },
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        },
        bottomBar = {
            ChatComposerBar(
                inputText = inputText,
                onInputChange = onInputChange,
                language = selectedLanguage,
                isGenerating = isGenerating,
                onSend = onSend,
                onStop = onStop,
            )
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 760.dp),
            ) {
                val bannerError = actionError ?: (streamingState as? StreamingState.Error)?.message
                val retryPrompt = (streamingState as? StreamingState.Error)?.retryPrompt
                if (bannerError != null) {
                    ErrorBanner(
                        message = bannerError,
                        onRetry = { onRetryError(retryPrompt) },
                        onDismiss = onDismissError,
                    )
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                ) {
                    when (messagesState) {
                        is UiState.Loading -> {
                            Box(
                                modifier = Modifier.fillMaxSize(),
                                contentAlignment = Alignment.Center,
                            ) {
                                CircularProgressIndicator(
                                    color = MaterialTheme.colorScheme.secondary,
                                    strokeWidth = 2.5.dp,
                                )
                            }
                        }

                        is UiState.Error -> {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(24.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = messagesState.message,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                        }

                        is UiState.Success -> {
                            if (messages.isEmpty() && streamingText == null && !isThinkingForCurrent) {
                                Box(
                                    modifier = Modifier.fillMaxSize(),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    EmptyChatWelcome(
                                        language = selectedLanguage,
                                        onStarterPromptSelected = onStarterPrompt,
                                    )
                                }
                            } else {
                                val lastModelIndex = messages.indexOfLast { it.role == ChatMessage.ROLE_MODEL }
                                LazyColumn(
                                    state = listState,
                                    contentPadding = PaddingValues(top = 12.dp, bottom = 20.dp),
                                    modifier = Modifier.fillMaxSize(),
                                ) {
                                    itemsIndexed(
                                        items = messages,
                                        key = { index, msg -> msg.id.ifBlank { "msg_${msg.sequence}_$index" } },
                                    ) { index, msg ->
                                        ChatMessageItem(
                                            message = msg,
                                            language = selectedLanguage,
                                            isLatestModelMessage = index == lastModelIndex,
                                            isGenerating = isGenerating,
                                            onCopyText = onCopyText,
                                            onRegenerate = onRegenerate,
                                        )
                                    }

                                    if (isThinkingForCurrent) {
                                        item(key = "thinking_indicator") {
                                            ThinkingIndicatorItem(language = selectedLanguage)
                                        }
                                    } else if (streamingText != null) {
                                        item(key = "streaming_response") {
                                            StreamingResponseItem(
                                                text = streamingText,
                                                onCopyCode = onCopyText,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LanguageSelectorPill(
    selectedLanguage: AppLanguage,
    onSelectLanguage: (AppLanguage) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }

    Box {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier
                .clip(RoundedCornerShape(20.dp))
                .clickable { expanded = true }
                .testTag("language_selector_button"),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Translate,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.size(15.dp),
                )
                Text(
                    text = selectedLanguage.shortLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            AppLanguage.entries.forEach { lang ->
                DropdownMenuItem(
                    text = {
                        Text(
                            text = lang.displayLabel,
                            color = if (lang == selectedLanguage) {
                                MaterialTheme.colorScheme.secondary
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                        )
                    },
                    onClick = {
                        expanded = false
                        onSelectLanguage(lang)
                    },
                )
            }
        }
    }
}

@Composable
private fun ErrorBanner(
    message: String,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.errorContainer,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onRetry) {
                Text(
                    text = stringResource(R.string.retry),
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
            }
            TextButton(onClick = onDismiss) {
                Text(
                    text = stringResource(R.string.dismiss),
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
            }
        }
    }
}
