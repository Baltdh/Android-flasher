package com.pocketflasher.android

import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.CancellationException

/** O que a extensão do arquivo permite concluir sobre a imagem escolhida. */
internal enum class ImageKind {
    DISK_IMAGE, COMPRESSED, UNKNOWN;

    companion object {
        private val disk = setOf("img", "iso", "raw", "bin")
        private val compressed = setOf("zip", "7z", "xz", "gz", "bz2", "zst", "rar")

        fun fromName(name: String): ImageKind =
            when (name.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
                in disk -> DISK_IMAGE
                in compressed -> COMPRESSED
                else -> UNKNOWN
            }
    }
}

/** Leitura e cópia em fluxo; nada aqui depende do Android. */
internal object ImageFiles {
    private const val BUFFER_SIZE = 1024 * 1024

    /** Maior arquivo que um cartão formatado em FAT32 aceita. */
    const val FAT32_MAX_FILE_SIZE = 4L * 1024 * 1024 * 1024 - 1

    class Digested(val bytes: Long, val sha256: String)

    /**
     * Lê [input] até o fim calculando o SHA-256 e, se houver [output], copia os mesmos bytes.
     * Não fecha os fluxos. Lança [CancellationException] quando [isCancelled] passa a ser true.
     */
    fun digest(
        input: InputStream,
        output: OutputStream? = null,
        isCancelled: () -> Boolean = { false },
        onProgress: (Long) -> Unit = {}
    ): Digested {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(BUFFER_SIZE)
        var total = 0L
        while (true) {
            if (isCancelled()) throw CancellationException()
            val count = input.read(buffer)
            if (count < 0) break
            output?.write(buffer, 0, count)
            digest.update(buffer, 0, count)
            total += count
            onProgress(total)
        }
        output?.flush()
        return Digested(total, digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) })
    }

    fun formatSize(size: Long): String {
        if (size < 0) return "desconhecido"
        if (size < 1024) return "$size B"
        val units = arrayOf("KB", "MB", "GB", "TB")
        var value = size / 1024.0
        var index = 0
        while (value >= 1024 && index < units.lastIndex) {
            value /= 1024
            index++
        }
        return String.format(Locale.forLanguageTag("pt-BR"), "%.2f %s", value, units[index])
    }
}
