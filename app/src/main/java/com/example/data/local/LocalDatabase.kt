package com.example.data.local

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

@Entity(tableName = "cached_tickers")
data class CachedTickerEntity(
  @PrimaryKey val symbol: String,
  val lastPrice: Double,
  val priceChangePercent: Double,
  val quoteVolume: Double,
  val highPrice: Double,
  val lowPrice: Double,
  val updatedAtMs: Long
)

@Entity(
  tableName = "app_notifications",
  indices = [Index(value = ["eventId"])]
)
data class AppNotificationEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0L,
  val category: String,
  val title: String,
  val body: String,
  val symbol: String,
  val createdAtMs: Long,
  val isRead: Boolean = false,
  val eventId: String = "",
  val environment: String = "",
  val positionKey: String = "",
  val origin: String = "",
  val positionSide: String = "",
  val entryPrice: Double = 0.0,
  val quantity: Double = 0.0,
  val leverage: Int = 1,
  val stopLoss: Double = 0.0,
  val takeProfit: Double = 0.0,
  val currentPnlUsdt: Double = 0.0,
  val tradeStatus: String = "",
  val urgent: Boolean = false
)

@Entity(
  tableName = "unified_positions",
  indices = [Index(value = ["environment", "status"])]
)
data class UnifiedPositionEntity(
  @PrimaryKey val positionKey: String,
  val environment: String,
  val mode: String,
  val origin: String,
  val symbol: String,
  val positionSide: String,
  val leverage: Int,
  val marginType: String,
  val openedAtMs: Long,
  val entryPrice: Double,
  val markPrice: Double,
  val quantity: Double,
  val origQty: Double,
  val executedQty: Double,
  val notionalUsdt: Double,
  val initialMarginUsdt: Double,
  val maintenanceMarginUsdt: Double,
  val unrealizedPnlUsdt: Double,
  val realizedPnlUsdt: Double,
  val entryFeeUsdt: Double,
  val exitFeeUsdt: Double,
  val fundingFeeUsdt: Double,
  val liquidationPrice: Double,
  val stopLoss: Double,
  val takeProfit: Double,
  val entryOrderId: String,
  val entryOrderStatus: String,
  val stopLossOrderId: String,
  val takeProfitOrderId: String,
  val stopLossVerified: Boolean,
  val takeProfitVerified: Boolean,
  val stopLossStatus: String,
  val takeProfitStatus: String,
  val trailingStopEnabled: Boolean,
  val status: String,
  val lastSyncAtMs: Long
) {
  fun netPnlAfterFeesUsdt(): Double = unrealizedPnlUsdt + realizedPnlUsdt - entryFeeUsdt - exitFeeUsdt + fundingFeeUsdt
}

@Entity(
  tableName = "closed_trade_reports",
  indices = [Index(value = ["environment", "closedAtMs"])]
)
data class ClosedTradeReportEntity(
  @PrimaryKey val id: String,
  val positionKey: String,
  val environment: String,
  val mode: String,
  val origin: String,
  val symbol: String,
  val positionSide: String,
  val leverage: Int,
  val quantity: Double,
  val entryPrice: Double,
  val exitPrice: Double,
  val grossPnlUsdt: Double,
  val entryFeeUsdt: Double,
  val exitFeeUsdt: Double,
  val fundingFeeUsdt: Double,
  val totalFeesUsdt: Double,
  val netPnlUsdt: Double,
  val roePct: Double,
  val durationMs: Long,
  val closingReason: String,
  val closingReasonCode: String,
  val entryOrderId: String,
  val exitOrderId: String,
  val stopLoss: Double,
  val takeProfit: Double,
  val openedAtMs: Long,
  val closedAtMs: Long
)

@Entity(
  tableName = "trade_execution_events",
  indices = [Index(value = ["positionKey", "createdAtMs"])]
)
data class TradeExecutionEventEntity(
  @PrimaryKey val id: String,
  val positionKey: String,
  val environment: String,
  val symbol: String,
  val eventType: String,
  val title: String,
  val detail: String,
  val price: Double,
  val quantity: Double,
  val orderId: String,
  val createdAtMs: Long
)

