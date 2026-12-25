package app.zhuiju.nativeapp.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zhuiju.nativeapp.domain.Airing
import app.zhuiju.nativeapp.domain.MediaItem
import app.zhuiju.nativeapp.domain.MediaKind
import coil.compose.AsyncImage
import coil.request.ImageRequest
import java.time.format.DateTimeFormatter
import java.util.Locale

// ---------------------------------------------------------------------------
// Palette · warm paper, ink, persimmon accent
// ---------------------------------------------------------------------------

internal val Paper = Color(0xFFF5F3EE)
internal val PaperDeep = Color(0xFFEAE6DD)
internal val CardWhite = Color(0xFFFFFFFF)
internal val Ink = Color(0xFF16171B)
internal val InkSoft = Color(0xFF3A3C44)
internal val Muted = Color(0xFF6E7179)
internal val Faint = Color(0xFFA3A6AE)
internal val Accent = Color(0xFFE4552D)
internal val AccentDeep = Color(0xFFB93A18)
internal val AccentSoft = Color(0xFFFBEAE3)
internal val Confirm = Color(0xFF177E6B)
internal val ConfirmSoft = Color(0xFFE2F1EC)
internal val Estimate = Color(0xFFA16207)
internal val Line = Color(0x0F181A1D)
internal val Hairline = Color(0x12181A1D)
internal val ShadowTint = Color(0x1A14161D)

// ---------------------------------------------------------------------------
// Line icons (24dp viewport, 1.9dp stroke, rounded caps)
// ---------------------------------------------------------------------------

internal val HomeIcon: ImageVector by lazy {
    ImageVector.Builder("Home", 24.dp, 24.dp, 24f, 24f).apply {
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.9f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(3.8f, 10.8f)
            lineTo(12f, 3.9f)
            lineTo(20.2f, 10.8f)
        }
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.9f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(6.2f, 9.6f)
            lineTo(6.2f, 19.4f)
            lineTo(17.8f, 19.4f)
            lineTo(17.8f, 9.6f)
        }
    }.build()
}

internal val SearchIcon: ImageVector by lazy {
    ImageVector.Builder("Search", 24.dp, 24.dp, 24f, 24f).apply {
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.9f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(17.6f, 11f)
            curveTo(17.6f, 14.645f, 14.645f, 17.6f, 11f, 17.6f)
            curveTo(7.355f, 17.6f, 4.4f, 14.645f, 4.4f, 11f)
            curveTo(4.4f, 7.355f, 7.355f, 4.4f, 11f, 4.4f)
            curveTo(14.645f, 4.4f, 17.6f, 7.355f, 17.6f, 11f)
            close()
            moveTo(16.4f, 16.4f)
            lineTo(20.6f, 20.6f)
        }
    }.build()
}

internal val CalendarIcon: ImageVector by lazy {
    ImageVector.Builder("Calendar", 24.dp, 24.dp, 24f, 24f).apply {
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.9f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(6.8f, 5.2f)
            lineTo(17.2f, 5.2f)
            curveTo(18.64f, 5.2f, 19.8f, 6.36f, 19.8f, 7.8f)
            lineTo(19.8f, 17.6f)
            curveTo(19.8f, 19.04f, 18.64f, 20.2f, 17.2f, 20.2f)
            lineTo(6.8f, 20.2f)
            curveTo(5.36f, 20.2f, 4.2f, 19.04f, 4.2f, 17.6f)
            lineTo(4.2f, 7.8f)
            curveTo(4.2f, 6.36f, 5.36f, 5.2f, 6.8f, 5.2f)
            close()
            moveTo(4.2f, 9.6f)
            lineTo(19.8f, 9.6f)
            moveTo(8.2f, 3.2f)
            lineTo(8.2f, 6.4f)
            moveTo(15.8f, 3.2f)
            lineTo(15.8f, 6.4f)
        }
    }.build()
}

internal val PersonIcon: ImageVector by lazy {
    ImageVector.Builder("Person", 24.dp, 24.dp, 24f, 24f).apply {
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.9f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(15.5f, 8.2f)
            curveTo(15.5f, 10.133f, 13.833f, 11.7f, 12f, 11.7f)
            curveTo(10.167f, 11.7f, 8.5f, 10.133f, 8.5f, 8.2f)
            curveTo(8.5f, 6.267f, 10.167f, 4.7f, 12f, 4.7f)
            curveTo(13.833f, 4.7f, 15.5f, 6.267f, 15.5f, 8.2f)
            close()
            moveTo(4.6f, 19.8f)
            curveTo(5.4f, 15.7f, 8.3f, 14f, 12f, 14f)
            curveTo(15.7f, 14f, 18.6f, 15.7f, 19.4f, 19.8f)
        }
    }.build()
}

