package dev.kaiforward.app

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PushRegistration.enqueue(this)
        enableEdgeToEdge()
        setContent {
            val colors = if (isSystemInDarkTheme()) darkColorScheme(primary = Color(0xFF9DD5C4))
                else lightColorScheme(primary = Color(0xFF164E43), secondary = Color(0xFF52655E),
                    background = Color(0xFFF8FAF7), surface = Color(0xFFF8FAF7))
            MaterialTheme(colorScheme = colors) {
                SmsViewer(initialConversation = intent.getStringExtra("conversation"),
                    initialNumber = intent.getStringExtra("sender"), initialMessage = intent.getStringExtra("messageKey"))
            }
        }
    }
}

private fun dateTime(timestamp: Long): String = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
    .withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(timestamp))

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SmsViewer(model: MessagesViewModel = viewModel(), initialConversation: String? = null,
    initialNumber: String? = null, initialMessage: String? = null) {
    val state by model.state.collectAsStateWithLifecycle()
    var editToken by remember { mutableStateOf(false) }
    var tokenInput by remember { mutableStateOf("") }
    var tokenError by remember { mutableStateOf<String?>(null) }
    if (!state.connected || editToken) AlertDialog(
        onDismissRequest = { editToken = false },
        title = { Text("App access token") },
        text = { Column {
            Text("Paste the access token provided by your KaiForward administrator.")
            OutlinedTextField(value = tokenInput, onValueChange = { tokenInput = it; tokenError = null },
                label = { Text("Access token") }, singleLine = true,
                visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation())
            tokenError?.let { Text(it) }
        } },
        confirmButton = { TextButton(onClick = {
            try { model.saveToken(tokenInput.trim()); tokenInput = ""; editToken = false }
            catch (e: Exception) { tokenError = e.message }
        }) { Text("Save") } },
        dismissButton = { if (state.connected) TextButton(onClick = { editToken = false }) { Text("Cancel") } })
    val searchState by model.searchState.collectAsStateWithLifecycle()
    val threadState by model.threadState.collectAsStateWithLifecycle()
    val sending by model.sendingState.collectAsStateWithLifecycle()
    val updates: AppUpdateViewModel = viewModel()
    val updateState by updates.state.collectAsStateWithLifecycle()
    var selection by rememberSaveable { mutableStateOf(listOf<String>()) }
    val selecting = selection.isNotEmpty()
    fun toggleNumber(key: String) {
        if (key.isNotBlank()) selection = if (key in selection) selection - key else selection + key
    }
    var showBlocked by rememberSaveable { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    var keypad by rememberSaveable { mutableStateOf(false) }
    val toastContext = LocalContext.current
    LaunchedEffect(updates) {
        updates.notices.collect { Toast.makeText(toastContext, it, Toast.LENGTH_SHORT).show() }
    }
    var composeOpen by rememberSaveable { mutableStateOf(false) }
    var selectedName by rememberSaveable { mutableStateOf<String?>(null) }
    var selected by rememberSaveable { mutableStateOf(initialConversation) }
    var selectedNumber by rememberSaveable { mutableStateOf(initialNumber) }
    var selectedMessage by rememberSaveable { mutableStateOf(initialMessage) }
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var search by rememberSaveable { mutableStateOf("") }
    var contactHelp by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    val pushPrefs = remember { context.getSharedPreferences("push", android.content.Context.MODE_PRIVATE) }
    var offerNotifications by remember { mutableStateOf(BuildConfig.PUSH_CONFIGURED &&
        android.os.Build.VERSION.SDK_INT >= 33 && !pushPrefs.getBoolean("permissionAsked", false) &&
        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) }
    if (offerNotifications) AlertDialog(
        onDismissRequest = { offerNotifications = false; pushPrefs.edit().putBoolean("permissionAsked", true).apply() },
        title = { Text("New message notifications") },
        text = { Text("Get notified when a new SMS arrives. Notifications show the sender and message text.") },
        confirmButton = { TextButton(onClick = {
            offerNotifications = false
            pushPrefs.edit().putBoolean("permissionAsked", true).apply()
            if (android.os.Build.VERSION.SDK_INT >= 33) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }) { Text("Enable") } },
        dismissButton = { TextButton(onClick = {
            offerNotifications = false; pushPrefs.edit().putBoolean("permissionAsked", true).apply()
        }) { Text("Not now") } })
    val keyboard = LocalSoftwareKeyboardController.current
    if (!offerNotifications) AppUpdateDialog(updateState, updates)
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        model.resolveContacts()
        contactHelp = !allowed
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        updates.checkForUpdates()
        model.resolveContacts(); model.setSendingActive(true)
        if (BuildConfig.PUSH_CONFIGURED) { model.refresh(); model.refreshThread() }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { model.setSendingActive(false) }
    val blocked = state.readStatus.blocked
    val threads = remember(state.conversations, blocked) { state.conversations.filterNot { it.key in blocked } }
    val inboxThread = threads.firstOrNull { it.key == selected }
    val remoteThread = if (threadState.conversation == selected) threadState else ThreadState(conversation = selected, busy = true)
    val thread = selected?.let { key -> Conversation(key, inboxThread?.number ?: selectedNumber ?: key,
        remoteThread.messages.sortedWith(compareBy<Sms> { it.timestamp }.thenBy { it.key })) }
    val threadViewer = state.copy(busy = remoteThread.busy,
        cursor = remoteThread.cursor, error = remoteThread.error,
        refreshedAt = if (remoteThread.completed) 0L else null)
    LaunchedEffect(selected, selectedMessage, state.connected) {
        model.openThread(if (state.connected) selected else null, selectedMessage)
    }
    val searching = searchOpen && selected == null && state.connected
    val inboxListState = rememberLazyListState()
    val collapseOffset = with(LocalDensity.current) { 24.dp.roundToPx() }
    val newSmsExpanded by remember(collapseOffset) {
        derivedStateOf {
            inboxListState.firstVisibleItemIndex == 0 &&
                inboxListState.firstVisibleItemScrollOffset <= collapseOffset
        }
    }
    LaunchedEffect(searchOpen, search) { model.search(if (searchOpen) search else "") }
    fun goBack() {
        when {
            composeOpen -> { keyboard?.hide(); composeOpen = false }
            selecting -> selection = emptyList()
            selected != null -> { selected = null; selectedName = null; selectedNumber = null; selectedMessage = null }
            else -> { keyboard?.hide(); searchOpen = false; search = "" }
        }
    }
    BackHandler(composeOpen || selecting || selected != null || searchOpen, onBack = ::goBack)
    BackHandler(keypad) { keypad = false }
    val threadName = thread?.let { state.names[it.key] ?: selectedName ?: searchState.names[it.key]
        ?: it.number.ifBlank { "Unknown sender" } }
    val emptyChat = remoteThread.completed && remoteThread.messages.isEmpty() && remoteThread.error == null
    if (composeOpen && state.connected) {
        NewChatScreen(state.contactsAllowed, onBack = ::goBack,
            requestContacts = { permission.launch(Manifest.permission.READ_CONTACTS) },
            onSelect = { recipient ->
                keyboard?.hide()
                selectedName = recipient.name
                selectedNumber = recipient.number
                selectedMessage = null
                selected = conversationKey(recipient.number)
                composeOpen = false
            })
    } else Scaffold(bottomBar = {
        if (thread != null && state.connected && !keypad) key(thread.key) {
            if (validSmsNumber(thread.number)) {
                ReplyComposer(thread.number, thread.lastIncomingSlot(inboxThread), sending, model::sendSms,
                    model::reconnectSending, if (emptyChat) "Text message" else "Reply")
            } else {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    Text("Sender can’t accept replies. Contact them directly.",
                        modifier = Modifier.navigationBarsPadding().padding(horizontal = 24.dp, vertical = 20.dp),
                        style = MaterialTheme.typography.bodyMedium)
                }
            }
        } else if (selected == null && !searching && !selecting) {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                NavigationBarItem(selected = !keypad, onClick = { keypad = false },
                    icon = { Icon(painterResource(R.drawable.ic_chat), null) }, label = { Text("Messages") })
                NavigationBarItem(selected = keypad, onClick = { keypad = true },
                    icon = { Icon(painterResource(R.drawable.ic_keypad), null) }, label = { Text("Keypad") })
            }
        }
    }, topBar = {
        if (keypad) return@Scaffold
        if (selecting) TopAppBar(
            title = { Text("${selection.size} selected") },
            navigationIcon = {
                IconButton(onClick = ::goBack) { Icon(Icons.Default.Close, "Clear selection") }
            },
            actions = {
                TextButton(onClick = {
                    model.blockNumbers(selection.toSet())
                    selection = emptyList()
                }) { Text("Block") }
            },
        ) else TopAppBar(title = {
            if (searching) SearchField(search, onChange = { search = it }) else Row(
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (thread != null) RecipientAvatar(threadName?.takeUnless { it == thread.number }, thread.key)
                Column {
                    Text(threadName ?: "Messages", maxLines = 1, overflow = TextOverflow.Ellipsis,
                        fontWeight = FontWeight.SemiBold)
                    if (state.connected && thread != null && threadName != thread.number) {
                        Text(thread.number, style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                            overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }, navigationIcon = {
            if (selected != null || searching) IconButton(onClick = ::goBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back")
            }
        }, actions = {
            TextButton(onClick = { editToken = true }) { Text("Token") }
            if (state.connected && !searching) {
                if (selected == null) IconButton(onClick = { searchOpen = true }) { Icon(Icons.Default.Search, "Search messages") }
            }
            Box {
                IconButton(onClick = { menuOpen = true }) { Icon(Icons.Default.MoreVert, "More options") }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    if (thread != null && thread.key.isNotBlank()) {
                        val block = thread.key !in blocked
                        DropdownMenuItem(text = { Text(if (block) "Block number" else "Unblock number") }, onClick = {
                            menuOpen = false
                            model.setBlocked(thread.key, block)
                            if (block) goBack()
                        })
                    } else if (thread == null) {
                        DropdownMenuItem(text = { Text("Blocked numbers") }, onClick = {
                            menuOpen = false
                            showBlocked = true
                        })
                    }
                    DropdownMenuItem(text = { Text("Check for updates") }, onClick = {
                        menuOpen = false; updates.checkForUpdates(manual = true)
                    })
                }
            }
        })
    }, floatingActionButton = {
        if (!keypad && state.connected && selected == null && !searching && !selecting) {
            ExtendedFloatingActionButton(
                onClick = { composeOpen = true },
                expanded = newSmsExpanded,
                icon = { Icon(painterResource(R.drawable.ic_chat), contentDescription = if (newSmsExpanded) null else "New SMS") },
                text = { Text("New SMS") })
        }
    }) { padding ->
        if (keypad) UssdKeypad(model.ussd, Modifier.padding(padding))
        else Column(Modifier.fillMaxSize().padding(padding)) {
            if (if (selected != null) remoteThread.busy else state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (state.error != null && !searching && selected == null) {
                Surface(color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        Text(state.error!!, style = MaterialTheme.typography.bodyMedium)
                        Row {
                            if (state.connected) TextButton(onClick = model::refresh, enabled = !state.busy) { Text("Retry refresh") }
                            TextButton(onClick = model::clearError) { Text("Dismiss") }
                        }
                    }
                }
            }
            when {
                thread != null -> key(thread.key) {
                    PullToRefreshBox(isRefreshing = remoteThread.busy,
                        onRefresh = { if (!remoteThread.busy) model.refreshThread() }, modifier = Modifier.weight(1f)) {
                        if (emptyChat) EmptyChat(threadName ?: thread.number)
                        else ConversationScreen(thread, threadViewer, model::moreThreadMessages, selectedMessage)
                    }
                }
                searching -> SearchScreen(search, state.conversations, state, searchState, model::moreSearchResults,
                    onOpen = { message ->
                        keyboard?.hide()
                        selectedNumber = message.peer
                        selectedMessage = message.key
                        selected = conversationKey(message.peer)
                    }, onOpenContact = { keyboard?.hide(); selectedNumber = it.number; selectedMessage = null; selected = it.key })
                else -> PullToRefreshBox(isRefreshing = state.busy,
                    onRefresh = { if (!state.busy) model.refresh() }, modifier = Modifier.weight(1f)) {
                    Column(Modifier.fillMaxSize()) {
                        if (!state.contactsAllowed) {
                            TextButton(onClick = { permission.launch(Manifest.permission.READ_CONTACTS) },
                                modifier = Modifier.padding(horizontal = 12.dp)) { Text("Use contacts") }
                        }
                        if (threads.isEmpty()) {
                            Box(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(32.dp), contentAlignment = Alignment.Center) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text("No messages yet", style = MaterialTheme.typography.titleLarge)
                                    Spacer(Modifier.height(8.dp))
                                    Text("Messages will appear here once your KaiForward phone uploads them. Pull down to refresh and check again.", style = MaterialTheme.typography.bodyMedium)
                                }
                            }
                            HistoryFooter(state, onLoad = model::loadOlder, inbox = true)
                            if (state.connected) Spacer(Modifier.height(96.dp))
                        } else {
                            LazyColumn(Modifier.weight(1f), state = inboxListState,
                                contentPadding = PaddingValues(top = 12.dp, bottom = if (state.connected) 96.dp else 20.dp)) {
                                items(threads, key = { "conversation:${it.key}" }) { conversation ->
                                    ConversationRow(
                                        conversation, state.names[conversation.key], state.readStatus.isUnread(conversation),
                                        checked = if (selecting) conversation.key in selection else null,
                                        onLongClick = if (conversation.key.isBlank()) null else ({ toggleNumber(conversation.key) }),
                                    ) {
                                        if (selecting) toggleNumber(conversation.key)
                                        else {
                                            selectedNumber = conversation.number
                                            selectedMessage = null
                                            selected = conversation.key
                                        }
                                    }
                                }
                                item(key = "history") { HistoryFooter(state, inboxListState, model::loadOlder, inbox = true) }
                            }
                        }
                    }
                }
            }
        }
    }
    if (showBlocked) AlertDialog(
        onDismissRequest = { showBlocked = false },
        title = { Text("Blocked numbers") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("On this device, blocked messages are marked read and hidden from the inbox. You can still find them in search.")
                if (blocked.isEmpty()) Text("To block a number, open a conversation and choose Block number from the menu.",
                    modifier = Modifier.padding(top = 16.dp))
                blocked.sorted().forEach { key ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(key, Modifier.weight(1f))
                        TextButton(onClick = { model.setBlocked(key, false) }) { Text("Unblock") }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { showBlocked = false }) { Text("Done") } },
    )
    if (contactHelp) AlertDialog(onDismissRequest = { contactHelp = false },
        title = { Text("Contact names are optional") },
        text = { Text("You can keep viewing phone numbers. To enable names after denying permission, allow Contacts in Android app settings. Contact data stays on this device.") },
        confirmButton = { TextButton(onClick = {
            contactHelp = false
            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")))
        }) { Text("App settings") } },
        dismissButton = { TextButton(onClick = { contactHelp = false }) { Text("Keep numbers") } })
}

