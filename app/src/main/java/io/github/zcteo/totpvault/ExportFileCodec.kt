package io.github.zcteo.totpvault

import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * 导出文件编解码：
 * - 明文：{"format":"totp-vault-export","version":1,"encrypted":false,"uris":[...]}
 * - 加密：{"format":"totp-vault-export","version":1,"encrypted":true,"salt":"...","iv":"...","ciphertext":"..."}
 *
 * 算法参数由 version=1 固定映射到本类内置常量，不写入文件：
 * PBKDF2WithHmacSHA256 / 600000 次 / 16 字节盐 / AES-256-GCM / 12 字节 IV / 128 位标签。
 */
object ExportFileCodec {
    const val FORMAT = "totp-vault-export"
    const val VERSION = 1
    const val MAX_FILE_BYTES = 10 * 1024 * 1024

    private const val KDF_ALGORITHM = "PBKDF2WithHmacSHA256"
    private const val CIPHER_TRANSFORMATION = "AES/GCM/NoPadding"
    private const val KDF_ITERATIONS = 600_000
    private const val KEY_BITS = 256
    private const val SALT_SIZE = 16
    private const val IV_SIZE = 12
    private const val TAG_BITS = 128
    private const val GCM_TAG_SIZE = 16
    private const val AAD_PREFIX = "totp-vault-export-v1|AES-256-GCM|PBKDF2-HMAC-SHA256"

    private val plainKeys = setOf("format", "version", "encrypted", "uris")
    private val encryptedKeys = setOf("format", "version", "encrypted", "salt", "iv", "ciphertext")
    private val secureRandom = SecureRandom()

    enum class Error {
        INVALID_FORMAT,
        UNSUPPORTED_VERSION,
        INVALID_CONTENT,
        DECRYPT_FAILED
    }

    class ExportFileException(val error: Error) : Exception()

    sealed class ParsedFile {
        data class Plain(val text: String) : ParsedFile()
        data class Encrypted(
            val salt: ByteArray,
            val iv: ByteArray,
            val ciphertext: ByteArray
        ) : ParsedFile()
    }

    fun buildPlaintextJson(uris: List<String>): String {
        require(uris.isNotEmpty()) { "uris must not be empty" }
        val sb = StringBuilder()
        sb.append("{\"format\":\"").append(FORMAT).append("\",")
        sb.append("\"version\":").append(VERSION).append(',')
        sb.append("\"encrypted\":false,\"uris\":[")
        uris.forEachIndexed { index, uri ->
            if (index > 0) sb.append(',')
            appendJsonString(sb, uri)
        }
        sb.append("]}")
        return sb.toString()
    }

    fun buildEncryptedJson(uris: List<String>, password: CharArray): String {
        require(uris.isNotEmpty()) { "uris must not be empty" }
        val salt = randomBytes(SALT_SIZE)
        val iv = randomBytes(IV_SIZE)
        val plain = uris.joinToString("\n").toByteArray(Charsets.UTF_8)
        val ciphertext = encryptBytes(plain, password, salt, iv, KDF_ITERATIONS)
        val saltText = encodeBase64Url(salt)
        val ivText = encodeBase64Url(iv)
        val cipherText = encodeBase64Url(ciphertext)
        return "{" +
            "\"format\":\"$FORMAT\"," +
            "\"version\":$VERSION," +
            "\"encrypted\":true," +
            "\"salt\":\"$saltText\"," +
            "\"iv\":\"$ivText\"," +
            "\"ciphertext\":\"$cipherText\"" +
            "}"
    }

