package com.yuntube.app

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

// Samsung One UI look: light grey / true-black background, white / dark-grey rounded cards,
// Samsung blue accent. surfaceContainerLow = card, surfaceContainerHigh = track / input field,
// surfaceBright = selected segment.
private val LightColors = lightColorScheme(
    primary = Color(0xFF0381FE),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDCEBFF),
    onPrimaryContainer = Color(0xFF00468F),
    background = Color(0xFFF5F5F7),
    onBackground = Color(0xFF111111),
    surface = Color(0xFFF5F5F7),
    onSurface = Color(0xFF111111),
    surfaceContainerLow = Color.White,
    surfaceContainer = Color(0xFFF0F0F2),
    surfaceContainerHigh = Color(0xFFEBEBEE),
    surfaceContainerHighest = Color(0xFFE2E2E6),
    surfaceBright = Color.White,
    onSurfaceVariant = Color(0xFF75757A),
    outlineVariant = Color(0xFFE6E6E8),
    error = Color(0xFFE5312F),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF3E91FF),
    onPrimary = Color.White,
    primaryContainer = Color(0xFF14365F),
    onPrimaryContainer = Color(0xFFD4E5FF),
    background = Color.Black,
    onBackground = Color(0xFFF7F7F7),
    surface = Color.Black,
    onSurface = Color(0xFFF7F7F7),
    surfaceContainerLow = Color(0xFF171717),
    surfaceContainer = Color(0xFF1E1E1E),
    surfaceContainerHigh = Color(0xFF262626),
    surfaceContainerHighest = Color(0xFF303030),
    surfaceBright = Color(0xFF3D3D3D),
    onSurfaceVariant = Color(0xFF9B9BA0),
    outlineVariant = Color(0xFF2B2B2B),
    error = Color(0xFFFF5A5F),
)

@Composable
fun YunTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) DarkColors else LightColors, content = content)
}

val CardShape = RoundedCornerShape(26.dp)

@Composable
fun RoundCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Surface(modifier.fillMaxWidth(), shape = CardShape, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.padding(20.dp), content = content)
    }
}

/**
 * One UI page: a large centred title in the top third of the screen (easy to read), content
 * below it (easy to reach), and a compact title bar once the big title has scrolled away.
 */
@Composable
fun OneUiPage(
    title: String,
    subtitle: String?,
    modifier: Modifier = Modifier,
    spacing: Dp = 12.dp,
    state: LazyListState = rememberLazyListState(),
    /** Small title at the top left instead of the large centred header (for the app name). */
    compactTitle: Boolean = false,
    content: LazyListScope.() -> Unit,
) {
    val threshold = with(LocalDensity.current) { 120.dp.toPx() }
    val collapsed by remember(compactTitle) {
        derivedStateOf {
            !compactTitle && (state.firstVisibleItemIndex > 0 || state.firstVisibleItemScrollOffset > threshold)
        }
    }
    Box(modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize(),
            state = state,
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(spacing),
        ) {
            if (compactTitle) item(key = "header") {
                Text(
                    title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 12.dp, top = 14.dp, bottom = 4.dp),
                )
            } else item(key = "header") {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .fillParentMaxHeight(0.3f)
                        .padding(horizontal = 24.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(title, fontSize = 34.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                    if (subtitle != null) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            subtitle,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
            content()
        }
        AnimatedVisibility(visible = collapsed, enter = fadeIn(), exit = fadeOut()) {
            Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.background) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 16.dp),
                )
            }
        }
    }
}

/** One UI style pill segmented control. */
@Composable
fun SegmentedPill(options: List<String>, selected: Int, onSelect: (Int) -> Unit, enabled: Boolean = true) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .clip(CircleShape)
            .background(colors.surfaceContainerHigh)
            .padding(4.dp),
    ) {
        options.forEachIndexed { i, label ->
            val isSelected = i == selected
            Box(
                Modifier
                    .weight(1f)
                    .height(40.dp)
                    .clip(CircleShape)
                    .background(if (isSelected) colors.surfaceBright else Color.Transparent)
                    .clickable(enabled = enabled && !isSelected) { onSelect(i) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                    color = when {
                        !enabled -> colors.onSurfaceVariant.copy(alpha = 0.5f)
                        isSelected -> colors.onSurface
                        else -> colors.onSurfaceVariant
                    },
                )
            }
        }
    }
}

@Composable
fun PillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        modifier = modifier.height(52.dp),
        contentPadding = PaddingValues(horizontal = 20.dp),
    ) { ButtonContent(text, icon) }
}

@Composable
fun TonalPillButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: ImageVector? = null) {
    FilledTonalButton(
        onClick = onClick,
        shape = CircleShape,
        modifier = modifier.height(52.dp),
        contentPadding = PaddingValues(horizontal = 20.dp),
        colors = ButtonDefaults.filledTonalButtonColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ),
    ) { ButtonContent(text, icon) }
}

@Composable
private fun RowScope.ButtonContent(text: String, icon: ImageVector?) {
    if (icon != null) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
        Spacer(Modifier.size(8.dp))
    }
    Text(text, fontWeight = FontWeight.SemiBold, maxLines = 1)
}

class DialogAction(val label: String, val color: Color? = null, val onClick: () -> Unit)

/** One UI dialog: anchored near the bottom (within thumb reach), text buttons split by dividers. */
@Composable
fun OneDialog(title: String, message: String?, actions: List<DialogAction>, onDismiss: () -> Unit) {
    // decorFitsSystemWindows = false: the dialog window then receives the system bar insets, so
    // systemBarsPadding() can keep the card above the navigation bar (otherwise the inset reads 0
    // and the card is drawn underneath the buttons).
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss)
                .systemBarsPadding()
                .padding(horizontal = 12.dp, vertical = 16.dp),
            contentAlignment = Alignment.BottomCenter,
        ) {
            Surface(
                shape = CardShape,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 560.dp)
                    // Taps on the card itself must not dismiss the dialog.
                    .pointerInput(Unit) { detectTapGestures { } },
            ) {
                Column(Modifier.padding(start = 24.dp, end = 24.dp, top = 24.dp, bottom = 8.dp)) {
                    Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    if (message != null) {
                        Spacer(Modifier.height(12.dp))
                        Text(message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Spacer(Modifier.height(16.dp))
                    Row(Modifier.fillMaxWidth().height(52.dp), verticalAlignment = Alignment.CenterVertically) {
                        actions.forEachIndexed { i, a ->
                            if (i > 0) {
                                VerticalDivider(Modifier.height(20.dp), color = MaterialTheme.colorScheme.outlineVariant)
                            }
                            TextButton(onClick = a.onClick, modifier = Modifier.weight(1f)) {
                                Text(
                                    a.label,
                                    color = a.color ?: MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.SemiBold,
                                    textAlign = TextAlign.Center,
                                    maxLines = 2,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
