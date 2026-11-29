package app.xicolab.studio.ui.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Spa
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CheckboxColors
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SliderColors
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.SwitchColors
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.annotation.DrawableRes
import kotlin.math.roundToInt
import kotlin.math.sin
import app.xicolab.studio.R
import app.xicolab.studio.model.RequestValidators
import app.xicolab.studio.model.SessionPhase
import app.xicolab.studio.security.AppThemeMode
import app.xicolab.studio.ui.i18n.AppLanguage
import app.xicolab.studio.ui.i18n.LocalAppLanguage
import app.xicolab.studio.ui.i18n.t

@Immutable
data class GlassPalette(
    val mode: AppThemeMode,
    val isDark: Boolean,
    val bgTop: Color,
    val bgMid: Color,
    val bgBottom: Color,
    val orbPrimary: Color,
    val orbSecondary: Color,
    val orbTertiary: Color,
    val glassSurfaceTop: Color,
    val glassSurfaceBottom: Color,
    val glassElevatedTop: Color,
    val glassElevatedBottom: Color,
    val glassRailBg: Color,
    val glassInputBg: Color,
    val glassBorderTop: Color,
    val glassBorderBottom: Color,
    val glassShadow: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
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
    val cardRadius: Dp,
    val controlRadius: Dp,
    val pillRadius: Dp
) {
    val isTecho: Boolean
        get() = mode == AppThemeMode.AUTUMN_TECHO

    /** Strong hairline for inputs, secondary buttons, and hovered borders. */
    val borderStrong: Color
        get() = when {
            isDark -> Color(0xFF2E2E34)
            isTecho -> Color(0xFFC8BBA6)
            else -> Color(0xFFCCC8BF)
        }

    /** Secondary neutral surface (surface-2): wells, chips, segmented tracks, notice bg. */
    val surfaceSubtle: Color
        get() = when {
            isDark -> Color(0xFF18181B)
            isTecho -> Color(0xFFF1EADF)
            else -> Color(0xFFEFEDE8)
        }

    /** Selected/pressed neutral surface (surface-3). */
    val surfaceSelected: Color
        get() = accentSoftBg

    /** Brand accent soft halo for active stepper indicator. */
    val brandSoft: Color
        get() = when {
            isDark -> Color(0x1FE5484D)
            isTecho -> Color(0x285D8FB5)
            else -> Color(0x14DC2626)
        }

    /** Terminal/raw log surface stays dark across all themes. */
    val terminalBg: Color
        get() = when {
            isDark -> Color(0xFF070708)
            isTecho -> Color(0xFF241C17)
            else -> Color(0xFF0C0A09)
        }

    val terminalFg: Color
        get() = when {
            isDark -> Color(0xFFD4D4D8)
            isTecho -> Color(0xFFEFE8DC)
            else -> Color(0xFFE7E5E4)
        }
}

/** Autumn Pond Techo (Direction D — Hobonichi dot-grid washi paper, soft brown · white · pond blue). */
val AutumnTechoPalette = GlassPalette(
    mode = AppThemeMode.AUTUMN_TECHO,
    isDark = false,
    bgTop = Color(0xFFF6F1E7),
    bgMid = Color(0xFFF5EFE4),
    bgBottom = Color(0xFFF2ECE1),
    orbPrimary = Color(0x668EC2E2),
    orbSecondary = Color(0x4EE0C29E),
    orbTertiary = Color(0x6E86B8DA),
    glassSurfaceTop = Color(0xEEFDFAF4),
    glassSurfaceBottom = Color(0xE8FBF7EF),
    glassElevatedTop = Color(0xF6FFFDF8),
    glassElevatedBottom = Color(0xEEF5EFE4),
    glassRailBg = Color(0xDCFBF7EF),
    glassInputBg = Color(0xF5FFFDF9),
    glassBorderTop = Color(0xFFDFD5C5),
    glassBorderBottom = Color(0xFFD8CCBA),
    glassShadow = Color(0x1C3D2B1F),
    textPrimary = Color(0xFF3D2B1F),
    textSecondary = Color(0xFF6B5344),
    textMuted = Color(0xFF8C7566),
    accentPrimary = Color(0xFF5D8FB5),
    onAccentPrimary = Color(0xFFFDFBF7),
    accentSecondary = Color(0xFF5D8FB5),
    accentSoftBg = Color(0x52A8CDE6),
    success = Color(0xFF467D53),
    successSoft = Color(0x1E467D53),
    warning = Color(0xFFB87624),
    warningSoft = Color(0x1EB87624),
    danger = Color(0xFFB54A3E),
    dangerSoft = Color(0x1CB54A3E),
    info = Color(0xFF4B7EA5),
    infoSoft = Color(0x1E4B7EA5),
    cardRadius = 16.dp,
    controlRadius = 10.dp,
    pillRadius = 999.dp
)

