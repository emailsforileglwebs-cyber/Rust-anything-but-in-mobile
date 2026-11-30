package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.model.DiffLine
import com.example.data.model.DiffLineType
import com.example.ui.theme.CodeSurfaceDark
import com.example.ui.theme.CodeSurfaceLight
import com.example.ui.theme.CodeTextStyle
import com.example.ui.theme.DiffAddedBgDark
import com.example.ui.theme.DiffAddedBgLight
import com.example.ui.theme.DiffRemovedBgDark
import com.example.ui.theme.DiffRemovedBgLight
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusErrorBg
import com.example.ui.theme.StatusInfo
import com.example.ui.theme.StatusInfoBg
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.StatusSuccessBg
import com.example.ui.theme.StatusWarning
import com.example.ui.theme.StatusWarningBg

@Composable
fun CrabBrandAvatar(size: Dp = 40.dp, modifier: Modifier = Modifier) {
  Surface(
    modifier = modifier.size(size),
    shape = RoundedCornerShape(10.dp),
    color = Color.White,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
  ) {
    Image(
      painter = painterResource(id = R.drawable.img_crab_logo),
      contentDescription = stringResource(R.string.cd_crab_logo),
      modifier = Modifier.fillMaxSize().padding(3.dp),
      contentScale = ContentScale.Fit,
    )
  }
}

