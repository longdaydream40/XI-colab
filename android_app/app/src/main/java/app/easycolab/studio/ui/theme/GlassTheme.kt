package app.easycolab.studio.ui.theme

import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.easycolab.studio.security.AppThemeMode

@Immutable
data class GlassPalette(
    val mode: AppThemeMode,
    val isDark: Boolean,
    val displayName: String,
    val subtitle: String,
    // Ambient backdrop gradient & luminous orbs
    val bgTop: Color,
    val bgMid: Color,
    val bgBottom: Color,
    val orbPrimary: Color,
    val orbSecondary: Color,
    val orbTertiary: Color,
    // Frosted glass panel surfaces (high readability!)
    val glassSurfaceTop: Color,
    val glassSurfaceBottom: Color,
    val glassElevatedTop: Color,
    val glassElevatedBottom: Color,
    val glassRailBg: Color,
    val glassInputBg: Color,
    val glassBorderTop: Color,
    val glassBorderBottom: Color,
    val glassShadow: Color,
    // Crisp high-contrast typography
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    // Accents & semantics
    val accentPrimary: Color,
    val onAccentPrimary: Color,
    val accentSecondary: Color,
    val accentSoftBg: Color,
    val success: Color,
    val successSoft: Color,
    val warning: Color,
    val warningSoft: Color,
    val danger: Color,
    val dangerSoft: Color,
    val info: Color,
    val infoSoft: Color,
    // Geometry personality
    val cardRadius: Dp,
    val controlRadius: Dp,
    val pillRadius: Dp
)

/** Theme 1: 星曜曜石 · 高级感 (Obsidian Luxe Glass) */
val ObsidianLuxePalette = GlassPalette(
    mode = AppThemeMode.OBSIDIAN_LUXE,
    isDark = true,
    displayName = "星曜曜石",
    subtitle = "高级深邃磨砂",
    bgTop = Color(0xFF070B13),
    bgMid = Color(0xFF0E1525),
    bgBottom = Color(0xFF090E1A),
    orbPrimary = Color(0xFF3B82F6),
    orbSecondary = Color(0xFFD9B26F),
    orbTertiary = Color(0xFF6366F1),
    glassSurfaceTop = Color(0xBD1A2439),
    glassSurfaceBottom = Color(0xA611192A),
    glassElevatedTop = Color(0xE0212D46),
    glassElevatedBottom = Color(0xD4162035),
    glassRailBg = Color(0xCC111829),
    glassInputBg = Color(0xCC0C1220),
    glassBorderTop = Color(0x38FFFFFF),
    glassBorderBottom = Color(0x28D9B26F),
    glassShadow = Color(0x55000000),
    textPrimary = Color(0xFFF5F7FC),
    textSecondary = Color(0xFFC2CEE3),
    textMuted = Color(0xFF8A9AB8),
    accentPrimary = Color(0xFFE3BC75),
    onAccentPrimary = Color(0xFF13161E),
    accentSecondary = Color(0xFF6BB4FF),
    accentSoftBg = Color(0x2AE3BC75),
    success = Color(0xFF34D399),
    successSoft = Color(0x2434D399),
    warning = Color(0xFFFBBF24),
    warningSoft = Color(0x26FBBF24),
    danger = Color(0xFFFB7185),
    dangerSoft = Color(0x26FB7185),
    info = Color(0xFF60A5FA),
    infoSoft = Color(0x2460A5FA),
    cardRadius = 18.dp,
    controlRadius = 12.dp,
    pillRadius = 14.dp
)

