package com.v2ray.ang.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Path

class NativePluginTrustTest {

    @TempDir
    lateinit var tempDir: Path

    private fun libDir(): File = File(tempDir.toFile(), "lib/arm64-v8a").apply { mkdirs() }

    @Test
    fun acceptsExecutableDirectlyInsideNativeLibraryDir() {
        val dir = libDir()
        val entry = File(dir, "libcsqtt.so").apply { writeBytes(byteArrayOf(0x7F, 0x45, 0x4C, 0x46)) }
        assumeTrue(entry.canExecute(), "executable bit is not supported on this platform")
        assertTrue(NativePluginTrust.isExecutableInside(dir.absolutePath, entry.absolutePath))
    }

    @Test
    fun rejectsPathOutsideNativeLibraryDir() {
        val dir = libDir()
        val outside = File(tempDir.toFile(), "evil.so").apply { writeBytes(byteArrayOf(1)) }
        assertFalse(NativePluginTrust.isExecutableInside(dir.absolutePath, outside.absolutePath))
    }

    @Test
    fun rejectsParentTraversalAndNestedFiles() {
        val dir = libDir()
        val outside = File(tempDir.toFile(), "evil.so").apply { writeBytes(byteArrayOf(1)) }
        assertFalse(NativePluginTrust.isExecutableInside(dir.absolutePath, "${dir.absolutePath}/../evil.so"))
        assertFalse(NativePluginTrust.isExecutableInside(dir.absolutePath, outside.absolutePath.replace("evil.so", "lib/../evil.so")))

        val nested = File(dir, "sub").apply { mkdirs() }
        val nestedEntry = File(nested, "libcsqtt.so").apply { writeBytes(byteArrayOf(1)) }
        assertFalse(NativePluginTrust.isExecutableInside(dir.absolutePath, nestedEntry.absolutePath))
    }

    @Test
    fun rejectsMissingFileAndBlankInput() {
        val dir = libDir()
        assertFalse(NativePluginTrust.isExecutableInside(dir.absolutePath, File(dir, "absent.so").absolutePath))
        assertFalse(NativePluginTrust.isExecutableInside("", File(dir, "absent.so").absolutePath))
        assertFalse(NativePluginTrust.isExecutableInside(dir.absolutePath, ""))
    }

    @Test
    fun sha256HexMatchesKnownDigest() {
        assertEquals(
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
            NativePluginTrust.sha256Hex(ByteArray(0))
        )
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            NativePluginTrust.sha256Hex("abc".toByteArray(Charsets.UTF_8))
        )
    }
}