@Composable
fun BrandSplashOverlay(visible: Boolean) {
  AnimatedVisibility(visible = visible, enter = fadeIn(), exit = fadeOut()) {
    Box(
      modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
      contentAlignment = Alignment.Center,
    ) {
      Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.padding(32.dp),
      ) {
        Surface(
          modifier = Modifier.size(112.dp),
          shape = RoundedCornerShape(24.dp),
          color = Color.White,
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
          tonalElevation = 1.dp,
        ) {
          Image(
            painter = painterResource(id = R.drawable.img_crab_logo),
            contentDescription = stringResource(R.string.cd_crab_logo),
            modifier = Modifier.fillMaxSize().padding(10.dp),
            contentScale = ContentScale.Fit,
          )
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
          text = "RUST ANYTHING",
          style = MaterialTheme.typography.headlineMedium,
          color = MaterialTheme.colorScheme.onBackground,
        )
        Text(
          text = stringResource(R.string.app_tagline),
          style = MaterialTheme.typography.titleMedium,
          color = MaterialTheme.colorScheme.primary,
        )
        Text(
          text = stringResource(R.string.product_full_name),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
  }
}

@Composable
fun EditorialCard(
  modifier: Modifier = Modifier,
  containerColor: Color = MaterialTheme.colorScheme.surface,
  content: @Composable ColumnScope.() -> Unit,
) {
  Card(
    modifier = modifier.fillMaxWidth(),
    shape = MaterialTheme.shapes.medium,
    colors = CardDefaults.cardColors(containerColor = containerColor),
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
  ) {
    Column(modifier = Modifier.padding(16.dp), content = content)
  }
}

enum class BadgeTone {
  CORAL,
  SUCCESS,
  WARNING,
  ERROR,
  INFO,
  NEUTRAL,
}

@Composable
fun StatusPill(
  text: String,
  tone: BadgeTone = BadgeTone.NEUTRAL,
  modifier: Modifier = Modifier,
) {
  val (bg, fg) =
    when (tone) {
      BadgeTone.CORAL ->
        MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
      BadgeTone.SUCCESS -> StatusSuccessBg to StatusSuccess
      BadgeTone.WARNING -> StatusWarningBg to StatusWarning
      BadgeTone.ERROR -> StatusErrorBg to StatusError
      BadgeTone.INFO -> StatusInfoBg to StatusInfo
      BadgeTone.NEUTRAL ->
        MaterialTheme.colorScheme.surfaceVariant to MaterialTheme.colorScheme.onSurfaceVariant
    }
  Box(
    modifier =
      modifier
        .clip(RoundedCornerShape(6.dp))
        .background(bg)
        .padding(horizontal = 8.dp, vertical = 3.dp)
  ) {
    Text(
      text = text,
      style = MaterialTheme.typography.labelSmall,
      color = fg,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
  }
}

@Composable
fun CodeEditorPanel(
  title: String,
  code: String,
  badge: String? = null,
  modifier: Modifier = Modifier,
) {
  val isDark = MaterialTheme.colorScheme.background.red < 0.3f
  val codeBg = if (isDark) CodeSurfaceDark else CodeSurfaceLight
  val lines = if (code.isEmpty()) listOf("// No content selected.") else code.lines()

  Column(
    modifier =
      modifier
        .fillMaxWidth()
        .clip(MaterialTheme.shapes.medium)
        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.medium)
        .background(codeBg)
  ) {
    Row(
      modifier =
        Modifier.fillMaxWidth()
          .background(MaterialTheme.colorScheme.surfaceVariant)
          .padding(horizontal = 12.dp, vertical = 8.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Text(
        text = title,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurface,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.weight(1f),
      )
      if (!badge.isNullOrBlank()) {
        Spacer(modifier = Modifier.width(8.dp))
        StatusPill(text = badge, tone = BadgeTone.CORAL)
      }
    }
    Column(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(10.dp)) {
      lines.take(260).forEachIndexed { idx, line ->
        Row(verticalAlignment = Alignment.Top) {
          Text(
            text = String.format("%3d", idx + 1),
            style = CodeTextStyle,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
            modifier = Modifier.width(34.dp),
          )
          Text(
            text = line,
            style = CodeTextStyle,
            color = MaterialTheme.colorScheme.onSurface,
          )
        }
      }
      if (lines.size > 260) {
        Text(
          text = "... (${lines.size - 260} more lines)",
          style = CodeTextStyle,
          color = MaterialTheme.colorScheme.primary,
          modifier = Modifier.padding(top = 6.dp),
        )
      }
    }
  }
}

@Composable
fun DiffViewerPanel(
  diffLines: List<DiffLine>,
  modifier: Modifier = Modifier,
) {
  val isDark = MaterialTheme.colorScheme.background.red < 0.3f
  val codeBg = if (isDark) CodeSurfaceDark else CodeSurfaceLight
  val addBg = if (isDark) DiffAddedBgDark else DiffAddedBgLight
  val remBg = if (isDark) DiffRemovedBgDark else DiffRemovedBgLight

  Column(
    modifier =
      modifier
        .fillMaxWidth()
        .clip(MaterialTheme.shapes.medium)
        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.medium)
        .background(codeBg)
  ) {
    Row(
      modifier =
        Modifier.fillMaxWidth()
          .background(MaterialTheme.colorScheme.surfaceVariant)
          .padding(horizontal = 12.dp, vertical = 8.dp),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text("Original vs Rust Diff", style = MaterialTheme.typography.labelLarge)
      val added = diffLines.count { it.type == DiffLineType.ADDED }
      val removed = diffLines.count { it.type == DiffLineType.REMOVED }
      Text(
        "+$added / -$removed",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    if (diffLines.isEmpty()) {
      Text(
        text = "Select a converted source file to inspect line-by-line comparison.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(14.dp),
      )
    } else {
      Column(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(8.dp)) {
        diffLines.take(260).forEach { dl ->
          val bg =
            when (dl.type) {
              DiffLineType.ADDED -> addBg
              DiffLineType.REMOVED -> remBg
              DiffLineType.UNCHANGED -> Color.Transparent
            }
          val prefix =
            when (dl.type) {
              DiffLineType.ADDED -> "+"
              DiffLineType.REMOVED -> "-"
              DiffLineType.UNCHANGED -> " "
            }
          Row(modifier = Modifier.fillMaxWidth().background(bg).padding(horizontal = 4.dp)) {
            Text(
              text = prefix,
              style = CodeTextStyle,
              color =
                when (dl.type) {
                  DiffLineType.ADDED -> StatusSuccess
                  DiffLineType.REMOVED -> StatusError
                  DiffLineType.UNCHANGED -> MaterialTheme.colorScheme.onSurfaceVariant
                },
              modifier = Modifier.width(16.dp),
            )
            Text(text = dl.content, style = CodeTextStyle, color = MaterialTheme.colorScheme.onSurface)
          }
        }
      }
    }
  }
}

@Composable
fun EmptyWorkspacePrompt(
  icon: ImageVector,
  title: String,
  subtitle: String,
  modifier: Modifier = Modifier,
) {
  EditorialCard(modifier = modifier) {
    Column(
      modifier = Modifier.fillMaxWidth().padding(vertical = 20.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Icon(
        imageVector = icon,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.primary,
        modifier = Modifier.size(36.dp),
      )
      Text(title, style = MaterialTheme.typography.titleMedium)
      Text(
        text = subtitle,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

fun formatByteSize(bytes: Long): String {
  return when {
    bytes >= 1024L * 1024L -> String.format("%.2f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024L -> String.format("%.1f KB", bytes / 1024.0)
    else -> "$bytes B"
  }
}