/** Theme 2: 蜜桃舒芙蕾 · 可爱感 (Peach Soufflé Pastel Glass) */
val PeachSoufflePalette = GlassPalette(
    mode = AppThemeMode.PEACH_SOUFFLE,
    isDark = false,
    displayName = "蜜桃舒芙蕾",
    subtitle = "柔雾奶油可爱",
    bgTop = Color(0xFFFFF6FA),
    bgMid = Color(0xFFFFF1F6),
    bgBottom = Color(0xFFF1F7FF),
    orbPrimary = Color(0xFFFF9EC7),
    orbSecondary = Color(0xFFFFC796),
    orbTertiary = Color(0xFFB5C7FF),
    glassSurfaceTop = Color(0xD6FFFFFF),
    glassSurfaceBottom = Color(0xB8FFF7FB),
    glassElevatedTop = Color(0xF0FFFFFF),
    glassElevatedBottom = Color(0xE0FFF9FC),
    glassRailBg = Color(0xDCFFFBFD),
    glassInputBg = Color(0xEBFFFFFF),
    glassBorderTop = Color(0xF5FFFFFF),
    glassBorderBottom = Color(0x70F3B8D3),
    glassShadow = Color(0x22D66A9E),
    textPrimary = Color(0xFF351F34),
    textSecondary = Color(0xFF674864),
    textMuted = Color(0xFF8D6C8A),
    accentPrimary = Color(0xFFEA5B91),
    onAccentPrimary = Color(0xFFFFFFFF),
    accentSecondary = Color(0xFF8B6CF5),
    accentSoftBg = Color(0x24EA5B91),
    success = Color(0xFF139E7C),
    successSoft = Color(0x20139E7C),
    warning = Color(0xFFD97706),
    warningSoft = Color(0x22D97706),
    danger = Color(0xFFE11D48),
    dangerSoft = Color(0x20E11D48),
    info = Color(0xFF3B82F6),
    infoSoft = Color(0x203B82F6),
    cardRadius = 24.dp,
    controlRadius = 16.dp,
    pillRadius = 22.dp
)

val LocalGlassPalette = staticCompositionLocalOf { ObsidianLuxePalette }

private val ReadableTypography = Typography(
    headlineSmall = TextStyle(fontSize = 22.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold),
    titleLarge = TextStyle(fontSize = 18.sp, lineHeight = 25.sp, fontWeight = FontWeight.Bold),
    titleMedium = TextStyle(fontSize = 16.sp, lineHeight = 23.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 15.sp, lineHeight = 22.sp, fontWeight = FontWeight.Normal),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Normal),
    bodySmall = TextStyle(fontSize = 12.5.sp, lineHeight = 18.sp, fontWeight = FontWeight.Normal),
    labelLarge = TextStyle(fontSize = 14.sp, lineHeight = 19.sp, fontWeight = FontWeight.SemiBold),
    labelMedium = TextStyle(fontSize = 12.5.sp, lineHeight = 17.sp, fontWeight = FontWeight.Medium)
)

@Composable
fun EasyColabGlassTheme(
    mode: AppThemeMode,
    content: @Composable () -> Unit
) {
    val palette = when (mode) {
        AppThemeMode.OBSIDIAN_LUXE -> ObsidianLuxePalette
        AppThemeMode.PEACH_SOUFFLE -> PeachSoufflePalette
    }
    val materialColors = if (palette.isDark) {
        darkColorScheme(
            primary = palette.accentPrimary,
            onPrimary = palette.onAccentPrimary,
            secondary = palette.accentSecondary,
            background = palette.bgTop,
            surface = palette.glassElevatedTop,
            onBackground = palette.textPrimary,
            onSurface = palette.textPrimary,
            error = palette.danger
        )
    } else {
        lightColorScheme(
            primary = palette.accentPrimary,
            onPrimary = palette.onAccentPrimary,
            secondary = palette.accentSecondary,
            background = palette.bgTop,
            surface = palette.glassElevatedTop,
            onBackground = palette.textPrimary,
            onSurface = palette.textPrimary,
            error = palette.danger
        )
    }

    CompositionLocalProvider(LocalGlassPalette provides palette) {
        MaterialTheme(
            colorScheme = materialColors,
            typography = ReadableTypography,
            content = content
        )
    }
}

/**
 * Full-screen animated blurred ambient mesh behind all frosted glass surfaces.
 * Uses GPU Modifier.blur on Android 12+ (API 31+) and smooth multi-stop radial gradients on API 26–30.
 * Foreground content is NEVER blurred, ensuring razor-sharp readability.
 */
