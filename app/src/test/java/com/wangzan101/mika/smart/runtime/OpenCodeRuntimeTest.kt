package com.wangzan101.mika.smart.runtime

import com.wangzan101.mika.settings.KeyCipher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import java.io.File
import java.nio.file.Files

class OpenCodeRuntimeTest {
    @get:Rule val timeoutRule: Timeout = Timeout.seconds(30)

    @Test fun lockFileMatchesCompiledConstantsAndLicenseAssetExists() {
        val lock = File("../tools/opencode/opencode.lock")
        assertTrue("lock file missing: ${lock.absolutePath}", lock.isFile)
        assertEquals(emptyList<String>(), OpenCodeRuntimeLock.lockMismatches(lock.readText()))
        assertEquals("2.6.3", OpenCodeRuntimeLock.VERSION)
        assertEquals(125_219_281L, OpenCodeRuntimeLock.ARCHIVE_BYTES)
        assertEquals("9cf11e5264e9343f179873923b753f2e1683a57d56a876c3eca96143e597b6c6", OpenCodeRuntimeLock.SHA256)
        assertEquals("1fe691f1931a192a4fdbddaa0c3265170e5f5712e334c7e5eb88515478fdee4f", OpenCodeRuntimeLock.BINARY_SHA256)
        assertEquals("/lib/ld-musl-aarch64.so.1", OpenCodeRuntimeLock.ELF_INTERPRETER)
        val asset = File("src/main/assets/opencode/LICENSE")
        val repoLicense = File("../tools/opencode/LICENSE")
        assertTrue(asset.isFile)
        assertTrue(repoLicense.isFile)
        assertTrue(asset.readText().startsWith("MIT License"))
        assertTrue(asset.readText().contains("opencode"))
        assertEquals(asset.readText(), repoLicense.readText())
    }

    @Test fun lockMismatchIsReported() {
        val bad = OpenCodeRuntimeLock.lockMismatches(File("../tools/opencode/opencode.lock").readText().replace("2.6.3", "2.6.4"))
        assertTrue(bad.any { it.contains("version") })
        assertTrue(OpenCodeRuntimeLock.lockMismatches("not json").single().contains("not valid JSON"))
    }