@Dao
interface CachedTickerDao {
  @Query("SELECT * FROM cached_tickers ORDER BY quoteVolume DESC")
  fun observeTickers(): Flow<List<CachedTickerEntity>>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertAll(items: List<CachedTickerEntity>)
}

@Dao
interface AppNotificationDao {
  @Query("SELECT * FROM app_notifications ORDER BY createdAtMs DESC LIMIT 200")
  fun observeAll(): Flow<List<AppNotificationEntity>>

  @Query("SELECT * FROM app_notifications WHERE (environment = '' OR environment = :env) ORDER BY createdAtMs DESC LIMIT 200")
  fun observeByEnvironment(env: String): Flow<List<AppNotificationEntity>>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insert(item: AppNotificationEntity)

  @Query("SELECT COUNT(*) FROM app_notifications WHERE eventId = :eventId")
  suspend fun countByEventId(eventId: String): Int

  @Transaction
  suspend fun insertIfNew(item: AppNotificationEntity): Boolean {
    if (item.eventId.isNotBlank() && countByEventId(item.eventId) > 0) {
      return false
    }
    insert(item)
    return true
  }

  @Query("UPDATE app_notifications SET isRead = 1")
  suspend fun markAllRead()

  @Query("DELETE FROM app_notifications")
  suspend fun clearAll()
}

@Dao
interface UnifiedTradeDao {
  @Query("SELECT * FROM unified_positions WHERE environment = :env AND status = 'OPEN' ORDER BY openedAtMs DESC")
  fun observeOpenPositionsByEnv(env: String): Flow<List<UnifiedPositionEntity>>

  @Query("SELECT * FROM unified_positions WHERE status = 'OPEN' ORDER BY openedAtMs DESC")
  fun observeAllOpenPositions(): Flow<List<UnifiedPositionEntity>>

  @Query("SELECT * FROM unified_positions WHERE positionKey = :positionKey LIMIT 1")
  fun observePositionByKey(positionKey: String): Flow<UnifiedPositionEntity?>

  @Query("SELECT * FROM unified_positions WHERE positionKey = :positionKey LIMIT 1")
  suspend fun getPositionByKey(positionKey: String): UnifiedPositionEntity?

  @Query("SELECT * FROM unified_positions WHERE environment = :env AND status = 'OPEN'")
  suspend fun getOpenPositionsByEnv(env: String): List<UnifiedPositionEntity>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertPosition(pos: UnifiedPositionEntity)

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertPositions(positions: List<UnifiedPositionEntity>)

  @Query("UPDATE unified_positions SET status = :status, exitFeeUsdt = :exitFeeUsdt, realizedPnlUsdt = :realizedPnlUsdt, lastSyncAtMs = :syncAtMs WHERE positionKey = :positionKey")
  suspend fun markPositionClosed(
    positionKey: String,
    status: String,
    exitFeeUsdt: Double,
    realizedPnlUsdt: Double,
    syncAtMs: Long
  )

  @Query("DELETE FROM unified_positions WHERE positionKey = :positionKey")
  suspend fun deletePositionByKey(positionKey: String)

  @Query("SELECT * FROM closed_trade_reports WHERE environment = :env ORDER BY closedAtMs DESC LIMIT 200")
  fun observeClosedReportsByEnv(env: String): Flow<List<ClosedTradeReportEntity>>

  @Query("SELECT * FROM closed_trade_reports ORDER BY closedAtMs DESC LIMIT 200")
  fun observeAllClosedReports(): Flow<List<ClosedTradeReportEntity>>

  @Query("SELECT * FROM closed_trade_reports WHERE positionKey = :positionKey ORDER BY closedAtMs DESC LIMIT 1")
  fun observeLatestClosedReportForPosition(positionKey: String): Flow<ClosedTradeReportEntity?>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insertClosedReport(report: ClosedTradeReportEntity)

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insertClosedReports(reports: List<ClosedTradeReportEntity>)

