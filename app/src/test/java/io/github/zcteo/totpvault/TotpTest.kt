package io.github.zcteo.totpvault

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class TotpTest {

    private fun entry(
        seed: String,
        algorithm: TotpAlgorithm = TotpAlgorithm.SHA1,
        digits: Int = 8,
        period: Int = 30
    ): TotpEntry = TotpEntry(
        id = "test",
        issuer = "Issuer",
        account = "user",
        secret = Base32.encode(seed.toByteArray(Charsets.US_ASCII)),
        algorithm = algorithm,
        digits = digits,
        period = period
    )

    private val seedSha1 = "12345678901234567890"
    private val seedSha256 = "12345678901234567890123456789012"
    private val seedSha512 = "1234567890123456789012345678901234567890123456789012345678901234"

    @Test
    fun base32EncodeDecodeRoundTrip() {
        val text = "12345678901234567890"
        val encoded = Base32.encode(text.toByteArray(Charsets.US_ASCII))
        assertEquals("GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ", encoded)
        assertEquals(text, String(Base32.decode(encoded), Charsets.US_ASCII))
        assertEquals(encoded, Base32.decode("gezd gnbv gy3t qojq gezd gnbv gy3t qojq==").let { Base32.encode(it) })
    }

    @Test
    fun base32Normalize() {
        assertEquals("JBSWY3DPEHPK3PXP", Base32.normalize("jbswy3dpehpk3pxp"))
        assertEquals("JBSWY3DPEHPK3PXP", Base32.normalize("JBSW Y3DP EHPK 3PXP"))
        assertNull(Base32.normalize("not-base32-0189"))
        assertNull(Base32.normalize("   "))
        assertThrows(IllegalArgumentException::class.java) { Base32.decode("A1") }
        assertTrue(Base32.decode("JBSWY3DPEHPK3PXP").isNotEmpty())
    }

    @Test
    fun rfc6238Sha1Vectors() {
        val times = longArrayOf(59, 1111111109, 1111111111, 1234567890, 2000000000, 20000000000)
        val expected = listOf("94287082", "07081804", "14050471", "89005924", "69279037", "65353130")
        val e = entry(seedSha1, TotpAlgorithm.SHA1)
        times.forEachIndexed { i, t -> assertEquals(expected[i], TotpGenerator.code(e, t)) }
    }

    @Test
    fun rfc6238Sha256Vectors() {
        val times = longArrayOf(59, 1111111109, 1111111111, 1234567890, 2000000000, 20000000000)
        val expected = listOf("46119246", "68084774", "67062674", "91819424", "90698825", "77737706")
        val e = entry(seedSha256, TotpAlgorithm.SHA256)
        times.forEachIndexed { i, t -> assertEquals(expected[i], TotpGenerator.code(e, t)) }
    }

    @Test
    fun rfc6238Sha512Vectors() {
        val times = longArrayOf(59, 1111111109, 1111111111, 1234567890, 2000000000, 20000000000)
        val expected = listOf("90693936", "25091201", "99943326", "93441116", "38618901", "47863826")
        val e = entry(seedSha512, TotpAlgorithm.SHA512)
        times.forEachIndexed { i, t -> assertEquals(expected[i], TotpGenerator.code(e, t)) }
    }

    @Test
    fun sixDigitCodeIsPaddedToLength() {
        val e = entry("12345678901234567890", TotpAlgorithm.SHA1, digits = 6)
        val code = TotpGenerator.code(e, 1111111110)
        assertEquals(6, code.length)
        assertTrue(code.all { it in '0'..'9' })
    }

    @Test
    fun remainingSeconds() {
        val e = entry(seedSha1, period = 30)
        assertEquals(30, TotpGenerator.remainingSeconds(e, 0))
        assertEquals(30, TotpGenerator.remainingSeconds(e, 30))
        assertEquals(1, TotpGenerator.remainingSeconds(e, 29))
        assertEquals(15, TotpGenerator.remainingSeconds(e, 15))
        assertEquals(30, TotpGenerator.remainingSeconds(e, 1_000_000_000L * 30))
    }

    @Test
    fun otpauthRoundTrip() {
        val e = TotpEntry(
            id = "id1",
            issuer = "GitHub Co",
            account = "user+tag@example.com",
            secret = "JBSWY3DPEHPK3PXP",
            algorithm = TotpAlgorithm.SHA256,
            digits = 8,
            period = 60
        )
        val uri = OtpauthUri.build(e)
        assertTrue(uri.startsWith("otpauth://totp/"))
        val parsed = OtpauthUri.parse(uri)
        assertEquals(e.issuer, parsed.issuer)
        assertEquals(e.account, parsed.account)
        assertEquals(e.secret, parsed.secret)
        assertEquals(e.algorithm, parsed.algorithm)
        assertEquals(e.digits, parsed.digits)
        assertEquals(e.period, parsed.period)
    }

    @Test
    fun otpauthBuildOmitsDefaultParams() {
        val e = TotpEntry(
            id = "id2",
            issuer = "Acme",
            account = "user",
            secret = "JBSWY3DPEHPK3PXP",
            algorithm = TotpAlgorithm.SHA1,
            digits = 6,
            period = 30
        )
        val uri = OtpauthUri.build(e)
        assertEquals("otpauth://totp/Acme:user?secret=JBSWY3DPEHPK3PXP&issuer=Acme", uri)
        val parsed = OtpauthUri.parse(uri)
        assertEquals(TotpAlgorithm.SHA1, parsed.algorithm)
        assertEquals(6, parsed.digits)
        assertEquals(30, parsed.period)

        val onlyDigits = OtpauthUri.build(e.copy(digits = 8))
        assertTrue(onlyDigits.contains("digits=8"))
        assertFalse(onlyDigits.contains("algorithm="))
        assertFalse(onlyDigits.contains("period="))

        val custom = OtpauthUri.build(e.copy(algorithm = TotpAlgorithm.SHA256, digits = 8, period = 60))
        assertTrue(custom.contains("algorithm=SHA256"))
        assertTrue(custom.contains("digits=8"))
        assertTrue(custom.contains("period=60"))
    }

    @Test
    fun otpauthParseGoogleStyle() {
        val parsed = OtpauthUri.parse(
            "otpauth://totp/ACME%20Co:john.doe@email.com?secret=HXDMVJECJJWSRB3HWIZR4IFUGFTMXBOZ&issuer=ACME%20Co&algorithm=SHA1&digits=6&period=30"
        )
        assertEquals("ACME Co", parsed.issuer)
        assertEquals("john.doe@email.com", parsed.account)
        assertEquals("HXDMVJECJJWSRB3HWIZR4IFUGFTMXBOZ", parsed.secret)
        assertEquals(TotpAlgorithm.SHA1, parsed.algorithm)
        assertEquals(6, parsed.digits)
        assertEquals(30, parsed.period)
    }

    @Test
    fun otpauthParseDefaultsAndErrors() {
        val parsed = OtpauthUri.parse("otpauth://totp/onlyaccount?secret=JBSWY3DPEHPK3PXP")
        assertEquals("", parsed.issuer)
        assertEquals("onlyaccount", parsed.account)
        assertEquals(TotpAlgorithm.SHA1, parsed.algorithm)
        assertEquals(6, parsed.digits)
        assertEquals(30, parsed.period)

        assertThrows(IllegalArgumentException::class.java) {
            OtpauthUri.parse("otpauth://hotp/ACME:user?secret=JBSWY3DPEHPK3PXP&counter=1")
        }
        assertThrows(IllegalArgumentException::class.java) {
            OtpauthUri.parse("https://example.com/?secret=JBSWY3DPEHPK3PXP")
        }
        assertThrows(IllegalArgumentException::class.java) {
            OtpauthUri.parse("otpauth://totp/ACME:user?secret=!!!")
        }
        assertThrows(IllegalArgumentException::class.java) {
            OtpauthUri.parse("otpauth://totp/ACME:user?secret=JBSWY3DPEHPK3PXP&digits=12")
        }
        assertFalse(OtpauthUri.build(entry(seedSha1).copy(issuer = "")).contains("issuer="))
        assertNotNull(OtpauthUri.parse(OtpauthUri.build(entry(seedSha1))))
    }
}


