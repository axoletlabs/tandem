package com.imluckii.watchparty.update

import java.io.File
import org.junit.Assert.*
import org.junit.Test

class UpdatePolicyTest {
    private val valid = UpdateManifest(2, "0.1.1", "https://stremio.imlucky.me/apk/watchparty-native-2.apk", "A".repeat(64), "A new release")

    @Test fun acceptsSecureManifestAndNormalizesChecksum() {
        assertEquals("a".repeat(64), UpdatePolicy.validate(valid).sha256)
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

    @Test fun computesKnownSha256AcrossFileBytes() {
        val file = File.createTempFile("watchparty-digest", ".bin")
        try {
            file.writeText("abc")
            assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", UpdatePolicy.sha256(file))
        } finally { file.delete() }
    }
}