  @Query("SELECT * FROM trade_execution_events WHERE positionKey = :positionKey ORDER BY createdAtMs DESC LIMIT 100")
  fun observeEventsForPosition(positionKey: String): Flow<List<TradeExecutionEventEntity>>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insertEvent(event: TradeExecutionEventEntity)

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insertEvents(events: List<TradeExecutionEventEntity>)
}

internal val MIGRATION_1_2 = object : Migration(1, 2) {
  override fun migrate(db: SupportSQLiteDatabase) {
    db.execSQL(
      """
      CREATE TABLE IF NOT EXISTS `app_notifications` (
        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
        `category` TEXT NOT NULL,
        `title` TEXT NOT NULL,
        `body` TEXT NOT NULL,
        `symbol` TEXT NOT NULL,
        `createdAtMs` INTEGER NOT NULL,
        `isRead` INTEGER NOT NULL DEFAULT 0
      )
      """.trimIndent()
    )
  }
}

internal val MIGRATION_2_3 = object : Migration(2, 3) {
  override fun migrate(db: SupportSQLiteDatabase) {
    db.execSQL("ALTER TABLE `app_notifications` ADD COLUMN `eventId` TEXT NOT NULL DEFAULT ''")
    db.execSQL("ALTER TABLE `app_notifications` ADD COLUMN `environment` TEXT NOT NULL DEFAULT ''")
    db.execSQL("ALTER TABLE `app_notifications` ADD COLUMN `positionKey` TEXT NOT NULL DEFAULT ''")
    db.execSQL("ALTER TABLE `app_notifications` ADD COLUMN `origin` TEXT NOT NULL DEFAULT ''")
    db.execSQL("ALTER TABLE `app_notifications` ADD COLUMN `positionSide` TEXT NOT NULL DEFAULT ''")
    db.execSQL("ALTER TABLE `app_notifications` ADD COLUMN `entryPrice` REAL NOT NULL DEFAULT 0.0")
    db.execSQL("ALTER TABLE `app_notifications` ADD COLUMN `quantity` REAL NOT NULL DEFAULT 0.0")
    db.execSQL("ALTER TABLE `app_notifications` ADD COLUMN `leverage` INTEGER NOT NULL DEFAULT 1")
    db.execSQL("ALTER TABLE `app_notifications` ADD COLUMN `stopLoss` REAL NOT NULL DEFAULT 0.0")
    db.execSQL("ALTER TABLE `app_notifications` ADD COLUMN `takeProfit` REAL NOT NULL DEFAULT 0.0")
    db.execSQL("ALTER TABLE `app_notifications` ADD COLUMN `currentPnlUsdt` REAL NOT NULL DEFAULT 0.0")
    db.execSQL("ALTER TABLE `app_notifications` ADD COLUMN `tradeStatus` TEXT NOT NULL DEFAULT ''")
    db.execSQL("ALTER TABLE `app_notifications` ADD COLUMN `urgent` INTEGER NOT NULL DEFAULT 0")
    db.execSQL("CREATE INDEX IF NOT EXISTS `index_app_notifications_eventId` ON `app_notifications` (`eventId`)")

    db.execSQL(
      """
      CREATE TABLE IF NOT EXISTS `unified_positions` (
        `positionKey` TEXT NOT NULL PRIMARY KEY,
        `environment` TEXT NOT NULL,
        `mode` TEXT NOT NULL,
        `origin` TEXT NOT NULL,
        `symbol` TEXT NOT NULL,
        `positionSide` TEXT NOT NULL,
        `leverage` INTEGER NOT NULL,
        `marginType` TEXT NOT NULL,
        `openedAtMs` INTEGER NOT NULL,
        `entryPrice` REAL NOT NULL,
        `markPrice` REAL NOT NULL,
        `quantity` REAL NOT NULL,
        `origQty` REAL NOT NULL,
        `executedQty` REAL NOT NULL,
        `notionalUsdt` REAL NOT NULL,
        `initialMarginUsdt` REAL NOT NULL,
        `maintenanceMarginUsdt` REAL NOT NULL,
        `unrealizedPnlUsdt` REAL NOT NULL,
        `realizedPnlUsdt` REAL NOT NULL,
        `entryFeeUsdt` REAL NOT NULL,
        `exitFeeUsdt` REAL NOT NULL,
        `fundingFeeUsdt` REAL NOT NULL,
        `liquidationPrice` REAL NOT NULL,
        `stopLoss` REAL NOT NULL,
        `takeProfit` REAL NOT NULL,
        `entryOrderId` TEXT NOT NULL,
        `entryOrderStatus` TEXT NOT NULL,
        `stopLossOrderId` TEXT NOT NULL,
        `takeProfitOrderId` TEXT NOT NULL,
        `stopLossVerified` INTEGER NOT NULL,
        `takeProfitVerified` INTEGER NOT NULL,
        `stopLossStatus` TEXT NOT NULL,
        `takeProfitStatus` TEXT NOT NULL,
        `trailingStopEnabled` INTEGER NOT NULL,
        `status` TEXT NOT NULL,
        `lastSyncAtMs` INTEGER NOT NULL
      )
      """.trimIndent()
    )
    db.execSQL("CREATE INDEX IF NOT EXISTS `index_unified_positions_environment_status` ON `unified_positions` (`environment`, `status`)")

    db.execSQL(
      """
      CREATE TABLE IF NOT EXISTS `closed_trade_reports` (
        `id` TEXT NOT NULL PRIMARY KEY,
        `positionKey` TEXT NOT NULL,
        `environment` TEXT NOT NULL,
        `mode` TEXT NOT NULL,
        `origin` TEXT NOT NULL,
        `symbol` TEXT NOT NULL,
        `positionSide` TEXT NOT NULL,
        `leverage` INTEGER NOT NULL,
        `quantity` REAL NOT NULL,
        `entryPrice` REAL NOT NULL,
        `exitPrice` REAL NOT NULL,
        `grossPnlUsdt` REAL NOT NULL,
        `entryFeeUsdt` REAL NOT NULL,
        `exitFeeUsdt` REAL NOT NULL,
        `fundingFeeUsdt` REAL NOT NULL,
        `totalFeesUsdt` REAL NOT NULL,
        `netPnlUsdt` REAL NOT NULL,
        `roePct` REAL NOT NULL,
        `durationMs` INTEGER NOT NULL,
        `closingReason` TEXT NOT NULL,
        `closingReasonCode` TEXT NOT NULL,
        `entryOrderId` TEXT NOT NULL,
        `exitOrderId` TEXT NOT NULL,
        `stopLoss` REAL NOT NULL,
        `takeProfit` REAL NOT NULL,
        `openedAtMs` INTEGER NOT NULL,
        `closedAtMs` INTEGER NOT NULL
      )
      """.trimIndent()
    )
    db.execSQL("CREATE INDEX IF NOT EXISTS `index_closed_trade_reports_environment_closedAtMs` ON `closed_trade_reports` (`environment`, `closedAtMs`)")

    db.execSQL(
      """
      CREATE TABLE IF NOT EXISTS `trade_execution_events` (
        `id` TEXT NOT NULL PRIMARY KEY,
        `positionKey` TEXT NOT NULL,
        `environment` TEXT NOT NULL,
        `symbol` TEXT NOT NULL,
        `eventType` TEXT NOT NULL,
        `title` TEXT NOT NULL,
        `detail` TEXT NOT NULL,
        `price` REAL NOT NULL,
        `quantity` REAL NOT NULL,
        `orderId` TEXT NOT NULL,
        `createdAtMs` INTEGER NOT NULL
      )
      """.trimIndent()
    )
    db.execSQL("CREATE INDEX IF NOT EXISTS `index_trade_execution_events_positionKey_createdAtMs` ON `trade_execution_events` (`positionKey`, `createdAtMs`)")
  }
}

