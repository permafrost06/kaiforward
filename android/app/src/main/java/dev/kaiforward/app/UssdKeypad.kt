package dev.kaiforward.app

import android.widget.Toast
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.draw.alpha
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
fun UssdKeypad(session: UssdSession, modifier: Modifier = Modifier) {
    val state = session.state.collectAsStateWithLifecycle().value
    val context = LocalContext.current
    LaunchedEffect(session) {
        session.notices.collect { Toast.makeText(context, it, Toast.LENGTH_LONG).show() }
    }
    LaunchedEffect(state.error) {
        state.error?.let { Toast.makeText(context, it, Toast.LENGTH_LONG).show() }
    }
    LifecycleResumeEffect(session) {
        session.show()
        onPauseOrDispose { session.hide() }
    }
    var code by remember(state.slot, state.id) { mutableStateOf("") }
    val reply = state.phase == "reply"
    val pin = reply && state.message.contains(
        Regex("""(?im)^(?!\s*\d+\s*[.)]).*\bpin\b"""))
    val loading = state.error == null && (!state.ready || state.phase == "waiting")
    val canType = state.ready && state.phase != "waiting"
    fun append(value: String) {
        if (code.length < 40) code += value
    }
    fun send() {
        session.submit(state, code)
        code = ""
    }
    var choosingSim by remember(state.slot, state.id, canType) { mutableStateOf(false) }
    if (choosingSim) SimChooser(onDismiss = { choosingSim = false }) { slot ->
        choosingSim = false
        if (session.start(state, slot, code)) code = ""
        else Toast.makeText(context, "Cannot start a new session on SIM $slot.", Toast.LENGTH_SHORT).show()
    }
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(modifier.fillMaxSize()) {
        val contentHeight = maxOf(maxHeight, 480.dp)
        val keypadHeight = (contentHeight * 0.65f).coerceIn(364.dp, 456.dp)
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).height(contentHeight)) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                if (loading) {
                    LoadingDots(if (state.reconnecting) "Reconnecting" else "Loading")
                } else {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
                        if (state.error != null) TextButton(onClick = session::show) { Text("Reconnect") }
                        if ((reply || state.phase == "failed") && state.message.isNotBlank()) SelectionContainer {
                            Text(state.message, Modifier.padding(vertical = 12.dp), style = MaterialTheme.typography.titleMedium)
                        }
                    }
                }
            }
            Surface(color = colors.surfaceContainerHigh, shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)) {
                Column(Modifier.fillMaxWidth().height(keypadHeight)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.fillMaxWidth().height(48.dp), contentAlignment = Alignment.Center) {
                        Text(if (pin) "•".repeat(code.length) else code, Modifier.padding(horizontal = 48.dp),
                            fontSize = if (code.length > 12) 18.sp else 32.sp, maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.StartEllipsis)
                        IconButton(onClick = { code = code.dropLast(1) }, enabled = canType && code.isNotEmpty(),
                            modifier = Modifier.align(Alignment.CenterEnd)) {
                            Icon(painterResource(R.drawable.ic_backspace), "Delete last digit")
                        }
                    }
                    val letters = listOf("", "ABC", "DEF", "GHI", "JKL", "MNO", "PQRS", "TUV", "WXYZ", "", "+", "")
                    repeat(4) { row ->
                        Row(Modifier.weight(1f).alpha(if (canType) 1f else 0.38f), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                            repeat(3) { column ->
                                val index = row * 3 + column
                                val digit = "123456789*0#"[index].toString()
                                Surface(Modifier.weight(1f).fillMaxHeight(), shape = RoundedCornerShape(50),
                                    color = colors.surfaceContainerLowest) {
                                    Column(Modifier.combinedClickable(enabled = canType,
                                        onLongClick = if (digit == "0") ({ append("+") }) else null,
                                        onClick = { append(digit) }),
                                        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                                        Text(digit, fontSize = 30.sp, lineHeight = 32.sp)
                                        if (letters[index].isNotEmpty()) Text(letters[index], fontSize = 12.sp,
                                            lineHeight = 14.sp, color = colors.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                    }
                    Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.CenterVertically) {
                        val active = state.open
                        val actionSize = Modifier.size(width = 128.dp, height = 56.dp)
                        if (reply) Button(onClick = ::send, modifier = actionSize,
                            enabled = state.ready && validUssd(code)) { Text("Reply") }
                        Button(onClick = { if (active) session.submit(state, null) else choosingSim = true },
                            enabled = state.ready && (active || validUssd(code)),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (active) Color(0xFFBA1A1A) else Color(0xFF60BE80),
                                contentColor = if (active) Color.White else Color(0xFF082C16),
                                disabledContainerColor = if (active) Color(0xFFBA1A1A) else Color(0xFF86AB92),
                                disabledContentColor = if (active) Color.White.copy(alpha = .7f) else Color.Black.copy(alpha = .55f)),
                            modifier = actionSize) {
                            Icon(Icons.Default.Call, null, Modifier.size(20.dp).rotate(if (active) 135f else 0f))
                            Spacer(Modifier.width(10.dp))
                            Text(if (active) "End" else "Call")
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun SimChooser(
    onDismiss: () -> Unit,
    title: String = "Choose SIM for this call",
    readySlots: Set<Int> = setOf(1, 2),
    lastIncomingSlot: Int? = null,
    onSelect: (Int) -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 12.dp)) {
                Text(title, Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
                    style = MaterialTheme.typography.titleLarge)
                for (slot in 1..2) {
                    Row(Modifier.fillMaxWidth().clickable(enabled = slot in readySlots) { onSelect(slot) }
                        .heightIn(min = 68.dp).padding(horizontal = 24.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                        Box(Modifier.size(20.dp, 24.dp).background(
                            if (slot == 1) Color(0xFF3467CA) else Color(0xFF00796B),
                            CutCornerShape(topStart = 6.dp)), contentAlignment = Alignment.Center) {
                            Text(slot.toString(), color = Color.White, style = MaterialTheme.typography.labelLarge)
                        }
                        Column {
                            Text("SIM $slot", style = MaterialTheme.typography.bodyLarge)
                            if (slot == lastIncomingSlot) Text("Received the last message",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (slot !in readySlots) Text("Unavailable", style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LoadingDots(label: String) {
    val transition = rememberInfiniteTransition(label = "USSD loading")
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            repeat(3) { index ->
                val intensity = transition.animateFloat(
                    initialValue = 0.3f, targetValue = 0.3f,
                    animationSpec = infiniteRepeatable(keyframes {
                        durationMillis = 1100
                        0.3f at index * 160
                        1f at index * 160 + 240
                        0.3f at index * 160 + 480
                    }), label = "Dot $index")
                Spacer(Modifier.size(11.dp).graphicsLayer {
                    alpha = intensity.value
                    scaleX = 0.7f + alpha * 0.3f
                    scaleY = scaleX
                }.background(MaterialTheme.colorScheme.primary, CircleShape))
            }
        }
        Text(label, style = MaterialTheme.typography.bodyLarge)
    }
}
