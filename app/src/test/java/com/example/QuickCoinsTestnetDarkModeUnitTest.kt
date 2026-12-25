package com.example

import com.example.data.local.SecureBinanceVault
import com.example.data.remote.BinanceEnvironment
import com.example.data.remote.BinanceExchangeFilterDto
import com.example.data.remote.BinanceExchangeSymbolDto
import com.example.data.remote.BinanceTicker24hDto
import com.example.data.repository.MarketDataRepository
import com.example.data.repository.QuickMarketOption
import com.example.modules.common.ModulesAccountSummaryDto
import com.example.modules.common.ModuleRealizedStatsDto
import com.example.modules.common.QuickExecutionRouting
import com.example.modules.quicktrading.QuickDirection
import com.example.modules.quicktrading.QuickEligibilityKind
import com.example.modules.quicktrading.QuickEnvironmentPolicy
import com.example.modules.quicktrading.QuickMarketCatalog
import com.example.modules.quicktrading.QuickTradingConfig
import com.example.modules.quicktrading.QuickTradingEngine
import com.example.ui.navigation.NavigationPolicy
import com.example.ui.notifications.TradeNotificationText
import com.example.ui.notifications.TradeOpenSummary
import com.example.ui.theme.DarkNemotradeColors
import com.example.ui.theme.LightNemotradeColors
import com.example.ui.theme.ThemeMode
import com.example.ui.theme.resolveDarkTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

class QuickCoinsTestnetDarkModeUnitTest {

  private fun option(
    symbol: String = "BTCUSDT",
    price: Double = 50_000.0,
    minNotional: Double = 5.0,
    minQty: Double = 0.0001,
    stepSize: Double = 0.0001,
    quoteVolume: Double = 1_000_000.0
  ) = QuickMarketOption(
    symbol = symbol,
    lastPrice = price,
    changePct = 1.0,
    quoteVolume = quoteVolume,
    minNotional = minNotional,
    minQty = minQty,
    stepSize = stepSize
  )

  // --- 1) All coins: catalogue building, eligibility, search, ordering ---

  @Test
  fun buildQuickMarketOptions_keepsAllTradingUsdtPerpetualsWithFilters() {
    val symbols = listOf(
      BinanceExchangeSymbolDto(
        symbol = "BTCUSDT", status = "TRADING", contractType = "PERPETUAL",
        quoteAsset = "USDT",
        filters = listOf(
          BinanceExchangeFilterDto(filterType = "MIN_NOTIONAL", notional = "5"),
          BinanceExchangeFilterDto(filterType = "LOT_SIZE", minQty = "0.001", stepSize = "0.001")
        )
      ),
      BinanceExchangeSymbolDto(
        symbol = "ETHUSDT", status = "TRADING", contractType = "PERPETUAL", quoteAsset = "USDT",
        filters = listOf(
          BinanceExchangeFilterDto(filterType = "MIN_NOTIONAL", notional = "20"),
          BinanceExchangeFilterDto(filterType = "LOT_SIZE", minQty = "0.01", stepSize = "0.01")
        )
      ),
      // Excluded: not trading, delivery contract, non-USDT quote.
      BinanceExchangeSymbolDto(symbol = "OLDUSDT", status = "SETTLING", contractType = "PERPETUAL", quoteAsset = "USDT"),
      BinanceExchangeSymbolDto(symbol = "BTCUSDT_240628", status = "TRADING", contractType = "CURRENT_QUARTER", quoteAsset = "USDT"),
      BinanceExchangeSymbolDto(symbol = "ETHBTC", status = "TRADING", contractType = "PERPETUAL", quoteAsset = "BTC")
    )
    val tickers = listOf(
      BinanceTicker24hDto(symbol = "BTCUSDT", lastPrice = "50000", priceChangePercent = "1.5", quoteVolume = "9000"),
      BinanceTicker24hDto(symbol = "ETHUSDT", lastPrice = "3000", priceChangePercent = "-2", quoteVolume = "8000")
    )
    val options = MarketDataRepository.buildQuickMarketOptions(symbols, tickers)
    assertEquals(listOf("BTCUSDT", "ETHUSDT"), options.map { it.symbol })
    assertEquals(5.0, options[0].minNotional, 0.001)
    assertEquals(0.001, options[0].stepSize, 0.0000001)
    assertEquals(20.0, options[1].minNotional, 0.001)
    assertEquals(50_000.0, options[0].lastPrice, 0.001)
  }

