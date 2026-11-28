@file:OptIn(ExperimentalMaterial3Api::class)

package com.slapshot.app.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.Shapes
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.slapshot.app.R

/** Outcome colours, shared by the video overlay, the net chart and the shot list. */
val GoalColor = Color(0xFF2FBF71)
val IronColor = Color(0xFFF5A524)
val MissColor = Color(0xFFE5484D)
val UnknownColor = Color(0xFF8A94A3)
val NetRed = Color(0xFFFF4D5A)

/** Brand colours outside the Material scheme. */
val IceBlue = Color(0xFF5CC8FF)
val RinkNight = Color(0xFF08111F)
val RinkDeep = Color(0xFF0B2A4A)
val RedLine = Color(0xFFFF4D5A)
val BlueLine = Color(0xFF2F7CF6)

private val Dark = darkColorScheme(
    primary = IceBlue,
    onPrimary = Color(0xFF00233A),
    primaryContainer = Color(0xFF0F3E63),
    onPrimaryContainer = Color(0xFFCFEFFF),
    secondary = RedLine,
    onSecondary = Color.White,
    // Material uses secondaryContainer for selected chips and segments: keep those ice blue, not red.
    secondaryContainer = Color(0xFF1C3D5E),
    onSecondaryContainer = Color(0xFFCFEFFF),
    tertiary = Color(0xFFFFC247),
    onTertiary = Color(0xFF3A2600),
    background = RinkNight,
    onBackground = Color(0xFFE8F1FA),
    surface = RinkNight,
    onSurface = Color(0xFFE8F1FA),
    surfaceVariant = Color(0xFF1B2D45),
    onSurfaceVariant = Color(0xFF93A7BF),
    surfaceContainerLowest = Color(0xFF050B15),
    surfaceContainerLow = Color(0xFF0F1C2E),
    surfaceContainer = Color(0xFF132338),
    surfaceContainerHigh = Color(0xFF182B44),
    surfaceContainerHighest = Color(0xFF1E3350),
    outline = Color(0xFF3A5070),
    outlineVariant = Color(0xFF1F3352),
    error = Color(0xFFFF6B6B),
)

private val Light = lightColorScheme(
    primary = Color(0xFF0062A8),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD3EBFF),
    onPrimaryContainer = Color(0xFF001D33),
    secondary = Color(0xFFD7263D),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD3EBFF),
    onSecondaryContainer = Color(0xFF001D33),
    tertiary = Color(0xFFB26B00),
    background = Color(0xFFF3F7FB),
    onBackground = Color(0xFF0B1626),
    surface = Color(0xFFF3F7FB),
    onSurface = Color(0xFF0B1626),
    surfaceVariant = Color(0xFFE1E9F2),
    onSurfaceVariant = Color(0xFF4A5B70),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color.White,
    surfaceContainer = Color(0xFFEAF1F8),
    surfaceContainerHigh = Color(0xFFE2EBF5),
    surfaceContainerHighest = Color(0xFFD9E4F0),
    outline = Color(0xFF8395AB),
    outlineVariant = Color(0xFFD5DFEA),
)

/** System condensed sans: a scoreboard feel for big numbers and headings without bundling a font. */
val Condensed: FontFamily = FontFamily(android.graphics.Typeface.create("sans-serif-condensed", android.graphics.Typeface.NORMAL))

private fun typography(): Typography {
    val base = Typography()
    fun TextStyle.board(weight: FontWeight = FontWeight.Bold) = copy(fontFamily = Condensed, fontWeight = weight)
    return base.copy(
        displayLarge = base.displayLarge.board(),
        displayMedium = base.displayMedium.board(),
        displaySmall = base.displaySmall.board(),
        headlineLarge = base.headlineLarge.board(),
        headlineMedium = base.headlineMedium.board(),
        headlineSmall = base.headlineSmall.board(),
        titleLarge = base.titleLarge.board(),
        titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold),
        labelSmall = base.labelSmall.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 1.2.sp),
    )
}

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp),
)

@Immutable
data class BrandColors(val heroTop: Color, val heroBottom: Color, val rinkLine: Color, val dark: Boolean)

val LocalBrand = staticCompositionLocalOf { BrandColors(RinkDeep, RinkNight, Color(0x2289C9FF), true) }

