package com.example.ui.auth

import android.app.Activity
import android.content.Context
import android.util.Log
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Pin
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import com.example.R
import com.example.data.local.LocalPinSession
import com.example.domain.stringsFor
import com.example.ui.theme.CardBorderNavy
import com.example.ui.theme.DarkNavySurface
import com.example.ui.theme.DeepBlack
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.ElectricPurple
import com.example.ui.theme.ElevatedNavySurface
import com.example.ui.theme.LossCrimson
import com.example.ui.theme.ProfitEmerald
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential.Companion.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.auth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

private fun resolveDefaultWebClientId(context: Context): String? {
  val resId = context.resources.getIdentifier("default_web_client_id", "string", context.packageName)
  return if (resId != 0) context.getString(resId).takeIf { it.isNotBlank() } else null
}

fun onGoogleSignInClicked(
  context: Context,
  credentialManager: CredentialManager,
  onAuthSuccess: () -> Unit,
  onAuthError: (String) -> Unit,
  scope: CoroutineScope,
  onAuthCancelled: () -> Unit = {}
) {
  if (FirebaseApp.getApps(context).isEmpty()) {
    onAuthError("Google Sign-In requires google-services.json in this build. Use PIN 1995 to enter.")
    return
  }
  val clientId = resolveDefaultWebClientId(context)
  if (clientId == null) {
    onAuthError("Google Sign-In configuration missing: default_web_client_id not found")
    return
  }
  val signInOption = GetSignInWithGoogleOption.Builder(serverClientId = clientId).build()
  val request = GetCredentialRequest.Builder().addCredentialOption(signInOption).build()
  scope.launch {
    try {
      val activity = context as? Activity
        ?: throw IllegalStateException("Google Sign-In requires an Activity context.")
      val cred = credentialManager.getCredential(activity, request).credential
      if (cred is CustomCredential && cred.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
        val token = GoogleIdTokenCredential.createFrom(cred.data).idToken
        Firebase.auth.signInWithCredential(GoogleAuthProvider.getCredential(token, null)).await()
        onAuthSuccess()
      } else {
        onAuthError("Unexpected credential type")
      }
    } catch (e: GetCredentialCancellationException) {
      Log.w("Auth", "Google Sign-In flow cancelled or dismissed: ${e.message}", e)
      onAuthCancelled()
    } catch (e: Exception) {
      Log.e("Auth", "Google Sign-In failed", e)
      onAuthError(e.localizedMessage ?: "Sign in failed")
    }
  }
}

fun signOutUser(
  credentialManager: CredentialManager,
  scope: CoroutineScope,
  onSignOutComplete: () -> Unit = {}
) {
  scope.launch {
    withContext(NonCancellable) {
      try {
        credentialManager.clearCredentialState(ClearCredentialStateRequest())
      } catch (e: Exception) {
        Log.w("Auth", "Failed to clear credential state: ${e.message}")
      } finally {
        try {
          Firebase.auth.signOut()
        } catch (_: Exception) {
        }
        onSignOutComplete()
      }
    }
  }
}

