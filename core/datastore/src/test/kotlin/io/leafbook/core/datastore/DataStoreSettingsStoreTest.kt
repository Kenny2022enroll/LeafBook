package io.leafbook.core.datastore

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import io.leafbook.core.model.AiConfig
import io.leafbook.core.model.AppSettings
import io.leafbook.core.model.Entitlement
import io.leafbook.core.model.EntitlementTier
import io.leafbook.core.model.ReaderConfig
import io.leafbook.core.model.TtsConfig
import io.leafbook.core.model.WebDavConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DataStoreSettingsStoreTest {
    private val directory: File = Files.createTempDirectory("leafbook-settings").toFile()
    private val file = File(directory, "settings.preferences_pb")
    private val cipher = FakeCipher()
    private var scope = newScope()
    private lateinit var store: DataStoreSettingsStore

    @AfterTest
    fun tearDown() {
        scope.cancel()
        directory.deleteRecursively()
    }

    @Test
    fun aFreshStoreYieldsTheDefaults() = runBlocking {
        reopen()

        assertEquals(AppSettings(), store.settings.first())
        assertEquals(ReaderConfig(), store.readerConfig.first())
        assertEquals(TtsConfig(), store.ttsConfig.first())
        assertEquals(AiConfig(), store.aiConfig.first())
        assertEquals(WebDavConfig(), store.webDavConfig.first())
        assertEquals(Entitlement(), store.entitlement.first())
    }

    @Test
    fun updatesSurviveARestart() = runBlocking {
        reopen()
        store.updateSettings { it.copy(gridColumns = 6, dailyGoalMinutes = 45) }
        store.updateReaderConfig { it.copy(fontSize = 23.5f, bold = true) }
        store.updateTtsConfig { it.copy(rate = 1.4f) }
        store.updateEntitlement { Entitlement(tier = EntitlementTier.LIFETIME, orderId = "order-7") }

        reopen()
        assertEquals(6, store.settings.first().gridColumns)
        assertEquals(45, store.settings.first().dailyGoalMinutes)
        assertEquals(23.5f, store.readerConfig.first().fontSize)
        assertTrue(store.readerConfig.first().bold)
        assertEquals(1.4f, store.ttsConfig.first().rate)
        assertEquals(EntitlementTier.LIFETIME, store.entitlement.first().tier)
        assertEquals("order-7", store.entitlement.first().orderId)
    }

    @Test
    fun updatesBuildOnEachOther() = runBlocking {
        reopen()

        store.updateSettings { it.copy(dailyGoalMinutes = 10) }
        store.updateSettings { it.copy(gridColumns = 5) }

        val settings = store.settings.first()
        assertEquals(10, settings.dailyGoalMinutes)
        assertEquals(5, settings.gridColumns)
    }

    @Test
    fun anOlderDocumentKeepsItsValuesAndDefaultsTheRest() = runBlocking {
        reopen()
        // "themeMode" and "dynamicColor" belonged to the appearance section, which is gone.
        put("app_settings", """{"themeMode":"LIGHT","dynamicColor":false,"removedInVersion3":true}""")

        val settings = store.settings.first()
        assertEquals(AppSettings(), settings)
        // And the unknown fields are dropped, not written back.
        store.updateSettings { it.copy(gridColumns = 2) }
        assertFalse(file.readRaw().contains("removedInVersion3"))
        assertFalse(file.readRaw().contains("themeMode"))
    }

    @Test
    fun anUnreadableDocumentFallsBackToTheDefaultsInsteadOfCrashing() = runBlocking {
        reopen()
        put("app_settings", "{not json")
        put("reader_config", """{"fontSize":"very large"}""")
        put("entitlement", """{"tier":"PLATINUM"}""")

        assertEquals(AppSettings(), store.settings.first())
        assertEquals(ReaderConfig(), store.readerConfig.first())
        assertEquals(Entitlement(), store.entitlement.first())

        // The next update replaces the damaged document with a good one.
        store.updateSettings { it.copy(gridColumns = 4) }
        reopen()
        assertEquals(4, store.settings.first().gridColumns)
    }

    @Test
    fun secretsAreSealedOnDiskAndComeBackDecrypted() = runBlocking {
        reopen()

        store.updateAiConfig { AiConfig(baseUrl = "https://example.test/v1", apiKey = marker("key"), model = "chat") }
        store.updateWebDavConfig { WebDavConfig(url = "https://dav.example.test", username = "ada", password = marker("dav")) }

        val raw = file.readRaw()
        assertTrue(raw.contains("example.test"), "ordinary fields are stored as written")
        assertFalse(raw.contains(MARKER), "the secrets must not be readable in the file")

        assertEquals(marker("key"), store.aiConfig.first().apiKey)
        assertEquals(marker("dav"), store.webDavConfig.first().password)
        reopen()
        assertEquals(marker("key"), store.aiConfig.first().apiKey)
        assertEquals("chat", store.aiConfig.first().model)
    }

    @Test
    fun anEmptySecretIsNeverSealed() = runBlocking {
        reopen()

        store.updateAiConfig { AiConfig(baseUrl = "https://example.test/v1", model = "chat") }
        store.updateWebDavConfig { WebDavConfig(url = "https://dav.example.test") }

        assertEquals("", store.aiConfig.first().apiKey)
        assertEquals("", store.webDavConfig.first().password)
        assertEquals(0, cipher.sealed)
    }

    @Test
    fun aSecretThatNoLongerOpensComesBackEmpty() = runBlocking {
        reopen()
        store.updateAiConfig { AiConfig(apiKey = marker("key"), model = "chat") }
        store.updateWebDavConfig { WebDavConfig(url = "https://dav.example.test", password = marker("dav")) }
        cipher.keyAvailable = false
        reopen()

        assertEquals("", store.aiConfig.first().apiKey)
        assertEquals("", store.webDavConfig.first().password)
        // The rest of the document survives: the user only has to type the secret again.
        assertEquals("chat", store.aiConfig.first().model)
        assertEquals("https://dav.example.test", store.webDavConfig.first().url)
    }

    @Test
    fun valuesThatWereNeverSealedAreDropped() = runBlocking {
        reopen()
        put("ai_config", """{"baseUrl":"https://example.test/v1","apiKey":"written-by-something-else","model":"chat"}""")

        assertEquals("", store.aiConfig.first().apiKey)
        assertEquals("chat", store.aiConfig.first().model)
    }

    @Test
    fun concurrentUpdatesDoNotOverwriteEachOther() = runBlocking {
        reopen()
        val jobs = (1..60).map { index ->
            launch(Dispatchers.Default) {
                store.updateSettings { it.copy(dailyGoalMinutes = it.dailyGoalMinutes + 1, lastOpenedBookId = index.toLong()) }
            }
        }
        jobs.forEach { it.join() }

        val settings = store.settings.first()
        assertEquals(30 + 60, settings.dailyGoalMinutes)
        assertTrue(settings.lastOpenedBookId in 1L..60L)
    }

    @Test
    fun aDamagedFileStartsOverInsteadOfTakingReadingDown() = runBlocking {
        reopen()
        store.updateSettings { it.copy(dailyGoalMinutes = 12) }
        scope.cancel()
        file.writeBytes(byteArrayOf(0x7F, 0x09, 0x01, 0x02, 0x33))
        scope = newScope()
        reopen()

        // The file is unusable, so the settings start over – and writing works again at once.
        assertEquals(30, store.settings.first().dailyGoalMinutes)
        store.updateSettings { it.copy(gridColumns = 6) }
        reopen()
        assertEquals(6, store.settings.first().gridColumns)
    }

    private fun newScope() = CoroutineScope(Dispatchers.IO + SupervisorJob())

    /** A store as a fresh process would open it. */
    private fun reopen() {
        scope.cancel()
        scope = newScope()
        store = SettingsStoreFactory.create(scope, { file }, cipher) as DataStoreSettingsStore
    }

    /** Writes a document the way an older version of the app – or a fault – might have left it. */
    private suspend fun put(name: String, json: String) {
        val key = stringPreferencesKey(name)
        store.dataStore.edit { it[key] = json }
    }

    private fun File.readRaw(): String = readBytes().toString(Charsets.ISO_8859_1)

    private companion object {
        /** Start of every secret the tests use, so that they can look for it in the settings file. */
        const val MARKER = "fixture:"

        /** A made-up value that only looks like a secret; nothing here is a real credential. */
        fun marker(tag: String): String = buildString {
            append(MARKER)
            append(tag)
        }
    }

    /** Stands in for the keystore: the text never appears as written, and the key can be lost. */
    private class FakeCipher : SecretCipher {
        var keyAvailable = true
        var sealed = 0

        override fun encrypt(plain: String): String {
            sealed++
            return PREFIX + plain.reversed()
        }

        override fun decrypt(encoded: String): String? {
            if (!keyAvailable || !encoded.startsWith(PREFIX)) return null
            return encoded.removePrefix(PREFIX).reversed()
        }

        private companion object {
            const val PREFIX = "sealed:"
        }
    }
}
