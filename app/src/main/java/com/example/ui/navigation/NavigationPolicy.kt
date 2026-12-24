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
