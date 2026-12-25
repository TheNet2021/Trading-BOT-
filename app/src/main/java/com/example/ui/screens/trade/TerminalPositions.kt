package com.example.ui.screens.trade

import com.example.data.model.SpotPosition
import com.example.data.remote.BinanceFuturesPositionDto
import kotlin.math.abs

/**
 * Which positions the Trade Terminal must show.
 *
 * Root cause of "opened trade does not appear here": the terminal only
 * received the Firestore ledger ([SpotPosition]) while real exchange
 * positions live in the synced Binance account (what Portfolio shows).
 * A manual/Signal/Quick live or Testnet open never writes a ledger row,
 * so the terminal misleadingly showed 0. The terminal now merges both:
 * every live exchange position (environment-tagged) plus ledger rows that
 * are not already represented live (PAPER rows, or symbols with no live
 * counterpart), so nothing open is hidden and nothing is duplicated.
 */
object TerminalPositionsPolicy {

  fun liveOpen(positions: List<BinanceFuturesPositionDto>): List<BinanceFuturesPositionDto> =
    positions.filter { abs(it.positionAmt) > 0.0 }

  fun ledgerToShow(
    ledger: List<SpotPosition>,
    live: List<BinanceFuturesPositionDto>
  ): List<SpotPosition> {
    val liveKeys = liveOpen(live).map {
      "${it.symbol.uppercase()}|${it.positionSide.uppercase()}"
    }.toSet()
    return ledger.filter { pos ->
      pos.status == "OPEN" &&
        (pos.mode.equals("PAPER", ignoreCase = true) ||
          "${pos.symbol.uppercase()}|${pos.positionSide.uppercase()}" !in liveKeys)
    }
  }

  fun totalOpenCount(
    ledger: List<SpotPosition>,
    live: List<BinanceFuturesPositionDto>
  ): Int = liveOpen(live).size + ledgerToShow(ledger, live).size

  /** Environment badge for a live position; blank stays UNKNOWN, never guessed. */
  fun environmentBadge(environment: String): String =
    environment.trim().uppercase().ifBlank { "UNKNOWN" }
}