@Composable
fun AmbientGlassBackdrop(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val pal = LocalGlassPalette.current
    val transition = rememberInfiniteTransition(label = "glass_ambient")
    val drift by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 16000, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "orb_drift"
    )
    val bgTop by animateColorAsState(pal.bgTop, tween(450), label = "bgTop")
    val bgMid by animateColorAsState(pal.bgMid, tween(450), label = "bgMid")
    val bgBottom by animateColorAsState(pal.bgBottom, tween(450), label = "bgBottom")
    val orb1 by animateColorAsState(pal.orbPrimary, tween(450), label = "orb1")
    val orb2 by animateColorAsState(pal.orbSecondary, tween(450), label = "orb2")
    val orb3 by animateColorAsState(pal.orbTertiary, tween(450), label = "orb3")

    val blurModifier = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        Modifier.fillMaxSize().blur(64.dp)
    } else {
        Modifier.fillMaxSize()
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(bgTop, bgMid, bgBottom)))
    ) {
        Canvas(modifier = blurModifier) {
            val w = size.width
            val h = size.height
            val alpha1 = if (pal.isDark) 0.28f else 0.44f
            val alpha2 = if (pal.isDark) 0.22f else 0.42f
            val alpha3 = if (pal.isDark) 0.22f else 0.36f

            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(orb1.copy(alpha = alpha1), Color.Transparent),
                    center = Offset(w * (0.14f + 0.08f * drift), h * (0.15f + 0.05f * drift)),
                    radius = maxOf(w, h) * 0.46f
                ),
                radius = maxOf(w, h) * 0.46f,
                center = Offset(w * (0.14f + 0.08f * drift), h * (0.15f + 0.05f * drift))
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(orb2.copy(alpha = alpha2), Color.Transparent),
                    center = Offset(w * (0.86f - 0.07f * drift), h * (0.24f + 0.09f * drift)),
                    radius = maxOf(w, h) * 0.44f
                ),
                radius = maxOf(w, h) * 0.44f,
                center = Offset(w * (0.86f - 0.07f * drift), h * (0.24f + 0.09f * drift))
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(orb3.copy(alpha = alpha3), Color.Transparent),
                    center = Offset(w * (0.50f + 0.09f * drift), h * (0.85f - 0.06f * drift)),
                    radius = maxOf(w, h) * 0.48f
                ),
                radius = maxOf(w, h) * 0.48f,
                center = Offset(w * (0.50f + 0.09f * drift), h * (0.85f - 0.06f * drift))
            )
        }
        content()
    }
}

@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    elevated: Boolean = false,
    contentPadding: PaddingValues = PaddingValues(18.dp),
    content: @Composable ColumnScope.() -> Unit
) {
    val pal = LocalGlassPalette.current
    val shape = RoundedCornerShape(pal.cardRadius)
    val fillBrush = Brush.verticalGradient(
        if (elevated) listOf(pal.glassElevatedTop, pal.glassElevatedBottom)
        else listOf(pal.glassSurfaceTop, pal.glassSurfaceBottom)
    )
    val borderBrush = Brush.linearGradient(
        listOf(pal.glassBorderTop, pal.glassBorderBottom)
    )

    Column(
        modifier = modifier
            .shadow(
                elevation = if (elevated) 14.dp else 8.dp,
                shape = shape,
                ambientColor = pal.glassShadow,
                spotColor = pal.glassShadow
            )
            .clip(shape)
            .background(fillBrush)
            .border(width = 1.dp, brush = borderBrush, shape = shape)
            .padding(contentPadding),
        content = content
    )
}

@Composable
fun GlassSectionHeader(
    title: String,
    subtitle: String? = null,
    icon: ImageVector? = null,
    trailing: (@Composable () -> Unit)? = null
) {
    val pal = LocalGlassPalette.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (icon != null) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(pal.controlRadius))
                        .background(pal.accentSoftBg)
                        .border(1.dp, pal.accentPrimary.copy(alpha = 0.28f), RoundedCornerShape(pal.controlRadius)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = pal.accentPrimary,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Spacer(Modifier.width(12.dp))
            }
            Column {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = pal.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = pal.textSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(10.dp))
            trailing()
        }
    }
}

