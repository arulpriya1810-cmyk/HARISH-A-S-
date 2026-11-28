package com.example.ui.chat

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.PermanentDrawerSheet
import androidx.compose.material3.PermanentNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.R
import com.example.data.ChatAiRepository
import com.example.data.ChatHistoryRepository
import com.example.model.AssistantStyle
import com.example.model.ChatConversation
import com.example.model.MessageRole
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.launch

@Composable
fun ChatRoute(
    currentUserId: String,
    userDisplayName: String?,
    userEmail: String?,
    onSignOut: () -> Unit
) {
    // Keyed by currentUserId so signing out or switching accounts recreates ViewModel and listeners cleanly.
    val viewModel: ChatViewModel = viewModel(
        key = currentUserId,
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) {
                    "APPLICATION_KEY missing from CreationExtras"
                }
                val databaseId = app.getString(R.string.firestore_database_id)
                val db = FirebaseFirestore.getInstance(databaseId)
                ChatViewModel(
                    historyRepository = ChatHistoryRepository(db),
                    aiRepository = ChatAiRepository(),
                    currentUserId = currentUserId
                )
            }
        }
    )

    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val copiedToast = stringResource(id = R.string.copied_to_clipboard)
    val shareTitle = stringResource(id = R.string.share_chooser_title)

    ChatScreen(
        uiState = uiState,
        userDisplayName = userDisplayName,
        userEmail = userEmail,
        onInputChanged = viewModel::onInputChanged,
        onSend = viewModel::sendCurrentInput,
        onStop = viewModel::stopGenerating,
        onRetry = viewModel::retryLastPrompt,
        onDismissError = viewModel::dismissError,
        onSelectStyle = viewModel::selectStyle,
        onStarterClicked = { starter ->
            viewModel.sendStarterPrompt(starter.prompt, starter.suggestedStyle)
        },
        onNewChat = viewModel::startNewChat,
        onSelectConversation = viewModel::selectConversation,
        onDeleteConversation = viewModel::deleteConversation,
        onCopyText = { text ->
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            clipboard?.setPrimaryClip(ClipData.newPlainText("Lumen AI", text))
            viewModel.showSnackbar(copiedToast)
        },
        onShareText = { text ->
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, text)
            }
            context.startActivity(Intent.createChooser(shareIntent, shareTitle))
        },
        onSnackbarShown = viewModel::clearSnackbar,
        onSignOut = onSignOut
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChatScreen(
    uiState: ChatScreenUiState,
    userDisplayName: String?,
    userEmail: String?,
    onInputChanged: (String) -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
    onRetry: () -> Unit,
    onDismissError: () -> Unit,
    onSelectStyle: (AssistantStyle) -> Unit,
    onStarterClicked: (com.example.model.StarterPrompt) -> Unit,
    onNewChat: () -> Unit,
    onSelectConversation: (ChatConversation) -> Unit,
    onDeleteConversation: (String) -> Unit,
    onCopyText: (String) -> Unit,
    onShareText: (String) -> Unit,
    onSnackbarShown: () -> Unit,
    onSignOut: () -> Unit
) {
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var conversationPendingDelete by remember { mutableStateOf<ChatConversation?>(null) }

    LaunchedEffect(uiState.snackbarMessage) {
        val message = uiState.snackbarMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message)
        onSnackbarShown()
    }

    if (conversationPendingDelete != null) {
        val target = conversationPendingDelete!!
        AlertDialog(
            onDismissRequest = { conversationPendingDelete = null },
            title = { Text(text = stringResource(id = R.string.delete_chat_title)) },
            text = { Text(text = stringResource(id = R.string.delete_chat_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        conversationPendingDelete = null
                        onDeleteConversation(target.id)
                    },
                    modifier = Modifier.testTag("confirm_delete_button")
                ) {
                    Text(
                        text = stringResource(id = R.string.delete_confirm),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { conversationPendingDelete = null }) {
                    Text(text = stringResource(id = R.string.cancel))
                }
            }
        )
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isExpandedScreen = maxWidth >= 840.dp

        if (isExpandedScreen) {
            PermanentNavigationDrawer(
                drawerContent = {
                    PermanentDrawerSheet(
                        drawerContainerColor = MaterialTheme.colorScheme.surfaceContainerLow
                    ) {
                        HistoryDrawerContent(
                            historyState = uiState.historyState,
                            activeConversationId = uiState.activeConversationId,
                            userDisplayName = userDisplayName,
                            userEmail = userEmail,
                            onNewChat = onNewChat,
                            onSelectConversation = onSelectConversation,
                            onRequestDelete = { conversationPendingDelete = it },
                            onSignOut = onSignOut
                        )
                    }
                }
            ) {
                ChatMainScaffold(
                    uiState = uiState,
                    showMenuButton = false,
                    onOpenDrawer = {},
                    snackbarHostState = snackbarHostState,
                    onInputChanged = onInputChanged,
                    onSend = onSend,
                    onStop = onStop,
                    onRetry = onRetry,
                    onDismissError = onDismissError,
                    onSelectStyle = onSelectStyle,
                    onStarterClicked = onStarterClicked,
                    onNewChat = onNewChat,
                    onCopyText = onCopyText,
                    onShareText = onShareText
                )
            }
        } else {
            val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)

            BackHandler(enabled = drawerState.isOpen) {
                scope.launch { drawerState.close() }
            }

            ModalNavigationDrawer(
                drawerState = drawerState,
                drawerContent = {
                    ModalDrawerSheet(
                        drawerContainerColor = MaterialTheme.colorScheme.surfaceContainerLow
                    ) {
                        HistoryDrawerContent(
                            historyState = uiState.historyState,
                            activeConversationId = uiState.activeConversationId,
                            userDisplayName = userDisplayName,
                            userEmail = userEmail,
                            onNewChat = {
                                onNewChat()
                                scope.launch { drawerState.close() }
                            },
                            onSelectConversation = { conv ->
                                onSelectConversation(conv)
                                scope.launch { drawerState.close() }
                            },
                            onRequestDelete = { conversationPendingDelete = it },
                            onSignOut = {
                                scope.launch { drawerState.close() }
                                onSignOut()
                            }
                        )
                    }
                }
            ) {
                ChatMainScaffold(
                    uiState = uiState,
                    showMenuButton = true,
                    onOpenDrawer = { scope.launch { drawerState.open() } },
                    snackbarHostState = snackbarHostState,
                    onInputChanged = onInputChanged,
                    onSend = onSend,
                    onStop = onStop,
                    onRetry = onRetry,
                    onDismissError = onDismissError,
                    onSelectStyle = onSelectStyle,
                    onStarterClicked = onStarterClicked,
                    onNewChat = onNewChat,
                    onCopyText = onCopyText,
                    onShareText = onShareText
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChatMainScaffold(
    uiState: ChatScreenUiState,
    showMenuButton: Boolean,
    onOpenDrawer: () -> Unit,
    snackbarHostState: SnackbarHostState,
    onInputChanged: (String) -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
    onRetry: () -> Unit,
    onDismissError: () -> Unit,
    onSelectStyle: (AssistantStyle) -> Unit,
    onStarterClicked: (com.example.model.StarterPrompt) -> Unit,
    onNewChat: () -> Unit,
    onCopyText: (String) -> Unit,
    onShareText: (String) -> Unit
) {
    val listState = rememberLazyListState()
    val messages = (uiState.messagesState as? MessagesState.Ready)?.messages.orEmpty()
    val totalItemCount = messages.size +
        (if (uiState.pendingUserPrompt != null) 1 else 0) +
        (if (uiState.isGenerating || uiState.streamingText.isNotBlank()) 1 else 0)

    LaunchedEffect(totalItemCount, uiState.streamingText.length) {
        if (totalItemCount > 0) {
            listState.animateScrollToItem(totalItemCount - 1)
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            Column {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background,
                        titleContentColor = MaterialTheme.colorScheme.onBackground
                    ),
                    navigationIcon = {
                        if (showMenuButton) {
                            IconButton(
                                onClick = onOpenDrawer,
                                modifier = Modifier.testTag("open_history_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Menu,
                                    contentDescription = stringResource(id = R.string.open_history_cd)
                                )
                            }
                        }
                    },
                    title = {
                        Column {
                            Text(
                                text = uiState.activeConversationTitle?.takeIf { it.isNotBlank() }
                                    ?: stringResource(id = R.string.app_name),
                                style = MaterialTheme.typography.titleLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    },
                    actions = {
                        IconButton(
                            onClick = onNewChat,
                            modifier = Modifier.testTag("new_chat_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.EditNote,
                                contentDescription = stringResource(id = R.string.new_chat_cd),
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                )
                StyleSelectorBar(
                    selectedStyle = uiState.selectedStyle,
                    onSelectStyle = onSelectStyle
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        },
        bottomBar = {
            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                ChatComposer(
                    value = uiState.inputText,
                    onValueChange = onInputChanged,
                    generating = uiState.isGenerating,
                    onSend = onSend,
                    onStop = onStop,
                    modifier = Modifier.widthIn(max = 760.dp)
                )
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 760.dp)
            ) {
                if (uiState.errorMessage != null) {
                    ErrorBannerCard(
                        message = uiState.errorMessage,
                        canRetry = uiState.retryPrompt != null,
                        onRetry = onRetry,
                        onDismiss = onDismissError,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                    )
                }

                when {
                    uiState.messagesState is MessagesState.Error -> {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .padding(20.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            ErrorBannerCard(
                                message = uiState.messagesState.message,
                                canRetry = false,
                                onRetry = {},
                                onDismiss = onNewChat
                            )
                        }
                    }

                    uiState.messagesState is MessagesState.Loading -> {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(32.dp),
                                strokeWidth = 2.5.dp
                            )
                        }
                    }

                    messages.isEmpty() && uiState.pendingUserPrompt == null && !uiState.isGenerating -> {
                        EmptyChatView(
                            selectedStyle = uiState.selectedStyle,
                            onStarterClicked = onStarterClicked,
                            modifier = Modifier.weight(1f)
                        )
                    }

                    else -> {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 20.dp),
                            verticalArrangement = Arrangement.spacedBy(22.dp)
                        ) {
                            items(
                                items = messages,
                                key = { it.id }
                            ) { message ->
                                if (message.role == MessageRole.USER) {
                                    UserMessageBubble(text = message.text)
                                } else {
                                    AssistantMessageBlock(
                                        text = message.text,
                                        styleLabel = AssistantStyle.fromId(message.styleId).label,
                                        streaming = false,
                                        onCopy = onCopyText,
                                        onShare = onShareText
                                    )
                                }
                            }

                            if (uiState.pendingUserPrompt != null) {
                                item(key = "pending_user_prompt") {
                                    UserMessageBubble(text = uiState.pendingUserPrompt)
                                }
                            }

                            if (uiState.isGenerating || uiState.streamingText.isNotBlank()) {
                                item(key = "streaming_assistant_reply") {
                                    AssistantMessageBlock(
                                        text = uiState.streamingText,
                                        styleLabel = uiState.selectedStyle.label,
                                        streaming = uiState.isGenerating,
                                        onCopy = onCopyText,
                                        onShare = onShareText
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