@Composable
fun AuthScreen(
  language: String,
  onLanguageChanged: (String) -> Unit,
  onAuthSuccess: () -> Unit,
  onPinLoginSuccess: () -> Unit
) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val haptics = LocalHapticFeedback.current
  val credentialManager = remember { CredentialManager.create(context) }
  var isLoading by remember { mutableStateOf(false) }
  var errorMsg by remember { mutableStateOf<String?>(null) }
  var pinCode by remember { mutableStateOf("") }
  var pinError by remember { mutableStateOf<String?>(null) }
  val strings = stringsFor(language)

  fun appendPinDigit(digit: String) {
    if (isLoading || pinCode.length >= 4) return
    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    pinError = null
    val next = pinCode + digit
    if (next.length == 4) {
      if (LocalPinSession.isValidAccessPin(next)) {
        pinCode = next
        onPinLoginSuccess()
      } else {
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        pinError = strings.pinInvalidError
        pinCode = ""
      }
    } else {
      pinCode = next
    }
  }

  CompositionLocalProvider(
    LocalLayoutDirection provides if (strings.isArabic) LayoutDirection.Rtl else LayoutDirection.Ltr
  ) {
    Box(
      modifier = Modifier
        .fillMaxSize()
        .background(Brush.verticalGradient(listOf(DeepBlack, DarkNavySurface, DeepBlack)))
        .safeDrawingPadding()
    ) {
      Column(
        modifier = Modifier
          .fillMaxSize()
          .verticalScroll(rememberScrollState())
          .padding(horizontal = 20.dp, vertical = 14.dp)
          .widthIn(max = 520.dp)
          .align(Alignment.Center),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp)
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Text(
            text = "BINANCE USD-M FUTURES • AI TERMINAL",
            style = MaterialTheme.typography.labelSmall,
            color = ElectricBlue,
            fontWeight = FontWeight.Bold
          )
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
              selected = language == "en",
              onClick = { onLanguageChanged("en") },
              label = { Text("EN") },
              modifier = Modifier.testTag("auth_lang_en")
            )
            FilterChip(
              selected = language == "ar",
              onClick = { onLanguageChanged("ar") },
              label = { Text("العربية") },
              modifier = Modifier.testTag("auth_lang_ar")
            )
          }
        }

        Box(
          modifier = Modifier
            .fillMaxWidth()
            .height(132.dp)
            .clip(RoundedCornerShape(20.dp))
            .border(1.dp, CardBorderNavy, RoundedCornerShape(20.dp))
        ) {
          Image(
            painter = painterResource(id = R.drawable.img_nemotron_hero),
            contentDescription = "NEMOTRADE AI Command Center",
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop
          )
          Box(
            modifier = Modifier
              .fillMaxSize()
              .background(
                Brush.verticalGradient(listOf(DeepBlack.copy(alpha = 0.25f), DeepBlack.copy(alpha = 0.88f)))
              )
          )
          Row(
            modifier = Modifier
              .align(Alignment.BottomStart)
              .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
          ) {
            Image(
              painter = painterResource(id = R.drawable.img_launcher_logo),
              contentDescription = "NEMOTRADE AI Logo",
              modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .border(1.5.dp, ElectricBlue, CircleShape),
              contentScale = ContentScale.Crop
            )
            Column {
              Text(
                text = strings.appName,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = TextPrimary
              )
              Text(
                text = strings.tagline,
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary,
                maxLines = 2
              )
            }
          }
        }

        Column(
          modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(DarkNavySurface)
            .border(1.dp, CardBorderNavy, RoundedCornerShape(20.dp))
            .padding(16.dp),
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
          ) {
            Icon(Icons.Default.Pin, contentDescription = null, tint = ElectricBlue, modifier = Modifier.size(20.dp))
            Text(
              text = strings.pinTitle,
              style = MaterialTheme.typography.titleMedium,
              fontWeight = FontWeight.Bold,
              color = TextPrimary
            )
          }
          Text(
            text = strings.pinSubtitle,
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary
          )

          CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Row(
              modifier = Modifier.testTag("pin_boxes_row"),
              horizontalArrangement = Arrangement.spacedBy(12.dp),
              verticalAlignment = Alignment.CenterVertically
            ) {
              repeat(4) { index ->
                val ch = pinCode.getOrNull(index)?.toString()
                val isCurrent = index == pinCode.length
                val borderColor = when {
                  pinError != null -> LossCrimson
                  ch != null -> ElectricPurple
                  isCurrent -> ElectricBlue
                  else -> CardBorderNavy
                }
                Box(
                  modifier = Modifier
                    .size(width = 56.dp, height = 58.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (ch != null) ElectricPurple.copy(alpha = 0.14f) else ElevatedNavySurface)
                    .border(1.5.dp, borderColor, RoundedCornerShape(14.dp)),
                  contentAlignment = Alignment.Center
                ) {
                  Text(
                    text = ch ?: "•",
                    style = MaterialTheme.typography.headlineSmall,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    color = if (ch != null) TextPrimary else TextMuted
                  )
                }
              }
            }
          }

          if (pinError != null) {
            Text(
              text = pinError!!,
              style = MaterialTheme.typography.labelMedium,
              color = LossCrimson,
              modifier = Modifier.testTag("pin_error_text")
            )
          }

          CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Column(
              modifier = Modifier.fillMaxWidth(),
              verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
              listOf(
                listOf("1", "2", "3"),
                listOf("4", "5", "6"),
                listOf("7", "8", "9")
              ).forEach { rowDigits ->
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                  rowDigits.forEach { digit ->
                    PinDigitKey(
                      label = digit,
                      modifier = Modifier.weight(1f).testTag("pin_key_$digit"),
                      onClick = { appendPinDigit(digit) }
                    )
                  }
                }
              }
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
              ) {
                Surface(
                  onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    pinCode = ""
                    pinError = null
                  },
                  modifier = Modifier.weight(1f).height(50.dp).testTag("pin_key_clear"),
                  shape = RoundedCornerShape(14.dp),
                  color = ElevatedNavySurface,
                  border = BorderStroke(1.dp, CardBorderNavy)
                ) {
                  Box(contentAlignment = Alignment.Center) {
                    Text("CLR", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = TextSecondary)
                  }
                }
                PinDigitKey(
                  label = "0",
                  modifier = Modifier.weight(1f).testTag("pin_key_0"),
                  onClick = { appendPinDigit("0") }
                )
                Surface(
                  onClick = {
                    if (pinCode.isNotEmpty()) {
                      haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                      pinCode = pinCode.dropLast(1)
                      pinError = null
                    }
                  },
                  modifier = Modifier.weight(1f).height(50.dp).testTag("pin_key_backspace"),
                  shape = RoundedCornerShape(14.dp),
                  color = ElevatedNavySurface,
                  border = BorderStroke(1.dp, CardBorderNavy)
                ) {
                  Box(contentAlignment = Alignment.Center) {
                    Icon(
                      imageVector = Icons.AutoMirrored.Filled.Backspace,
                      contentDescription = "Backspace",
                      tint = TextSecondary,
                      modifier = Modifier.size(20.dp)
                    )
                  }
                }
              }
            }
          }
        }

        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
          HorizontalDivider(modifier = Modifier.weight(1f), color = CardBorderNavy)
          Text(
            text = strings.pinOrDivider,
            style = MaterialTheme.typography.labelSmall,
            color = TextMuted
          )
          HorizontalDivider(modifier = Modifier.weight(1f), color = CardBorderNavy)
        }

        if (errorMsg != null) {
          Text(
            text = errorMsg!!,
            style = MaterialTheme.typography.bodyMedium,
            color = LossCrimson
          )
        }

        Button(
          onClick = {
            errorMsg = null
            isLoading = true
            onGoogleSignInClicked(
              context = context,
              credentialManager = credentialManager,
              onAuthSuccess = {
                isLoading = false
                onAuthSuccess()
              },
              onAuthError = { msg ->
                isLoading = false
                errorMsg = msg
              },
              scope = scope,
              onAuthCancelled = { isLoading = false }
            )
          },
          enabled = !isLoading,
          contentPadding = PaddingValues(horizontal = 16.dp),
          modifier = Modifier
            .fillMaxWidth()
            .height(52.dp)
            .testTag("google_sign_in_button"),
          colors = ButtonDefaults.buttonColors(containerColor = ElectricPurple),
          shape = RoundedCornerShape(16.dp)
        ) {
          if (isLoading) {
            CircularProgressIndicator(
              modifier = Modifier.size(22.dp),
              strokeWidth = 2.dp,
              color = MaterialTheme.colorScheme.onPrimary
            )
          } else {
            Text(
              text = strings.signInGoogle,
              style = MaterialTheme.typography.titleMedium,
              fontWeight = FontWeight.Bold
            )
          }
        }

        Column(
          modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(DarkNavySurface.copy(alpha = 0.7f))
            .border(1.dp, CardBorderNavy, RoundedCornerShape(16.dp))
            .padding(14.dp),
          verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
          AuthPillarRow(icon = Icons.Default.Shield, title = strings.binanceFuturesOnlyNote, tint = ProfitEmerald)
          AuthPillarRow(icon = Icons.Default.Lock, title = strings.aiAgentSecurityNote, tint = ElectricPurple)
          AuthPillarRow(icon = Icons.Default.VerifiedUser, title = strings.liveLockedNotice, tint = ElectricBlue)
        }
        Spacer(Modifier.height(4.dp))
      }
    }
  }
}

@Composable
private fun PinDigitKey(
  label: String,
  modifier: Modifier = Modifier,
  onClick: () -> Unit
) {
  Surface(
    onClick = onClick,
    modifier = modifier.height(50.dp),
    shape = RoundedCornerShape(14.dp),
    color = ElevatedNavySurface,
    border = BorderStroke(1.dp, CardBorderNavy)
  ) {
    Box(contentAlignment = Alignment.Center) {
      Text(
        text = label,
        style = MaterialTheme.typography.titleLarge,
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Bold,
        color = TextPrimary
      )
    }
  }
}

@Composable
private fun AuthPillarRow(
  icon: ImageVector,
  title: String,
  tint: Color
) {
  Row(
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(10.dp)
  ) {
    Icon(imageVector = icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
    Text(text = title, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
  }
}