@Database(
  entities = [
    CachedTickerEntity::class,
    AppNotificationEntity::class,
    UnifiedPositionEntity::class,
    ClosedTradeReportEntity::class,
    TradeExecutionEventEntity::class
  ],
  version = 3,
  exportSchema = false
)
abstract class NemotradeDatabase : RoomDatabase() {
  abstract fun tickerDao(): CachedTickerDao
  abstract fun notificationDao(): AppNotificationDao
  abstract fun unifiedTradeDao(): UnifiedTradeDao

  companion object {
    @Volatile
    private var INSTANCE: NemotradeDatabase? = null

    fun getInstance(context: Context): NemotradeDatabase {
      return INSTANCE ?: synchronized(this) {
        INSTANCE ?: Room.databaseBuilder(
          context.applicationContext,
          NemotradeDatabase::class.java,
          "nemotrade_cache.db"
        )
          .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
          .build()
          .also { INSTANCE = it }
      }
    }
  }
}

private val Context.dataStore by preferencesDataStore(name = "nemotrade_prefs")

object DashboardWidgetIds {
  const val BALANCE = "BALANCE"
  const val ENGINE_STATUS = "ENGINE"
  const val POSITIONS_ORDERS = "POSITIONS_ORDERS"
  const val MARKET_OVERVIEW = "MARKET_OVERVIEW"
  const val AI_INSIGHTS = "AI_INSIGHTS"
  const val QUICK_TOOLS = "QUICK_TOOLS"
  const val RECENT_TRADES = "RECENT_TRADES"

