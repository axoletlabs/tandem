package com.axolet.tandem.update

import java.io.File
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test

class UpdatePolicyTest {
    private val valid = UpdateManifest(2, "0.1.1", "https://tandem.axolet.com/apk/tandem-2.apk", "A".repeat(64), "A new release")

    @Test fun acceptsSecureManifestAndNormalizesChecksum() {
        assertEquals("a".repeat(64), UpdatePolicy.validate(valid).sha256)
    }

    @Test fun acceptsOrderedBannersAndFallsBackToLegacyBanner() {
        val urls = (1..7).map { "https://example.com/$it.png" }
        assertEquals(urls.take(6), UpdatePolicy.validate(valid.copy(banners = urls, banner = urls.last())).banners)
        assertEquals(listOf(urls.first()), UpdatePolicy.validate(valid.copy(banner = urls.first())).banners)
        val mixed = listOf("http://example.com/a.png", urls[1], "https://user@example.com/b.jpg", urls[0])
        assertEquals(listOf(urls[1], urls[0]), UpdatePolicy.validate(valid.copy(banners = mixed)).banners)
        assertTrue(UpdatePolicy.validate(valid.copy(banner = "file:///bad")).banners.isEmpty())
    }

    @Test fun rejectsInsecureOrCredentialBearingDownloads() {
        for (url in listOf("http://example.com/update.apk", "file:///tmp/update.apk", "https://user:password@example.com/update.apk", "javascript:alert(1)"))
            assertThrows(IllegalArgumentException::class.java) { UpdatePolicy.validate(valid.copy(url = url)) }
    }

    @Test fun rejectsInvalidVersionAndChecksum() {
        assertThrows(IllegalArgumentException::class.java) { UpdatePolicy.validate(valid.copy(versionCode = 0)) }
        assertThrows(IllegalArgumentException::class.java) { UpdatePolicy.validate(valid.copy(sha256 = "not-a-digest")) }
        assertThrows(IllegalArgumentException::class.java) { UpdatePolicy.validate(valid.copy(changelog = "x".repeat(32_001))) }
    }

    @Test fun checksTheThirtyTwoBitChecksumLikeTheMainOne() {
        val split = "https://tandem.axolet.com/apk/tandem-2-armv7.apk"
        val sound = valid.copy(urlArmv7 = split, sha256Armv7 = "B".repeat(64))
        assertEquals("b".repeat(64), UpdatePolicy.validate(sound).sha256Armv7)
        assertThrows(IllegalArgumentException::class.java) { UpdatePolicy.validate(valid.copy(urlArmv7 = split)) }
        assertThrows(IllegalArgumentException::class.java) { UpdatePolicy.validate(valid.copy(urlArmv7 = split, sha256Armv7 = "")) }
        assertThrows(IllegalArgumentException::class.java) { UpdatePolicy.validate(valid.copy(urlArmv7 = split, sha256Armv7 = "truncated")) }
    }

    @Test fun onlyTheManifestsOwnHostOverHttpsMayAnswer() {
        val asked = "https://tandem.axolet.com/apk/latest.json".toHttpUrl()
        assertTrue(UpdatePolicy.trustedManifestUrl(asked, "https://tandem.axolet.com/apk/latest.json?v=2".toHttpUrl()))
        // A redirect down to plain HTTP, to another host, or to a host that merely starts alike.
        assertFalse(UpdatePolicy.trustedManifestUrl(asked, "http://tandem.axolet.com/apk/latest.json".toHttpUrl()))
        assertFalse(UpdatePolicy.trustedManifestUrl(asked, "https://evil.example/apk/latest.json".toHttpUrl()))
        assertFalse(UpdatePolicy.trustedManifestUrl(asked, "https://tandem.axolet.com.evil.example/apk/latest.json".toHttpUrl()))
    }

    @Test fun computesKnownSha256AcrossFileBytes() {
        val file = File.createTempFile("tandem-digest", ".bin")
        try {
            file.writeText("abc")
            assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", UpdatePolicy.sha256(file))
        } finally { file.delete() }
    }

    @Test fun validatesAndNormalizesIdentityFields() {
        val claimed = valid.copy(packageName = "com.axolet.tandem", signerSha256 = "B".repeat(64), pageUrl = "https://tandem.axolet.com/")
        assertEquals("b".repeat(64), UpdatePolicy.validate(claimed).signerSha256)
        assertThrows(IllegalArgumentException::class.java) { UpdatePolicy.validate(valid.copy(packageName = "not a package")) }
        assertThrows(IllegalArgumentException::class.java) { UpdatePolicy.validate(valid.copy(signerSha256 = "nope")) }
        assertThrows(IllegalArgumentException::class.java) { UpdatePolicy.validate(valid.copy(pageUrl = "http://tandem.axolet.com/")) }
        assertThrows(IllegalArgumentException::class.java) { UpdatePolicy.validate(valid.copy(pageUrl = "https://user:password@tandem.axolet.com/")) }
        assertThrows(IllegalArgumentException::class.java) { UpdatePolicy.validate(valid.copy(packageName = "com.axolet.tandem")) }
        assertThrows(IllegalArgumentException::class.java) { UpdatePolicy.validate(valid.copy(signerSha256 = "a".repeat(64))) }
    }

    @Test fun migrationIsOnlyForAnotherIdentity() {
        val same = valid.copy(packageName = "com.axolet.tandem", signerSha256 = "A".repeat(64))
        // A manifest without identity fields is the same app, as every earlier release was.
        assertFalse(UpdatePolicy.requiresMigration(valid, "com.axolet.tandem", listOf("b".repeat(64))))
        assertFalse(UpdatePolicy.requiresMigration(same, "com.axolet.tandem", listOf("a".repeat(64))))
        assertTrue(UpdatePolicy.requiresMigration(same, "com.axolet.cinepair", listOf("a".repeat(64))))
        assertTrue(UpdatePolicy.requiresMigration(same, "com.axolet.tandem", listOf("b".repeat(64))))
        // A key rotated with a lineage still matches through an older trusted certificate.
        assertFalse(UpdatePolicy.requiresMigration(same, "com.axolet.tandem", listOf("b".repeat(64), "a".repeat(64))))
        // With no installed certificate to compare, the install-time check stays in charge.
        assertFalse(UpdatePolicy.requiresMigration(same, "com.axolet.tandem", emptyList()))
    }
}
