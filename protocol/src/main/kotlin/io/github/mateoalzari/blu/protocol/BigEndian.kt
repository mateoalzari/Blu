package io.github.mateoalzari.blu.protocol

/** Escribe los [size] bytes bajos de [value] en big-endian a partir de [offset]. */
internal fun ByteArray.putBigEndian(offset: Int, value: ULong, size: Int = 8) {
    for (i in 0 until size) this[offset + i] = (value shr (8 * (size - 1 - i))).toByte()
}

internal fun ByteArray.readBigEndian(offset: Int, size: Int = 8): ULong {
    var value = 0uL
    for (i in 0 until size) value = (value shl 8) or this[offset + i].toUByte().toULong()
    return value
}
