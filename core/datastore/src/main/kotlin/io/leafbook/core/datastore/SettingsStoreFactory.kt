package io.leafbook.core.datastore

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStoreFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.io.File

object SettingsStoreFactory {
    const val FILE_NAME = "leafbook_settings"

    /** The store the app uses: one file in the app's own storage, secrets sealed by the keystore. */
    fun create(context: Context, secrets: SecretCipher = KeystoreSecretCipher()): SettingsStore = create(
        scope = CoroutineScope(Dispatchers.IO + SupervisorJob()),
        produceFile = { context.preferencesDataStoreFile(FILE_NAME) },
        secrets = secrets,
    )

    /** The same store on any file. Call once per file and keep the result for the life of the process. */
    fun create(scope: CoroutineScope, produceFile: () -> File, secrets: SecretCipher): SettingsStore {
        val dataStore: DataStore<Preferences> = PreferenceDataStoreFactory.create(
            scope = scope,
            // A damaged settings file costs preferences, never the app: start over with defaults.
            corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
            produceFile = produceFile,
        )
        return DataStoreSettingsStore(dataStore, secrets)
    }
}
