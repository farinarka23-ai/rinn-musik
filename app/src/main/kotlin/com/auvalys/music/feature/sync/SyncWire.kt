package com.auvalys.music.feature.sync

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** The PC closed the connection, or sent a frame that does not authenticate (treated the same way). */
class PcClosedException(message: String, cause: Throwable? = null) : IOException(message, cause)

/** A frame or message that breaks the sync protocol. */
class SyncProtocolException(message: String) : IOException(message)

/**
 * One encrypted message channel over the TCP socket, shared format with the Windows app (still named Auralys):
 * every message is JSON text, gzipped, then AES-256-GCM encrypted with the QR key (random 12-byte IV, 16-byte tag,
 * associated data = "auralys-sync-v1" + direction byte + 8-byte big-endian message counter per direction). On the wire a
 * frame is a 4-byte big-endian length followed by IV + ciphertext + tag.
 */
class SyncWire(input: InputStream, private val output: OutputStream, key: ByteArray) {
    private val input = DataInputStream(input)
    private val key = SecretKeySpec(key.copyOf(), "AES")
    private val random = SecureRandom()
    private var sent = 0L
    private var received = 0L

    fun send(json: String) {
        val packed = gzip(json.toByteArray(Charsets.UTF_8))
        val iv = ByteArray(IV_BYTES).also(random::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        cipher.updateAAD(aad(PHONE_TO_PC, sent))
        val sealed = cipher.doFinal(packed)
        val length = iv.size + sealed.size
        if (length > MAX_FRAME) throw SyncProtocolException("message too large")
        output.write(ByteBuffer.allocate(4).putInt(length).array())
        output.write(iv)
        output.write(sealed)
        output.flush()
        sent++
    }

    /**
     * Reads the next message; throws [PcClosedException] when the PC closed the socket or a frame is not authentic. A frame
     * longer than [maxFrame] bytes, or a message that unpacks to more than [maxMessage] bytes, is refused (SEC-20): the
     * caps of the PC's small answers (hello) are far below those of a snapshot.
     */
    fun receive(maxFrame: Int = MAX_FRAME, maxMessage: Long = MAX_MESSAGE): String {
        val length =
            try {
                input.readInt()
            } catch (e: EOFException) {
                throw PcClosedException("closed", e)
            }
        // checked before anything is allocated: the length comes from the network
        if (length < IV_BYTES + TAG_BITS / 8 || length > maxFrame) throw SyncProtocolException("bad frame length")
        val frame = ByteArray(length)
        try {
            input.readFully(frame)
        } catch (e: EOFException) {
            throw PcClosedException("closed inside a frame", e)
        }
        val plain =
            try {
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, frame, 0, IV_BYTES))
                cipher.updateAAD(aad(PC_TO_PHONE, received))
                cipher.doFinal(frame, IV_BYTES, frame.size - IV_BYTES)
            } catch (e: GeneralSecurityException) {
                // a replayed, reordered or tampered frame (or a wrong key) ends the session like a closed socket
                throw PcClosedException("frame did not authenticate", e)
            }
        received++
        return String(gunzip(plain, maxMessage), Charsets.UTF_8)
    }

    companion object {
        const val IV_BYTES = 12
        const val TAG_BITS = 128
        /**
         * The longest frame (IV + ciphertext + tag, gzipped JSON) taken in or sent, and the longest message it may unpack
         * to. Measured on made-up libraries with random ids (the worst case for gzip): 30,000 songs, 10,000 liked, 300
         * playlists of 150 songs and 200,000 plays give 23 MB of JSON and a 9.5 MB frame; 60,000 songs and 500,000 plays
         * give 51 MB and 21 MB. The caps (32 MB frame, 96 MB message) sit about 1.5 times above that extreme; before
         * SEC-20 they were 64 MB and 256 MB. A phone with 1 GB of memory could be killed by a 256 MB message.
         */
        const val MAX_FRAME = 32 * 1024 * 1024
        const val MAX_MESSAGE = 96L * 1024 * 1024

        /** The PC's first answer (hello_ok or an error) is a few hundred bytes: one megabyte is far above it. */
        const val HELLO_MAX_FRAME = 1024 * 1024
        const val HELLO_MAX_MESSAGE = 1024L * 1024
        const val PHONE_TO_PC: Byte = 0x01
        const val PC_TO_PHONE: Byte = 0x02
        // wire name shared with the PC app: part of every frame's authentication, so it never changes on one side only
        private val LABEL = "auralys-sync-v1".toByteArray(Charsets.US_ASCII)

        fun aad(direction: Byte, counter: Long): ByteArray =
            ByteBuffer.allocate(LABEL.size + 1 + 8).put(LABEL).put(direction).putLong(counter).array()

        fun gzip(bytes: ByteArray): ByteArray {
            val out = ByteArrayOutputStream(bytes.size / 4 + 64)
            GZIPOutputStream(out).use { it.write(bytes) }
            return out.toByteArray()
        }

        /** Unpacks gzip data, refusing anything that grows beyond [max] (by default [MAX_MESSAGE]). */
        fun gunzip(bytes: ByteArray, max: Long = MAX_MESSAGE): ByteArray {
            val out = ByteArrayOutputStream(minOf(bytes.size.toLong() * 4, 8L * 1024 * 1024, max).toInt() + 64)
            try {
                GZIPInputStream(bytes.inputStream()).use { gz ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val n = gz.read(buffer)
                        if (n < 0) break
                        total += n
                        if (total > max) throw SyncProtocolException("message too large")
                        out.write(buffer, 0, n)
                    }
                }
            } catch (e: SyncProtocolException) {
                throw e
            } catch (e: IOException) {
                throw SyncProtocolException("message is not gzip data")
            }
            return out.toByteArray()
        }
    }
}
