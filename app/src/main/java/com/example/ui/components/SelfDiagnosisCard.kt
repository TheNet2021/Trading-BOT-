package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.domain.SelfDiagnosisUiModel
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.LossCrimson
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ProfitEmerald
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.WarningAmber

@Composable
fun SelfDiagnosisCard(
  diagnosis: SelfDiagnosisUiModel?,
  modifier: Modifier = Modifier,
  onFixAction: ((SelfDiagnosisUiModel) -> Unit)? = null
) {
  if (diagnosis == null) return

  val accent = when {
    diagnosis.isReady -> ProfitEmerald
    diagnosis.isBlocking -> LossCrimson
    else -> WarningAmber
  }
  val icon = when {
    diagnosis.isReady -> Icons.Default.CheckCircle
    diagnosis.isBlocking -> Icons.Default.ErrorOutline
    else -> Icons.Default.Info
  }

  TerminalCard(
    modifier = modifier.testTag("self_diagnosis_card"),
    borderColor = accent.copy(alpha = 0.55f)
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.weight(1f)
      ) {
        Icon(
          imageVector = icon,
          contentDescription = "AI Self-Diagnosis Status",
          tint = accent,
          modifier = Modifier.size(20.dp)
        )
        Text(
          text = "AI Self-Diagnosis",
          style = MaterialTheme.typography.titleSmall,
          color = TextPrimary,
          fontWeight = FontWeight.Bold
        )
      }
      Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
      ) {
        StatusPill(text = diagnosis.source, color = ElectricBlue)
        StatusPill(text = diagnosis.errorCode, color = accent)
      }
    }

    if (diagnosis.symbol.isNotBlank()) {
      Text(
        text = "Target Symbol: ${diagnosis.symbol}",
        style = MaterialTheme.typography.labelMedium,
        color = ElectricBlue,
        fontWeight = FontWeight.SemiBold
      )
    }

    Text(
      text = diagnosis.summary,
      style = MaterialTheme.typography.bodyMedium,
      color = TextPrimary,
      fontWeight = FontWeight.Medium
    )

    if (diagnosis.detail.isNotBlank() && diagnosis.detail != diagnosis.summary) {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .clip(RoundedCornerShape(10.dp))
          .background(ObsidianSurface)
          .border(1.dp, accent.copy(alpha = 0.25f), RoundedCornerShape(10.dp))
          .padding(10.dp)
      ) {
        Text(
          text = diagnosis.detail,
          style = MaterialTheme.typography.labelSmall,
          color = TextSecondary
        )
      }
    }

    if (diagnosis.actionLabel.isNotBlank()) {
      if (onFixAction != null) {
        OutlinedButton(
          onClick = { onFixAction(diagnosis) },
          modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .testTag("self_diagnosis_action_button"),
          shape = RoundedCornerShape(12.dp),
          colors = ButtonDefaults.outlinedButtonColors(contentColor = accent)
        ) {
          Icon(
            imageVector = Icons.Default.Build,
            contentDescription = "Apply Recommended Fix",
            modifier = Modifier.size(16.dp)
          )
          Spacer(Modifier.width(8.dp))
          Text(
            text = diagnosis.actionLabel,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold
          )
        }
      } else {
        Text(
          text = "Recommended Action: ${diagnosis.actionLabel}",
          style = MaterialTheme.typography.labelSmall,
          color = accent
        )
      }
    }
  }
}