  val DEFAULT_ORDER = listOf(
    BALANCE,
    ENGINE_STATUS,
    POSITIONS_ORDERS,
    MARKET_OVERVIEW,
    AI_INSIGHTS,
    QUICK_TOOLS,
    RECENT_TRADES
  )
}

class AppPreferencesStore(context: Context) {
  private val appContext = context.applicationContext
  private val keyLanguage = stringPreferencesKey("language")
  private val keyBackendUrl = stringPreferencesKey("backend_url")
  private val keyWorkerToken = stringPreferencesKey("worker_access_token")
  private val keyCapitalResetMigrated = booleanPreferencesKey("stale_capital_reset_v2")
  private val keyAccentPreset = stringPreferencesKey("theme_accent_preset")
  private val keyCurrencyDisplay = stringPreferencesKey("currency_display")
  private val keyNotificationsEnabled = booleanPreferencesKey("notifications_enabled")
  private val keyKeepTrackingEnabled = booleanPreferencesKey("keep_tracking_enabled")
  private val keyScanAllMarkets = booleanPreferencesKey("scan_all_markets")
  private val keyScannerCategory = stringPreferencesKey("scanner_category")
  private val keyPreferredAiProvider = stringPreferencesKey("preferred_ai_provider")
  private val keyPreferredAiModel = stringPreferencesKey("preferred_ai_model")
  private val keyAllowAiFailover = booleanPreferencesKey("allow_ai_failover")
  private val keyWidgetOrder = stringPreferencesKey("dashboard_widget_order")
  private val keyHiddenWidgets = stringPreferencesKey("dashboard_hidden_widgets")

  val languageFlow: Flow<String> = appContext.dataStore.data.map { it[keyLanguage] ?: "en" }
  val backendUrlFlow: Flow<String> = appContext.dataStore.data.map { it[keyBackendUrl] ?: "" }
  val workerTokenFlow: Flow<String> = appContext.dataStore.data.map { it[keyWorkerToken] ?: "" }
  val capitalResetMigratedFlow: Flow<Boolean> = appContext.dataStore.data.map { it[keyCapitalResetMigrated] ?: false }
  val accentPresetFlow: Flow<String> = appContext.dataStore.data.map { it[keyAccentPreset] ?: "CYBER_VIOLET" }
  val currencyDisplayFlow: Flow<String> = appContext.dataStore.data.map { it[keyCurrencyDisplay] ?: "USDT" }
  val notificationsEnabledFlow: Flow<Boolean> = appContext.dataStore.data.map { it[keyNotificationsEnabled] ?: true }
  val keepTrackingEnabledFlow: Flow<Boolean> = appContext.dataStore.data.map { it[keyKeepTrackingEnabled] ?: true }
  val scanAllMarketsFlow: Flow<Boolean> = appContext.dataStore.data.map { it[keyScanAllMarkets] ?: false }
  val scannerCategoryFlow: Flow<String> = appContext.dataStore.data.map { prefs ->
    val explicit = prefs[keyScannerCategory]
    if (!explicit.isNullOrBlank()) explicit
    else if (prefs[keyScanAllMarkets] == true) "ALL" else "FAV"
  }
  val preferredAiProviderFlow: Flow<String> = appContext.dataStore.data.map {
    it[keyPreferredAiProvider]?.ifBlank { "AUTO" } ?: "AUTO"
  }
  val preferredAiModelFlow: Flow<String> = appContext.dataStore.data.map {
    it[keyPreferredAiModel] ?: ""
  }
  val allowAiFailoverFlow: Flow<Boolean> = appContext.dataStore.data.map {
    it[keyAllowAiFailover] ?: true
  }

