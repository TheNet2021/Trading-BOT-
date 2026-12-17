package com.example

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.example.ui.navigation.AppRoot
import com.example.ui.notifications.TradeNotificationDispatcher
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory
import com.google.firebase.appcheck.recaptcha.RecaptchaAppCheckProviderFactory
import kotlinx.coroutines.flow.MutableStateFlow

private const val TAG = "AppCheckInit"
private const val DEBUG_TOKEN_EXTRA = "FIREBASE_APPCHECK_DEBUG_TOKEN"
private const val DEBUG_STORE_PREFIX = "com.google.firebase.appcheck.debug.store."
private const val DEBUG_SECRET_KEY = "com.google.firebase.appcheck.debug.DEBUG_SECRET"
private const val RECAPTCHA_SITE_KEY_RES = "recaptcha_site_key"

data class NotificationDeepLink(
  val route: String,
  val positionKey: String = "",
  val symbol: String = "",
  val nonce: Long = System.nanoTime()
)

fun configureAppCheck(context: Context, intent: Intent?) {
  try {
    if (FirebaseApp.getApps(context).isEmpty()) {
      FirebaseApp.initializeApp(context)
    }

    if (BuildConfig.DEBUG) {
      val debugToken = intent?.getStringExtra(DEBUG_TOKEN_EXTRA)
      if (!debugToken.isNullOrEmpty()) {
        val persistenceKey = FirebaseApp.getInstance().persistenceKey
        val prefs = context.getSharedPreferences(
          "$DEBUG_STORE_PREFIX$persistenceKey",
          Context.MODE_PRIVATE
        )
        prefs.edit().putString(DEBUG_SECRET_KEY, debugToken).commit()
      }
      FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
        DebugAppCheckProviderFactory.getInstance()
      )
    } else {
      val resId = context.resources.getIdentifier(RECAPTCHA_SITE_KEY_RES, "string", context.packageName)
      if (resId != 0) {
        val siteKey = context.getString(resId)
        if (siteKey.isNotBlank()) {
          FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
            RecaptchaAppCheckProviderFactory.getInstance(siteKey)
          )
        }
      } else {
        Log.w(TAG, "recaptcha_site_key not configured for release builds.")
      }
    }
  } catch (e: Exception) {
    Log.e(TAG, "Failed to initialize Firebase App Check", e)
  }
}

class MainActivity : ComponentActivity() {
  private val deepLinkFlow = MutableStateFlow<NotificationDeepLink?>(null)

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    configureAppCheck(this, intent)
    extractDeepLink(intent)?.let { deepLinkFlow.value = it }
    enableEdgeToEdge()
    setContent {
      val pendingDeepLink by deepLinkFlow.collectAsState()
      AppRoot(
        pendingDeepLink = pendingDeepLink,
        onDeepLinkConsumed = { deepLinkFlow.value = null }
      )
    }
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    setIntent(intent)
    extractDeepLink(intent)?.let { deepLinkFlow.value = it }
  }

  private fun extractDeepLink(intent: Intent?): NotificationDeepLink? {
    val route = intent?.getStringExtra(TradeNotificationDispatcher.EXTRA_OPEN_ROUTE)
      ?.takeIf { it.isNotBlank() } ?: return null
    val posKey = intent.getStringExtra(TradeNotificationDispatcher.EXTRA_POSITION_KEY).orEmpty()
    val symbol = intent.getStringExtra(TradeNotificationDispatcher.EXTRA_SYMBOL).orEmpty()
    return NotificationDeepLink(route = route, positionKey = posKey, symbol = symbol)
  }
}
