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

  /** Bottom bar stays visible on top-level and module routes alike. */
  fun isBottomBarVisible(route: String?): Boolean =
    route in topLevelRoutes || route in tradingModuleRoutes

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
