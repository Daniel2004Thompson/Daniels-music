package com.daniel.danielsmusic.data

import java.security.MessageDigest

/**
 * Produces a stable negative Long id for songs that don't come from MediaStore.
 * MediaStore ids are positive, so these never collide with local library ids.
 */
internal fun stableNegativeId(key: String): Long {
    val digest = MessageDigest.getInstance("SHA-256")
        .digest(key.toByteArray(Charsets.UTF_8))
    var value = 0L
    for (index in 0 until 8) {
        value = (value shl 8) or (digest[index].toLong() and 0xFF)
    }
    val positive = value and Long.MAX_VALUE
    return -(if (positive == 0L) 1L else positive)
}
