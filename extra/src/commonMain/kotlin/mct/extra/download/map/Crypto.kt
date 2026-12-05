package mct.extra.download.map

import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.DelicateCryptographyApi
import dev.whyoleg.cryptography.algorithms.AES
import kotlinx.io.Buffer
import kotlinx.io.RawSink

@OptIn(DelicateCryptographyApi::class)
internal fun aesCbcDecrypt(key: ByteArray, iv: ByteArray, data: ByteArray): ByteArray =
    CryptographyProvider.Default.get(AES.CBC)
        .keyDecoder()
        .decodeFromByteArrayBlocking(AES.Key.Format.RAW, key)
        .cipher(padding = false)
        .decryptWithIvBlocking(iv, data)

@OptIn(DelicateCryptographyApi::class)
internal fun aesEcbDecrypt(key: ByteArray, data: ByteArray): ByteArray =
    CryptographyProvider.Default.get(AES.ECB)
        .keyDecoder()
        .decodeFromByteArrayBlocking(AES.Key.Format.RAW, key)
        .cipher(padding = false)
        .decryptBlocking(data)

@OptIn(DelicateCryptographyApi::class)
internal fun aesCtrDecryptingSink(key: ByteArray, iv: ByteArray, sink: RawSink): RawSink =
    CryptographyProvider.Default.get(AES.CTR)
        .keyDecoder()
        .decodeFromByteArrayBlocking(AES.Key.Format.RAW, key)
        .cipher()
        .decryptingSinkWithIv(iv, sink)

internal class NonClosingRawSink(private val delegate: RawSink) : RawSink {
    override fun write(source: Buffer, byteCount: Long) = delegate.write(source, byteCount)

    override fun flush() = delegate.flush()

    override fun close() {
        delegate.flush()
    }
}