/** Dark · Graphite ("obsidian-luxe" wire key preserved). */
val ObsidianLuxePalette = GlassPalette(
    mode = AppThemeMode.OBSIDIAN_LUXE,
    isDark = true,
    bgTop = Color(0xFF0A0A0B),
    bgMid = Color(0xFF0A0A0B),
    bgBottom = Color(0xFF0A0A0B),
    orbPrimary = Color.Transparent,
    orbSecondary = Color.Transparent,
    orbTertiary = Color.Transparent,
    glassSurfaceTop = Color(0xFF121214),
    glassSurfaceBottom = Color(0xFF121214),
    glassElevatedTop = Color(0xFF121214),
    glassElevatedBottom = Color(0xFF18181B),
    glassRailBg = Color(0xFF0F0F11),
    glassInputBg = Color(0xFF18181B),
    glassBorderTop = Color(0xFF232327),
    glassBorderBottom = Color(0xFF232327),
    glassShadow = Color.Transparent,
    textPrimary = Color(0xFFEDEDEF),
    textSecondary = Color(0xFFA1A1AA),
    textMuted = Color(0xFF71717A),
    accentPrimary = Color(0xFFEDEDEF),
    onAccentPrimary = Color(0xFF0A0A0B),
    accentSecondary = Color(0xFFE5484D),
    accentSoftBg = Color(0xFF1F1F23),
    success = Color(0xFF3DD68C),
    successSoft = Color(0x1F3DD68C),
    warning = Color(0xFFF5A524),
    warningSoft = Color(0x1FF5A524),
    danger = Color(0xFFFF6369),
    dangerSoft = Color(0x1FFF6369),
    info = Color(0xFF70B8FF),
    infoSoft = Color(0x1F70B8FF),
    cardRadius = 12.dp,
    controlRadius = 6.dp,
    pillRadius = 999.dp
)

/** Light · Paper ("peach-souffle" wire key preserved, warm paper toned-down palette). */
val PeachSoufflePalette = GlassPalette(
    mode = AppThemeMode.PEACH_SOUFFLE,
    isDark = false,
    bgTop = Color(0xFFF1F0EC),
    bgMid = Color(0xFFF1F0EC),
    bgBottom = Color(0xFFF1F0EC),
    orbPrimary = Color.Transparent,
    orbSecondary = Color.Transparent,
    orbTertiary = Color.Transparent,
    glassSurfaceTop = Color(0xFFFAF9F6),
    glassSurfaceBottom = Color(0xFFFAF9F6),
    glassElevatedTop = Color(0xFFFAF9F6),
    glassElevatedBottom = Color(0xFFEFEDE8),
    glassRailBg = Color(0xFFEBE9E4),
    glassInputBg = Color(0xFFFDFCFA),
    glassBorderTop = Color(0xFFDEDBD4),
    glassBorderBottom = Color(0xFFDEDBD4),
    glassShadow = Color(0x0D1C1917),
    textPrimary = Color(0xFF1C1917),
    textSecondary = Color(0xFF534D48),
    textMuted = Color(0xFF6F6862),
    accentPrimary = Color(0xFF1C1917),
    onAccentPrimary = Color(0xFFFAFAF9),
    accentSecondary = Color(0xFFDC2626),
    accentSoftBg = Color(0xFFE5E3DD),
    success = Color(0xFF15803D),
    successSoft = Color(0x1415803D),
    warning = Color(0xFFB45309),
    warningSoft = Color(0x14B45309),
    danger = Color(0xFFDC2626),
    dangerSoft = Color(0x14DC2626),
    info = Color(0xFF1D4ED8),
    infoSoft = Color(0x141D4ED8),
    cardRadius = 12.dp,
    controlRadius = 6.dp,
    pillRadius = 999.dp
)

val LocalGlassPalette = staticCompositionLocalOf { AutumnTechoPalette }