    fun parse(raw: String): ParsedFile {
        val root = try {
            StrictJson.parseObject(raw)
        } catch (_: Exception) {
            throw ExportFileException(Error.INVALID_CONTENT)
        }
        val format = root["format"] as? String
        if (format != FORMAT) throw ExportFileException(Error.INVALID_FORMAT)
        val version = root["version"] as? Long
            ?: throw ExportFileException(Error.INVALID_CONTENT)
        if (version != VERSION.toLong()) throw ExportFileException(Error.UNSUPPORTED_VERSION)
        val encrypted = root["encrypted"] as? Boolean
            ?: throw ExportFileException(Error.INVALID_CONTENT)

        if (!encrypted) {
            if (root.keys != plainKeys) throw ExportFileException(Error.INVALID_CONTENT)
            val rawUris = root["uris"] as? List<*>
                ?: throw ExportFileException(Error.INVALID_CONTENT)
            val uris = rawUris.map {
                it as? String ?: throw ExportFileException(Error.INVALID_CONTENT)
            }
            return ParsedFile.Plain(uris.joinToString("\n"))
        }

        if (root.keys != encryptedKeys) throw ExportFileException(Error.INVALID_CONTENT)
        val saltText = root["salt"] as? String
            ?: throw ExportFileException(Error.INVALID_CONTENT)
        val ivText = root["iv"] as? String
            ?: throw ExportFileException(Error.INVALID_CONTENT)
        val cipherText = root["ciphertext"] as? String
            ?: throw ExportFileException(Error.INVALID_CONTENT)

        val salt = try {
            decodeBase64Url(saltText)
        } catch (_: Exception) {
            throw ExportFileException(Error.INVALID_CONTENT)
        }
        val iv = try {
            decodeBase64Url(ivText)
        } catch (_: Exception) {
            throw ExportFileException(Error.INVALID_CONTENT)
        }
        val ciphertext = try {
            decodeBase64Url(cipherText)
        } catch (_: Exception) {
            throw ExportFileException(Error.INVALID_CONTENT)
        }
        if (salt.size != SALT_SIZE || iv.size != IV_SIZE || ciphertext.size < GCM_TAG_SIZE) {
            throw ExportFileException(Error.INVALID_CONTENT)
        }
        return ParsedFile.Encrypted(salt, iv, ciphertext)
    }

    fun decrypt(file: ParsedFile.Encrypted, password: CharArray): String {
        return try {
            String(
                decryptBytes(file.ciphertext, password, file.salt, file.iv, KDF_ITERATIONS),
                Charsets.UTF_8
            )
        } catch (_: Exception) {
            throw ExportFileException(Error.DECRYPT_FAILED)
        }
    }

    internal fun deriveKey(password: CharArray, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(password, salt, iterations, KEY_BITS)
        return try {
            SecretKeyFactory.getInstance(KDF_ALGORITHM).generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    internal fun encryptBytes(
        plain: ByteArray,
        password: CharArray,
        salt: ByteArray,
        iv: ByteArray,
        iterations: Int
    ): ByteArray {
        val key = deriveKey(password, salt, iterations)
        return try {
            val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, iv))
            cipher.updateAAD(aad(salt, iv, iterations))
            cipher.doFinal(plain)
        } finally {
            key.fill(0)
        }
    }

