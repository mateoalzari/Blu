package io.github.mateoalzari.blu.protocol

/** Constantes del transporte definidas en docs/protocolo.md. */
object BleProtocol {
    const val SERVICE_UUID = "0e872533-2c8c-4d6f-a36c-ee68d0b3a35b"
    const val DATA_CHARACTERISTIC_UUID = "f968de51-3a4b-431f-994a-9020c1ddc5b4"

    /** MTU que pide el central al conectarse. */
    const val REQUESTED_MTU = 512

    /** MTU de BLE mientras no se negocia otro. */
    const val DEFAULT_MTU = 23

    /** Máximo que BLE permite para el valor de una característica. */
    const val MAX_ATTRIBUTE_BYTES = 512

    private const val ATT_HEADER_BYTES = 3

    /** Bytes que entran en una sola escritura o notificación con el MTU negociado. */
    fun maxPayloadBytes(mtu: Int): Int {
        require(mtu >= DEFAULT_MTU) { "MTU inválido: $mtu" }
        return minOf(mtu - ATT_HEADER_BYTES, MAX_ATTRIBUTE_BYTES)
    }
}
