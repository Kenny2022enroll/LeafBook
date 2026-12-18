package io.leafbook.feature.settings

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import io.leafbook.core.data.AppGraph
import io.leafbook.core.model.AiConfig
import io.leafbook.core.model.WebDavConfig
import io.leafbook.core.ui.theme.LeafBookTheme
import io.leafbook.core.ui.theme.ThemeMode
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w390dp-h2100dp-xhdpi")
class SettingsRenderProbeTest {
    @get:Rule
    val compose = createComposeRule()

    private val configured = SettingsUiState(
        settings = io.leafbook.core.model.AppSettings(shelfAutoColumns = true, dailyGoalMinutes = 30),
        webDav = WebDavConfig(url = "dav.example.com/dav", username = "reader"),
        ai = AiConfig(baseUrl = "https://api.openai.com/v1", apiKey = "sk-probe", model = "gpt-4o-mini"),
        bookCount = 12,
        versionName = "0.2.0",
    )

    private fun show(state: SettingsUiState, name: String, dark: Boolean = false, vararg open: String) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val viewModel = SettingsViewModel(AppGraph.create(context), "0.2.0")
        compose.setContent {
            LeafBookTheme(themeMode = if (dark) ThemeMode.DARK else ThemeMode.LIGHT) {
                SettingsScreen(state = state, viewModel = viewModel, snackbar = io.leafbook.core.ui.component.LeafSnackbarHostState(), onBack = {})
            }
        }
        compose.waitForIdle()
        open.forEach { label ->
            compose.onNodeWithText(label).performClick()
        }
        compose.waitForIdle()
        Thread.sleep(600)
        compose.waitForIdle()
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        File("build/$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun closed() = show(configured, name = "peek-closed")

    @Test
    fun open() = show(configured, name = "peek-open", open = arrayOf("同步（自建 WebDAV）", "AI 助手（自带密钥）", "关于"))

    @Test
    fun dark() = show(configured, name = "peek-dark", dark = true, open = arrayOf("同步（自建 WebDAV）"))
}
