package io.github.mateoalzari.blu.app

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import io.github.mateoalzari.blu.protocol.BleProtocol
import io.github.mateoalzari.blu.protocol.ConnectionId
import io.github.mateoalzari.blu.protocol.TextMessage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class ChatMessage(val id: Long, val text: String, val mine: Boolean)

data class ChatUiState(
    val permissionsGranted: Boolean = false,
    val locationMissing: Boolean = false,
    val link: LinkState = LinkState.Stopped,
    val messages: List<ChatMessage> = emptyList(),
    val draft: String = "",
    val notice: String? = null,
) {
    val connected: Boolean get() = link is LinkState.Connected
    val draftBytes: Int get() = TextMessage.sizeBytes(draft)

    /** Depende del MTU negociado, así que solo se conoce con un vecino conectado. */
    val maxBytes: Int?
        get() = (link as? LinkState.Connected)?.let { BleProtocol.maxPayloadBytes(it.mtu) }
}

class ChatViewModel(application: Application) : AndroidViewModel(application) {
    private val _state = MutableStateFlow(ChatUiState())
    val state: StateFlow<ChatUiState> = _state.asStateFlow()

    private var nextMessageId = 0L

    private val transport = BleTransport(
        context = application,
        ownId = ConnectionId.random(),
        listener = object : BleTransport.Listener {
            override fun onState(state: LinkState) = _state.update { it.copy(link = state) }

            override fun onReceived(bytes: ByteArray) {
                val text = TextMessage.decode(bytes)
                if (text == null) notice("Llegó un mensaje que no se pudo leer")
                else addMessage(text, mine = false)
            }

            override fun onSent(bytes: ByteArray) {
                addMessage(bytes.decodeToString(), mine = true)
            }

            override fun onSendFailed(bytes: ByteArray) {
                notice("No se pudo enviar: “${bytes.decodeToString()}”")
            }
        },
    )

    /** Arranca el Bluetooth si están los permisos. Se puede llamar varias veces. */
    fun start() {
        refresh()
        if (_state.value.permissionsGranted) transport.start()
    }

    fun stop() = transport.stop()

    fun refresh() = _state.update {
        it.copy(
            permissionsGranted = BlePermissions.granted(getApplication()),
            locationMissing = BlePermissions.locationMissing(getApplication()),
        )
    }

    fun onDraftChange(text: String) = _state.update { it.copy(draft = text, notice = null) }

    fun send() {
        val current = _state.value
        val link = current.link as? LinkState.Connected ?: return
        when (val encoded = TextMessage.encode(current.draft, link.mtu)) {
            is TextMessage.Encoded.Ready -> {
                _state.update { it.copy(draft = "", notice = null) }
                transport.send(encoded.bytes)
            }
            is TextMessage.Encoded.TooLong -> notice(
                "El mensaje es muy largo: ocupa ${encoded.sizeBytes} bytes " +
                    "y entran ${encoded.maxBytes}. No se envió.",
            )
            TextMessage.Encoded.Empty -> Unit
        }
    }

    override fun onCleared() = transport.stop()

    private fun notice(text: String) = _state.update { it.copy(notice = text) }

    private fun addMessage(text: String, mine: Boolean) = _state.update {
        it.copy(messages = it.messages + ChatMessage(nextMessageId++, text, mine))
    }
}