  @Test
  fun eligibility_bumpsSmallAmountToMinimumUpToTenDollars() {
    val e = QuickMarketCatalog.eligibility(
      option(minNotional = 5.0), amountUsdt = 4.50, maxTradeAmountUsdt = 100.0,
      leverage = 5, availableUsdt = 4.55, accountConnected = true
    )
    assertEquals(QuickEligibilityKind.ELIGIBLE, e.kind)
    assertEquals(5.0, e.effectiveNotionalUsdt, 0.001)
  }

  @Test
  fun eligibility_minimumAboveTenNeedsLargerAmount() {
    val e = QuickMarketCatalog.eligibility(
      option(price = 3_000.0, minNotional = 20.0, minQty = 0.01, stepSize = 0.01),
      amountUsdt = 5.0, maxTradeAmountUsdt = 100.0,
      leverage = 5, availableUsdt = 1_000.0, accountConnected = true
    )
    assertEquals(QuickEligibilityKind.NEEDS_AMOUNT, e.kind)
    assertTrue(e.requiredUsdt >= 20.0)
  }

  @Test
  fun eligibility_needsBalanceAndExceedsMaxAndUnknown() {
    val needsBalance = QuickMarketCatalog.eligibility(
      option(), amountUsdt = 25.0, maxTradeAmountUsdt = 100.0,
      leverage = 5, availableUsdt = 1.0, accountConnected = true
    )
    assertEquals(QuickEligibilityKind.NEEDS_BALANCE, needsBalance.kind)

    val exceeds = QuickMarketCatalog.eligibility(
      option(), amountUsdt = 25.0, maxTradeAmountUsdt = 10.0,
      leverage = 5, availableUsdt = 1_000.0, accountConnected = true
    )
    assertEquals(QuickEligibilityKind.EXCEEDS_MAX_TRADE, exceeds.kind)

    val unknown = QuickMarketCatalog.eligibility(
      option(price = 0.0), amountUsdt = 25.0, maxTradeAmountUsdt = 100.0,
      leverage = 5, availableUsdt = 1_000.0, accountConnected = true
    )
    assertEquals(QuickEligibilityKind.UNKNOWN, unknown.kind)
  }

  @Test
  fun effectiveMinNotional_isStepAligned() {
    // price 3, minQty 2, step 1 -> smallest qty 2 -> $6 > $5 minNotional.
    val e = QuickMarketCatalog.effectiveMinNotionalUsdt(
      option(price = 3.0, minNotional = 5.0, minQty = 2.0, stepSize = 1.0)
    )
    assertEquals(6.0, e, 0.001)
  }

  @Test
  fun filterAndSort_eligibleFirstThenCheapest() {
    val cheap = option("AAAUSDT", price = 1.0, minNotional = 5.0, minQty = 1.0, stepSize = 1.0)
    val pricey = option("BBBUSDT", price = 1.0, minNotional = 50.0, minQty = 1.0, stepSize = 1.0)
    val mid = option("CCCUSDT", price = 1.0, minNotional = 8.0, minQty = 1.0, stepSize = 1.0)
    val sorted = QuickMarketCatalog.sortForPicker(listOf(pricey, mid, cheap)) {
      QuickMarketCatalog.eligibility(it, 5.0, 100.0, 5, 1_000.0, true)
    }
    assertEquals(listOf("AAAUSDT", "CCCUSDT", "BBBUSDT"), sorted.map { it.first.symbol })
    assertEquals(
      listOf("AAAUSDT"),
      QuickMarketCatalog.filterByQuery(listOf(cheap, mid), "aaa").map { it.symbol }
    )
    assertEquals(3, QuickMarketCatalog.filterByQuery(listOf(cheap, mid, pricey), "").size)
  }

  // --- 2) Return-to-Main navigation policy ---

  @Test
  fun navigation_bottomBarVisibleOnModuleRoutes() {
    assertTrue(NavigationPolicy.isBottomBarVisible("trade"))
    assertTrue(NavigationPolicy.isBottomBarVisible("quick_trading"))
    assertTrue(NavigationPolicy.isBottomBarVisible("signal_trading"))
    assertTrue(NavigationPolicy.isBottomBarVisible("micro_growth"))
    assertTrue(NavigationPolicy.isBottomBarVisible("coin_detail"))
    assertTrue(NavigationPolicy.isBottomBarVisible("settings"))
    assertTrue(NavigationPolicy.isBottomBarVisible("notifications"))
    assertEquals("trade", NavigationPolicy.activeTabFor("quick_trading"))
    assertEquals("markets", NavigationPolicy.activeTabFor("coin_detail"))
    assertEquals("portfolio", NavigationPolicy.activeTabFor("history"))
    assertEquals("agent", NavigationPolicy.activeTabFor("ai_config"))
  }