private val ReadableTypography = Typography(
    headlineSmall = TextStyle(
        fontSize = 20.sp,
        lineHeight = 28.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.2).sp,
        fontFeatureSettings = "tnum"
    ),
    titleLarge = TextStyle(
        fontSize = 16.sp,
        lineHeight = 22.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.1).sp,
        fontFeatureSettings = "tnum"
    ),
    titleMedium = TextStyle(
        fontSize = 14.5.sp,
        lineHeight = 20.sp,
        fontWeight = FontWeight.SemiBold,
        fontFeatureSettings = "tnum"
    ),
    titleSmall = TextStyle(
        fontSize = 13.5.sp,
        lineHeight = 19.sp,
        fontWeight = FontWeight.SemiBold,
        fontFeatureSettings = "tnum"
    ),
    bodyLarge = TextStyle(
        fontSize = 14.sp,
        lineHeight = 20.sp,
        fontWeight = FontWeight.Normal,
        fontFeatureSettings = "tnum"
    ),
    bodyMedium = TextStyle(
        fontSize = 13.sp,
        lineHeight = 19.sp,
        fontWeight = FontWeight.Normal,
        fontFeatureSettings = "tnum"
    ),
    bodySmall = TextStyle(
        fontSize = 12.sp,
        lineHeight = 17.sp,
        fontWeight = FontWeight.Normal,
        fontFeatureSettings = "tnum"
    ),
    labelLarge = TextStyle(
        fontSize = 13.sp,
        lineHeight = 18.sp,
        fontWeight = FontWeight.Medium,
        fontFeatureSettings = "tnum"
    ),
    labelMedium = TextStyle(
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontWeight = FontWeight.Medium,
        fontFeatureSettings = "tnum"
    ),
    labelSmall = TextStyle(
        fontSize = 11.sp,
        lineHeight = 15.sp,
        fontWeight = FontWeight.Medium,
        fontFeatureSettings = "tnum"
    )
)

@Composable
fun XIcolabGlassTheme(
    mode: AppThemeMode,
    language: AppLanguage = AppLanguage.ZH,
    content: @Composable () -> Unit
) {
    val palette = when (mode) {
        AppThemeMode.AUTUMN_TECHO -> AutumnTechoPalette
        AppThemeMode.OBSIDIAN_LUXE -> ObsidianLuxePalette
        AppThemeMode.PEACH_SOUFFLE -> PeachSoufflePalette
    }
    val materialColors = if (palette.isDark) {
        darkColorScheme(
            primary = palette.accentPrimary,
            onPrimary = palette.onAccentPrimary,
            secondary = palette.accentSecondary,
            background = palette.bgTop,
            surface = palette.glassSurfaceTop,
            surfaceVariant = palette.surfaceSubtle,
            outline = palette.glassBorderTop,
            onBackground = palette.textPrimary,
            onSurface = palette.textPrimary,
            onSurfaceVariant = palette.textSecondary,
            error = palette.danger
        )
    } else {
        lightColorScheme(
            primary = palette.accentPrimary,
            onPrimary = palette.onAccentPrimary,
            secondary = palette.accentSecondary,
            background = palette.bgTop,
            surface = palette.glassSurfaceTop,
            surfaceVariant = palette.surfaceSubtle,
            outline = palette.glassBorderTop,
            onBackground = palette.textPrimary,
            onSurface = palette.textPrimary,
            onSurfaceVariant = palette.textSecondary,
            error = palette.danger
        )
    }

    CompositionLocalProvider(
        LocalGlassPalette provides palette,
        LocalAppLanguage provides language
    ) {
        MaterialTheme(
            colorScheme = materialColors,
            typography = ReadableTypography,
            content = content
        )
    }
}

