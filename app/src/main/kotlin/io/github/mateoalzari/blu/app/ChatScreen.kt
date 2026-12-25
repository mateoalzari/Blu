package io.github.mateoalzari.blu.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.mateoalzari.blu.protocol.Packet

@Composable
fun ChatScreen(
    state: ChatUiState,
    onDraftChange: (String) -> Unit,
    onSend: () -> Unit,
    onRequestPermissions: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    Surface(Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.safeDrawingPadding().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Blu", style = MaterialTheme.typography.headlineSmall)
            if (state.permissionsGranted) {
                Text(statusText(state), style = MaterialTheme.typography.bodyMedium)
                Text(identityText(state), style = MaterialTheme.typography.bodySmall)
                Messages(state.messages, Modifier.weight(1f))
                Composer(state, onDraftChange, onSend)
            } else {
                Permissions(onRequestPermissions, onOpenSettings)
            }
        }
    }
}

private fun statusText(state: ChatUiState): String = when (val link = state.link) {
    LinkState.Stopped -> "Detenido"
    LinkState.BluetoothOff -> "El Bluetooth está apagado. Prendelo para buscar teléfonos."
    is LinkState.Failed -> "${link.reason}. Cerrá la app y volvé a abrirla."
    LinkState.Searching ->
        if (state.locationMissing) "Prendé la ubicación: Android la pide para buscar por Bluetooth."
        else "Buscando un teléfono cerca…"
    LinkState.Connecting -> "Conectando…"
    is LinkState.Connected -> "Conectado · MTU ${link.mtu}"
}

private fun identityText(state: ChatUiState): String {
    val peer = when {
        state.peerId != null -> "${state.peerId} (firma verificada)"
        state.connected -> "esperando su clave…"
        else -> "—"
    }
    return "Tu ID: ${state.ownId}\nEl otro: $peer"
}

@Composable
private fun Permissions(onRequest: () -> Unit, onOpenSettings: () -> Unit) {
    Text("Blu necesita permiso para encontrar teléfonos cerca y conectarse por Bluetooth.")
    Button(onClick = onRequest) { Text("Dar permisos") }
    Text(
        "Si el botón no hace nada, activalos a mano en los ajustes.",
        style = MaterialTheme.typography.bodySmall,
    )
    TextButton(onClick = onOpenSettings) { Text("Abrir ajustes") }
}

@Composable
private fun Messages(messages: List<ChatMessage>, modifier: Modifier) {
    val listState = rememberLazyListState()
    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.lastIndex)
    }
    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        state = listState,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(messages, key = { it.id }) { Bubble(it) }
    }
}

@Composable
private fun Bubble(message: ChatMessage) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = if (message.mine) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Surface(
            color = if (message.mine) colors.primaryContainer else colors.surfaceVariant,
            shape = MaterialTheme.shapes.medium,
        ) {
            Text(message.text, Modifier.widthIn(max = 280.dp).padding(12.dp, 8.dp))
        }
    }
}

@Composable
private fun Composer(state: ChatUiState, onDraftChange: (String) -> Unit, onSend: () -> Unit) {
    val max = Packet.MAX_CONTENT_BYTES
    state.notice?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OutlinedTextField(
            value = state.draft,
            onValueChange = onDraftChange,
            modifier = Modifier.weight(1f),
            label = { Text("Mensaje") },
            supportingText = { Text("${state.draftBytes} / $max bytes") },
            isError = state.draftBytes > max,
            maxLines = 4,
        )
        // Si es muy largo el botón sigue activo: al tocarlo, el aviso explica por qué no sale.
        Button(onClick = onSend, enabled = state.connected && state.draft.isNotBlank()) {
            Text("Enviar")
        }
    }
}