@Composable
private fun SearchField(query: String, onChange: (String) -> Unit) {
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) { focus.requestFocus() }
    TextField(value = query, onValueChange = { onChange(it.take(256)) },
        placeholder = { Text("Search messages") }, singleLine = true,
        modifier = Modifier.fillMaxWidth().focusRequester(focus),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
            focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent),
        trailingIcon = {
            if (query.isNotEmpty()) IconButton(onClick = { onChange("") }) { Icon(Icons.Default.Close, "Clear search") }
        },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }))
}

@Composable
internal fun SearchScreen(query: String, threads: List<Conversation>, state: ViewerState, remoteState: SearchState,
                         loadMore: () -> Unit, onOpen: (Sms) -> Unit, onOpenContact: (Conversation) -> Unit) {
    val remote = if (remoteState.query == query.trim()) remoteState else SearchState(query.trim(), busy = true)
    val contacts = remember(threads, query, state.names) {
        threads.filter { conversation ->
            state.names[conversation.key]?.contains(query.trim(), true) == true
        }
    }
    val listState = rememberLazyListState()
    LaunchedEffect(query) { listState.requestScrollToItem(0) }
    if (query.isBlank()) {
        Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
            Text("Search by contact name, phone number, or message text", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    } else {
        LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(vertical = 16.dp)) {
            item {
                Text(if (remote.busy && remote.messages.isEmpty()) "Searching all messages…"
                    else if (remote.error != null && remote.messages.isEmpty()) "Search unavailable"
                    else if (remote.messages.isEmpty()) "No matching messages" else "${remote.messages.size} matching messages",
                    Modifier.padding(horizontal = 20.dp, vertical = 12.dp), style = MaterialTheme.typography.labelLarge)
                if (remote.error != null) Text(remote.error, Modifier.padding(horizontal = 20.dp),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
            }
            if (contacts.isNotEmpty()) item {
                Text("Matching contacts", Modifier.padding(horizontal = 20.dp, vertical = 12.dp), style = MaterialTheme.typography.labelLarge)
            }
            items(contacts, key = { "contact:${it.key}" }) { conversation ->
                ConversationRow(conversation, state.names[conversation.key], state.readStatus.isUnread(conversation)) { onOpenContact(conversation) }
            }
            items(remote.messages, key = { "message:${it.key}" }) { message ->
                val key = conversationKey(message.peer)
                ConversationRow(Conversation(key, message.peer, listOf(message)), remote.names[key] ?: state.names[key], state.readStatus.isUnread(message)) { onOpen(message) }
            }
            item(key = "history") {
                HistoryFooter(ViewerState(busy = remote.busy, error = remote.error, cursor = remote.cursor,
                    refreshedAt = if (remote.completed) 0L else null), listState, loadMore, search = true)
            }
        }
    }
}

@Composable
private fun HistoryFooter(state: ViewerState, listState: LazyListState? = null, onLoad: () -> Unit, search: Boolean = false, inbox: Boolean = false) {
    val currentState by rememberUpdatedState(state)
    val currentLoad by rememberUpdatedState(onLoad)
    val trigger = remember(listState) { ScrollPageTrigger() }
    // Share this gate across every history view, including reversed threads.
    // Completing a page or dismissing an error is not a new scroll.
    if (listState != null) LaunchedEffect(listState) {
        snapshotFlow {
            Triple(listState.isScrollInProgress,
                listState.layoutInfo.visibleItemsInfo.any { it.key == "history" },
                currentState.cursor != null && !currentState.busy && currentState.error == null)
        }.collect { (scrolling, visible, canLoad) ->
            if (trigger.shouldLoad(scrolling, visible, canLoad)) currentLoad()
        }
    }
    Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
        when {
            state.busy -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(Modifier.size(24.dp))
                Text(if (search) "Searching…" else if (inbox) "Loading conversations…" else "Loading older messages…",
                    Modifier.padding(top = 8.dp), style = MaterialTheme.typography.labelSmall)
            }
            state.cursor != null || state.error != null -> OutlinedButton(onClick = onLoad) {
                Text(if (search) { if (state.error != null) "Retry search" else "Load more results" }
                    else if (inbox) { if (state.error != null) "Retry conversations" else "Load more conversations" }
                    else if (state.error != null) "Retry older messages" else "Load older messages")
            }
            state.refreshedAt != null -> Text(if (search) "No more results" else if (inbox) "No more conversations" else "No older messages",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun ConversationRow(
    conversation: Conversation, name: String?, unread: Boolean = false,
    checked: Boolean? = null, onLongClick: (() -> Unit)? = null, onClick: () -> Unit,
) {
    val title = name ?: conversation.number.ifBlank { "Unknown sender" }
    Row(Modifier.fillMaxWidth().semantics { stateDescription = if (unread) "Unread" else "Read" }
        .background(if (checked == true) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
        .combinedClickable(onClick = onClick, onLongClick = onLongClick, onLongClickLabel = "Select number")
        .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (checked != null) {
            Checkbox(checked, onCheckedChange = null, modifier = Modifier.size(48.dp), enabled = onLongClick != null)
        } else Box(Modifier.size(48.dp).background(MaterialTheme.colorScheme.secondaryContainer, CircleShape), contentAlignment = Alignment.Center) {
            Text(title.take(1).uppercase(), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSecondaryContainer)
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium,
                fontWeight = if (unread) FontWeight.Bold else FontWeight.Normal)
            Text((if (conversation.latest.direction == "sent") "You: " else "") + conversation.latest.body,
                maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (unread) FontWeight.SemiBold else FontWeight.Normal,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(4.dp))
            Text(dateTime(conversation.latest.timestamp) + (conversation.latest.simSlot?.let { " · SIM $it" } ?: ""),
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (unread) {
            Spacer(Modifier.width(12.dp))
            Box(Modifier.size(10.dp).background(MaterialTheme.colorScheme.primary, CircleShape))
        }
    }
}

@Composable
private fun ReplyComposer(
    number: String, lastIncomingSlot: Int?, sending: SendingState,
    send: (String, String, Int) -> Unit, reconnect: () -> Unit, placeholder: String,
) {
    var draft by remember { mutableStateOf("") }
    var choosingSim by remember { mutableStateOf(false) }
    var submittedAt by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(sending.accepted) {
        if (submittedAt != null && submittedAt != sending.accepted) draft = ""
    }
    val length = smsLength(draft)
    val error = when {
        !sending.online -> sending.notice
        sending.readySlots.isEmpty() -> "No SIM available."
        draft.isNotEmpty() && !length.valid -> "Invalid SMS · ${length.used}/${length.limit} ${length.alphabet}"
        else -> null
    }
    val canSend = error == null && draft.isNotBlank() && !sending.busy
    if (choosingSim && canSend) SimChooser(
        onDismiss = { choosingSim = false },
        title = "Choose SIM for this reply",
        readySlots = sending.readySlots,
        lastIncomingSlot = lastIncomingSlot,
    ) { slot ->
        choosingSim = false
        submittedAt = sending.accepted
        send(number, draft, slot)
    }
    Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(8.dp)) {
        val status = error ?: when {
            submittedAt != null -> sending.notice
            draft.isNotEmpty() -> "${length.used}/${length.limit} ${length.alphabet}"
            else -> null
        }
        if (status != null) Text(status, Modifier.padding(start = 16.dp, bottom = 4.dp),
            style = MaterialTheme.typography.bodySmall,
            color = if (error == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error)
        if (!sending.online) TextButton(onClick = reconnect, enabled = !sending.busy) { Text("Reconnect SMS") }
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextField(draft, { draft = it; submittedAt = null }, modifier = Modifier.weight(1f),
                placeholder = { Text(placeholder) }, maxLines = 5, readOnly = sending.busy,
                shape = RoundedCornerShape(28.dp),
                colors = TextFieldDefaults.colors(focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent))
            FilledIconButton(
                onClick = { choosingSim = true },
                enabled = canSend,
                modifier = Modifier.size(56.dp),
            ) { Icon(Icons.AutoMirrored.Filled.Send, "Send SMS") }
        }
    }
}

@Composable
internal fun ConversationScreen(thread: Conversation, state: ViewerState, loadOlder: () -> Unit, selectedMessage: String? = null) {
    val listState = rememberLazyListState()
    val matchExists = selectedMessage != null && thread.messages.any { it.key == selectedMessage }
    LaunchedEffect(thread.key, selectedMessage, matchExists) {
        if (matchExists) listState.scrollToItem(thread.messages.asReversed().indexOfFirst { it.key == selectedMessage } + 1)
    }
    // Reverse layout opens at the newest message and preserves position when history arrives.
    LazyColumn(Modifier.fillMaxSize(), state = listState, reverseLayout = true,
        contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (thread.messages.isNotEmpty()) item { Text("${thread.messages.size} loaded messages", style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) }
        items(thread.messages.asReversed(), key = { it.key }) { message ->
            val sent = message.direction == "sent"
            Column(Modifier.fillMaxWidth(), horizontalAlignment = if (sent) Alignment.End else Alignment.Start) {
                Surface(shape = RoundedCornerShape(18.dp),
                    color = if (sent) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.widthIn(max = 340.dp)) {
                    SelectionContainer { Text(message.body.ifEmpty { "(Empty message)" }, Modifier.padding(14.dp), style = MaterialTheme.typography.bodyLarge) }
                }
                Text((if (sent) "Sent" else "Received") + " · " + dateTime(message.timestamp) + (message.simSlot?.let { " · SIM $it" } ?: ""),
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 5.dp, start = 4.dp, end = 4.dp))
            }
        }
        if (state.error != null) item(key = "thread-error") {
            Text(state.error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
        }
        item(key = "history") { HistoryFooter(state, listState, loadOlder) }
    }
}