@Composable
fun AmbientGlassBackdrop(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val pal = LocalGlassPalette.current
    val bgColor by animateColorAsState(pal.bgTop, tween(durationMillis = 150), label = "bgSolid")

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(bgColor)
    ) {
        if (pal.isTecho) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                // Soft watercolor washes tucked along left/bottom/top-right edges
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(pal.orbPrimary, Color.Transparent),
                        center = Offset(size.width * 0.08f, size.height * 0.12f),
                        radius = size.minDimension * 0.65f
                    ),
                    radius = size.minDimension * 0.65f,
                    center = Offset(size.width * 0.08f, size.height * 0.12f)
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(pal.orbTertiary, Color.Transparent),
                        center = Offset(size.width * 0.14f, size.height * 0.90f),
                        radius = size.minDimension * 0.72f
                    ),
                    radius = size.minDimension * 0.72f,
                    center = Offset(size.width * 0.14f, size.height * 0.90f)
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(pal.orbSecondary, Color.Transparent),
                        center = Offset(size.width * 0.92f, size.height * 0.22f),
                        radius = size.minDimension * 0.56f
                    ),
                    radius = size.minDimension * 0.56f,
                    center = Offset(size.width * 0.92f, size.height * 0.22f)
                )

                // Crisp 20dp Hobonichi dot grid
                val step = 20.dp.toPx()
                val dotRadius = 1.dp.toPx()
                val dotColor = Color(0x368A725C)
                var y = step / 2f
                while (y < size.height) {
                    var x = step / 2f
                    while (x < size.width) {
                        drawCircle(color = dotColor, radius = dotRadius, center = Offset(x, y))
                        x += step
                    }
                    y += step
                }
            }

            // Gentle drifting autumn leaves in outer margins (zero touch interference)
            val leafTransition = rememberInfiniteTransition(label = "techo_leaves")
            val progressA by leafTransition.animateFloat(
                initialValue = 0f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 26000, easing = LinearEasing),
                    repeatMode = RepeatMode.Restart
                ),
                label = "leaf_a"
            )
            val progressB by leafTransition.animateFloat(
                initialValue = 0.45f,
                targetValue = 1.45f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 32000, easing = LinearEasing),
                    repeatMode = RepeatMode.Restart
                ),
                label = "leaf_b"
            )
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val hPx = with(LocalDensity.current) { maxHeight.toPx() }.coerceAtLeast(400f)
                val wPx = with(LocalDensity.current) { maxWidth.toPx() }.coerceAtLeast(300f)
                val pB = progressB % 1f
                Image(
                    painter = painterResource(R.drawable.techo_maple_leaf),
                    contentDescription = null,
                    modifier = Modifier
                        .size(24.dp)
                        .graphicsLayer {
                            translationX = wPx * 0.88f + sin(progressA * 6.28f) * 24f
                            translationY = -40f + progressA * (hPx + 90f)
                            rotationZ = progressA * 260f
                            alpha = if (progressA < 0.08f) progressA * 3.8f else if (progressA > 0.9f) (1f - progressA) * 3f else 0.30f
                        }
                )
                Image(
                    painter = painterResource(R.drawable.techo_ginkgo_leaf),
                    contentDescription = null,
                    modifier = Modifier
                        .size(22.dp)
                        .graphicsLayer {
                            translationX = wPx * 0.06f + sin(pB * 6.28f) * 18f
                            translationY = -40f + pB * (hPx + 90f)
                            rotationZ = -pB * 220f
                            alpha = if (pB < 0.08f) pB * 3.5f else if (pB > 0.9f) (1f - pB) * 2.8f else 0.28f
                        }
                )
            }
        }
        content()
    }
}

enum class TechoTapeStyle { BLUE_STRIPE, BROWN_DOTS, KRAFT_PLAID }

@Composable
fun TechoWashiTape(
    variant: TechoTapeStyle,
    modifier: Modifier = Modifier,
    angle: Float = -10f,
    width: Dp = 64.dp,
    height: Dp = 15.dp
) {
    if (!LocalGlassPalette.current.isTecho) return
    Canvas(
        modifier = modifier
            .size(width = width, height = height)
            .rotate(angle)
            .clip(RoundedCornerShape(2.dp))
    ) {
        when (variant) {
            TechoTapeStyle.BLUE_STRIPE -> {
                drawRect(Color(0xAEE8F3FA))
                val stripe = 8.dp.toPx()
                var x = -size.height
                while (x < size.width + size.height) {
                    drawLine(
                        color = Color(0x9C9BC2DE),
                        start = Offset(x, size.height),
                        end = Offset(x + size.height, 0f),
                        strokeWidth = stripe * 0.45f
                    )
                    x += stripe
                }
            }
            TechoTapeStyle.BROWN_DOTS -> {
                drawRect(Color(0x94BC9876))
                val step = 7.dp.toPx()
                var y = step * 0.5f
                while (y < size.height) {
                    var x = step * 0.5f
                    while (x < size.width) {
                        drawCircle(Color(0xD8FFFCF6), radius = 1.4.dp.toPx(), center = Offset(x, y))
                        x += step
                    }
                    y += step
                }
            }
            TechoTapeStyle.KRAFT_PLAID -> {
                drawRect(Color(0x7AC4A686))
                val step = 7.dp.toPx()
                var x = 0f
                while (x < size.width) {
                    drawRect(Color(0x88FFFCF6), topLeft = Offset(x, 0f), size = Size(1.dp.toPx(), size.height))
                    x += step
                }
                var y = 0f
                while (y < size.height) {
                    drawRect(Color(0x448A664A), topLeft = Offset(0f, y), size = Size(size.width, 1.dp.toPx()))
                    y += step
                }
            }
        }
    }
}

