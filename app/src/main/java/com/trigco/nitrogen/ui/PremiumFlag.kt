package com.trigco.nitrogen.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Premium vector flags (v0.8.50): Compose Canvas, squircle crop,
 * subtle ring + shadow, consistent size. No emoji, no PNG, no
 * blank fallback — all 103 default-server countries render real
 * flag colours/design simplified (stripes, disc, cross).
 */
private data class FlagSpec(val kind: String, val colors: List<String>)

private val FLAG_SPECS: Map<String, FlagSpec> = mapOf(
        "Albania" to FlagSpec("D", listOf("#E41E20","#000000")),
        "Algeria" to FlagSpec("V", listOf("#006233","#FFFFFF")),
        "Andorra" to FlagSpec("V", listOf("#0018A8","#FEDF00","#D50032")),
        "Argentina" to FlagSpec("H", listOf("#74ACDF","#FFFFFF","#74ACDF")),
        "Armenia" to FlagSpec("H", listOf("#D90012","#0033A0","#F2A800")),
        "Australia" to FlagSpec("D", listOf("#00247D","#FFFFFF")),
        "Austria" to FlagSpec("H", listOf("#ED2939","#FFFFFF","#ED2939")),
        "Azerbaijan" to FlagSpec("H", listOf("#00B5E2","#EF3340","#509E2F")),
        "Bahamas" to FlagSpec("H", listOf("#00A9CE","#FFC72C","#00A9CE")),
        "Bangladesh" to FlagSpec("D", listOf("#006A4E","#F42A41")),
        "Belgium" to FlagSpec("V", listOf("#000000","#FDDA24","#EF3340")),
        "Belize" to FlagSpec("H", listOf("#003F87","#FFFFFF","#003F87")),
        "Bhutan" to FlagSpec("D", listOf("#FF671F","#FFD520")),
        "Bolivia" to FlagSpec("H", listOf("#D52B1E","#F9E300","#007934")),
        "Bosnia and Herzegovina" to FlagSpec("D", listOf("#002395","#FECB00")),
        "Brazil" to FlagSpec("D", listOf("#009739","#FEDD00")),
        "Brunei" to FlagSpec("H", listOf("#F7E017","#FFFFFF","#000000")),
        "Bulgaria" to FlagSpec("H", listOf("#FFFFFF","#00966E","#D62612")),
        "Cambodia" to FlagSpec("H", listOf("#032EA1","#E00025","#032EA1")),
        "Canada" to FlagSpec("V", listOf("#FF0000","#FFFFFF","#FF0000")),
        "Chile" to FlagSpec("H", listOf("#FFFFFF","#D52B1E")),
        "China" to FlagSpec("D", listOf("#DE2910","#FFDE00")),
        "Colombia" to FlagSpec("H", listOf("#FCD116","#FCD116","#003893","#CE1126")),
        "Costa Rica" to FlagSpec("H", listOf("#002B7F","#FFFFFF","#CE1126","#FFFFFF","#002B7F")),
        "Croatia" to FlagSpec("H", listOf("#FF0000","#FFFFFF","#171796")),
        "Cyprus" to FlagSpec("D", listOf("#FFFFFF","#D57800")),
        "Czech Republic" to FlagSpec("H", listOf("#FFFFFF","#D7141A")),
        "Denmark" to FlagSpec("X", listOf("#C8102E","#FFFFFF")),
        "Ecuador" to FlagSpec("H", listOf("#FFDD00","#FFDD00","#034EA2","#ED1C24")),
        "Egypt" to FlagSpec("H", listOf("#CE1126","#FFFFFF","#000000")),
        "Estonia" to FlagSpec("H", listOf("#0072CE","#000000","#FFFFFF")),
        "Finland" to FlagSpec("X", listOf("#FFFFFF","#002F6C")),
        "France" to FlagSpec("V", listOf("#0055A4","#FFFFFF","#EF4135")),
        "Georgia" to FlagSpec("X", listOf("#FFFFFF","#FF0000")),
        "Germany" to FlagSpec("H", listOf("#000000","#DD0000","#FFCC00")),
        "Ghana" to FlagSpec("H", listOf("#CE1126","#FCD116","#006B3F")),
        "Greece" to FlagSpec("H", listOf("#0D5EAF","#FFFFFF","#0D5EAF","#FFFFFF","#0D5EAF")),
        "Greenland" to FlagSpec("H", listOf("#FFFFFF","#D00C33")),
        "Guatemala" to FlagSpec("V", listOf("#4997D0","#FFFFFF","#4997D0")),
        "Hong Kong" to FlagSpec("D", listOf("#DE2910","#FFFFFF")),
        "Hungary" to FlagSpec("H", listOf("#CE2939","#FFFFFF","#477050")),
        "Iceland" to FlagSpec("X", listOf("#02529C","#FFFFFF")),
        "India" to FlagSpec("H", listOf("#FF9932","#FFFFFF","#138808")),
        "Indonesia" to FlagSpec("H", listOf("#E70011","#FFFFFF")),
        "Ireland" to FlagSpec("V", listOf("#169B62","#FFFFFF","#FF883E")),
        "Isle of Man" to FlagSpec("D", listOf("#CF142B","#FFFFFF")),
        "Israel" to FlagSpec("H", listOf("#FFFFFF","#0038B8","#FFFFFF")),
        "Italy" to FlagSpec("V", listOf("#009246","#FFFFFF","#CE2B37")),
        "Japan" to FlagSpec("D", listOf("#FFFFFF","#BC002D")),
        "Kazakhstan" to FlagSpec("D", listOf("#00AFCA","#FEC50C")),
        "Laos" to FlagSpec("H", listOf("#CE1126","#002868","#CE1126")),
        "Latvia" to FlagSpec("H", listOf("#9D2235","#FFFFFF","#9D2235")),
        "Liechtenstein" to FlagSpec("H", listOf("#002B7F","#CE1126")),
        "Lithuania" to FlagSpec("H", listOf("#FDB913","#006A44","#C1272D")),
        "Luxembourg" to FlagSpec("H", listOf("#EF3340","#FFFFFF","#00A2E1")),
        "Macau" to FlagSpec("D", listOf("#067662","#FFFFFF")),
        "Malaysia" to FlagSpec("H", listOf("#CC0001","#FFFFFF","#CC0001","#FFFFFF","#010066")),
        "Malta" to FlagSpec("V", listOf("#FFFFFF","#CF142B")),
        "Mexico" to FlagSpec("V", listOf("#006847","#FFFFFF","#CE1126")),
        "Moldova" to FlagSpec("V", listOf("#003DA5","#FFD100","#C8102E")),
        "Monaco" to FlagSpec("H", listOf("#CE1126","#FFFFFF")),
        "Mongolia" to FlagSpec("V", listOf("#C4272F","#0066B3","#C4272F")),
        "Montenegro" to FlagSpec("D", listOf("#C40308","#D3AE3B")),
        "Morocco" to FlagSpec("D", listOf("#C1272D","#006233")),
        "Myanmar" to FlagSpec("H", listOf("#FECB00","#34B233","#EA2839")),
        "Nepal" to FlagSpec("D", listOf("#DC143C","#003893")),
        "Netherlands" to FlagSpec("H", listOf("#AE1C28","#FFFFFF","#21468B")),
        "New Zealand" to FlagSpec("D", listOf("#00247D","#CC142B")),
        "Nigeria" to FlagSpec("V", listOf("#008751","#FFFFFF","#008751")),
        "North Macedonia" to FlagSpec("D", listOf("#D20000","#FFE600")),
        "Norway" to FlagSpec("X", listOf("#BA0C2F","#FFFFFF")),
        "Pakistan" to FlagSpec("V", listOf("#FFFFFF","#01411C","#01411C")),
        "Panama" to FlagSpec("H", listOf("#FFFFFF","#D21034")),
        "Paraguay" to FlagSpec("H", listOf("#D52B1E","#FFFFFF","#0038A8")),
        "Peru" to FlagSpec("V", listOf("#D91023","#FFFFFF","#D91023")),
        "Philippines" to FlagSpec("H", listOf("#0038A8","#CE1126")),
        "Poland" to FlagSpec("H", listOf("#FFFFFF","#DC143C")),
        "Portugal" to FlagSpec("V", listOf("#046A38","#DA291C","#DA291C")),
        "Puerto Rico" to FlagSpec("H", listOf("#ED0000","#FFFFFF","#ED0000","#FFFFFF","#ED0000")),
        "Qatar" to FlagSpec("V", listOf("#FFFFFF","#8A1538","#8A1538")),
        "Romania" to FlagSpec("V", listOf("#002B7F","#FCD116","#CE1126")),
        "Saudi Arabia" to FlagSpec("D", listOf("#165D31","#FFFFFF")),
        "Serbia" to FlagSpec("H", listOf("#C6363C","#0C4076","#FFFFFF")),
        "Singapore" to FlagSpec("H", listOf("#EF3340","#FFFFFF")),
        "Slovakia" to FlagSpec("H", listOf("#FFFFFF","#0B4EA2","#EE1C25")),
        "Slovenia" to FlagSpec("H", listOf("#FFFFFF","#005DA4","#ED1C24")),
        "South Africa" to FlagSpec("H", listOf("#E03C31","#FFFFFF","#001489")),
        "South Korea" to FlagSpec("D", listOf("#FFFFFF","#CD2E3A")),
        "Spain" to FlagSpec("H", listOf("#AA151B","#F1BF00","#F1BF00","#AA151B")),
        "Sri Lanka" to FlagSpec("V", listOf("#00534E","#EB7400","#8D153A")),
        "Sweden" to FlagSpec("X", listOf("#006AA7","#FECC00")),
        "Switzerland" to FlagSpec("X", listOf("#DA291C","#FFFFFF")),
        "Taiwan" to FlagSpec("D", listOf("#FE0000","#000095")),
        "Thailand" to FlagSpec("H", listOf("#A51931","#FFFFFF","#2D2A4A","#FFFFFF","#A51931")),
        "Turkey" to FlagSpec("D", listOf("#E30A17","#FFFFFF")),
        "UAE" to FlagSpec("H", listOf("#00732F","#FFFFFF","#000000")),
        "Ukraine" to FlagSpec("H", listOf("#005BBB","#FFD500")),
        "United Kingdom" to FlagSpec("X", listOf("#012169","#C8102E")),
        "United States" to FlagSpec("H", listOf("#B22234","#FFFFFF","#B22234","#FFFFFF","#B22234")),
        "Uruguay" to FlagSpec("H", listOf("#FFFFFF","#0038A8","#FFFFFF","#0038A8","#FFFFFF")),
        "Uzbekistan" to FlagSpec("H", listOf("#0099B5","#FFFFFF","#1EB53A")),
        "Venezuela" to FlagSpec("H", listOf("#FCE300","#0033A0","#EF3340")),
        "Vietnam" to FlagSpec("D", listOf("#DA251D","#FFFF00")),
)

