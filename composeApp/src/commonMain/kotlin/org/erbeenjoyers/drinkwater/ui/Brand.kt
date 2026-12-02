package org.erbeenjoyers.drinkwater.ui

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Button
import androidx.compose.material.ButtonColors
import androidx.compose.material.ButtonDefaults
import androidx.compose.material.ButtonElevation
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.Icon
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Surface
import androidx.compose.material.Text
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import drinkwater.composeapp.generated.resources.Res
import drinkwater.composeapp.generated.resources.try_again
import org.erbeenjoyers.drinkwater.muted
import org.erbeenjoyers.drinkwater.shallow
import org.erbeenjoyers.drinkwater.sun
import org.jetbrains.compose.resources.stringResource
import kotlin.math.PI
import kotlin.math.sin

/** The drop from the app icon (res/drawable/ic_launcher_foreground.xml), moved to the origin. */
val DropIcon: ImageVector by lazy {
    ImageVector.Builder("Drop", defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 50f, viewportHeight = 50f)
        .path(fill = SolidColor(Color.Black)) {
            moveTo(25f, 0.67f)
            lineTo(10.61f, 22.83f)
            arcTo(17.15f, 17.15f, 0f, isMoreThanHalf = true, isPositiveArc = false, 39.39f, 22.83f)
            close()
        }
        .build()
}

/** Three bars, for the Stats tab; Material's core icons have no chart. */
val BarsIcon: ImageVector by lazy {
    ImageVector.Builder("Bars", defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
        .path(fill = SolidColor(Color.Black)) {
            fun bar(left: Float, top: Float) {
                val right = left + 4f
                moveTo(left + 2f, top)
                arcTo(2f, 2f, 0f, isMoreThanHalf = false, isPositiveArc = true, right, top + 2f)
                lineTo(right, 20f)
                lineTo(left, 20f)
                lineTo(left, top + 2f)
                arcTo(2f, 2f, 0f, isMoreThanHalf = false, isPositiveArc = true, left + 2f, top)
                close()
            }
            bar(3f, 11f)
            bar(10f, 4f)
            bar(17f, 8f)
        }
        .build()
}

/** Buttons lie flat on the page; depth is kept for things that float, like dialogs and menus. */
@Composable
fun flat(): ButtonElevation = ButtonDefaults.elevation(0.dp, 0.dp, 0.dp, 0.dp, 0.dp)

/** A filled button's colours: water, and shallow water while it can't be pressed yet instead of Material's grey. */
@Composable
fun waterButton(): ButtonColors = ButtonDefaults.buttonColors(
    disabledBackgroundColor = MaterialTheme.colors.shallow,
    disabledContentColor = MaterialTheme.colors.primary.copy(alpha = 0.55f),
)

/**
 * A container of water filled to [level] (0 to 1), the drink screen's centrepiece. [content] is drawn twice, with
 * `onWater` false and true, and the second copy only below the water's surface, so that text the water reaches
 * turns light instead of disappearing into it. The level rises with a spring when it changes, which is the
 * confirmation that a drink was logged; it doesn't move otherwise.
 */
@Composable
fun WaterTank(level: Float, modifier: Modifier = Modifier, content: @Composable BoxScope.(onWater: Boolean) -> Unit) {
    val animated by animateFloatAsState(
        targetValue = level.coerceIn(0f, 1f),
        animationSpec = spring(dampingRatio = 0.75f, stiffness = Spring.StiffnessVeryLow),
    )
    val colors = MaterialTheme.colors
    // Deep enough at the top for white text to stay readable (4.5:1) where the water reaches it.
    val surfaceTop = if (colors.isLight) Color(0xFF2479C8) else Color(0xFF2A73B8)
    val deep = if (colors.isLight) Color(0xFF135FAE) else Color(0xFF175A99)
    val shape = MaterialTheme.shapes.large

    Box(
        modifier
            .clip(shape)
            .background(colors.surface)
            .border(1.dp, colors.shallow, shape)
            .drawBehind {
                val path = waterPath(size, animated, waveHeight = 7.dp.toPx())
                drawPath(path, Brush.verticalGradient(listOf(surfaceTop, deep), startY = size.height * (1 - animated), endY = size.height))
            },
    ) {
        Box(Modifier.fillMaxSize()) { content(false) }
        Box(
            Modifier
                .fillMaxSize()
                .clearAndSetSemantics {}
                .drawWithContent {
                    clipPath(waterPath(size, animated, waveHeight = 7.dp.toPx())) { this@drawWithContent.drawContent() }
                },
        ) { content(true) }
    }
}

/**
 * The water in a box of [size] filled to [level], with a wave on top. The wave moves sideways as the level changes,
 * so that rising water looks like water. At 0 nothing shows and at 1 it fills the box, troughs included.
 */
private fun waterPath(size: Size, level: Float, waveHeight: Float): Path {
    val amplitude = waveHeight / 2
    val top = -amplitude + (size.height + 2 * amplitude) * (1 - level)
    val wavelength = size.width / 1.5f
    val phase = level * 2 * PI.toFloat() * 3
    return Path().apply {
        moveTo(0f, size.height)
        var x = 0f
        while (x <= size.width) {
            lineTo(x, top + amplitude * sin(2 * PI.toFloat() * x / wavelength + phase))
            x += 4f
        }
        lineTo(size.width, top + amplitude * sin(2 * PI.toFloat() * size.width / wavelength + phase))
        lineTo(size.width, size.height)
        close()
    }
}

/** How far towards a goal, as water in a rounded track. */
@Composable
fun WaterBar(progress: Float, modifier: Modifier = Modifier, height: Dp = 10.dp) {
    Box(modifier.fillMaxWidth().height(height).clip(CircleShape).background(MaterialTheme.colors.shallow)) {
        Box(
            Modifier
                .fillMaxHeight()
                .fillMaxWidth(progress.coerceIn(0f, 1f))
                .clip(CircleShape)
                .background(MaterialTheme.colors.primary),
        )
    }
}

/** A choice of a few short options, like the amount to log; the chosen one is lifted out of the shallow water. */
@Composable
fun <T> Segmented(
    options: List<T>,
    selected: T,
    label: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colors
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(colors.shallow)
            .padding(4.dp)
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        options.forEach { option ->
            val isSelected = option == selected
            Box(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (isSelected) colors.surface else Color.Transparent)
                    .selectable(selected = isSelected, role = Role.RadioButton, onClick = { onSelect(option) })
                    .padding(vertical = 11.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label(option),
                    style = MaterialTheme.typography.subtitle2,
                    color = if (isSelected) colors.primary else colors.onSurface.copy(alpha = 0.75f),
                    maxLines = 1,
                )
            }
        }
    }
}

