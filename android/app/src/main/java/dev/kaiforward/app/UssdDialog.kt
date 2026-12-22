package dev.kaiforward.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
fun UssdDialog(session: UssdSession, close: () -> Unit) {
    val state = session.state.collectAsStateWithLifecycle().value
    var editing by remember { mutableStateOf(session.origin.isBlank()) }
    var address by remember { mutableStateOf(session.origin) }
    if (editing) {
        val validAddress = relayOrigin(address) != null
        AlertDialog(onDismissRequest = close, title = { Text("Call relay") }, text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Enter the HTTPS address of the KaiForward call relay page. Use the server your Nokia connects to over Tailscale.")
                OutlinedTextField(address, { address = it }, singleLine = true,
                    label = { Text("Relay address") }, placeholder = { Text("https://relay.example.ts.net") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    isError = address.isNotBlank() && !validAddress)
            }
        }, confirmButton = {
            Button(onClick = { session.configure(address); editing = false }, enabled = validAddress) { Text("Connect") }
        }, dismissButton = { TextButton(onClick = close) { Text("Close") } })
        return
    }
    LifecycleResumeEffect(session) {
        session.show()
        onPauseOrDispose { session.hide() }
    }
    var code by remember(state.slot, state.id) { mutableStateOf("") }
    val reply = state.phase == "reply"
    val pin = reply && state.message.contains(
        Regex("""(?im)^(?!\s*\d+\s*[.)]).*\bpin\b"""))
    val valid = validUssd(code)
    AlertDialog(onDismissRequest = close, title = { Text("USSD") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (slot in 1..2) FilterChip(selected = state.slot == slot,
                    onClick = { session.select(slot) }, enabled = !state.busy,
                    label = { Text("SIM $slot") })
            }
            TextButton(onClick = { editing = true }, enabled = !state.busy) { Text("Change relay") }
            if (state.error != null) {
                if (state.message.isNotBlank()) SelectionContainer { Text(state.message) }
                Text(state.error, color = MaterialTheme.colorScheme.error)
                TextButton(onClick = { session.show() }) { Text("Reconnect") }
            } else {
                Text(when {
                    state.recovering -> "Checking the latest response…"
                    state.id == null -> "Connecting to the call relay…"
                    state.busy -> "Waiting for the Nokia…"
                    state.phase == "waiting" -> "Waiting for the network…"
                    reply -> "Reply requested"
                    state.phase == "done" -> "Session complete"
                    state.phase == "failed" && code.isBlank() -> "USSD failed or timed out."
                    state.phase == "cancelled" -> "Session cancelled"
                    else -> "Run a code on your KaiForward phone."
                })
                if (state.message.isNotBlank()) SelectionContainer { Text(state.message) }
                if (state.phase != "waiting") OutlinedTextField(code, { code = it },
                    label = { Text(if (reply) "Reply" else "USSD code") },
                    placeholder = { Text(if (reply) "1" else "*123#") },
                    singleLine = true, enabled = state.ready, isError = code.isNotEmpty() && !valid,
                    supportingText = { Text("Up to 40 digits or *, # and +") },
                    visualTransformation = if (pin) PasswordVisualTransformation() else VisualTransformation.None,
                    keyboardOptions = KeyboardOptions(keyboardType = if (pin) KeyboardType.NumberPassword else KeyboardType.Phone))
                if (state.open) TextButton(onClick = { session.submit(state, null) }, enabled = state.ready) {
                    Text("Cancel session")
                }
            }
        }
    }, confirmButton = {
        if (state.phase != "waiting" && state.error == null)
            Button(onClick = { session.submit(state, code); code = "" }, enabled = state.ready && valid) {
                Text(if (reply) "Reply" else "Send")
            }
    }, dismissButton = { TextButton(onClick = close) { Text("Close") } })
}
