package io.github.mateoalzari.blu.app

import android.app.Application
import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.goterl.lazysodium.LazySodiumAndroid
import com.goterl.lazysodium.SodiumAndroid
import io.github.mateoalzari.blu.protocol.BleProtocol
import io.github.mateoalzari.blu.protocol.ConnectionId
import io.github.mateoalzari.blu.protocol.Crypto
import io.github.mateoalzari.blu.protocol.Fragmenter
import io.github.mateoalzari.blu.protocol.Packet
import io.github.mateoalzari.blu.protocol.PacketFactory
import io.github.mateoalzari.blu.protocol.PeerId
import io.github.mateoalzari.blu.protocol.PeerSession
import io.github.mateoalzari.blu.protocol.SodiumCrypto
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ChatMessage(val id: Long, val text: String, val mine: Boolean)

data class ChatUiState(
    val ownId: PeerId,
    val permissionsGranted: Boolean = false,
    val locationMissing: Boolean = false,
    val link: LinkState = LinkState.Stopped,
    /** Se conoce recién cuando llega el anuncio del otro teléfono con una firma válida. */
    val peerId: PeerId? = null,
    val messages: List<ChatMessage> = emptyList(),
    val draft: String = "",
    val notice: String? = null,
) {
    val connected: Boolean get() = link is LinkState.Connected
    val draftBytes: Int get() = PacketFactory.sizeBytes(draft)
}

class ChatViewModel(application: Application) : AndroidViewModel(application) {
    private val crypto: Crypto =
        LazySodiumAndroid(SodiumAndroid()).let { SodiumCrypto(sign = it, hash = it) }
    private val identity = IdentityStore(application, crypto).loadOrCreate()
    private val packets = PacketFactory(identity, crypto, clockMs = System::currentTimeMillis)

    private val _state = MutableStateFlow(ChatUiState(ownId = identity.peerId))
    val state: StateFlow<ChatUiState> = _state.asStateFlow()

    private var session = PeerSession(crypto)
    private var announcing: Job? = null

    private var nextMessageId = 0L
    private var nextSendId = 0L

    /** Textos que esperan que el Bluetooth termine de mandarlos, por número de envío. */
    private val textsInFlight = mutableMapOf<Long, String>()

    private val transport = BleTransport(
        context = application,
        ownId = ConnectionId.random(),
        listener = object : BleTransport.Listener {
            override fun onState(state: LinkState) = onLinkState(state)

            override fun onReceived(bytes: ByteArray) =
                onEvent(session.receive(bytes, SystemClock.elapsedRealtime()))

            override fun onSent(sendId: Long) {
                textsInFlight.remove(sendId)?.let { addMessage(it, mine = true) }
            }

            override fun onSendFailed(sendId: Long) {
                textsInFlight.remove(sendId)?.let { notice("No se pudo enviar: “$it”") }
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
        if (!current.connected) return
        when (val result = packets.publicMessage(current.draft)) {
            is PacketFactory.TextResult.Ready -> {
                _state.update { it.copy(draft = "", notice = null) }
                sendPacket(result.packet, text = current.draft)
            }
            is PacketFactory.TextResult.TooLong -> notice(
                "El mensaje es muy largo: ocupa ${result.sizeBytes} bytes " +
                    "y entran ${result.maxBytes}. No se envió.",
            )
            PacketFactory.TextResult.Empty -> Unit
        }
    }

    override fun onCleared() = transport.stop()

    private fun onLinkState(link: LinkState) {
        announcing?.cancel()
        // Cada conexión empieza de cero: el vecino nuevo puede ser otra persona.
        session = PeerSession(crypto)
        _state.update { it.copy(link = link, peerId = null) }
        if (link is LinkState.Connected) {
            announcing = viewModelScope.launch {
                while (true) {
                    sendPacket(packets.announcement())
                    delay(ANNOUNCEMENT_INTERVAL_MS)
                }
            }
        }
    }

    private fun sendPacket(packet: Packet, text: String? = null) {
        val link = _state.value.link as? LinkState.Connected ?: return
        val writes = Fragmenter.split(packet, BleProtocol.maxPayloadBytes(link.mtu))
        if (writes == null) {
            notice("La conexión no permite mandar esto: el MTU es muy chico (${link.mtu}).")
            return
        }
        val id = nextSendId++
        if (text != null) textsInFlight[id] = text
        transport.send(id, writes)
    }

    private fun onEvent(event: PeerSession.Event) {
        when (event) {
            is PeerSession.Event.Announced -> _state.update { it.copy(peerId = event.peer) }
            is PeerSession.Event.Message -> addMessage(event.text, mine = false)
            is PeerSession.Event.Rejected -> {
                Log.w(TAG, "Se descartó un paquete: ${event.reason}")
                notice(
                    when (event.reason) {
                        PeerSession.Reason.MALFORMED ->
                            "Llegó algo que no se pudo leer. Fijate que los dos teléfonos " +
                                "tengan la misma versión de Blu."
                        PeerSession.Reason.BAD_SIGNATURE,
                        PeerSession.Reason.UNKNOWN_SENDER,
                        -> "Se descartó un mensaje porque no se pudo verificar quién lo mandó."
                    },
                )
            }
            PeerSession.Event.Incomplete, PeerSession.Event.Ignored -> Unit
        }
    }

    private fun notice(text: String) = _state.update { it.copy(notice = text) }

    private fun addMessage(text: String, mine: Boolean) = _state.update {
        it.copy(messages = it.messages + ChatMessage(nextMessageId++, text, mine))
    }

    private companion object {
        const val TAG = "BluChat"
        const val ANNOUNCEMENT_INTERVAL_MS = 60_000L
    }
}