  @Test
  fun navigation_guardsGraphLoadingAndSameRoute() {
    assertTrue(NavigationPolicy.shouldNavigate("quick_trading", "trade", true, false))
    assertFalse(NavigationPolicy.shouldNavigate("trade", "trade", true, false))
    assertFalse(NavigationPolicy.shouldNavigate("quick_trading", "trade", false, false))
    assertFalse(NavigationPolicy.shouldNavigate("quick_trading", "trade", true, true))
  }

  // --- 3) Dark mode ---

  @Test
  fun themeMode_defaultsToLightAndResolvesSystem() {
    assertEquals(ThemeMode.LIGHT, ThemeMode.fromId(null))
    assertEquals(ThemeMode.LIGHT, ThemeMode.fromId("bogus"))
    assertEquals(ThemeMode.DARK, ThemeMode.fromId("dark"))
    assertFalse(resolveDarkTheme(ThemeMode.LIGHT, systemInDarkTheme = true))
    assertTrue(resolveDarkTheme(ThemeMode.DARK, systemInDarkTheme = false))
    assertTrue(resolveDarkTheme(ThemeMode.SYSTEM, systemInDarkTheme = true))
    assertFalse(resolveDarkTheme(ThemeMode.SYSTEM, systemInDarkTheme = false))
  }

  private fun luminance(color: androidx.compose.ui.graphics.Color): Double {
    fun channel(c: Float): Double {
      val v = c.toDouble()
      return if (v <= 0.03928) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
    }
    return 0.2126 * channel(color.red) + 0.7152 * channel(color.green) +
      0.0722 * channel(color.blue)
  }

  private fun contrast(
    a: androidx.compose.ui.graphics.Color,
    b: androidx.compose.ui.graphics.Color
  ): Double {
    val la = luminance(a)
    val lb = luminance(b)
    return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
  }

  @Test
  fun darkPalette_keyPairsMeetContrast() {
    val c = DarkNemotradeColors
    assertTrue(contrast(c.textPrimary, c.background) >= 4.5)
    assertTrue(contrast(c.textPrimary, c.card) >= 4.5)
    assertTrue(contrast(c.textSecondary, c.card) >= 4.5)
    assertTrue(contrast(c.profit, c.profitBg) >= 3.0)
    assertTrue(contrast(c.loss, c.lossBg) >= 3.0)
    assertTrue(contrast(c.warning, c.warningBg) >= 3.0)
    assertTrue(contrast(c.goldText, c.card) >= 3.0)
    assertTrue(contrast(c.onAccent, c.emerald) >= 3.0)
  }

  @Test
  fun lightPalette_unchangedIdentityAndContrast() {
    val c = LightNemotradeColors
    val argb = (0xFF shl 24) or
      (kotlin.math.round(c.background.red * 255).toInt() shl 16) or
      (kotlin.math.round(c.background.green * 255).toInt() shl 8) or
      kotlin.math.round(c.background.blue * 255).toInt()
    assertEquals(0xFFF7F5EE.toInt(), argb)
    assertTrue(contrast(c.textPrimary, c.background) >= 4.5)
    assertTrue(contrast(c.textSecondary, c.card) >= 4.5)
  }

  // --- 4) Testnet isolation ---

  @Test
  fun environment_strictParsingRejectsUnknown() {
    assertEquals(BinanceEnvironment.MAINNET, BinanceEnvironment.parseStrict("mainnet"))
    assertEquals(BinanceEnvironment.TESTNET, BinanceEnvironment.parseStrict(" TESTNET "))
    assertNull(BinanceEnvironment.parseStrict("LIVE"))
    assertNull(BinanceEnvironment.parseStrict(""))
    assertNull(BinanceEnvironment.parseStrict(null))
    assertThrows(IllegalArgumentException::class.java) {
      BinanceEnvironment.requireStrict("PAPER")
    }
  }

