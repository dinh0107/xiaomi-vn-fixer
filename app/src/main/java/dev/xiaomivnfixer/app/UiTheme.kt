package dev.xiaomivnfixer.app

import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object HyperColors {
    // Authentic Xiaomi HyperOS Settings & Security icon palette
    val Blue = Color(0xFF0D84FF)
    val BlueDark = Color(0xFF3A9BFF)
    val Indigo = Color(0xFF5B6CF9)
    val Teal = Color(0xFF0EA5A4)
    val Green = Color(0xFF1DB954)
    val GreenDark = Color(0xFF30D158)
    val Orange = Color(0xFFFF7A00)
    val Amber = Color(0xFFF59E0B)
    val AmberDark = Color(0xFFFFB340)
    val Red = Color(0xFFEF4444)
    val RedDark = Color(0xFFFF5A5F)

    val LightBg = Color(0xFFF5F6F8)
    val LightSurface = Color(0xFFFFFFFF)
    val LightSubtle = Color(0xFFEFF1F5)
    val LightDivider = Color(0xFFEEEEEE)
    val LightText = Color(0xFF18181B)
    val LightSecondary = Color(0xFF71717A)

    val DarkBg = Color(0xFF000000)
    val DarkSurface = Color(0xFF1C1C1E)
    val DarkSubtle = Color(0xFF2A2A2E)
    val DarkDivider = Color(0xFF2C2C2E)
    val DarkText = Color(0xFFF4F4F5)
    val DarkSecondary = Color(0xFF9CA3AF)
}

private val HyperLightScheme = lightColorScheme(
    primary = HyperColors.Blue,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE9F3FF),
    onPrimaryContainer = HyperColors.Blue,
    secondary = HyperColors.Indigo,
    onSecondary = Color.White,
    background = HyperColors.LightBg,
    onBackground = HyperColors.LightText,
    surface = HyperColors.LightSurface,
    onSurface = HyperColors.LightText,
    surfaceVariant = HyperColors.LightSubtle,
    onSurfaceVariant = HyperColors.LightSecondary,
    outline = HyperColors.LightDivider,
    outlineVariant = HyperColors.LightDivider,
    error = HyperColors.Red,
    errorContainer = Color(0xFFFFF1F2),
    onErrorContainer = Color(0xFFB91C1C)
)

private val HyperDarkScheme = darkColorScheme(
    primary = HyperColors.BlueDark,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF132944),
    onPrimaryContainer = HyperColors.BlueDark,
    secondary = HyperColors.Indigo,
    onSecondary = Color.White,
    background = HyperColors.DarkBg,
    onBackground = HyperColors.DarkText,
    surface = HyperColors.DarkSurface,
    onSurface = HyperColors.DarkText,
    surfaceVariant = HyperColors.DarkSubtle,
    onSurfaceVariant = HyperColors.DarkSecondary,
    outline = HyperColors.DarkDivider,
    outlineVariant = HyperColors.DarkDivider,
    error = HyperColors.RedDark,
    errorContainer = Color(0xFF2E1418),
    onErrorContainer = Color(0xFFFCA5A5)
)

@Composable
fun XiaomiFixerTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) HyperDarkScheme else HyperLightScheme,
        content = content
    )
}

/** Xiaomi HyperOS colored squircle icon badge (vector icon inside solid rounded square). */
@Composable
fun HyperSquircleIcon(
    icon: ImageVector,
    color: Color,
    size: Dp = 36.dp,
    iconSize: Dp = 19.dp
) {
    val corner = (size.value * 0.28f).dp
    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(corner))
            .background(
                Brush.linearGradient(
                    colors = listOf(color.copy(alpha = 0.92f), color)
                )
            ),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(iconSize)
        )
    }
}

/** Xiaomi HyperOS colored squircle badge with short crisp monogram (e.g. "OS3", "VN"). */
@Composable
fun HyperSquircleText(
    label: String,
    color: Color,
    size: Dp = 38.dp
) {
    val corner = (size.value * 0.28f).dp
    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(corner))
            .background(
                Brush.linearGradient(
                    colors = listOf(color.copy(alpha = 0.92f), color)
                )
            ),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = Color.White,
            fontSize = if (label.length >= 3) 11.5.sp else 13.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1
        )
    }
}