@Composable
fun GlassBadge(
    text: String,
    accentColor: Color,
    backgroundColor: Color,
    modifier: Modifier = Modifier,
    dot: Boolean = false
) {
    val pal = LocalGlassPalette.current
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(pal.pillRadius))
            .background(backgroundColor)
            .border(1.dp, accentColor.copy(alpha = 0.35f), RoundedCornerShape(pal.pillRadius))
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (dot) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(accentColor)
            )
            Spacer(Modifier.width(6.dp))
        }
        Text(
            text = text,
            color = accentColor,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun GlassPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    containerColor: Color? = null,
    contentColor: Color? = null
) {
    val pal = LocalGlassPalette.current
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.height(46.dp),
        shape = RoundedCornerShape(pal.controlRadius),
        colors = ButtonDefaults.buttonColors(
            containerColor = containerColor ?: pal.accentPrimary,
            contentColor = contentColor ?: pal.onAccentPrimary,
            disabledContainerColor = pal.textMuted.copy(alpha = 0.22f),
            disabledContentColor = pal.textMuted
        ),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(text, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun GlassSecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    tint: Color? = null
) {
    val pal = LocalGlassPalette.current
    val fg = tint ?: pal.textPrimary
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.height(44.dp),
        shape = RoundedCornerShape(pal.controlRadius),
        border = BorderStroke(1.dp, if (enabled) fg.copy(alpha = 0.28f) else pal.textMuted.copy(alpha = 0.18f)),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = pal.glassInputBg.copy(alpha = 0.65f),
            contentColor = fg,
            disabledContentColor = pal.textMuted
        ),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(17.dp))
            Spacer(Modifier.width(6.dp))
        }
        Text(text, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun GlassTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    singleLine: Boolean = true,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else 6,
    enabled: Boolean = true,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    trailingIcon: (@Composable () -> Unit)? = null,
    supportingText: String? = null
) {
    val pal = LocalGlassPalette.current
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.fillMaxWidth(),
        enabled = enabled,
        singleLine = singleLine,
        minLines = minLines,
        maxLines = maxLines,
        label = { Text(label) },
        placeholder = placeholder?.let { { Text(it, color = pal.textMuted) } },
        supportingText = supportingText?.let { { Text(it, color = pal.textMuted, fontSize = 11.5.sp) } },
        trailingIcon = trailingIcon,
        visualTransformation = visualTransformation,
        keyboardOptions = keyboardOptions,
        shape = RoundedCornerShape(pal.controlRadius),
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = pal.glassInputBg,
            unfocusedContainerColor = pal.glassInputBg.copy(alpha = 0.82f),
            disabledContainerColor = pal.glassInputBg.copy(alpha = 0.45f),
            focusedBorderColor = pal.accentPrimary,
            unfocusedBorderColor = pal.glassBorderTop,
            focusedTextColor = pal.textPrimary,
            unfocusedTextColor = pal.textPrimary,
            disabledTextColor = pal.textSecondary,
            focusedLabelColor = pal.accentPrimary,
            unfocusedLabelColor = pal.textSecondary,
            cursorColor = pal.accentPrimary
        )
    )
}

@Composable
fun ThemeSwitcherPill(
    current: AppThemeMode,
    onSelect: (AppThemeMode) -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false
) {
    val pal = LocalGlassPalette.current
    val shape = RoundedCornerShape(pal.pillRadius)
    Surface(
        modifier = modifier,
        shape = shape,
        color = pal.glassInputBg.copy(alpha = 0.85f),
        border = BorderStroke(1.dp, pal.glassBorderTop)
    ) {
        Row(
            modifier = Modifier.padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ThemeChipItem(
                selected = current == AppThemeMode.OBSIDIAN_LUXE,
                label = if (compact) "高级" else "星曜高级感",
                icon = Icons.Rounded.AutoAwesome,
                onClick = { onSelect(AppThemeMode.OBSIDIAN_LUXE) }
            )
            ThemeChipItem(
                selected = current == AppThemeMode.PEACH_SOUFFLE,
                label = if (compact) "可爱" else "蜜桃可爱感",
                icon = Icons.Rounded.Favorite,
                onClick = { onSelect(AppThemeMode.PEACH_SOUFFLE) }
            )
        }
    }
}

@Composable
private fun ThemeChipItem(
    selected: Boolean,
    label: String,
    icon: ImageVector,
    onClick: () -> Unit
) {
    val pal = LocalGlassPalette.current
    val chipShape = RoundedCornerShape(pal.controlRadius)
    val bg = if (selected) pal.accentPrimary else Color.Transparent
    val fg = if (selected) pal.onAccentPrimary else pal.textSecondary
    Row(
        modifier = Modifier
            .clip(chipShape)
            .background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(15.dp))
        Text(
            text = label,
            color = fg,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            softWrap = false
        )
    }
}