@Composable
fun TechoHankoSeal(
    char: String,
    modifier: Modifier = Modifier
) {
    if (!LocalGlassPalette.current.isTecho) return
    Box(
        modifier = modifier
            .size(21.dp)
            .rotate(-5f)
            .border(1.4.dp, Color(0xD2C46542), RoundedCornerShape(4.dp)),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = char,
            color = Color(0xD8C46542),
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Serif
        )
    }
}

@Composable
fun TechoSticker(
    @DrawableRes drawableRes: Int,
    width: Dp,
    modifier: Modifier = Modifier
) {
    if (!LocalGlassPalette.current.isTecho) return
    Image(
        painter = painterResource(drawableRes),
        contentDescription = null,
        contentScale = ContentScale.Fit,
        modifier = modifier.width(width)
    )
}

@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    elevated: Boolean = false,
    contentPadding: PaddingValues = PaddingValues(16.dp),
    content: @Composable ColumnScope.() -> Unit
) {
    val pal = LocalGlassPalette.current
    val shape = RoundedCornerShape(pal.cardRadius)
    val shadowMod = if (!pal.isDark) {
        Modifier.shadow(
            elevation = 1.dp,
            shape = shape,
            ambientColor = pal.glassShadow,
            spotColor = pal.glassShadow
        )
    } else {
        Modifier
    }

    Column(
        modifier = modifier
            .then(shadowMod)
            .clip(shape)
            .background(pal.glassSurfaceTop)
            .border(width = 1.dp, color = pal.glassBorderTop, shape = shape)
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
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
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
        if (trailing != null) {
            Spacer(Modifier.width(12.dp))
            trailing()
        }
    }
}

@Composable
fun StatusDot(
    color: Color,
    modifier: Modifier = Modifier,
    pulse: Boolean = false,
    size: Dp = 6.dp
) {
    val dotAlpha = if (pulse) {
        val transition = rememberInfiniteTransition(label = "status_dot")
        val a by transition.animateFloat(
            initialValue = 1f,
            targetValue = 0.45f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1000, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "dot_pulse"
        )
        a
    } else {
        1f
    }
    Box(
        modifier = modifier
            .size(size)
            .alpha(dotAlpha)
            .clip(CircleShape)
            .background(color)
    )
}