/** Borderless Xiaomi HyperOS grouped container. */
@Composable
fun HyperGroup(
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.surface,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = containerColor,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp
    ) {
        Column(content = content)
    }
}

@Composable
fun HyperDivider(startIndent: Dp = 64.dp) {
    HorizontalDivider(
        modifier = Modifier.padding(start = startIndent, end = 16.dp),
        thickness = 0.5.dp,
        color = MaterialTheme.colorScheme.outline
    )
}

@Composable
fun GroupTitle(text: String, trailing: String? = null) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = text,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (trailing != null) {
            Text(
                text = trailing,
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/** Authentic Xiaomi HyperOS Settings row with left colored squircle icon + right chevron. */
@Composable
fun HyperIconRow(
    icon: ImageVector,
    iconColor: Color,
    title: String,
    subtitle: String? = null,
    valueText: String? = null,
    valueColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    titleColor: Color = MaterialTheme.colorScheme.onSurface,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(13.dp)
    ) {
        HyperSquircleIcon(icon = icon, color = if (enabled) iconColor else iconColor.copy(alpha = 0.4f))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                color = if (enabled) titleColor else titleColor.copy(alpha = 0.45f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!subtitle.isNullOrEmpty()) {
                Text(
                    text = subtitle,
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    lineHeight = 16.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 1.dp)
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (!valueText.isNullOrEmpty()) {
                Text(
                    text = valueText,
                    fontSize = 13.sp,
                    color = valueColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

/** Authentic HyperOS Security 2-column feature tile with colored squircle icon, title & status/subtitle. */
@Composable
fun HyperGridTile(
    icon: ImageVector,
    iconColor: Color,
    title: String,
    subtitle: String,
    subtitleColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    enabled: Boolean = true,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            HyperSquircleIcon(
                icon = icon,
                color = if (enabled) iconColor else iconColor.copy(alpha = 0.45f),
                size = 40.dp,
                iconSize = 21.dp
            )
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    fontSize = 12.sp,
                    color = subtitleColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
fun HyperPrimaryButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    containerColor: Color = MaterialTheme.colorScheme.primary,
    content: @Composable () -> Unit
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.height(46.dp),
        shape = RoundedCornerShape(23.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = containerColor,
            contentColor = Color.White
        ),
        elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp, 0.dp),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 0.dp)
    ) { content() }
}

@Composable
fun HyperSecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.height(46.dp),
        shape = RoundedCornerShape(23.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
            contentColor = MaterialTheme.colorScheme.onSurface
        ),
        elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp, 0.dp),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp)
    ) {
        Text(text = text, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

@Composable
fun InlinePillButton(
    text: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    emphasized: Boolean = false
) {
    val bg = if (emphasized) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.primaryContainer
    val fg = if (emphasized) Color.White else MaterialTheme.colorScheme.primary
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(999.dp),
        color = if (enabled) bg else MaterialTheme.colorScheme.surfaceVariant
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (enabled) fg else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
            maxLines = 1
        )
    }
}

private object AppIconCache {
    val cache = LruCache<String, ImageBitmap>(120)
}

@Composable
fun AppIconBadge(packageName: String, label: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var bitmap by remember(packageName) { mutableStateOf(AppIconCache.cache.get(packageName)) }

    LaunchedEffect(packageName) {
        if (bitmap == null) {
            val loaded = withContext(Dispatchers.IO) {
                runCatching {
                    context.packageManager.getApplicationIcon(packageName).toBitmap(96, 96).asImageBitmap()
                }.getOrNull()
            }
            if (loaded != null) {
                AppIconCache.cache.put(packageName, loaded)
                bitmap = loaded
            }
        }
    }

    val bmp = bitmap
    if (bmp != null) {
        Image(
            bitmap = bmp,
            contentDescription = null,
            modifier = modifier
                .size(38.dp)
                .clip(RoundedCornerShape(10.dp))
        )
    } else {
        val letter = label.firstOrNull()?.uppercaseChar()?.toString() ?: "?"
        Box(
            modifier = modifier
                .size(38.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = letter,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
