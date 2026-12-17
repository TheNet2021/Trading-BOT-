package com.example.ui.screens.notifications

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.local.AppNotificationEntity
import com.example.domain.AppStrings
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.StatusPill
import com.example.ui.components.TerminalCard
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.ElectricPurple
import com.example.ui.theme.LossCrimson
import com.example.ui.theme.ProfitEmerald
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.WarningAmber
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun NotificationsScreen(
  notifications: List<AppNotificationEntity>,
  strings: AppStrings,
  onMarkAllRead: () -> Unit,
  onClearAll: () -> Unit,
  onOpenSymbol: (String) -> Unit
) {
  val fmt = remember { SimpleDateFormat("MMM dd HH:mm:ss", Locale.US) }

  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp)
  ) {
    item {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(strings.screenNotifications, style = MaterialTheme.typography.headlineMedium, color = TextPrimary)
        Text("Real-time execution alerts, SL/TP triggers, and AI signal notifications.", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
        if (notifications.isNotEmpty()) {
          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
              onClick = onMarkAllRead,
              modifier = Modifier.weight(1f).testTag("notifications_mark_read_btn")
            ) {
              Icon(Icons.Default.DoneAll, contentDescription = null)
              Spacer(Modifier.width(6.dp))
              Text("Mark Read")
            }
            OutlinedButton(
              onClick = onClearAll,
              modifier = Modifier.weight(1f).testTag("notifications_clear_btn")
            ) {
              Icon(Icons.Default.DeleteSweep, contentDescription = null)
              Spacer(Modifier.width(6.dp))
              Text("Clear All")
            }
          }
        }
      }
    }

    if (notifications.isEmpty()) {
      item {
        EmptyStatePanel(
          title = "Inbox Clear",
          subtitle = "Triggered Price Alerts, Order Fills, Risk SL/TP Exits, and AI Executions appear here automatically."
        )
      }
    } else {
      items(notifications, key = { it.id }) { n ->
        val color = when (n.category) {
          "ALERT" -> WarningAmber
          "ORDER" -> ProfitEmerald
          "RISK" -> LossCrimson
          "AI" -> ElectricPurple
          else -> ElectricBlue
        }
        TerminalCard(
          borderColor = if (!n.isRead) color.copy(alpha = 0.65f) else color.copy(alpha = 0.22f),
          onClick = if (n.symbol.isNotBlank()) ({ onOpenSymbol(n.symbol) }) else null
        ) {
          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
              StatusPill(n.category, color)
              if (!n.isRead) StatusPill("NEW", ElectricBlue)
            }
            Text(fmt.format(Date(n.createdAtMs)), style = MaterialTheme.typography.labelSmall, color = TextMuted)
          }
          Text(n.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = TextPrimary)
          Text(n.body, style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
        }
      }
    }
  }
}