internal val ChevronLeftIcon: ImageVector by lazy {
    ImageVector.Builder("ChevronLeft", 24.dp, 24.dp, 24f, 24f).apply {
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.9f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(14.8f, 6.2f)
            lineTo(9f, 12f)
            lineTo(14.8f, 17.8f)
        }
    }.build()
}

internal val ChevronRightIcon: ImageVector by lazy {
    ImageVector.Builder("ChevronRight", 24.dp, 24.dp, 24f, 24f).apply {
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.9f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(9.2f, 6.2f)
            lineTo(15f, 12f)
            lineTo(9.2f, 17.8f)
        }
    }.build()
}

internal val CloseIcon: ImageVector by lazy {
    ImageVector.Builder("Close", 24.dp, 24.dp, 24f, 24f).apply {
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.9f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(6.4f, 6.4f)
            lineTo(17.6f, 17.6f)
            moveTo(17.6f, 6.4f)
            lineTo(6.4f, 17.6f)
        }
    }.build()
}

internal enum class MainTab(val label: String, val icon: ImageVector) {
    HOME("主页", HomeIcon),
    DISCOVER("发现", SearchIcon),
    CALENDAR("日历", CalendarIcon),
    LIBRARY("我的", PersonIcon),
}

// ---------------------------------------------------------------------------
// Background · warm paper with three very soft radial tints
// ---------------------------------------------------------------------------

@Composable
internal fun AppBackground(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize().background(Paper)) {
        Box(
            Modifier.fillMaxSize().drawBehind {
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(Color(0xFFF3D3BC).copy(alpha = .32f), Color.Transparent),
                        center = Offset(size.width * .08f, -size.height * .04f),
                        radius = size.width * .78f,
                    ),
                    radius = size.width * .78f,
                    center = Offset(size.width * .08f, -size.height * .04f),
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(Color(0xFFC9E2D7).copy(alpha = .30f), Color.Transparent),
                        center = Offset(size.width * .98f, size.height * .58f),
                        radius = size.width * .68f,
                    ),
                    radius = size.width * .68f,
                    center = Offset(size.width * .98f, size.height * .58f),
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(Color(0xFFD9E1F4).copy(alpha = .22f), Color.Transparent),
                        center = Offset(size.width * .30f, size.height * 1.02f),
                        radius = size.width * .62f,
                    ),
                    radius = size.width * .62f,
                    center = Offset(size.width * .30f, size.height * 1.02f),
                )
            },
        )
    }
}

// ---------------------------------------------------------------------------
// Primitives
// ---------------------------------------------------------------------------

/**
 * Apple-style press feedback: the surface responds on pointer-down with a
 * critically damped scale, then settles back on release. No fixed-duration
 * overshoot on static targets.
 */
@Composable
internal fun Modifier.rememberPressScale(
    interactionSource: MutableInteractionSource,
    pressedScale: Float = 0.97f,
): Modifier {
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) pressedScale else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMedium),
        label = "press-scale",
    )
    return this.graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

@Composable
internal fun AppCard(
    modifier: Modifier = Modifier,
    corner: Dp = 24.dp,
    container: Color = CardWhite,
    borderColor: Color = Hairline,
    contentPadding: Dp = 16.dp,
    elevation: Dp = 10.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(corner)
    Column(
        modifier
            .shadow(
                elevation,
                shape,
                clip = false,
                ambientColor = ShadowTint,
                spotColor = Ink.copy(alpha = .10f),
            )
            .clip(shape)
            .background(container)
            .border(1.dp, borderColor, shape)
            .padding(contentPadding),
        content = content,
    )
}

@Composable
internal fun ScreenHeader(eyebrow: String, title: String, subtitle: String? = null) {
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(6.dp).clip(CircleShape).background(Accent))
            Spacer(Modifier.width(7.dp))
            Text(
                eyebrow,
                color = AccentDeep,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = .14.sp,
            )
        }
        Spacer(Modifier.height(10.dp))
        Text(
            title,
            color = Ink,
            fontSize = 34.sp,
            lineHeight = 37.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = (-1.0).sp,
        )
        if (subtitle != null) {
            Spacer(Modifier.height(8.dp))
            Text(subtitle, color = Muted, fontSize = 13.sp, lineHeight = 20.sp, letterSpacing = .01.sp)
        }
    }
}