private fun flagColor(hex: String): Color =
    Color(android.graphics.Color.parseColor(hex))

@Composable
fun PremiumFlag(
    country: String,
    size: Dp = 44.dp,
    modifier: Modifier = Modifier,
) {
    val spec = FLAG_SPECS[country]
        ?: FlagSpec("H", listOf("#006A4E", "#F42A41", "#FFD520"))
    val shape = RoundedCornerShape(size * 0.32f)
    Canvas(
        modifier
            .size(size)
            .shadow(3.dp, shape)
            .clip(shape)
            .border(
                1.dp,
                MaterialTheme.colorScheme.outline.copy(alpha = 0.35f),
                shape,
            ),
    ) {
        val colors = spec.colors.map { flagColor(it) }
        when (spec.kind) {
            "V" -> colors.forEachIndexed { i, color ->
                drawRect(
                    color,
                    topLeft = Offset(
                        this.size.width * i / colors.size, 0f,
                    ),
                    size = Size(
                        this.size.width / colors.size,
                        this.size.height,
                    ),
                )
            }
            "D" -> {
                drawRect(colors[0])
                drawCircle(
                    colors.getOrElse(1) { Color.White },
                    radius = this.size.minDimension * 0.30f,
                    center = center,
                )
            }
            "X" -> {
                drawRect(colors[0])
                val cross = colors.getOrElse(1) { Color.White }
                val w = this.size.width * 0.22f
                drawRect(
                    cross,
                    topLeft = Offset(this.size.width * 0.32f - w / 2, 0f),
                    size = Size(w, this.size.height),
                )
                drawRect(
                    cross,
                    topLeft = Offset(0f, this.size.height / 2 - w / 2),
                    size = Size(this.size.width, w),
                )
            }
            else -> colors.forEachIndexed { i, color ->
                drawRect(
                    color,
                    topLeft = Offset(
                        0f, this.size.height * i / colors.size,
                    ),
                    size = Size(
                        this.size.width,
                        this.size.height / colors.size,
                    ),
                )
            }
        }
    }
}
