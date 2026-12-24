package com.example.data.remote

/**
 * The two Binance USD-M Futures environments the app may ever talk to.
 *
 * Host allowlists are explicit and disjoint: a TESTNET request can only ever
 * reach a testnet/demo host and a MAINNET request only a production host.
 * Parsing is strict — an unknown environment string is rejected instead of
 * silently degrading to TESTNET (the old normalizeEnv behaviour), because a
 * silent guess about which environment a key belongs to is how test keys end
 * up on production hosts (or the reverse).
 */
enum class BinanceEnvironment(
  val futuresHosts: List<String>,
  val streamHost: String,
  val isTestnet: Boolean
) {
  MAINNET(
    futuresHosts = listOf(
      "https://fapi.binance.com",
      "https://fapi1.binance.com",
      "https://fapi2.binance.com",
      "https://fapi3.binance.com"
    ),
    streamHost = "wss://fstream.binance.com/stream",
    isTestnet = false
  ),
  TESTNET(
    // Classic Futures testnet first, then the Demo Trading host that current
    // Binance docs issue keys for (demo.binance.com). Both are virtual-funds
    // only; neither can ever reach production.
    futuresHosts = listOf(
      "https://testnet.binancefuture.com",
      "https://demo-fapi.binance.com"
    ),
    streamHost = "wss://stream.binancefuture.com/stream",
    isTestnet = true
  );

  /** Short badge shown wherever this environment is active. */
  val badge: String get() = if (isTestnet) "TESTNET" else "MAINNET LIVE"

  fun allowsHost(host: String): Boolean {
    val clean = host.trim().trimEnd('/').lowercase()
    return futuresHosts.any { it.lowercase() == clean } ||
      streamHost.lowercase() == clean
  }

  companion object {
    /** Strict parse: only MAINNET / TESTNET (any case) are accepted. */
    fun parseStrict(raw: String?): BinanceEnvironment? =
      when (raw?.trim()?.uppercase()) {
        "MAINNET" -> MAINNET
        "TESTNET" -> TESTNET
        else -> null
      }

    fun requireStrict(raw: String?): BinanceEnvironment =
      parseStrict(raw)
        ?: throw IllegalArgumentException(
          "Unknown Binance environment '${raw.orEmpty()}'. Expected MAINNET or TESTNET; refusing to guess."
        )

    /** True when [host] belongs to exactly one environment's allowlist. */
    fun environmentOfHost(host: String): BinanceEnvironment? =
      entries.firstOrNull { it.allowsHost(host) }
  }
}