@Composable
internal fun SectionHeader(title: String, meta: String? = null, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().padding(top = 4.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(4.dp).height(16.dp).clip(RoundedCornerShape(3.dp)).background(Accent))
        Spacer(Modifier.width(9.dp))
        Text(
            title,
            color = Ink,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.2).sp,
            modifier = Modifier.weight(1f),
        )
        meta?.let { Text(it, color = Muted, fontSize = 11.5.sp, letterSpacing = .01.sp) }
    }
}

@Composable
internal fun Poster(
    url: String?,
    title: String,
    modifier: Modifier = Modifier,
    corner: Dp = 12.dp,
) {
    val shape = RoundedCornerShape(corner)
    val context = LocalContext.current
    Box(
        modifier.clip(shape).background(PaperDeep),
        contentAlignment = Alignment.Center,
    ) {
        if (url != null) {
            AsyncImage(
                model = ImageRequest.Builder(context)
                    .data(url)
                    .crossfade(true)
                    .build(),
                contentDescription = title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize(),
            )
        } else {
            Box(Modifier.matchParentSize().border(1.dp, Line, shape))
            Text(title.firstOrNull()?.toString() ?: "影", color = Muted, fontSize = 20.sp, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
internal fun PosterCard(item: MediaItem, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    Column(
        Modifier
            .width(116.dp)
            .rememberPressScale(interaction, pressedScale = 0.96f)
            .clip(RoundedCornerShape(18.dp))
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
    ) {
        Poster(item.posterUrl, item.title, Modifier.fillMaxWidth().height(174.dp), corner = 14.dp)
        Spacer(Modifier.height(8.dp))
        Text(
            item.title,
            color = Ink,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = (-0.1).sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 2.dp),
        )
        Text(
            listOfNotNull(item.firstAirDate?.take(4), if (item.kind == MediaKind.MOVIE) "电影" else "剧集").joinToString(" · "),
            color = Muted,
            fontSize = 11.sp,
            modifier = Modifier.padding(horizontal = 2.dp),
        )
    }
}

@Composable
internal fun MediaRow(
    item: MediaItem,
    onClick: () -> Unit,
    progress: Float? = null,
    progressLabel: String? = null,
    subscribed: Boolean = false,
    rank: Int? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    AppCard(
        Modifier
            .fillMaxWidth()
            .rememberPressScale(interaction)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        contentPadding = 13.dp,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            rank?.let { value ->
                Column(
                    Modifier.width(22.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        value.toString().padStart(2, '0'),
                        color = if (value <= 3) Accent else Faint,
                        fontSize = if (value <= 3) 14.sp else 11.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.height(3.dp))
                    Box(
                        Modifier
                            .width(if (value <= 3) 14.dp else 8.dp)
                            .height(2.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(if (value <= 3) Accent else PaperDeep),
                    )
                }
                Spacer(Modifier.width(8.dp))
            }
            Poster(item.posterUrl, item.title, Modifier.width(58.dp).height(87.dp), corner = 11.dp)
            Column(Modifier.weight(1f).padding(start = 13.dp, end = 8.dp), verticalArrangement = Arrangement.Center) {
                Text(
                    item.title,
                    color = Ink,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = (-0.15).sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(5.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        listOfNotNull(
                            if (item.kind == MediaKind.MOVIE) "电影" else "剧集",
                            item.firstAirDate?.take(4),
                            statusLabel(item.status),
                        ).joinToString(" · "),
                        color = Muted,
                        fontSize = 11.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (subscribed) {
                        Spacer(Modifier.width(6.dp))
                        Text(
                            "已订阅",
                            color = Confirm,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(ConfirmSoft)
                                .padding(horizontal = 7.dp, vertical = 3.dp),
                        )
                    }
                }
                if (progress != null) {
                    Spacer(Modifier.height(9.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f).height(4.dp).clip(RoundedCornerShape(2.dp)).background(PaperDeep)) {
                            Box(
                                Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).height(4.dp)
                                    .clip(RoundedCornerShape(2.dp)).background(Accent),
                            )
                        }
                        progressLabel?.let {
                            Spacer(Modifier.width(8.dp))
                            Text(it, color = Muted, fontSize = 10.sp, maxLines = 1)
                        }
                    }
                }
                item.rating?.takeIf { it > 0 }?.let { rating ->
                    Spacer(Modifier.height(6.dp))
                    Text("★ ${"%.1f".format(Locale.ROOT, rating)}", color = Estimate, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
                }
            }
            trailing?.invoke()
        }
    }
}

@Composable
internal fun AiringCard(item: MediaItem, airing: Airing, onClick: () -> Unit) {
    val timeColor = when {
        airing.dateConflict -> Estimate
        airing.time == null -> Faint
        airing.estimated -> Estimate
        else -> Confirm
    }
    val timeLabel = when {
        airing.time == null -> "待定"
        airing.estimated -> "预计"
        airing.dateConflict -> "待核对"
        else -> "确认"
    }
    val interaction = remember { MutableInteractionSource() }
    AppCard(
        Modifier
            .fillMaxWidth()
            .rememberPressScale(interaction)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        contentPadding = 13.dp,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Poster(item.posterUrl, item.title, Modifier.width(46.dp).height(68.dp), corner = 11.dp)
            Column(Modifier.weight(1f).padding(start = 13.dp, end = 8.dp)) {
                Text(
                    item.title,
                    color = Ink,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = (-0.15).sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    if (item.kind == MediaKind.MOVIE) {
                        "电影 · 上映"
                    } else {
                        "${airing.episodeLabel}${airing.name.takeIf(String::isNotBlank)?.let { " · $it" }.orEmpty()}"
                    },
                    color = Muted,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    airing.date.format(DateTimeFormatter.ofPattern("M月d日 EEE", Locale.CHINA)),
                    color = Faint,
                    fontSize = 11.sp,
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    airing.time ?: "待定",
                    color = timeColor,
                    fontSize = if (airing.time == null) 13.sp else 18.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = (-0.3).sp,
                )
                Text(timeLabel, color = Faint, fontSize = 10.sp, modifier = Modifier.padding(top = 3.dp))
            }
        }
    }
}

@Composable
internal fun EmptyState(title: String, detail: String? = null) {
    AppCard(Modifier.fillMaxWidth(), contentPadding = 22.dp) {
        Text(title, color = Ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        if (!detail.isNullOrBlank()) {
            Spacer(Modifier.height(5.dp))
            Text(detail, color = Muted, fontSize = 12.sp, lineHeight = 18.sp)
        }
    }
}

@Composable
internal fun LoadingState(label: String = "正在同步…") {
    AppCard(Modifier.fillMaxWidth(), contentPadding = 16.dp) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = Accent)
            Spacer(Modifier.width(10.dp))
            Text(label, color = Muted, fontSize = 12.sp)
        }
    }
}

