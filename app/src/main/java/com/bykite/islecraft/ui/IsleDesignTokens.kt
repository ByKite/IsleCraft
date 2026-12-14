package com.bykite.islecraft.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bykite.islecraft.islecore.CellType
import com.pico.spatial.ui.design.Text

/**
 * Original Oriental ink-celadon & warm lantern design system for IsleCraft.
 */
internal object GardenPalette {
    val panelBg = Color(0xE8101A1F)      // Translucent Jiangnan pine-ink glass
    val cardBg = Color(0xE618262D)       // Translucent elevated slate-jade card
    val wellBg = Color(0xD90E161A)       // Deep inset blueprint well
    val borderSubtle = Color(0xFF2B414B) // Soft celadon hairline
    val borderGlow = Color(0xFF56D4BE)   // Jade focus border

    val inkPrimary = Color(0xFFF5F1E8)   // Warm Xuan paper ivory
    val inkSoft = Color(0xFFB7CBCB)      // Misty willow grey-green
    val inkMuted = Color(0xFF7D979C)     // Subdued ink caption

    val jade = Color(0xFF52D1B8)         // Jiangnan jade highlight
    val jadeDeep = Color(0xFF1B4D46)     // Active jade pill fill
    val amber = Color(0xFFFFC060)        // Warm lantern gold
    val amberDeep = Color(0xFF4F3716)    // Active amber pill fill
    val vermilion = Color(0xFFE95C46)    // Traditional seal stamp red
    val vermilionDeep = Color(0xFF4F211B)

    // Blueprint cell colors
    val cellEmpty = Color(0xFF152228)
    val cellStone = Color(0xFF7D8C96)
    val cellWater = Color(0xFF289694)
    val cellHouse = Color(0xFFEBE4D6)
    val cellPavilion = Color(0xFFD98B38)
    val cellTree = Color(0xFF479960)
}

val PanelShape = RoundedCornerShape(22.dp)
val CardShape = RoundedCornerShape(14.dp)
val PillShape = RoundedCornerShape(10.dp)
val CellShape = RoundedCornerShape(7.dp)

fun cellFillColor(type: CellType): Color = when (type) {
    CellType.EMPTY -> GardenPalette.cellEmpty
    CellType.STONE -> GardenPalette.cellStone
    CellType.WATER -> GardenPalette.cellWater
    CellType.HOUSE -> GardenPalette.cellHouse
    CellType.PAVILION -> GardenPalette.cellPavilion
    CellType.TREE -> GardenPalette.cellTree
}

fun cellTextColor(type: CellType): Color = when (type) {
    CellType.HOUSE -> Color(0xFF1F2A33)
    CellType.EMPTY -> GardenPalette.inkMuted
    else -> Color(0xFFFDFBF7)
}

@Composable
fun GardenText(
    text: String,
    color: Color = GardenPalette.inkPrimary,
    size: TextUnit = 15.sp,
    bold: Boolean = false,
    maxLines: Int = 1,
    modifier: Modifier = Modifier,
) {
    Text(
        text = text,
        color = color,
        fontSize = size,
        fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier,
    )
}

@Composable
fun GardenChip(
    label: String,
    active: Boolean = false,
    accent: Color = GardenPalette.jade,
    accentFill: Color = GardenPalette.jadeDeep,
    enabled: Boolean = true,
    compact: Boolean = false,
    onClick: () -> Unit,
) {
    val bg = when {
        !enabled -> Color(0xFF131D22)
        active -> accentFill
        else -> GardenPalette.cardBg
    }
    val stroke = when {
        !enabled -> Color(0xFF1F2E34)
        active -> accent
        else -> GardenPalette.borderSubtle
    }
    val fg = when {
        !enabled -> Color(0xFF6E858C)
        active -> GardenPalette.inkPrimary
        else -> GardenPalette.inkSoft
    }
    Box(
        modifier = Modifier
            .heightIn(min = if (compact) 36.dp else 44.dp)
            .clip(PillShape)
            .background(bg)
            .border(1.dp, stroke, PillShape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = if (compact) 10.dp else 13.dp, vertical = if (compact) 6.dp else 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        GardenText(label, color = fg, size = if (compact) 13.sp else 14.sp, bold = active)
    }
}

@Composable
fun GardenSectionTitle(
    title: String,
    badge: String? = null,
    badgeColor: Color = GardenPalette.jade,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GardenText(title, color = GardenPalette.inkPrimary, size = 16.sp, bold = true)
        if (badge != null) {
            Box(
                modifier = Modifier
                    .clip(PillShape)
                    .background(GardenPalette.wellBg)
                    .border(1.dp, GardenPalette.borderSubtle, PillShape)
                    .padding(horizontal = 9.dp, vertical = 3.dp),
            ) {
                GardenText(badge, color = badgeColor, size = 12.sp, bold = true)
            }
        }
    }
}
