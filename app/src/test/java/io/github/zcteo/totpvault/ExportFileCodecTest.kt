package io.github.zcteo.totpvault

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class ExportFileCodecTest {

    private val password = "Abc123!@#".toCharArray()
    private val uris = listOf(
        "otpauth://totp/Acme:alice?secret=JBSWY3DPEHPK3PXP&issuer=Acme",
        "otpauth://totp/GitHub:bob?secret=JBSWY3DPEHPK3PXP&issuer=GitHub&algorithm=SHA256&digits=8&period=60"
    )

    @Test
    fun passwordRulesAllowOnlyVisibleAsciiAndMinimumLength() {
        assertTrue(PasswordRules.isAllowedCharacter('A'))
        assertTrue(PasswordRules.isAllowedCharacter('z'))
        assertTrue(PasswordRules.isAllowedCharacter('0'))
        assertTrue(PasswordRules.isAllowedCharacter('!'))
        assertTrue(PasswordRules.isAllowedCharacter('~'))
        assertFalse(PasswordRules.isAllowedCharacter(' '))
        assertFalse(PasswordRules.isAllowedCharacter('\t'))
        assertFalse(PasswordRules.isAllowedCharacter('\n'))
        assertFalse(PasswordRules.isAllowedCharacter('\u007F'))
        assertFalse(PasswordRules.isAllowedCharacter('中'))
        assertFalse(PasswordRules.isAllowedCharacter('\uD83D'))

        assertEquals(PasswordRules.Error.EMPTY, PasswordRules.validate(""))
        assertEquals(PasswordRules.Error.TOO_SHORT, PasswordRules.validate("Abc123!"))
        assertEquals(PasswordRules.Error.INVALID_CHARACTER, PasswordRules.validate("Abc 123!@#"))
        assertEquals(PasswordRules.Error.INVALID_CHARACTER, PasswordRules.validate("Abc123!@#\t"))
        assertEquals(PasswordRules.Error.INVALID_CHARACTER, PasswordRules.validate("中文Abc123!"))
        assertEquals(PasswordRules.Error.INVALID_CHARACTER, PasswordRules.validate("Abc123!@😀"))
        assertEquals(null, PasswordRules.validate("Abc123!@#"))
        assertEquals(null, PasswordRules.validate("aA0!~_-+"))
    }

    @Test
    fun pbkdf2MatchesKnownSha256Vector() {
        val key = ExportFileCodec.deriveKey("password".toCharArray(), "salt".toByteArray(), 2)
        assertEquals(
            "ae4d0c95af6b46d32d0adff928f06dd02a303f8ef3c251dfd6e2d85a95474c43",
            key.toHex()
        )
    }

    @Test
    fun plaintextJsonRoundTripWithWhitespaceAndEscapes() {
        val input = listOf("otpauth://totp/Acme:alice?secret=JBSWY3DPEHPK3PXP&issuer=Acme")
        val compact = ExportFileCodec.buildPlaintextJson(input)
        val pretty = """
            {
              "format": "totp-vault-export",
              "version": 1,
              "encrypted": false,
              "uris": [
                "otpauth://totp/Acme:alice?secret=JBSWY3DPEHPK3PXP&issuer=Acme"
              ]
            }
        """.trimIndent()
        val fromCompact = ExportFileCodec.parse(compact) as ExportFileCodec.ParsedFile.Plain
        val fromPretty = ExportFileCodec.parse(pretty) as ExportFileCodec.ParsedFile.Plain
        assertEquals(input.joinToString("\n"), fromCompact.text)
        assertEquals(input.joinToString("\n"), fromPretty.text)

        val escaped = ExportFileCodec.buildPlaintextJson(listOf("a\"b\\c\nline"))
        val parsedEscaped = ExportFileCodec.parse(escaped) as ExportFileCodec.ParsedFile.Plain
        assertEquals("a\"b\\c\nline", parsedEscaped.text)
    }

    @Test
    fun encryptedJsonRoundTripAndNoPlaintextMetadata() {
        val json = ExportFileCodec.buildEncryptedJson(uris, password)
        assertFalse(json.contains("JBSWY3DPEHPK3PXP"))
        assertFalse(json.contains("Acme"))
        assertFalse(json.contains("\"cipher\":"))
        assertFalse(json.contains("\"kdf\":"))
        assertFalse(json.contains("\"iterations\":"))
        assertTrue(json.contains("\"encrypted\":true"))
        assertTrue(json.contains("\"salt\":"))
        assertTrue(json.contains("\"iv\":"))
        assertTrue(json.contains("\"ciphertext\":"))

        val parsed = ExportFileCodec.parse(json) as ExportFileCodec.ParsedFile.Encrypted
        assertEquals(16, parsed.salt.size)
        assertEquals(12, parsed.iv.size)
        assertTrue(parsed.ciphertext.size >= 16)
        assertEquals(uris.joinToString("\n"), ExportFileCodec.decrypt(parsed, password))

        val wrong = assertThrows(ExportFileCodec.ExportFileException::class.java) {
            ExportFileCodec.decrypt(parsed, "Wrong123!@#".toCharArray())
        }
        assertEquals(ExportFileCodec.Error.DECRYPT_FAILED, wrong.error)
    }

    @Test
    fun parseRejectsUnsupportedVersionExtraFieldsAndMalformedContent() {
        val plain = ExportFileCodec.buildPlaintextJson(uris)
        val version2 = plain.replace("\"version\":1", "\"version\":2")
        val versionError = assertThrows(ExportFileCodec.ExportFileException::class.java) {
            ExportFileCodec.parse(version2)
        }
        assertEquals(ExportFileCodec.Error.UNSUPPORTED_VERSION, versionError.error)

        val extra = plain.replace("}", ",\"iterations\":600000}")
        val extraError = assertThrows(ExportFileCodec.ExportFileException::class.java) {
            ExportFileCodec.parse(extra)
        }
        assertEquals(ExportFileCodec.Error.INVALID_CONTENT, extraError.error)

        val wrongFormat = plain.replace("totp-vault-export", "other-export")
        val formatError = assertThrows(ExportFileCodec.ExportFileException::class.java) {
            ExportFileCodec.parse(wrongFormat)
        }
        assertEquals(ExportFileCodec.Error.INVALID_FORMAT, formatError.error)

        val shortSalt = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(15))
        val shortSaltJson = "{\"format\":\"totp-vault-export\",\"version\":1,\"encrypted\":true," +
            "\"salt\":\"$shortSalt\",\"iv\":\"AAAAAAAAAAAAAAAA\",\"ciphertext\":\"AAAAAAAAAAAAAAAAAAAAAA\"}"
        val saltError = assertThrows(ExportFileCodec.ExportFileException::class.java) {
            ExportFileCodec.parse(shortSaltJson)
        }
        assertEquals(ExportFileCodec.Error.INVALID_CONTENT, saltError.error)

        assertThrows(ExportFileCodec.ExportFileException::class.java) {
            ExportFileCodec.parse("{\"format\":\"totp-vault-export\",\"version\":1}")
        }
        assertThrows(ExportFileCodec.ExportFileException::class.java) {
            ExportFileCodec.parse("{\"format\":\"totp-vault-export\",\"version\":1,\"encrypted\":false,\"uris\":[],} ")
        }
    }

    @Test
    fun aesGcmRejectsTamperedCiphertext() {
        val salt = ByteArray(16) { it.toByte() }
        val iv = ByteArray(12) { it.toByte() }
        val plain = "otpauth://totp/Acme:alice?secret=JBSWY3DPEHPK3PXP".toByteArray()
        val ciphertext = ExportFileCodec.encryptBytes(plain, password, salt, iv, 2)
        assertArrayEquals(plain, ExportFileCodec.decryptBytes(ciphertext, password, salt, iv, 2))
        val tampered = ciphertext.copyOf()
        tampered[tampered.lastIndex] = (tampered[tampered.lastIndex].toInt() xor 0x01).toByte()
        assertThrows(Exception::class.java) {
            ExportFileCodec.decryptBytes(tampered, password, salt, iv, 2)
        }
    }

    private fun ByteArray.toHex(): String = joinToString("") {
        (it.toInt() and 0xFF).toString(16).padStart(2, '0')
    }
}