@Composable
fun GlassBadge(
    text: String,
    accentColor: Color,
    backgroundColor: Color,
    modifier: Modifier = Modifier,
    dot: Boolean = false,
    pulse: Boolean = false
) {
    val pal = LocalGlassPalette.current
    val pillShape = RoundedCornerShape(pal.pillRadius)
    val bg = if (backgroundColor == pal.glassInputBg) Color.Transparent else backgroundColor
    Row(
        modifier = modifier
            .clip(pillShape)
            .background(bg)
            .border(1.dp, pal.borderStrong, pillShape)
            .padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (dot) {
            StatusDot(color = accentColor, pulse = pulse, size = 6.dp)
            Spacer(Modifier.width(6.dp))
        }
        Text(
            text = text,
            color = accentColor,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Medium,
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
    val fill = containerColor ?: pal.accentPrimary
    val fg = contentColor ?: pal.onAccentPrimary
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.height(40.dp),
        shape = RoundedCornerShape(pal.controlRadius),
        elevation = ButtonDefaults.buttonElevation(
            defaultElevation = 0.dp,
            pressedElevation = 0.dp,
            focusedElevation = 0.dp,
            hoveredElevation = 0.dp,
            disabledElevation = 0.dp
        ),
        colors = ButtonDefaults.buttonColors(
            containerColor = fill,
            contentColor = fg,
            disabledContainerColor = pal.surfaceSelected,
            disabledContentColor = pal.textMuted
        ),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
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
    val isDanger = tint == pal.danger
    val fg = tint ?: pal.textPrimary
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.height(38.dp),
        shape = RoundedCornerShape(pal.controlRadius),
        border = BorderStroke(1.dp, if (enabled) pal.borderStrong else pal.glassBorderTop),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = if (isDanger) Color.Transparent else pal.glassSurfaceTop,
            contentColor = fg,
            disabledContainerColor = Color.Transparent,
            disabledContentColor = pal.textMuted.copy(alpha = 0.55f)
        ),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(6.dp))
        }
        Text(text, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun GlassGhostButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    tint: Color? = null
) {
    val pal = LocalGlassPalette.current
    val fg = tint ?: pal.textSecondary
    TextButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.height(34.dp),
        shape = RoundedCornerShape(pal.controlRadius),
        colors = ButtonDefaults.textButtonColors(
            contentColor = fg,
            disabledContentColor = pal.textMuted.copy(alpha = 0.5f)
        ),
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(5.dp))
        }
        Text(text, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
        textStyle = MaterialTheme.typography.bodyMedium,
        label = { Text(label, style = MaterialTheme.typography.labelMedium) },
        placeholder = placeholder?.let { { Text(it, style = MaterialTheme.typography.bodyMedium, color = pal.textMuted) } },
        supportingText = supportingText?.let { { Text(it, style = MaterialTheme.typography.labelSmall, color = pal.textMuted) } },
        trailingIcon = trailingIcon,
        visualTransformation = visualTransformation,
        keyboardOptions = keyboardOptions,
        shape = RoundedCornerShape(pal.controlRadius),
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = pal.glassInputBg,
            unfocusedContainerColor = pal.glassInputBg,
            disabledContainerColor = pal.surfaceSubtle,
            focusedBorderColor = pal.accentSecondary,
            unfocusedBorderColor = pal.borderStrong,
            disabledBorderColor = pal.glassBorderTop,
            focusedTextColor = pal.textPrimary,
            unfocusedTextColor = pal.textPrimary,
            disabledTextColor = pal.textMuted,
            focusedLabelColor = pal.textSecondary,
            unfocusedLabelColor = pal.textMuted,
            cursorColor = pal.textPrimary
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
    val trackShape = RoundedCornerShape(if (pal.isTecho) 999.dp else pal.controlRadius)
    Surface(
        modifier = modifier,
        shape = trackShape,
        color = pal.surfaceSubtle,
        border = BorderStroke(1.dp, pal.glassBorderTop)
    ) {
        Row(
            modifier = Modifier.padding(2.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ThemeChipItem(
                selected = current == AppThemeMode.AUTUMN_TECHO,
                label = t("秋池", "Techo"),
                icon = Icons.Rounded.Spa,
                compact = compact,
                modifier = if (compact) Modifier else Modifier.weight(1f, fill = false),
                onClick = { onSelect(AppThemeMode.AUTUMN_TECHO) }
            )
            ThemeChipItem(
                selected = current == AppThemeMode.OBSIDIAN_LUXE,
                label = t("深色", "Dark"),
                icon = Icons.Rounded.DarkMode,
                compact = compact,
                modifier = if (compact) Modifier else Modifier.weight(1f, fill = false),
                onClick = { onSelect(AppThemeMode.OBSIDIAN_LUXE) }
            )
            ThemeChipItem(
                selected = current == AppThemeMode.PEACH_SOUFFLE,
                label = t("浅色", "Light"),
                icon = Icons.Rounded.LightMode,
                compact = compact,
                modifier = if (compact) Modifier else Modifier.weight(1f, fill = false),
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
    compact: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val pal = LocalGlassPalette.current
    val chipShape = RoundedCornerShape(if (pal.isTecho) 999.dp else 4.dp)
    val bg = when {
        !selected -> Color.Transparent
        pal.isDark -> pal.surfaceSelected
        else -> pal.glassSurfaceTop
    }
    val fg = if (selected) pal.textPrimary else pal.textMuted
    val shadowMod = if (selected && !pal.isDark) {
        Modifier.shadow(1.dp, chipShape, ambientColor = pal.glassShadow, spotColor = pal.glassShadow)
    } else {
        Modifier
    }
    Row(
        modifier = modifier
            .then(shadowMod)
            .clip(chipShape)
            .background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = if (compact) 6.dp else 8.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(13.dp))
        if (!compact || selected) {
            Spacer(Modifier.width(3.dp))
            Text(
                text = label,
                color = fg,
                style = MaterialTheme.typography.labelMedium,
                fontSize = if (compact) 11.sp else 12.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

/**
 * Plain mono mount tag with quiet ro/rw suffix, no border.
 */
@Composable
fun QuietMountChip(mount: String, modifier: Modifier = Modifier) {
    val pal = LocalGlassPalette.current
    val cleaned = mount.trim()
    val parts = cleaned.split(":", " ").filter { it.isNotBlank() }
    val name = parts.firstOrNull().orEmpty().removeSuffix(")")
    val explicitMode = parts.getOrNull(1)?.trim('(', ')')?.lowercase()
    val isWritable = when (explicitMode) {
        "rw", "write", "writable" -> true
        "ro", "read", "readonly" -> false
        else -> name in RequestValidators.WRITABLE_CATEGORIES
    }
    val suffix = if (isWritable) "rw" else "ro"

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(4.dp))
            .background(pal.surfaceSubtle)
            .padding(horizontal = 7.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Text(
            text = name,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.5.sp,
            color = pal.textSecondary,
            maxLines = 1
        )
        Text(
            text = suffix,
            fontFamily = FontFamily.Monospace,
            fontSize = 10.5.sp,
            color = if (isWritable) pal.textSecondary else pal.textMuted,
            maxLines = 1
        )
    }
}

/**
 * 5-step minimal lifecycle indicator: 8dp dots + 1dp connecting line.
 * Completed = solid textPrimary, active = brand red with soft halo, pending = hollow borderStrong.
 */
@Composable
fun LifecycleStepper(phase: SessionPhase, en: Boolean, modifier: Modifier = Modifier) {
    val pal = LocalGlassPalette.current
    val steps = listOf(
        if (en) "Queue" else "排队",
        if (en) "Alloc" else "分配",
        if (en) "Boot" else "启动",
        if (en) "Run" else "运行中",
        if (en) "Release" else "回收"
    )
    val activeIdx = when (phase) {
        SessionPhase.IDLE -> -1
        SessionPhase.QUEUED -> 0
        SessionPhase.ALLOCATING -> 1
        SessionPhase.BOOTING -> 2
        SessionPhase.RUNNING -> 3
        SessionPhase.STOPPING, SessionPhase.RELEASE_PENDING -> 4
        SessionPhase.STOPPED -> 5
        SessionPhase.FAILED -> 2
    }
    val isError = phase == SessionPhase.FAILED

    Row(modifier = modifier.fillMaxWidth()) {
        steps.forEachIndexed { idx, label ->
            val done = idx < activeIdx
            val active = idx == activeIdx
            val dotColor = when {
                active && isError -> pal.danger
                active -> pal.accentSecondary
                done -> pal.textPrimary
                else -> Color.Transparent
            }
            Column(
                modifier = Modifier.weight(1f),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().height(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(1.dp)
                            .background(
                                when {
                                    idx == 0 -> Color.Transparent
                                    idx <= activeIdx -> pal.borderStrong
                                    else -> pal.glassBorderTop
                                }
                            )
                    )
                    Box(
                        modifier = Modifier.size(16.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        if (active) {
                            Box(
                                modifier = Modifier
                                    .size(14.dp)
                                    .clip(CircleShape)
                                    .background(if (isError) pal.dangerSoft else pal.brandSoft)
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(if (done || active) dotColor else pal.glassSurfaceTop)
                                .then(
                                    if (!done && !active) Modifier.border(1.dp, pal.borderStrong, CircleShape)
                                    else Modifier
                                )
                        )
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(1.dp)
                            .background(
                                when {
                                    idx == steps.lastIndex -> Color.Transparent
                                    idx < activeIdx -> pal.borderStrong
                                    else -> pal.glassBorderTop
                                }
                            )
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (active) pal.textPrimary else pal.textMuted,
                    fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
                    maxLines = 1
                )
            }
        }
    }
}

/**
 * Slim 4dp monochrome slider with 14dp circular thumb, matching Web v2 Quiet Precision controls.
 */
@Composable
fun MonochromeSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    stepSize: Float = 1f,
    enabled: Boolean = true,
    modifier: Modifier = Modifier
) {
    val pal = LocalGlassPalette.current
    val latestOnChange by rememberUpdatedState(onValueChange)
    val span = (valueRange.endInclusive - valueRange.start).coerceAtLeast(1f)
    val fraction = ((value - valueRange.start) / span).coerceIn(0f, 1f)
    val thumbSize = 14.dp
    val density = LocalDensity.current

    fun snapFromFraction(f: Float): Float {
        val raw = valueRange.start + f.coerceIn(0f, 1f) * span
        val snapped = if (stepSize > 0f) {
            ((raw - valueRange.start) / stepSize).roundToInt() * stepSize + valueRange.start
        } else {
            raw
        }
        return snapped.coerceIn(valueRange.start, valueRange.endInclusive)
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(32.dp)
            .alpha(if (enabled) 1f else 0.45f),
        contentAlignment = Alignment.CenterStart
    ) {
        val totalWidthPx = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
        val thumbPx = with(density) { thumbSize.toPx() }
        val usablePx = (totalWidthPx - thumbPx).coerceAtLeast(1f)

        val gestureMod = if (enabled) {
            Modifier
                .fillMaxSize()
                .pointerInput(valueRange, stepSize, totalWidthPx) {
                    detectTapGestures { pos ->
                        val frac = ((pos.x - thumbPx / 2f) / usablePx).coerceIn(0f, 1f)
                        latestOnChange(snapFromFraction(frac))
                    }
                }
                .pointerInput(valueRange, stepSize, totalWidthPx) {
                    detectHorizontalDragGestures { change, _ ->
                        change.consume()
                        val frac = ((change.position.x - thumbPx / 2f) / usablePx).coerceIn(0f, 1f)
                        latestOnChange(snapFromFraction(frac))
                    }
                }
        } else {
            Modifier.fillMaxSize()
        }

        Box(modifier = gestureMod, contentAlignment = Alignment.CenterStart) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(RoundedCornerShape(99.dp))
                    .background(pal.surfaceSelected)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(fraction)
                        .fillMaxHeight()
                        .background(pal.textSecondary)
                )
            }
            val thumbOffsetDp = with(density) { (usablePx * fraction).toDp() }
            Box(
                modifier = Modifier
                    .offset(x = thumbOffsetDp)
                    .size(thumbSize)
                    .clip(CircleShape)
                    .background(pal.textPrimary)
                    .border(2.dp, pal.glassSurfaceTop, CircleShape)
            )
        }
    }
}

/**
 * Single bordered table container for rows separated by 1dp hairlines (no boxes-inside-boxes).
 */
@Composable
fun MonochromeListContainer(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    val pal = LocalGlassPalette.current
    val shape = RoundedCornerShape(8.dp)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(pal.glassSurfaceTop)
            .border(1.dp, pal.glassBorderTop, shape),
        content = content
    )
}

/**
 * Quiet left-border notice strip on surface-2, avoiding loud tinted boxes.
 */
@Composable
fun FlatNoticeStrip(
    text: String,
    toneColor: Color,
    icon: ImageVector? = null,
    modifier: Modifier = Modifier
) {
    val pal = LocalGlassPalette.current
    val shape = RoundedCornerShape(pal.controlRadius)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .clip(shape)
            .background(pal.surfaceSubtle)
            .border(1.dp, pal.glassBorderTop, shape),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .width(2.5.dp)
                .fillMaxHeight()
                .background(toneColor)
        )
        Row(
            modifier = Modifier.weight(1f).padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (icon != null) {
                Icon(icon, contentDescription = null, tint = toneColor, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(8.dp))
            }
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = pal.textSecondary
            )
        }
    }
}

