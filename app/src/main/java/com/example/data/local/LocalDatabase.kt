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

@Dao
interface CachedTickerDao {
  @Query("SELECT * FROM cached_tickers ORDER BY quoteVolume DESC")
  fun observeTickers(): Flow<List<CachedTickerEntity>>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertAll(items: List<CachedTickerEntity>)
}

@Database(entities = [CachedTickerEntity::class], version = 1, exportSchema = false)
abstract class NemotradeDatabase : RoomDatabase() {
  abstract fun tickerDao(): CachedTickerDao

  companion object {
    @Volatile
    private var INSTANCE: NemotradeDatabase? = null

    fun getInstance(context: Context): NemotradeDatabase {
      return INSTANCE ?: synchronized(this) {
        INSTANCE ?: Room.databaseBuilder(
          context.applicationContext,
          NemotradeDatabase::class.java,
          "nemotrade_cache.db"
        ).build().also { INSTANCE = it }
      }
    }
  }
}

private val Context.dataStore by preferencesDataStore(name = "nemotrade_prefs")

class AppPreferencesStore(context: Context) {
  private val appContext = context.applicationContext
  private val keyLanguage = stringPreferencesKey("language")
  private val keyBackendUrl = stringPreferencesKey("backend_url")
  private val keyCapitalResetMigrated = booleanPreferencesKey("stale_capital_reset_v2")

  val languageFlow: Flow<String> = appContext.dataStore.data.map { prefs ->
    prefs[keyLanguage] ?: "en"
  }

  val backendUrlFlow: Flow<String> = appContext.dataStore.data.map { prefs ->
    prefs[keyBackendUrl] ?: ""
  }

  val capitalResetMigratedFlow: Flow<Boolean> = appContext.dataStore.data.map { prefs ->
    prefs[keyCapitalResetMigrated] ?: false
  }

  suspend fun setLanguage(language: String) {
    appContext.dataStore.edit { prefs ->
      prefs[keyLanguage] = if (language == "ar") "ar" else "en"
    }
  }

  suspend fun setBackendUrl(url: String) {
    appContext.dataStore.edit { prefs ->
      prefs[keyBackendUrl] = url.trim()
    }
  }

  suspend fun setCapitalResetMigrated(done: Boolean) {
    appContext.dataStore.edit { prefs ->
      prefs[keyCapitalResetMigrated] = done
    }
  }
}