// ---------------------------------------------------------------------------
// Bottom dock · live liquid glass. Capture the app surface in one scoped layer,
// then render the dock outside that layer so the glass never samples itself.
// ---------------------------------------------------------------------------

@Composable
internal fun LiquidDock(
    selected: MainTab,
    onSelect: (MainTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(999.dp)
    val tabs = MainTab.entries
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val haptics = LocalHapticFeedback.current
    val selectTab by rememberUpdatedState(onSelect)
    var heldPosition by remember { mutableStateOf<Float?>(null) }
    val holding = heldPosition != null
    val pressProgress by animateFloatAsState(
        targetValue = if (holding) 1f else 0f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMedium),
        label = "dock-press",
    )
    val animatedPosition by animateFloatAsState(
        targetValue = heldPosition ?: selected.ordinal.toFloat(),
        animationSpec = if (holding) snap() else spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow,
        ),
        label = "dock-position",
    )

    BoxWithConstraints(
        modifier
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 10.dp)
            .widthIn(max = 440.dp)
            .fillMaxWidth()
            .height(56.dp)
            .shadow(8.dp, shape, clip = false, ambientColor = Ink.copy(alpha = .07f), spotColor = Ink.copy(alpha = .13f)),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .clip(shape)
                .liquidGlassSurface(shape, LiquidGlassProfiles.dock)
                .border(
                    .75.dp,
                    Brush.verticalGradient(listOf(Color.White.copy(alpha = .92f), Ink.copy(alpha = .12f))),
                    shape,
                ),
        )

        val highlighted = heldPosition?.let { LiquidDockMotion.settledIndex(it, tabs.size) } ?: selected.ordinal
        BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 4.dp)) {
            val tabWidth = maxWidth / tabs.size.toFloat()
            val glassProgress = pressProgress.coerceIn(0f, 1f)
            val dropletWidth = tabWidth * LiquidDockMotion.dropletWidthFraction()
            val dropletScale = LiquidDockMotion.dropletScale(glassProgress)

            Box(
                Modifier
                    .align(Alignment.CenterStart)
                    .offset {
                        val position = heldPosition ?: animatedPosition
                        val left = tabWidth * (position + .5f) - dropletWidth / 2f
                        IntOffset(left.roundToPx(), 0)
                    }
                    .width(dropletWidth)
                    .height(48.dp)
                    .graphicsLayer {
                        scaleX = dropletScale
                        scaleY = dropletScale
                    }
                    .clip(shape)
                    .then(
                        if (glassProgress > 0f) Modifier.liquidGlassSurface(shape, LiquidGlassProfiles.droplet, glassProgress)
                        else Modifier,
                    )
                    .background(Accent.copy(alpha = .09f - .04f * glassProgress), shape)
                    .border(.75.dp, Color.White.copy(alpha = .62f), shape),
            )

            Row(
                Modifier
                    .fillMaxSize()
                    .selectableGroup()
                    .pointerInput(tabs.size, isRtl, haptics) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val held = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
                            heldPosition = LiquidDockMotion.positionAt(held.position.x, size.width, tabs.size, isRtl)

                            try {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                while (true) {
                                    // An active hold owns release and drag before the child tab can handle them.
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    val change = event.changes.firstOrNull { it.id == held.id } ?: break
                                    if (change.isConsumed) break
                                    change.consume()
                                    val position = LiquidDockMotion.positionAt(change.position.x, size.width, tabs.size, isRtl)
                                    heldPosition = position
                                    if (!change.pressed) {
                                        selectTab(tabs[LiquidDockMotion.settledIndex(position, tabs.size)])
                                        break
                                    }
                                }
                            } finally {
                                heldPosition = null
                            }
                        }
                    },
            ) {
                tabs.forEachIndexed { index, tab ->
                    val color by animateColorAsState(
                        targetValue = if (index == highlighted) AccentDeep else InkSoft,
                        animationSpec = tween(durationMillis = 160),
                        label = "dock-tab-color-$index",
                    )
                    Column(
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .selectable(
                                selected = tab == selected,
                                interactionSource = null,
                                indication = null,
                                role = Role.Tab,
                                onClick = { onSelect(tab) },
                            ),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Icon(tab.icon, contentDescription = null, tint = color, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.height(3.dp))
                        Text(
                            tab.label,
                            color = color,
                            fontSize = 11.sp,
                            lineHeight = 13.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Draw this inside the captured layer. The dock then samples the same fading
 * content, instead of placing an opaque scrim above the glass.
 */
@Composable
internal fun DockScrim(detailVisible: Boolean, modifier: Modifier = Modifier) {
    Box(
        modifier
            .fillMaxWidth()
            .height(if (detailVisible) 190.dp else 132.dp)
            .background(
                Brush.verticalGradient(
                    0f to Color.Transparent,
                    .45f to Paper.copy(alpha = if (detailVisible) .38f else .22f),
                    .72f to Paper.copy(alpha = if (detailVisible) .84f else .56f),
                    1f to Paper,
                ),
            ),
    )
}

@Composable
internal fun ToastMessage(text: String) {
    Text(
        text,
        color = Color.White,
        fontSize = 13.sp,
        modifier = Modifier
            .shadow(10.dp, RoundedCornerShape(999.dp))
            .clip(RoundedCornerShape(999.dp))
            .background(Ink.copy(alpha = .94f))
            .padding(horizontal = 18.dp, vertical = 11.dp),
    )
}

internal fun statusLabel(status: String?): String? {
    val raw = status?.trim().orEmpty()
    if (raw.isEmpty()) return null
    return when (raw.lowercase(Locale.ROOT)) {
        "returning series" -> "连载中"
        "ended", "canceled", "cancelled" -> "已完结"
        "in production" -> "制作中"
        "post production" -> "后期制作"
        "planned" -> "筹划中"
        "pilot" -> "试播中"
        "released" -> "已上映"
        else -> raw
    }
}
