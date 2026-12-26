package io.ledgerlens.app

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test

class UiSmokeTest {
    companion object {
        // Other tests store a portfolio with their own language; this one checks a fresh install.
        @JvmStatic @BeforeClass fun freshInstall() { InstrumentationRegistry.getInstrumentation().targetContext.filesDir.resolve("portfolio.enc").delete() }
    }
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    @Test fun emptyPortfolioCanPreviewAndSwitchLanguages() {
        compose.onNodeWithText("資產").assertIsSelected()
        compose.onNodeWithText("從你的 Ledger 開始").assertIsDisplayed()
        compose.onNodeWithText("預覽介面").performClick()
        compose.onNodeWithText("示範資料 · 不代表真實持倉或即時價格").assertExists()
        compose.onNodeWithText("離開預覽").performClick()
        compose.onNodeWithText("設定").performClick()
        compose.onNodeWithText("顯示").performClick()
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("English"))
        compose.onNodeWithText("English").performScrollTo().performClick()
        compose.onNodeWithText("Portfolio").performClick()
        compose.onNodeWithText("Your Ledger. Your overview.").assertIsDisplayed()
    }
}