    @Test fun elfInterpreterIsParsedAndWrongArchitectureRejected() {
        val dir = Files.createTempDirectory("oc-elf").toFile()
        try {
            val good = File(dir, "good").apply { writeBytes(OpenCodeTestSupport.fakeElf()) }
            assertEquals("/lib/ld-musl-aarch64.so.1", OpenCodeElf.interpreter(good))
            val x86 = File(dir, "x86").apply { writeBytes(OpenCodeTestSupport.fakeElf(machine = 62)) }
            assertNull(OpenCodeElf.interpreter(x86))
            val glibc = File(dir, "glibc").apply { writeBytes(OpenCodeTestSupport.fakeElf("/lib/ld-linux-aarch64.so.1")) }
            assertEquals("/lib/ld-linux-aarch64.so.1", OpenCodeElf.interpreter(glibc))
            val junk = File(dir, "junk").apply { writeText("not an elf") }
            assertNull(OpenCodeElf.interpreter(junk))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun archiveExtractsRegularFileWithMode() {
        val dir = Files.createTempDirectory("oc-archive").toFile()
        try {
            val archive = File(dir, "ok.tar.gz").apply { writeBytes(OpenCodeTestSupport.tarGz(listOf(
                OpenCodeTestSupport.EntrySpec("opencode", bytes = "binary".toByteArray(), mode = 493),
            ))) }
            val dest = File(dir, "out")
            val count = OpenCodeArchive.extractTarGz(archive, dest, maxBytes = 1024, maxEntries = 8)
            assertEquals(1, count)
            assertEquals("binary", File(dest, "opencode").readText())
            assertTrue(File(dest, "opencode").canExecute())
        } finally {
            OpenCodeArchive.deleteTree(dir)
        }
    }

    @Test fun archiveRejectsPathTraversalAndEscapingSymlinksAndNeverWritesAbsoluteOutside() {
        val dir = Files.createTempDirectory("oc-unsafe").toFile()
        try {
            val cases = listOf(
                "parent" to listOf(OpenCodeTestSupport.EntrySpec("../evil", bytes = "x".toByteArray())),
                "nested parent" to listOf(OpenCodeTestSupport.EntrySpec("a/../../evil", bytes = "x".toByteArray())),
                "symlink escape" to listOf(OpenCodeTestSupport.EntrySpec("link", symlinkTarget = "../../etc/passwd")),
                "absolute symlink" to listOf(OpenCodeTestSupport.EntrySpec("link", symlinkTarget = "/etc/passwd")),
                "hardlink escape" to listOf(OpenCodeTestSupport.EntrySpec("h", hardlinkTarget = "../outside")),
            )
            for ((name, entries) in cases) {
                val dest = File(dir, "out-${name.replace(' ', '-')}")
                val archive = File(dir, "bad-${name.replace(' ', '-')}.tar.gz").apply { writeBytes(OpenCodeTestSupport.tarGz(entries)) }
                try {
                    OpenCodeArchive.extractTarGz(archive, dest, maxBytes = 1024, maxEntries = 8)
                    fail("$name archive was accepted")
                } catch (e: Exception) {
                    assertTrue("$name: ${e.message}", e.message?.contains("escapes") == true || e.message?.contains("absolute") == true)
                }
                OpenCodeArchive.deleteTree(dest)
            }
            assertFalse(File(dir, "evil").exists())

            // An absolutely named tar member must never be written outside the destination.
            // commons-compress strips the leading slash when reading tar entries, so either the
            // extractor rejects it or the entry stays confined under dest.
            val absoluteTarget = File(dir, "absolute-target-marker").absolutePath
            val absoluteArchive = File(dir, "absolute.tar.gz").apply {
                writeBytes(OpenCodeTestSupport.tarGz(listOf(OpenCodeTestSupport.EntrySpec(absoluteTarget, bytes = "x".toByteArray()))))
            }
            val absoluteDest = File(dir, "out-absolute")
            val rejected = try {
                OpenCodeArchive.extractTarGz(absoluteArchive, absoluteDest, maxBytes = 1024, maxEntries = 8)
                false
            } catch (e: Exception) {
                assertTrue(e.message?.contains("absolute") == true || e.message?.contains("escapes") == true)
                true
            }
            assertFalse("absolute tar member wrote outside destination", File(absoluteTarget).exists())
            if (!rejected) {
                assertTrue("normalized absolute member must stay under destination", File(absoluteDest, absoluteTarget.trimStart('/')).isFile)
            }
        } finally {
            OpenCodeArchive.deleteTree(dir)
        }
    }

    @Test fun archiveEnforcesEntryAndByteCaps() {
        val dir = Files.createTempDirectory("oc-caps").toFile()
        try {
            val archive = File(dir, "many.tar.gz").apply { writeBytes(OpenCodeTestSupport.tarGz(listOf(
                OpenCodeTestSupport.EntrySpec("a", bytes = ByteArray(10)),
                OpenCodeTestSupport.EntrySpec("b", bytes = ByteArray(10)),
            ))) }
            try {
                OpenCodeArchive.extractTarGz(archive, File(dir, "o1"), maxBytes = 1024, maxEntries = 1)
                fail("entry cap not enforced")
            } catch (e: Exception) {
                assertTrue(e.message!!.contains("more than 1 entries"))
            }
            try {
                OpenCodeArchive.extractTarGz(archive, File(dir, "o2"), maxBytes = 15, maxEntries = 8)
                fail("byte cap not enforced")
            } catch (e: Exception) {
                assertTrue(e.message!!.contains("exceeds 15 bytes"))
            }
        } finally {
            OpenCodeArchive.deleteTree(dir)
        }
    }

    @Test fun configWriterNeverEmitsPlaintextSecretAndUsesEnvPlaceholder() {
        val fakeSecret = "nusa-fake-secret-DO-NOT-WRITE-12345"
        val config = OpenCodeConfig(
            model = OpenCodeConfigWriter.customModelRef("my-model"),
            customProvider = OpenCodeCustomProviderConfig("https://api.example.test/v1", "my-model"),
        )
        val text = OpenCodeConfigWriter.render(config)
        assertFalse("plaintext secret leaked into config", text.contains(fakeSecret))
        assertTrue(text.contains("\"update\": \"disable\""))
        assertTrue(text.contains("\"model\": \"nusa-custom/my-model\""))
        assertTrue(text.contains("{env:NUSA_OC_CUSTOM_API_KEY}"))
        assertTrue(text.contains("https://api.example.test/v1"))
        assertTrue(text.contains("@opencode/ai/providers/openai-compatible"))
        // Custom provider models need explicit limits: OpenCode sends `max_completion_tokens` from
        // `limit.output`, and free/on-demand providers with a 1000-token-per-minute output ceiling
        // (Groq: "OTPM: Limit 1000") reject anything larger before the answer even starts.
        assertTrue(text.contains("\"limit\": {"))
        assertTrue(text.contains("\"context\": 131072"))
        assertTrue(text.contains("\"output\": 512"))
        assertFalse(text.contains("\"provider\"")) // new providers object, not deprecated provider
        val plain = OpenCodeConfigWriter.render(OpenCodeConfig("opencode/big-pickle"))
        assertTrue(plain.contains("\"update\": \"disable\""))
        assertTrue(plain.contains("\"model\": \"opencode/big-pickle\""))
        assertFalse(plain.contains("providers"))
    }

    @Test fun customProviderLimitsAreWrittenAndValidated() {
        val config = OpenCodeConfig(
            model = OpenCodeConfigWriter.customModelRef("my-model"),
            customProvider = OpenCodeCustomProviderConfig(
                "https://api.example.test/v1",
                "my-model",
                contextTokens = 32_768,
                outputTokens = 256,
            ),
        )
        val text = OpenCodeConfigWriter.render(config)
        assertTrue("custom limits missing: $text", text.contains("\"context\": 32768"))
        assertTrue("custom limits missing: $text", text.contains("\"output\": 256"))

        assertEquals(32_768L, OpenCodeConfigWriter.validateContextTokens(32_768).toLong())
        assertEquals(256L, OpenCodeConfigWriter.validateOutputTokens(256).toLong())
        for (bad in listOf(0, -1, 10, OpenCodeConfigWriter.MAX_CUSTOM_MODEL_CONTEXT + 1)) {
            try {
                OpenCodeConfigWriter.validateContextTokens(bad); fail("context accepted: $bad")
            } catch (_: IllegalArgumentException) {
            }
        }
        for (bad in listOf(0, -1, OpenCodeConfigWriter.MAX_CUSTOM_MODEL_OUTPUT + 1)) {
            try {
                OpenCodeConfigWriter.validateOutputTokens(bad); fail("output accepted: $bad")
            } catch (_: IllegalArgumentException) {
            }
        }
    }

    @Test fun smallContextWindowIsAcceptedButFlagged() {
        // 1.0.12 saved context=10000 for DeepSeek via TokenRouter; that must still load, but the
        // user gets told, and the default stays a sane large value.
        assertEquals(131_072L, OpenCodeConfigWriter.CUSTOM_MODEL_CONTEXT.toLong())
        assertEquals(10_000L, OpenCodeConfigWriter.validateContextTokens(10_000).toLong())
        assertNotNull("a 10k context must be flagged", OpenCodeConfigWriter.contextWarning(10_000))
        assertNotNull("anything under the warn threshold is flagged", OpenCodeConfigWriter.contextWarning(32_000))
        assertNull("a normal context is not flagged", OpenCodeConfigWriter.contextWarning(131_072))
        assertNull("a large context is not flagged", OpenCodeConfigWriter.contextWarning(4_194_304))
    }

    @Test fun defaultCustomModelOutputFitsAThousandTokenPerMinuteProvider() {
        // Groq's on-demand tier allows 1000 output tokens per minute; a bigger default is refused
        // with `provider.rate-limit` before the model answers.
        assertTrue(
            "default output cap must stay at or below 1000 tokens",
            OpenCodeConfigWriter.CUSTOM_MODEL_OUTPUT <= 1000,
        )
        assertEquals(512L, OpenCodeConfigWriter.CUSTOM_MODEL_OUTPUT.toLong())
    }

    @Test fun customProviderStoreEncryptsKeyAndRoundTrips() {
        val dir = Files.createTempDirectory("oc-store").toFile()
        try {
            val xor = object : KeyCipher {
                override fun encrypt(plain: ByteArray): ByteArray = ByteArray(plain.size) { (plain[it].toInt() xor 0x5a).toByte() }
                override fun decrypt(data: ByteArray): ByteArray = ByteArray(data.size) { (data[it].toInt() xor 0x5a).toByte() }
            }
            val store = OpenCodeCustomProviderStore(File(dir, "custom-provider.bin"), xor)
            assertNull(store.load())
            val key = "sk-fake-secret-abcdef"
            store.save(OpenCodeCustomProvider(OpenCodeCustomProviderConfig("https://api.example.test/v1", "model-1"), key))
            val raw = String(File(dir, "custom-provider.bin").readBytes(), Charsets.ISO_8859_1)
            assertFalse("key must not be stored in plaintext", raw.contains(key))
            val loaded = store.load()
            assertNotNull(loaded)
            assertEquals("https://api.example.test/v1", loaded!!.config.baseUrl)
            assertEquals("model-1", loaded.config.modelId)
            assertEquals(key, loaded.apiKey)
            assertEquals(OpenCodeConfigWriter.CUSTOM_MODEL_CONTEXT.toLong(), loaded.config.contextTokens.toLong())
            assertEquals(OpenCodeConfigWriter.CUSTOM_MODEL_OUTPUT.toLong(), loaded.config.outputTokens.toLong())
            store.clear()
            assertNull(store.load())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun customProviderStoreKeepsLimitsAndReadsLegacyFiles() {
        val dir = Files.createTempDirectory("oc-store-limits").toFile()
        try {
            val xor = object : KeyCipher {
                override fun encrypt(plain: ByteArray): ByteArray = ByteArray(plain.size) { (plain[it].toInt() xor 0x5a).toByte() }
                override fun decrypt(data: ByteArray): ByteArray = ByteArray(data.size) { (data[it].toInt() xor 0x5a).toByte() }
            }
            val file = File(dir, "custom-provider.bin")
            val store = OpenCodeCustomProviderStore(file, xor)
            store.save(
                OpenCodeCustomProvider(
                    OpenCodeCustomProviderConfig("https://api.example.test/v1", "model-1", 65_536, 1_024),
                    "sk-fake-secret-abcdef",
                ),
            )
            val loaded = store.load()
            assertNotNull(loaded)
            assertEquals(65_536L, loaded!!.config.contextTokens.toLong())
            assertEquals(1_024L, loaded.config.outputTokens.toLong())

            // A file written before the limits existed must still load, with the safe defaults.
            val legacy = """{"baseUrl":"https://api.example.test/v1","modelId":"model-1","apiKey":"sk-fake-secret-abcdef"}"""
            file.writeBytes(xor.encrypt(legacy.toByteArray(Charsets.UTF_8)))
            val old = store.load()
            assertNotNull(old)
            assertEquals(OpenCodeConfigWriter.CUSTOM_MODEL_CONTEXT.toLong(), old!!.config.contextTokens.toLong())
            assertEquals(OpenCodeConfigWriter.CUSTOM_MODEL_OUTPUT.toLong(), old.config.outputTokens.toLong())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun configAndProviderValidation() {
        for (bad in listOf("", "ftp://x", "https://", "https://user:pass@x.test/v1", "https://x.test/a b")) {
            try {
                OpenCodeConfigWriter.validateBaseUrl(bad); fail("url accepted: $bad")
            } catch (_: IllegalArgumentException) {
            }
        }
        assertEquals("https://api.example.test/v1", OpenCodeConfigWriter.validateBaseUrl(" https://api.example.test/v1 "))
        for (bad in listOf("", "has space", "a\nb", "../x")) {
            try {
                OpenCodeConfigWriter.validateModelId(bad); fail("model accepted: $bad")
            } catch (_: IllegalArgumentException) {
            }
        }
        assertEquals("gpt-4o-mini", OpenCodeConfigWriter.validateModelId(" gpt-4o-mini "))
        for (bad in listOf("", "a\nb", "a\u0000b")) {
            try {
                OpenCodeConfigWriter.validateApiKey(bad); fail("key accepted")
            } catch (_: IllegalArgumentException) {
            }
        }
    }
}