/** A person's first letter in a circle. Everyone is water-coloured; [isYou] is the deep water. */
@Composable
fun Avatar(name: String, isYou: Boolean = false, size: Dp = 40.dp) {
    val colors = MaterialTheme.colors
    Box(
        Modifier.size(size).clip(CircleShape).background(if (isYou) colors.primary else colors.shallow),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            name.take(1).uppercase(),
            style = MaterialTheme.typography.h5,
            color = if (isYou) colors.onPrimary else colors.primary,
            textAlign = TextAlign.Center,
        )
    }
}

/** A streak of [days], in the one warm colour. Nothing for no streak. */
@Composable
fun StreakMark(days: Int, modifier: Modifier = Modifier, text: String = "$days") {
    if (days <= 0) return
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Filled.Star, contentDescription = null, tint = MaterialTheme.colors.sun, modifier = Modifier.size(16.dp))
        Text(
            text,
            style = MaterialTheme.typography.caption,
            color = MaterialTheme.colors.muted,
            modifier = Modifier.padding(start = 3.dp),
        )
    }
}

/** A screen whose content hasn't loaded yet: a spinner, or [error] with a way to try again. */
@Composable
fun LoadingScreen(error: String?, onRetry: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (error == null) {
            CircularProgressIndicator()
        } else {
            Text(error, color = MaterialTheme.colors.error)
            Spacer(Modifier.height(12.dp))
            Button(onClick = onRetry, elevation = flat(), colors = waterButton()) { Text(stringResource(Res.string.try_again)) }
        }
    }
}

/** A heading that starts a part of a screen. */
@Composable
fun SectionTitle(title: String, modifier: Modifier = Modifier, trailing: @Composable () -> Unit = {}) {
    Row(modifier.fillMaxWidth().padding(top = 28.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.h5, color = MaterialTheme.colors.onBackground, modifier = Modifier.weight(1f))
        trailing()
    }
}

/** Rows that belong together, on one white (or night-blue) sheet. */
@Composable
fun RowGroup(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Surface(modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = MaterialTheme.colors.surface, elevation = 0.dp) {
        Column(Modifier.padding(vertical = 4.dp), content = content)
    }
}

/** The line between rows of a [RowGroup], indented past their leading circle. */
@Composable
fun RowDivider(start: Dp = 68.dp) {
    Box(Modifier.fillMaxWidth().padding(start = start).height(1.dp).background(MaterialTheme.colors.shallow))
}