@Composable
fun SlapShotTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val brand = if (dark) BrandColors(Color(0xFF0F3A63), Color(0xFF0A1A2E), Color(0x2689C9FF), true)
    else BrandColors(Color(0xFF0B4F8A), Color(0xFF083763), Color(0x33FFFFFF), false)
    androidx.compose.runtime.CompositionLocalProvider(LocalBrand provides brand) {
        MaterialTheme(colorScheme = if (dark) Dark else Light, typography = typography(), shapes = AppShapes, content = content)
    }
}

/** A drawable from res/drawable tinted with the current content colour. */
@Composable
fun AppIcon(@DrawableRes id: Int, description: String? = null, modifier: Modifier = Modifier, tint: Color = androidx.compose.material3.LocalContentColor.current, size: Dp = 24.dp) {
    Icon(painterResource(id), description, modifier.size(size), tint = tint)
}

@Composable
fun BackButton(onBack: () -> Unit) {
    IconButton(onClick = onBack, modifier = Modifier.semantics { contentDescription = "Back" }) {
        AppIcon(R.drawable.ic_back)
    }
}

/** Widest a column of content gets, so tablets and landscape don't stretch cards edge to edge. */
val MaxContentWidth = 720.dp

/** Segmented buttons in ice blue rather than Material's default secondary (red here). */
@Composable
fun segmentColors() = androidx.compose.material3.SegmentedButtonDefaults.colors(
    activeContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f),
    activeContentColor = MaterialTheme.colorScheme.primary,
    activeBorderColor = MaterialTheme.colorScheme.outline,
    inactiveBorderColor = MaterialTheme.colorScheme.outline,
)

/** Standard page: title bar with an optional back arrow and actions, and a padded, scrolling column. */
@Composable
fun Screen(
    title: String,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    floatingActionButton: @Composable () -> Unit = {},
    scroll: Boolean = true,
    subtitle: String? = null,
    insets: WindowInsets = ScaffoldDefaults.contentWindowInsets,
    bottomBar: @Composable () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(title, maxLines = 1, style = MaterialTheme.typography.titleLarge)
                        if (subtitle != null) Hint(subtitle)
                    }
                },
                navigationIcon = { if (onBack != null) BackButton(onBack) },
                actions = actions,
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                ),
            )
        },
        floatingActionButton = floatingActionButton,
        bottomBar = bottomBar,
        contentWindowInsets = insets,
    ) { pad ->
        val base = Modifier.padding(pad).fillMaxSize()
        Column((if (scroll) base.verticalScroll(rememberScrollState()) else base), horizontalAlignment = Alignment.CenterHorizontally) {
            Column(
                Modifier.widthIn(max = MaxContentWidth).fillMaxWidth().then(if (scroll) Modifier else Modifier.fillMaxHeight())
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                content()
                if (scroll) Spacer(Modifier.height(24.dp))
            }
        }
    }
}

/** Section title with a short red "red line" accent. */
@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, trailing: @Composable RowScope.() -> Unit = {}) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(width = 4.dp, height = 16.dp).clip(RoundedCornerShape(2.dp)).background(MaterialTheme.colorScheme.secondary))
        Spacer(Modifier.width(8.dp))
        Text(text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        trailing()
    }
}

/** A titled group of related content. */
@Composable
fun SectionCard(
    title: String? = null,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    container: Color = MaterialTheme.colorScheme.surfaceContainerLow,
    padding: PaddingValues = PaddingValues(16.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    val body: @Composable ColumnScope.() -> Unit = {
        Column(Modifier.padding(padding), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (title != null) SectionTitle(title)
            content()
        }
    }
    val colors = CardDefaults.cardColors(containerColor = container)
    val border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    if (onClick != null) {
        Card(onClick = onClick, modifier = modifier.fillMaxWidth(), colors = colors, border = border, shape = MaterialTheme.shapes.large, content = body)
    } else {
        Card(modifier = modifier.fillMaxWidth(), colors = colors, border = border, shape = MaterialTheme.shapes.large, content = body)
    }
}

/** Small supporting text. */
@Composable
fun Hint(text: String, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Text(text, modifier, style = MaterialTheme.typography.bodySmall, color = color)
}

/** Uppercase, tracked label: "LAST SCORE", "TOP SPEED". */
@Composable
fun Eyebrow(text: String, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Text(text.uppercase(), modifier, style = MaterialTheme.typography.labelSmall, color = color)
}

@Composable
fun StatTile(value: String, label: String, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.onSurface) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = MaterialTheme.typography.headlineMedium, color = color, maxLines = 1)
        Eyebrow(label)
    }
}