  @Test
  fun environment_hostAllowlistsAreDisjointAndTestnetHasNoProduction() {
    val mainnet = BinanceEnvironment.MAINNET.futuresHosts.toSet()
    val testnet = BinanceEnvironment.TESTNET.futuresHosts.toSet()
    assertTrue(mainnet.intersect(testnet).isEmpty())
    assertFalse("https://testnet.binancefuture.com" in testnet)
    assertTrue("https://demo-fapi.binance.com" in testnet)
    assertTrue(testnet.none { it.contains("fapi.binance.com") && !it.contains("demo-") })
    assertEquals(
      BinanceEnvironment.TESTNET,
      BinanceEnvironment.environmentOfHost("https://demo-fapi.binance.com")
    )
    assertEquals(
      BinanceEnvironment.MAINNET,
      BinanceEnvironment.environmentOfHost("https://fapi.binance.com")
    )
    assertNull(BinanceEnvironment.environmentOfHost("https://evil.example.com"))
  }

  @Test
  fun vault_slotsAreSeparatePerEnvironment() {
    val mainnet = SecureBinanceVault.slotKeyFor("user1", BinanceEnvironment.MAINNET)
    val testnet = SecureBinanceVault.slotKeyFor("user1", BinanceEnvironment.TESTNET)
    assertEquals("enc_creds_user1_MAINNET", mainnet)
    assertEquals("enc_creds_user1_TESTNET", testnet)
    assertTrue(mainnet != testnet)
  }

  @Test
  fun testnet_neverUsesBackendAndSwitchBlockedWithActivePosition() {
    assertFalse(QuickExecutionRouting.usesBackend(BinanceEnvironment.TESTNET))
    assertTrue(QuickExecutionRouting.usesBackend(BinanceEnvironment.MAINNET))
    assertFalse(QuickEnvironmentPolicy.canSwitch(hasActivePosition = true))
    assertTrue(QuickEnvironmentPolicy.canSwitch(hasActivePosition = false))
  }

  private fun account(env: String, available: Double = 1_000.0) = ModulesAccountSummaryDto(
    connected = true,
    environment = env,
    isMainnet = env == "MAINNET",
    futuresEnabled = true,
    withdrawalsDisabled = true,
    availableUsdt = available
  )

  @Test
  fun validateEntry_testnetAccountAcceptedOnlyInTestnetMode() {
    val config = QuickTradingConfig()
    val stats = ModuleRealizedStatsDto()
    assertNull(
      QuickTradingEngine.validateRealEntry(
        config, account("TESTNET"), null, stats,
        QuickDirection.UP, 25.0, 50_000.0,
        environment = BinanceEnvironment.TESTNET
      )
    )
    // Mainnet account must never trade while the UI is in Testnet (and v.v.).
    assertTrue(
      QuickTradingEngine.validateRealEntry(
        config, account("MAINNET"), null, stats,
        QuickDirection.UP, 25.0, 50_000.0,
        environment = BinanceEnvironment.TESTNET
      ) != null
    )
    assertTrue(
      QuickTradingEngine.validateRealEntry(
        config, account("TESTNET"), null, stats,
        QuickDirection.UP, 25.0, 50_000.0,
        environment = BinanceEnvironment.MAINNET
      ) != null
    )
    // Unknown environment blocks.
    assertTrue(
      QuickTradingEngine.validateRealEntry(
        config, account(""), null, stats,
        QuickDirection.UP, 25.0, 50_000.0,
        environment = BinanceEnvironment.TESTNET
      ) != null
    )
  }

  @Test
  fun notifications_testnetPrefixAndDedupeSeparation() {
    fun summary(mode: String) = TradeOpenSummary(
      symbol = "BTCUSDT", positionSide = "LONG", leverage = 5, mode = mode,
      source = "QUICK", entryPrice = 50_000.0, quantity = 0.001,
      orderId = "12345", eventKey = "module|QUICK|evt1"
    )
    assertTrue(TradeNotificationText.openTitle(summary("TESTNET"), "en").startsWith("[TESTNET]"))
    assertTrue(TradeNotificationText.openTitle(summary("TESTNET"), "ar").startsWith("[TESTNET]"))
    assertFalse(TradeNotificationText.openTitle(summary("MAINNET"), "en").startsWith("[TESTNET]"))

    val testnetKeys = TradeNotificationText.openEventKeys(summary("TESTNET"))
    val mainnetKeys = TradeNotificationText.openEventKeys(summary("MAINNET"))
    assertTrue(testnetKeys.all { it.startsWith("env|TESTNET|") })
    assertTrue(testnetKeys.intersect(mainnetKeys.toSet()).isEmpty())
  }
}