@Composable
fun monochromeSwitchColors(): SwitchColors {
    val pal = LocalGlassPalette.current
    return SwitchDefaults.colors(
        checkedThumbColor = pal.onAccentPrimary,
        checkedTrackColor = pal.accentPrimary,
        checkedBorderColor = Color.Transparent,
        uncheckedThumbColor = pal.textSecondary,
        uncheckedTrackColor = pal.surfaceSubtle,
        uncheckedBorderColor = pal.borderStrong,
        disabledCheckedThumbColor = pal.onAccentPrimary.copy(alpha = 0.5f),
        disabledCheckedTrackColor = pal.accentPrimary.copy(alpha = 0.3f)
    )
}

@Composable
fun monochromeCheckboxColors(): CheckboxColors {
    val pal = LocalGlassPalette.current
    return CheckboxDefaults.colors(
        checkedColor = pal.accentPrimary,
        checkmarkColor = pal.onAccentPrimary,
        uncheckedColor = pal.borderStrong,
        disabledCheckedColor = pal.accentPrimary.copy(alpha = 0.35f),
        disabledUncheckedColor = pal.glassBorderTop
    )
}

@Composable
fun monochromeSliderColors(): SliderColors {
    val pal = LocalGlassPalette.current
    return SliderDefaults.colors(
        thumbColor = pal.textPrimary,
        activeTrackColor = pal.textSecondary,
        inactiveTrackColor = pal.surfaceSelected,
        activeTickColor = Color.Transparent,
        inactiveTickColor = Color.Transparent
    )
}
