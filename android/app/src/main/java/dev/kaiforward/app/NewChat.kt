package dev.kaiforward.app

import android.content.Context
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Date

internal data class Recipient(val number: String, val name: String? = null, val label: String = "") {
    val key = conversationKey(number)

    fun matches(query: String): Boolean = query.isBlank() || name?.contains(query, ignoreCase = true) == true ||
        smsNumber(query).let { it.isNotEmpty() && key.contains(it) }
}

private fun readRecipients(context: Context): List<Recipient> = buildList {
    val columns = arrayOf(Phone.NUMBER, Phone.DISPLAY_NAME, Phone.TYPE, Phone.LABEL)
    context.contentResolver.query(Phone.CONTENT_URI, columns, null, null, Phone.DISPLAY_NAME + " COLLATE LOCALIZED ASC")
        ?.use { cursor ->
            while (cursor.moveToNext()) {
                val number = cursor.getString(0) ?: continue
                if (!validSmsNumber(number)) continue
                val label = Phone.getTypeLabel(context.resources, cursor.getInt(2), cursor.getString(3))
                add(Recipient(number, cursor.getString(1), label.toString()))
            }
        }
}.distinctBy { it.name to it.key }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NewChatScreen(
    contactsAllowed: Boolean, onBack: () -> Unit, requestContacts: () -> Unit, onSelect: (Recipient) -> Unit,
) {
    val context = LocalContext.current
    var query by rememberSaveable { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val contacts by produceState<List<Recipient>?>(null, contactsAllowed) {
        value = if (!contactsAllowed) emptyList() else withContext(Dispatchers.IO) {
            try { readRecipients(context) } catch (_: SecurityException) { emptyList() }
        }
    }
    val matches = remember(contacts, query) { contacts.orEmpty().filter { it.matches(query.trim()) } }
    val typed = query.trim().takeIf(::validSmsNumber)?.let { number ->
        matches.firstOrNull { it.key == conversationKey(number) } ?: Recipient(number)
    }
    Scaffold(topBar = {
        TopAppBar(title = { Text("New chat") }, navigationIcon = {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
        })
    }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding().padding(horizontal = 12.dp)) {
            TextField(query, { query = it }, Modifier.fillMaxWidth().focusRequester(focus),
                singleLine = true, prefix = { Text("To:   ") }, placeholder = { Text("Name or phone number") },
                shape = CircleShape, colors = TextFieldDefaults.colors(
                    focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { typed?.let(onSelect) }))
            Spacer(Modifier.height(8.dp))
            LazyColumn(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (typed != null) item { RecipientRow(typed, onSelect) }
                if (!contactsAllowed) item { TextButton(onClick = requestContacts) { Text("Use contacts") } }
                if (contactsAllowed && contacts == null) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                if (contacts != null && matches.isEmpty() && typed == null && query.isNotBlank()) item {
                    Text("No match. Enter a valid SMS number.", Modifier.padding(16.dp))
                }
                items(if (typed?.name != null) matches - typed else matches) { RecipientRow(it, onSelect) }
            }
        }
    }
}

@Composable
private fun RecipientRow(recipient: Recipient, onSelect: (Recipient) -> Unit) {
    val title = recipient.name ?: "Send to ${recipient.number}"
    Surface(onClick = { onSelect(recipient) }, shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            RecipientAvatar(recipient.name, recipient.key)
            Column(Modifier.padding(start = 16.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                if (recipient.name != null) Text("${recipient.number} · ${recipient.label}",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
internal fun RecipientAvatar(name: String?, number: String) {
    val colors = MaterialTheme.colorScheme
    val (background, foreground) = when (Math.floorMod(number.hashCode(), 3)) {
        0 -> colors.primaryContainer to colors.onPrimaryContainer
        1 -> colors.secondaryContainer to colors.onSecondaryContainer
        else -> colors.tertiaryContainer to colors.onTertiaryContainer
    }
    Box(Modifier.size(40.dp).background(background, CircleShape), contentAlignment = Alignment.Center) {
        Text(name?.take(1)?.uppercase() ?: "#", color = foreground, style = MaterialTheme.typography.titleLarge)
    }
}

@Composable
internal fun EmptyChat(name: String) {
    val opened = remember { Date() }
    Column(Modifier.fillMaxSize().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(24.dp, Alignment.Bottom)) {
        Text(DateFormat.getTimeFormat(LocalContext.current).format(opened), style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("Texting with $name (SMS)", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