  val widgetOrderFlow: Flow<List<String>> = appContext.dataStore.data.map { prefs ->
    val saved = prefs[keyWidgetOrder]?.split(",")?.filter { it.isNotBlank() }.orEmpty()
    if (saved.isEmpty()) DashboardWidgetIds.DEFAULT_ORDER
    else (saved + DashboardWidgetIds.DEFAULT_ORDER).distinct()
  }

  val hiddenWidgetsFlow: Flow<Set<String>> = appContext.dataStore.data.map { prefs ->
    prefs[keyHiddenWidgets]?.split(",")?.filter { it.isNotBlank() }?.toSet() ?: emptySet()
  }

  suspend fun setLanguage(language: String) {
    appContext.dataStore.edit { it[keyLanguage] = if (language == "ar") "ar" else "en" }
  }

  suspend fun setBackendUrl(url: String) {
    appContext.dataStore.edit { it[keyBackendUrl] = url.trim() }
  }

  suspend fun setWorkerToken(token: String) {
    appContext.dataStore.edit { it[keyWorkerToken] = token.trim() }
  }

  suspend fun setCapitalResetMigrated(done: Boolean) {
    appContext.dataStore.edit { it[keyCapitalResetMigrated] = done }
  }

  suspend fun setAccentPreset(preset: String) {
    appContext.dataStore.edit { it[keyAccentPreset] = preset }
  }

  suspend fun setCurrencyDisplay(currency: String) {
    appContext.dataStore.edit { it[keyCurrencyDisplay] = currency }
  }

  suspend fun setNotificationsEnabled(enabled: Boolean) {
    appContext.dataStore.edit { it[keyNotificationsEnabled] = enabled }
  }

  suspend fun setKeepTrackingEnabled(enabled: Boolean) {
    appContext.dataStore.edit { it[keyKeepTrackingEnabled] = enabled }
  }

  suspend fun setScanAllMarkets(enabled: Boolean) {
    appContext.dataStore.edit {
      it[keyScanAllMarkets] = enabled
      it[keyScannerCategory] = if (enabled) "ALL" else "FAV"
    }
  }

  suspend fun setScannerCategory(category: String) {
    val norm = when (category.trim().uppercase()) {
      "ALL" -> "ALL"
      "GAINERS" -> "GAINERS"
      "LOSERS" -> "LOSERS"
      "HOT", "TRENDING" -> "HOT"
      else -> "FAV"
    }
    appContext.dataStore.edit {
      it[keyScannerCategory] = norm
      it[keyScanAllMarkets] = (norm != "FAV")
    }
  }

  suspend fun setWidgetOrder(order: List<String>) {
    appContext.dataStore.edit { it[keyWidgetOrder] = order.distinct().joinToString(",") }
  }

  suspend fun setHiddenWidgets(hidden: Set<String>) {
    appContext.dataStore.edit { it[keyHiddenWidgets] = hidden.joinToString(",") }
  }

  suspend fun setPreferredAiGateway(provider: String, model: String, allowFailover: Boolean) {
    val norm = when (provider.trim().uppercase()) {
      "GROQ", "OPENROUTER", "SAMBANOVA", "GEMINI" -> provider.trim().uppercase()
      else -> "AUTO"
    }
    appContext.dataStore.edit {
      it[keyPreferredAiProvider] = norm
      it[keyPreferredAiModel] = model.trim().take(120)
      it[keyAllowAiFailover] = allowFailover
    }
  }
}