    internal fun decryptBytes(
        ciphertext: ByteArray,
        password: CharArray,
        salt: ByteArray,
        iv: ByteArray,
        iterations: Int
    ): ByteArray {
        val key = deriveKey(password, salt, iterations)
        return try {
            val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, iv))
            cipher.updateAAD(aad(salt, iv, iterations))
            cipher.doFinal(ciphertext)
        } finally {
            key.fill(0)
        }
    }

    private fun aad(salt: ByteArray, iv: ByteArray, iterations: Int): ByteArray =
        "$AAD_PREFIX|$iterations|${encodeBase64Url(salt)}|${encodeBase64Url(iv)}"
            .toByteArray(Charsets.US_ASCII)

    private fun randomBytes(size: Int): ByteArray =
        ByteArray(size).also { secureRandom.nextBytes(it) }

    private fun encodeBase64Url(bytes: ByteArray): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    private fun decodeBase64Url(value: String): ByteArray {
        if (value.isEmpty()) throw IllegalArgumentException("empty base64")
        val bytes = Base64.getUrlDecoder().decode(value)
        if (Base64.getUrlEncoder().withoutPadding().encodeToString(bytes) != value) {
            throw IllegalArgumentException("non-canonical base64")
        }
        return bytes
    }

    private fun appendJsonString(sb: StringBuilder, value: String) {
        sb.append('"')
        for (ch in value) {
            when (ch) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> {
                    if (ch.code < 0x20) {
                        sb.append("\\u").append(ch.code.toString(16).padStart(4, '0'))
                    } else {
                        sb.append(ch)
                    }
                }
            }
        }
        sb.append('"')
    }

    /** 只支持本文件格式用到的扁平 JSON：对象值可以是字符串、布尔、整数或字符串数组。 */
    private object StrictJson {
        fun parseObject(raw: String): Map<String, Any> {
            val parser = Parser(raw)
            val value = parser.readObject()
            parser.skipWhitespace()
            if (!parser.atEnd()) throw JsonFormatException()
            return value
        }

        private class Parser(private val source: String) {
            private var index = 0

            fun skipWhitespace() {
                while (index < source.length) {
                    when (source[index]) {
                        ' ', '\t', '\r', '\n' -> index++
                        else -> return
                    }
                }
            }

            fun atEnd(): Boolean = index >= source.length

            fun readObject(): Map<String, Any> {
                skipWhitespace()
                expect('{')
                skipWhitespace()
                val result = LinkedHashMap<String, Any>()
                if (peek() == '}') {
                    index++
                    return result
                }
                while (true) {
                    skipWhitespace()
                    if (peek() != '"') throw JsonFormatException()
                    val key = readString()
                    skipWhitespace()
                    expect(':')
                    skipWhitespace()
                    val value = readValue()
                    if (result.containsKey(key)) throw JsonFormatException()
                    result[key] = value
                    skipWhitespace()
                    when (peek()) {
                        ',' -> {
                            index++
                            skipWhitespace()
                            if (peek() == '}') throw JsonFormatException()
                        }
                        '}' -> {
                            index++
                            return result
                        }
                        else -> throw JsonFormatException()
                    }
                }
            }

            private fun readValue(): Any = when (peek()) {
                '"' -> readString()
                '[' -> readStringArray()
                't' -> {
                    expectWord("true")
                    true
                }
                'f' -> {
                    expectWord("false")
                    false
                }
                '-', in '0'..'9' -> readInteger()
                else -> throw JsonFormatException()
            }

            private fun readStringArray(): List<String> {
                expect('[')
                skipWhitespace()
                val result = ArrayList<String>()
                if (peek() == ']') {
                    index++
                    return result
                }
                while (true) {
                    skipWhitespace()
                    if (peek() != '"') throw JsonFormatException()
                    result.add(readString())
                    skipWhitespace()
                    when (peek()) {
                        ',' -> {
                            index++
                            skipWhitespace()
                            if (peek() == ']') throw JsonFormatException()
                        }
                        ']' -> {
                            index++
                            return result
                        }
                        else -> throw JsonFormatException()
                    }
                }
            }

            private fun readString(): String {
                expect('"')
                val sb = StringBuilder()
                while (index < source.length) {
                    val ch = source[index++]
                    when {
                        ch == '"' -> return sb.toString()
                        ch == '\\' -> {
                            if (index >= source.length) throw JsonFormatException()
                            when (val escaped = source[index++]) {
                                '"' -> sb.append('"')
                                '\\' -> sb.append('\\')
                                '/' -> sb.append('/')
                                'b' -> sb.append('\b')
                                'f' -> sb.append('\u000C')
                                'n' -> sb.append('\n')
                                'r' -> sb.append('\r')
                                't' -> sb.append('\t')
                                'u' -> {
                                    if (index + 4 > source.length) throw JsonFormatException()
                                    val hex = source.substring(index, index + 4)
                                    if (hex.any { it !in '0'..'9' && it !in 'a'..'f' && it !in 'A'..'F' }) {
                                        throw JsonFormatException()
                                    }
                                    sb.append(hex.toInt(16).toChar())
                                    index += 4
                                }
                                else -> throw JsonFormatException()
                            }
                        }
                        ch.code < 0x20 -> throw JsonFormatException()
                        else -> sb.append(ch)
                    }
                }
                throw JsonFormatException()
            }

            private fun readInteger(): Long {
                val start = index
                if (peek() == '-') index++
                val digitsStart = index
                while (index < source.length && source[index] in '0'..'9') index++
                if (digitsStart == index) throw JsonFormatException()
                val text = source.substring(start, index)
                if (text.length > 1 && text[0] == '0') throw JsonFormatException()
                if (text.startsWith("-0")) throw JsonFormatException()
                return text.toLongOrNull() ?: throw JsonFormatException()
            }

            private fun expect(expected: Char) {
                if (peek() != expected) throw JsonFormatException()
                index++
            }

            private fun peek(): Char {
                if (index >= source.length) throw JsonFormatException()
                return source[index]
            }

            private fun expectWord(word: String) {
                if (!source.startsWith(word, index)) throw JsonFormatException()
                index += word.length
            }
        }

        private class JsonFormatException : Exception()
    }
}