/** A row of evenly spaced stats. */
@Composable
fun StatRow(vararg stats: Triple<String, String, Color?>) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
        stats.forEach { (value, label, color) -> StatTile(value, label, Modifier.weight(1f), color ?: MaterialTheme.colorScheme.onSurface) }
    }
}

/** Rounded label, e.g. an outcome or a status. */
@Composable
fun Pill(text: String, color: Color, modifier: Modifier = Modifier) {
    Box(modifier.clip(RoundedCornerShape(50)).background(color.copy(alpha = 0.16f)).padding(horizontal = 10.dp, vertical = 3.dp)) {
        Text(text, style = MaterialTheme.typography.labelMedium, color = color, fontWeight = FontWeight.SemiBold)
    }
}

/** Circle with a letter or number in it: shot numbers, priorities. */
@Composable
fun Badge(text: String, color: Color = MaterialTheme.colorScheme.primary, sizeDp: Int = 40) {
    Box(Modifier.size(sizeDp.dp).clip(CircleShape).background(color.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
        Text(text, color = color, fontWeight = FontWeight.Bold, style = if (sizeDp >= 40) MaterialTheme.typography.titleMedium else MaterialTheme.typography.labelLarge)
    }
}

/** Jersey colours a player is given from their id, so each player keeps one look. */
private val JerseyColors = listOf(
    Color(0xFF2F7CF6), Color(0xFFE5484D), Color(0xFF2FBF71), Color(0xFFF5A524),
    Color(0xFF8E6CF0), Color(0xFF16B5C9), Color(0xFFEC5FA8),
)

fun jerseyColor(id: Long): Color = JerseyColors[(id.mod(JerseyColors.size.toLong())).toInt()]

/** Player avatar shaped like a hockey jersey, with initials across the chest. */
@Composable
fun JerseyAvatar(name: String, id: Long, size: Dp = 48.dp, modifier: Modifier = Modifier) {
    val color = jerseyColor(id)
    val initials = name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.take(2).joinToString("") { it.take(1).uppercase() }.ifEmpty { "?" }
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val w = this.size.width; val h = this.size.height
            val p = Path().apply {
                moveTo(w * 0.36f, h * 0.10f)
                quadraticTo(w * 0.5f, h * 0.20f, w * 0.64f, h * 0.10f)
                lineTo(w * 0.86f, h * 0.18f)
                lineTo(w * 0.99f, h * 0.44f)
                lineTo(w * 0.82f, h * 0.52f)
                lineTo(w * 0.78f, h * 0.44f)
                lineTo(w * 0.78f, h * 0.92f)
                lineTo(w * 0.22f, h * 0.92f)
                lineTo(w * 0.22f, h * 0.44f)
                lineTo(w * 0.18f, h * 0.52f)
                lineTo(w * 0.01f, h * 0.44f)
                lineTo(w * 0.14f, h * 0.18f)
                close()
            }
            drawPath(p, color)
            // Hem and sleeve stripes.
            drawLine(Color.White.copy(alpha = 0.85f), Offset(w * 0.22f, h * 0.80f), Offset(w * 0.78f, h * 0.80f), strokeWidth = h * 0.045f)
            drawLine(Color.White.copy(alpha = 0.85f), Offset(w * 0.06f, h * 0.36f), Offset(w * 0.20f, h * 0.43f), strokeWidth = h * 0.04f)
            drawLine(Color.White.copy(alpha = 0.85f), Offset(w * 0.94f, h * 0.36f), Offset(w * 0.80f, h * 0.43f), strokeWidth = h * 0.04f)
        }
        Text(
            initials, color = Color.White, fontFamily = Condensed, fontWeight = FontWeight.Bold,
            fontSize = (size.value * 0.30f).sp, modifier = Modifier.padding(top = size * 0.08f),
        )
    }
}

/** Colour for a 0-10 technique score. */
@Composable
fun scoreColor(score: Double) = when {
    score >= 7.5 -> GoalColor
    score >= 5.0 -> MaterialTheme.colorScheme.primary
    else -> IronColor
}

