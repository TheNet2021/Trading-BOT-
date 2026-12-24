package com.example

import com.example.ui.navigation.NavigationPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression tests for the unpressable bottom navigation bar.
 *
 * Root cause: MainActivity is edge-to-edge and Material3 Scaffold does not
 * inset its bottomBar slot, so the custom floating pill — which had only
 * 8dp of padding and no navigationBarsPadding() — sat underneath the
 * Android system navigation bar. On a 3-button device (Galaxy A15) the
 * system bar covered the labels and intercepted every tap.
 *
 * The composable now applies Modifier.navigationBarsPadding() plus
 * [NavigationPolicy.BOTTOM_BAR_FLOAT_GAP_DP]; these tests pin the geometry
 * contract that keeps the whole pill, and each tab's touch target, clear
 * of the system bar in both 3-button and gesture modes.
 */
class BottomNavigationUnitTest {

  @Test
  fun clearance_threeButtonNavBar_liftsPillFullyAboveSystemButtons() {
    // Typical 3-button navigation bar inset is ~48dp; the pill bottom must
    // end up strictly above it, with the floating gap to spare.
    val clearance = NavigationPolicy.bottomBarClearanceDp(48)
    assertEquals(48 + NavigationPolicy.BOTTOM_BAR_FLOAT_GAP_DP, clearance)
    assertTrue(clearance > 48)
  }

  @Test
  fun clearance_gestureNavBar_keepsFloatingGap() {
    // Gesture mode: small inset on some devices, zero on others. Either
    // way the pill floats at least the gap above the bottom edge so taps
    // are not swallowed by the gesture area.
    assertEquals(
      16 + NavigationPolicy.BOTTOM_BAR_FLOAT_GAP_DP,
      NavigationPolicy.bottomBarClearanceDp(16)
    )
    assertEquals(
      NavigationPolicy.BOTTOM_BAR_FLOAT_GAP_DP,
      NavigationPolicy.bottomBarClearanceDp(0)
    )
    assertTrue(NavigationPolicy.BOTTOM_BAR_FLOAT_GAP_DP >= 8)
  }

  @Test
  fun clearance_negativeInset_neverPullsPillBelowGap() {
    assertEquals(
      NavigationPolicy.BOTTOM_BAR_FLOAT_GAP_DP,
      NavigationPolicy.bottomBarClearanceDp(-24)
    )
  }

  @Test
  fun touchTarget_eachTabAtLeast48dp() {
    assertTrue(NavigationPolicy.BOTTOM_BAR_MIN_TOUCH_TARGET_DP >= 48)
  }

  @Test
  fun bottomBar_visibleOnEveryPostLoginRoute() {
    val routes = listOf(
      "home", "markets", "trade", "agent", "portfolio",
      "quick_trading", "signal_trading", "micro_growth",
      "autonomous_engine", "coin_detail", "settings", "notifications",
      "history", "hub", "tools", "binance", "ai_config", "capital", "risk"
    )
    routes.forEach { route ->
      assertTrue("bottom bar hidden on $route", NavigationPolicy.isBottomBarVisible(route))
    }
    // No route yet (pre-login / graph not ready) is the only hidden state;
    // login/PIN render outside the shell entirely.
    assertFalse(NavigationPolicy.isBottomBarVisible(null))
  }

  @Test
  fun activeTab_fiveTabsAndSubScreensMapToTheirSection() {
    assertEquals(
      setOf("home", "markets", "trade", "agent", "portfolio"),
      NavigationPolicy.topLevelRoutes
    )
    NavigationPolicy.topLevelRoutes.forEach { tab ->
      assertEquals(tab, NavigationPolicy.activeTabFor(tab))
    }
    assertEquals("markets", NavigationPolicy.activeTabFor("coin_detail"))
    assertEquals("trade", NavigationPolicy.activeTabFor("quick_trading"))
    assertEquals("trade", NavigationPolicy.activeTabFor("autonomous_engine"))
    assertEquals("agent", NavigationPolicy.activeTabFor("ai_config"))
    assertEquals("portfolio", NavigationPolicy.activeTabFor("history"))
    assertEquals("home", NavigationPolicy.activeTabFor("settings"))
    assertEquals("home", NavigationPolicy.activeTabFor(null))
  }
}
