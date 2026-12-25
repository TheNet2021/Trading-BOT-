package com.example.ui.navigation

/**
 * Pure navigation decisions for the app shell, unit-tested.
 *
 * The "return to Main" freeze had three navigation causes: the four
 * trading-center tabs used asymmetric semantics (leaving Main pushed without
 * popUpTo, returning popped to start with save/restore, stacking duplicate
 * destinations), the bottom bar vanished on module routes trapping the user,
 * and navigation could fire before the NavHost graph existed (initial
 * loading), throwing IllegalStateException from findStartDestination.
 */
object NavigationPolicy {

  val topLevelRoutes: Set<String> = setOf("home", "markets", "trade", "agent", "portfolio")

  /** Trading-center module routes that share the Main tab's switcher. */
  val tradingModuleRoutes: Set<String> = setOf(
    "trade",
    "trading_center",
    "quick_trading",
    "signal_trading",
    "micro_growth",
    "autonomous_engine",
    "market_intelligence",
    "capital_protection",
    "profit_optimization",
    "self_learning"
  )

  /**
   * Bottom bar is ALWAYS visible inside the post-login shell (user
   * requirement), on every route including sub-screens and modules.
   * Login/PIN render outside this shell, so they are the only exception.
   */
  fun isBottomBarVisible(route: String?): Boolean = route != null

  // --- Bottom-bar window-inset geometry -----------------------------------
  //
  // MainActivity calls enableEdgeToEdge(), so the app draws behind the
  // Android system navigation bar. Material3 Scaffold does NOT inset its
  // bottomBar slot for the system bars (a stock NavigationBar insets
  // itself; our custom floating pill must do the same). Without
  // Modifier.navigationBarsPadding() the pill sat flush with the physical
  // bottom edge with only 8dp of padding, so on a 3-button device the
  // ~48dp system bar covered the labels/gold dot and intercepted every
  // tap on the five tabs (user report: "buttons at the bottom cannot be
  // pressed", Galaxy A15, dark mode). The pill must therefore always sit
  // ABOVE the navigation-bar inset, plus a constant floating gap so it
  // also clears the gesture bar when the inset is small or zero.
  // Scaffold then reserves the full bottomBar height (inset included) in
  // its content padding, so scrollable content ends above the pill with
  // no double inset.

  /** Constant gap between the pill and the top of the system nav bar. */
  const val BOTTOM_BAR_FLOAT_GAP_DP: Int = 10

  /** Minimum touch-target height of each of the five tabs (>= 48dp). */
  const val BOTTOM_BAR_MIN_TOUCH_TARGET_DP: Int = 56

  /**
   * Distance from the physical bottom edge to the bottom of the pill for
   * a given navigation-bar inset (dp): the full inset plus the floating
   * gap. Negative/zero insets (gesture mode on some devices) still leave
   * the gap, and a 3-button inset (~48dp) lifts the whole pill above the
   * system buttons.
   */
  fun bottomBarClearanceDp(navigationBarsInsetDp: Int): Int =
    maxOf(0, navigationBarsInsetDp) + BOTTOM_BAR_FLOAT_GAP_DP

  /** Which of the five tabs is highlighted for any route. */
  fun activeTabFor(route: String?): String = when (route) {
    "home", "hub", "notifications", "settings", "tools" -> "home"
    "markets", "coin_detail", "market_intelligence" -> "markets"
    in tradingModuleRoutes -> "trade"
    "agent", "ai_config", "decisions", "strategies", "performance", "self_learning" -> "agent"
    "portfolio", "history", "capital", "capital_protection", "risk", "binance" -> "portfolio"
    else -> "home"
  }

  /**
   * A top-level/module navigation may proceed only when the graph is set,
   * initial loading finished, and the target differs from the current route.
   */
  fun shouldNavigate(
    currentRoute: String?,
    targetRoute: String,
    graphReady: Boolean,
    isInitialLoading: Boolean
  ): Boolean =
    graphReady && !isInitialLoading && targetRoute.isNotBlank() &&
      currentRoute != targetRoute
}