/** Circular gauge: a 0-1 [fraction] arc with [label] in the middle. */
@Composable
fun ScoreRing(
    fraction: Float,
    label: String,
    color: Color,
    modifier: Modifier = Modifier,
    size: Dp = 64.dp,
    stroke: Dp = 6.dp,
    caption: String? = null,
) {
    val track = MaterialTheme.colorScheme.surfaceVariant
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val s = stroke.toPx()
            val arc = Size(this.size.width - s, this.size.height - s)
            val tl = Offset(s / 2, s / 2)
            drawArc(track, 135f, 270f, false, tl, arc, style = Stroke(s, cap = StrokeCap.Round))
            drawArc(color, 135f, 270f * fraction.coerceIn(0f, 1f), false, tl, arc, style = Stroke(s, cap = StrokeCap.Round))
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                label, fontFamily = Condensed, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface,
                fontSize = (size.value * (if (label.length > 3) 0.24f else 0.30f)).sp,
            )
            if (caption != null) Text(caption, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = (size.value * 0.1f).coerceAtLeast(9f).sp)
        }
    }
}

/** Faint rink markings (centre red line, blue lines, faceoff circle) behind a hero area. */
fun Modifier.rinkMarkings(line: Color, red: Color = RedLine.copy(alpha = 0.22f), blue: Color = BlueLine.copy(alpha = 0.16f)): Modifier = drawBehind {
    val w = size.width; val h = size.height
    val s = 2.dp.toPx()
    drawLine(red, Offset(w * 0.5f, 0f), Offset(w * 0.5f, h), strokeWidth = s * 1.5f)
    drawLine(blue, Offset(w * 0.18f, 0f), Offset(w * 0.18f, h), strokeWidth = s * 2f)
    drawLine(blue, Offset(w * 0.82f, 0f), Offset(w * 0.82f, h), strokeWidth = s * 2f)
    drawCircle(line, radius = h * 0.34f, center = Offset(w * 0.5f, h * 0.5f), style = Stroke(s))
    drawCircle(line, radius = s * 2.5f, center = Offset(w * 0.5f, h * 0.5f))
}

/** Branded gradient panel with rink markings: home hero, onboarding. */
@Composable
fun HeroPanel(modifier: Modifier = Modifier, shapeRadius: Dp = 28.dp, content: @Composable BoxScope.() -> Unit) {
    val brand = LocalBrand.current
    Box(
        modifier
            .clip(RoundedCornerShape(shapeRadius))
            .background(Brush.linearGradient(listOf(brand.heroTop, brand.heroBottom)))
            .rinkMarkings(brand.rinkLine),
        content = content,
    )
}

/** The app mark (same art as the launcher icon) on its navy tile. */
@Composable
fun BrandMark(modifier: Modifier = Modifier, size: Dp = 72.dp) {
    Box(
        modifier.size(size).clip(RoundedCornerShape(size * 0.28f))
            .background(Brush.linearGradient(listOf(Color(0xFF12406B), Color(0xFF0A2240), Color(0xFF050C17)))),
        contentAlignment = Alignment.Center,
    ) {
        Image(painterResource(R.drawable.ic_launcher_foreground), "SlapShot", Modifier.fillMaxSize().padding(0.dp))
    }
}

/** "SLAPSHOT" wordmark with the second half in ice blue. */
@Composable
fun Wordmark(modifier: Modifier = Modifier, sizeSp: Int = 28, onDark: Boolean = true) {
    Row(modifier) {
        Text("SLAP", fontFamily = Condensed, fontWeight = FontWeight.Bold, fontSize = sizeSp.sp, color = if (onDark) Color.White else MaterialTheme.colorScheme.onSurface, letterSpacing = 1.sp)
        Text("SHOT", fontFamily = Condensed, fontWeight = FontWeight.Bold, fontSize = sizeSp.sp, color = IceBlue, letterSpacing = 1.sp)
    }
}

/** Centered message for an empty list, with an optional action. */
@Composable
fun EmptyState(@DrawableRes icon: Int, title: String, body: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    Column(
        modifier.fillMaxWidth().padding(vertical = 32.dp, horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.size(64.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
            AppIcon(icon, null, tint = MaterialTheme.colorScheme.primary, size = 30.dp)
        }
        Text(title, style = MaterialTheme.typography.titleLarge, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        action?.invoke()
    }
}
