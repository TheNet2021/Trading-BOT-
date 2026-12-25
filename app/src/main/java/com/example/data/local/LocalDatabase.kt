package com.example.data.local

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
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

@Entity(tableName = "app_notifications")
data class AppNotificationEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0L,
  val category: String,
  val title: String,
  val body: String,
  val symbol: String,
  val createdAtMs: Long,
  val isRead: Boolean = false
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
  @Query("SELECT * FROM app_notifications ORDER BY createdAtMs DESC LIMIT 100")
  fun observeAll(): Flow<List<AppNotificationEntity>>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insert(item: AppNotificationEntity)

  @Query("UPDATE app_notifications SET isRead = 1")
  suspend fun markAllRead()

  @Query("DELETE FROM app_notifications")
  suspend fun clearAll()
}

private val MIGRATION_1_2 = object : Migration(1, 2) {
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

@Database(
  entities = [CachedTickerEntity::class, AppNotificationEntity::class],
  version = 2,
  exportSchema = false
)
abstract class NemotradeDatabase : RoomDatabase() {
  abstract fun tickerDao(): CachedTickerDao
  abstract fun notificationDao(): AppNotificationDao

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
          .addMigrations(MIGRATION_1_2)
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

  /** Application context, for collaborators that need system services. */
  fun applicationContext(): Context = appContext

  /**
   * Mirror the selected language into plain SharedPreferences
   * ("nemotrade_ui_prefs" / "language") so synchronous readers such as the
   * trade-notification dispatcher and the UI layer always agree with
   * DataStore. Arabic is the default when nothing was ever chosen.
   */
  private fun mirrorLanguageToUiPrefs(language: String) {
    runCatching {
      appContext.getSharedPreferences(UI_PREFS_NAME, Context.MODE_PRIVATE)
        .edit()
        .putString(UI_PREFS_LANGUAGE_KEY, if (language == "ar") "ar" else "en")
        .apply()
    }
  }

  private fun mirroredLanguage(): String? = runCatching {
    appContext.getSharedPreferences(UI_PREFS_NAME, Context.MODE_PRIVATE)
      .getString(UI_PREFS_LANGUAGE_KEY, null)
  }.getOrNull()

  companion object {
    const val UI_PREFS_NAME = "nemotrade_ui_prefs"
    const val UI_PREFS_LANGUAGE_KEY = "language"
    const val UI_PREFS_THEME_MODE_KEY = "theme_mode"
    const val DEFAULT_LANGUAGE = "ar"
    const val DEFAULT_THEME_MODE = "LIGHT"
  }

  private fun mirrorThemeModeToUiPrefs(mode: String) {
    runCatching {
      appContext.getSharedPreferences(UI_PREFS_NAME, Context.MODE_PRIVATE)
        .edit()
        .putString(UI_PREFS_THEME_MODE_KEY, mode)
        .apply()
    }
  }

  private fun mirroredThemeMode(): String? = runCatching {
    appContext.getSharedPreferences(UI_PREFS_NAME, Context.MODE_PRIVATE)
      .getString(UI_PREFS_THEME_MODE_KEY, null)
  }.getOrNull()

  /** Synchronous theme-mode read for first composition (no light flash). */
  fun mirroredThemeModeOrDefault(): String =
    mirroredThemeMode()?.trim()?.uppercase()
      ?.takeIf { it in setOf("LIGHT", "DARK", "SYSTEM") }
      ?: DEFAULT_THEME_MODE
  private val keyLanguage = stringPreferencesKey("language")
  private val keyBackendUrl = stringPreferencesKey("backend_url")
  private val keyWorkerToken = stringPreferencesKey("worker_access_token")
  private val keyCapitalResetMigrated = booleanPreferencesKey("stale_capital_reset_v2")
  private val keyAccentPreset = stringPreferencesKey("theme_accent_preset")
  private val keyThemeMode = stringPreferencesKey("theme_mode")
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

  val languageFlow: Flow<String> = appContext.dataStore.data.map { prefs ->
    // Arabic is the default; a mirrored choice (written by the UI layer
    // before DataStore existed for this install) wins over the default.
    // A stored DataStore choice is mirrored back so synchronous readers
    // (notifications) never disagree with the UI after an app update.
    val stored = prefs[keyLanguage]
    if (stored != null && mirroredLanguage() != stored) {
      mirrorLanguageToUiPrefs(stored)
    }
    stored ?: mirroredLanguage() ?: DEFAULT_LANGUAGE
  }
  val backendUrlFlow: Flow<String> = appContext.dataStore.data.map { it[keyBackendUrl] ?: "" }
  val workerTokenFlow: Flow<String> = appContext.dataStore.data.map { it[keyWorkerToken] ?: "" }
  val capitalResetMigratedFlow: Flow<Boolean> = appContext.dataStore.data.map { it[keyCapitalResetMigrated] ?: false }
  val accentPresetFlow: Flow<String> = appContext.dataStore.data.map { it[keyAccentPreset] ?: "CYBER_VIOLET" }
  val themeModeFlow: Flow<String> = appContext.dataStore.data.map { prefs ->
    val stored = prefs[keyThemeMode]?.trim()?.uppercase()
      ?.takeIf { it in setOf("LIGHT", "DARK", "SYSTEM") }
    if (stored != null && mirroredThemeMode() != stored) {
      mirrorThemeModeToUiPrefs(stored)
    }
    stored ?: mirroredThemeModeOrDefault()
  }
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
    val normalized = if (language == "ar") "ar" else "en"
    mirrorLanguageToUiPrefs(normalized)
    appContext.dataStore.edit { it[keyLanguage] = normalized }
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

  suspend fun setThemeMode(mode: String) {
    val normalized = mode.trim().uppercase()
      .takeIf { it in setOf("LIGHT", "DARK", "SYSTEM") } ?: DEFAULT_THEME_MODE
    mirrorThemeModeToUiPrefs(normalized)
    appContext.dataStore.edit { it[keyThemeMode] = normalized }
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
