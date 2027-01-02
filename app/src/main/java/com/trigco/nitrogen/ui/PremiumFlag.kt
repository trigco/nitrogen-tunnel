package com.trigco.nitrogen.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
        "Albania" to FlagSpec("AL", listOf("#E41E20","#000000")),
        "Algeria" to FlagSpec("DZ", listOf("#006233","#FFFFFF","#D21034")),
        "Andorra" to FlagSpec("V", listOf("#0018A8","#FEDF00","#D50032")),
        "Argentina" to FlagSpec("H", listOf("#74ACDF","#FFFFFF","#74ACDF")),
        "Armenia" to FlagSpec("H", listOf("#D90012","#0033A0","#F2A800")),
        "Australia" to FlagSpec("AU", listOf("#00247D","#FFFFFF")),
        "Austria" to FlagSpec("H", listOf("#ED2939","#FFFFFF","#ED2939")),
        "Azerbaijan" to FlagSpec("H", listOf("#00B5E2","#EF3340","#509E2F")),
        "Bahamas" to FlagSpec("H", listOf("#00A9CE","#FFC72C","#00A9CE")),
        "Afghanistan" to FlagSpec("V", listOf("#000000","#D32011","#007A36")),
        "Bangladesh" to FlagSpec("BD", listOf("#006A4E","#F42A41")),
        "Belarus" to FlagSpec("H", listOf("#CE1720","#007C30")),
        "Belgium" to FlagSpec("V", listOf("#000000","#FDDA24","#EF3340")),
        "Belize" to FlagSpec("BZ", listOf("#003F87","#D21034")),
        "Bhutan" to FlagSpec("D", listOf("#FF671F","#FFD520")),
        "Bolivia" to FlagSpec("H", listOf("#D52B1E","#F9E300","#007934")),
        "Bosnia and Herzegovina" to FlagSpec("BA", listOf("#002395","#FECB00")),
        "Brazil" to FlagSpec("BR", listOf("#009739","#FEDD00","#012169")),
        "Brunei" to FlagSpec("H", listOf("#F7E017","#FFFFFF","#000000")),
        "Bulgaria" to FlagSpec("H", listOf("#FFFFFF","#00966E","#D62612")),
        "Cambodia" to FlagSpec("H", listOf("#032EA1","#E00025","#032EA1")),
        "Canada" to FlagSpec("CA", listOf("#FF0000","#FFFFFF","#FF0000")),
        "Chile" to FlagSpec("CL", listOf("#FFFFFF","#D52B1E")),
        "China" to FlagSpec("CN", listOf("#DE2910","#FFDE00")),
        "Colombia" to FlagSpec("H", listOf("#FCD116","#FCD116","#003893","#CE1126")),
        "Costa Rica" to FlagSpec("H", listOf("#002B7F","#FFFFFF","#CE1126","#FFFFFF","#002B7F")),
        "Croatia" to FlagSpec("H", listOf("#FF0000","#FFFFFF","#171796")),
        "Cyprus" to FlagSpec("D", listOf("#FFFFFF","#D57800")),
        "Czech Republic" to FlagSpec("CZ", listOf("#FFFFFF","#D7141A")),
        "Denmark" to FlagSpec("X", listOf("#C8102E","#FFFFFF")),
        "Ecuador" to FlagSpec("H", listOf("#FFDD00","#FFDD00","#034EA2","#ED1C24")),
        "Egypt" to FlagSpec("H", listOf("#CE1126","#FFFFFF","#000000")),
        "Estonia" to FlagSpec("H", listOf("#0072CE","#000000","#FFFFFF")),
        "Fiji" to FlagSpec("AU", listOf("#68BFE5","#FFFFFF")),
        "Finland" to FlagSpec("X", listOf("#FFFFFF","#002F6C")),
        "France" to FlagSpec("V", listOf("#0055A4","#FFFFFF","#EF4135")),
        "Georgia" to FlagSpec("X", listOf("#FFFFFF","#FF0000")),
        "Germany" to FlagSpec("H", listOf("#000000","#DD0000","#FFCC00")),
        "Ghana" to FlagSpec("H", listOf("#CE1126","#FCD116","#006B3F")),
        "Greece" to FlagSpec("GR", listOf("#0D5EAF","#FFFFFF","#0D5EAF","#FFFFFF","#0D5EAF")),
        "Greenland" to FlagSpec("H", listOf("#FFFFFF","#D00C33")),
        "Guatemala" to FlagSpec("V", listOf("#4997D0","#FFFFFF","#4997D0")),
        "Hong Kong" to FlagSpec("D", listOf("#DE2910","#FFFFFF")),
        "Hungary" to FlagSpec("H", listOf("#CE2939","#FFFFFF","#477050")),
        "Iceland" to FlagSpec("X", listOf("#02529C","#FFFFFF")),
        "India" to FlagSpec("H", listOf("#FF9932","#FFFFFF","#138808")),
        "Indonesia" to FlagSpec("H", listOf("#E70011","#FFFFFF")),
        "Iran" to FlagSpec("H", listOf("#239F40","#FFFFFF","#DA0000")),
        "Iraq" to FlagSpec("H", listOf("#CE1126","#FFFFFF","#000000")),
        "Ireland" to FlagSpec("V", listOf("#169B62","#FFFFFF","#FF883E")),
        "Isle of Man" to FlagSpec("D", listOf("#CF142B","#FFFFFF")),
        "Israel" to FlagSpec("H", listOf("#FFFFFF","#0038B8","#FFFFFF")),
        "Italy" to FlagSpec("V", listOf("#009246","#FFFFFF","#CE2B37")),
        "Japan" to FlagSpec("JP", listOf("#FFFFFF","#BC002D")),
        "Kazakhstan" to FlagSpec("D", listOf("#00AFCA","#FEC50C")),
        "Laos" to FlagSpec("H", listOf("#CE1126","#002868","#CE1126")),
        "Latvia" to FlagSpec("H", listOf("#9D2235","#FFFFFF","#9D2235")),
        "Liechtenstein" to FlagSpec("H", listOf("#002B7F","#CE1126")),
        "Lithuania" to FlagSpec("H", listOf("#FDB913","#006A44","#C1272D")),
        "Luxembourg" to FlagSpec("H", listOf("#EF3340","#FFFFFF","#00A2E1")),
        "Macau" to FlagSpec("D", listOf("#067662","#FFFFFF")),
        "Malaysia" to FlagSpec("MY", listOf("#CC0001","#FFFFFF","#CC0001","#FFFFFF","#010066")),
        "Maldives" to FlagSpec("H", listOf("#D21034","#007E3A","#D21034")),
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
        "New Zealand" to FlagSpec("NZ", listOf("#00247D","#CC142B")),
        "Nigeria" to FlagSpec("V", listOf("#008751","#FFFFFF","#008751")),
        "North Macedonia" to FlagSpec("D", listOf("#D20000","#FFE600")),
        "Norway" to FlagSpec("X", listOf("#BA0C2F","#FFFFFF")),
        "Pakistan" to FlagSpec("V", listOf("#FFFFFF","#01411C","#01411C")),
        "Panama" to FlagSpec("H", listOf("#FFFFFF","#D21034")),
        "Paraguay" to FlagSpec("H", listOf("#D52B1E","#FFFFFF","#0038A8")),
        "Peru" to FlagSpec("V", listOf("#D91023","#FFFFFF","#D91023")),
        "Philippines" to FlagSpec("PH", listOf("#0038A8","#CE1126")),
        "Poland" to FlagSpec("H", listOf("#FFFFFF","#DC143C")),
        "Portugal" to FlagSpec("V", listOf("#046A38","#DA291C","#DA291C")),
        "Puerto Rico" to FlagSpec("H", listOf("#ED0000","#FFFFFF","#ED0000","#FFFFFF","#ED0000")),
        "Qatar" to FlagSpec("V", listOf("#FFFFFF","#8A1538","#8A1538")),
        "Romania" to FlagSpec("V", listOf("#002B7F","#FCD116","#CE1126")),
        "Russia" to FlagSpec("H", listOf("#FFFFFF","#0039A6","#D52B1E")),
        "Saudi Arabia" to FlagSpec("D", listOf("#165D31","#FFFFFF")),
        "Serbia" to FlagSpec("H", listOf("#C6363C","#0C4076","#FFFFFF")),
        "Singapore" to FlagSpec("H", listOf("#EF3340","#FFFFFF")),
        "Slovakia" to FlagSpec("H", listOf("#FFFFFF","#0B4EA2","#EE1C25")),
        "Slovenia" to FlagSpec("H", listOf("#FFFFFF","#005DA4","#ED1C24")),
        "South Africa" to FlagSpec("ZA", listOf("#E03C31","#FFFFFF","#001489")),
        "South Korea" to FlagSpec("KR", listOf("#FFFFFF","#CD2E3A")),
        "Spain" to FlagSpec("H", listOf("#AA151B","#F1BF00","#F1BF00","#AA151B")),
        "Sri Lanka" to FlagSpec("V", listOf("#00534E","#EB7400","#8D153A")),
        "Sweden" to FlagSpec("X", listOf("#006AA7","#FECC00")),
        "Switzerland" to FlagSpec("X", listOf("#DA291C","#FFFFFF")),
        "Taiwan" to FlagSpec("D", listOf("#FE0000","#000095")),
        "Thailand" to FlagSpec("H", listOf("#A51931","#FFFFFF","#2D2A4A","#FFFFFF","#A51931")),
        "Turkey" to FlagSpec("TR", listOf("#E30A17","#FFFFFF")),
        "UAE" to FlagSpec("AE", listOf("#00732F","#FFFFFF","#000000")),
        "Ukraine" to FlagSpec("H", listOf("#005BBB","#FFD500")),
        "United Kingdom" to FlagSpec("UK", listOf("#012169","#C8102E")),
        "United States" to FlagSpec("US", listOf("#B22234","#FFFFFF","#B22234","#FFFFFF","#B22234")),
        "Uruguay" to FlagSpec("H", listOf("#FFFFFF","#0038A8","#FFFFFF","#0038A8","#FFFFFF")),
        "Uzbekistan" to FlagSpec("H", listOf("#0099B5","#FFFFFF","#1EB53A")),
        "Venezuela" to FlagSpec("H", listOf("#FCE300","#0033A0","#EF3340")),
        "Vietnam" to FlagSpec("VN", listOf("#DA251D","#FFFF00")),
        "Angola" to FlagSpec("H", listOf("#CC092F","#000000")),
        "Antigua and Barbuda" to FlagSpec("D", listOf("#CE1126","#000000")),
        "Bahrain" to FlagSpec("V", listOf("#FFFFFF","#CE1126","#CE1126")),
        "Barbados" to FlagSpec("V", listOf("#00267F","#FFC726","#00267F")),
        "Benin" to FlagSpec("H", listOf("#FCD116","#E8112D")),
        "Botswana" to FlagSpec("H", listOf("#6CACE4","#FFFFFF","#000000","#FFFFFF","#6CACE4")),
        "Burkina Faso" to FlagSpec("H", listOf("#EF2B2D","#009E49")),
        "Burundi" to FlagSpec("D", listOf("#CE1126","#1EB53A")),
        "Cabo Verde" to FlagSpec("H", listOf("#003893","#FFFFFF","#CF2027","#FFFFFF","#003893")),
        "Cameroon" to FlagSpec("V", listOf("#007A5E","#CE1126","#FCD116")),
        "Central African Republic" to FlagSpec("H", listOf("#003082","#FFFFFF","#289728","#FFCE00")),
        "Chad" to FlagSpec("V", listOf("#002654","#FECB00","#C60C30")),
        "Comoros" to FlagSpec("H", listOf("#FFC61E","#FFFFFF","#CE1126","#3A75C4")),
        "Congo" to FlagSpec("D", listOf("#009543","#FBDE4A")),
        "Cote d'Ivoire" to FlagSpec("V", listOf("#F77F00","#FFFFFF","#009E60")),
        "Cuba" to FlagSpec("H", listOf("#002A8F","#FFFFFF","#002A8F","#FFFFFF","#002A8F")),
        "Democratic Republic of the Congo" to FlagSpec("D", listOf("#00A3E0","#CE1021")),
        "Djibouti" to FlagSpec("H", listOf("#6AB2E7","#12AD2B")),
        "Dominica" to FlagSpec("D", listOf("#006B3F","#000000")),
        "Dominican Republic" to FlagSpec("X", listOf("#002D62","#FFFFFF")),
        "El Salvador" to FlagSpec("H", listOf("#0047AB","#FFFFFF","#0047AB")),
        "Equatorial Guinea" to FlagSpec("H", listOf("#3E9A00","#FFFFFF","#E32118")),
        "Eritrea" to FlagSpec("D", listOf("#EA0437","#4189DD")),
        "Eswatini" to FlagSpec("H", listOf("#3E5EB9","#FFD900","#B10C0C","#FFD900","#3E5EB9")),
        "Ethiopia" to FlagSpec("H", listOf("#078930","#FCDD09","#DA121A")),
        "Gabon" to FlagSpec("H", listOf("#009E60","#FCD116","#3A75C4")),
        "Gambia" to FlagSpec("H", listOf("#CE1126","#FFFFFF","#0C1C8C","#FFFFFF","#3A7728")),
        "Grenada" to FlagSpec("D", listOf("#CE1126","#FCD116")),
        "Guinea" to FlagSpec("V", listOf("#CE1126","#FCD116","#009460")),
        "Guinea-Bissau" to FlagSpec("H", listOf("#FCD116","#009E49")),
        "Guyana" to FlagSpec("D", listOf("#009E49","#FCD116")),
        "Haiti" to FlagSpec("V", listOf("#00209F","#D21034")),
        "Honduras" to FlagSpec("H", listOf("#00BCE4","#FFFFFF","#00BCE4")),
        "Jamaica" to FlagSpec("X", listOf("#009B3A","#FED100")),
        "Jordan" to FlagSpec("H", listOf("#000000","#FFFFFF","#007A3D")),
        "Kenya" to FlagSpec("H", listOf("#000000","#BB0000","#006600")),
        "Kiribati" to FlagSpec("H", listOf("#CE1126","#FFFFFF","#003F87")),
        "Kosovo" to FlagSpec("D", listOf("#244AA5","#D0A650")),
        "Kuwait" to FlagSpec("H", listOf("#007A3D","#FFFFFF","#CE1126")),
        "Kyrgyzstan" to FlagSpec("D", listOf("#E8112D","#FFEF00")),
        "Lebanon" to FlagSpec("H", listOf("#ED1C24","#FFFFFF","#ED1C24")),
        "Lesotho" to FlagSpec("H", listOf("#001489","#FFFFFF","#009543")),
        "Liberia" to FlagSpec("H", listOf("#BF0A30","#FFFFFF","#BF0A30","#FFFFFF","#BF0A30")),
        "Libya" to FlagSpec("H", listOf("#E70013","#000000","#239E46")),
        "Madagascar" to FlagSpec("H", listOf("#FC3D32","#007E3A")),
        "Malawi" to FlagSpec("H", listOf("#000000","#CE1126","#339E35")),
        "Mali" to FlagSpec("V", listOf("#14B53A","#FCD116","#CE1126")),
        "Mauritania" to FlagSpec("D", listOf("#00A95C","#FFC400")),
        "Mauritius" to FlagSpec("H", listOf("#EA2839","#1A206D","#FFD500","#00A551")),
        "Mozambique" to FlagSpec("H", listOf("#009A44","#000000","#FFD100")),
        "Namibia" to FlagSpec("D", listOf("#003580","#D21034")),
        "Nicaragua" to FlagSpec("H", listOf("#0067C6","#FFFFFF","#0067C6")),
        "Niger" to FlagSpec("H", listOf("#E05206","#FFFFFF","#0DB02B")),
        "North Korea" to FlagSpec("H", listOf("#024FA2","#FFFFFF","#ED1C27","#FFFFFF","#024FA2")),
        "Oman" to FlagSpec("H", listOf("#FFFFFF","#EF3340","#009639")),
        "Palestine" to FlagSpec("H", listOf("#000000","#FFFFFF","#007A3D")),
        "Papua New Guinea" to FlagSpec("D", listOf("#000000","#CE1126")),
        "Rwanda" to FlagSpec("H", listOf("#00A1DE","#00A1DE","#FAD201","#20603D")),
        "Saint Kitts and Nevis" to FlagSpec("D", listOf("#009E49","#CE1126")),
        "Saint Lucia" to FlagSpec("D", listOf("#65CFFF","#FCD116")),
        "Saint Vincent and the Grenadines" to FlagSpec("V", listOf("#0072C6","#FCD116","#009E49")),
        "Samoa" to FlagSpec("D", listOf("#CE1126","#002B7F")),
        "Sao Tome and Principe" to FlagSpec("H", listOf("#12AD2B","#FFCE00","#12AD2B")),
        "Senegal" to FlagSpec("V", listOf("#00853F","#FDEF42","#E31B23")),
        "Seychelles" to FlagSpec("D", listOf("#003F87","#FCD116")),
        "Sierra Leone" to FlagSpec("H", listOf("#1EB53A","#FFFFFF","#0072C6")),
        "Solomon Islands" to FlagSpec("D", listOf("#0051BA","#215B33")),
        "Somalia" to FlagSpec("D", listOf("#4189DD","#FFFFFF")),
        "South Sudan" to FlagSpec("H", listOf("#000000","#DA121A","#078930")),
        "Sudan" to FlagSpec("H", listOf("#D21034","#FFFFFF","#000000")),
        "Suriname" to FlagSpec("H", listOf("#377E3F","#FFFFFF","#B40A2D","#FFFFFF","#377E3F")),
        "Syria" to FlagSpec("H", listOf("#CE1126","#FFFFFF","#000000")),
        "Tajikistan" to FlagSpec("H", listOf("#CC0000","#FFFFFF","#006600")),
        "Tanzania" to FlagSpec("D", listOf("#1EB53A","#00A3DD")),
        "Togo" to FlagSpec("H", listOf("#006A4E","#FFCE00","#006A4E","#FFCE00","#006A4E")),
        "Tonga" to FlagSpec("D", listOf("#C10000","#FFFFFF")),
        "Trinidad and Tobago" to FlagSpec("D", listOf("#DA1A35","#000000")),
        "Tunisia" to FlagSpec("D", listOf("#E70013","#FFFFFF")),
        "Turkmenistan" to FlagSpec("D", listOf("#00843D","#FFFFFF")),
        "Uganda" to FlagSpec("H", listOf("#000000","#FCDC04","#D90000","#FCDC04","#000000","#FCDC04")),
        "Vanuatu" to FlagSpec("H", listOf("#D21034","#009543")),
        "Yemen" to FlagSpec("H", listOf("#CE1126","#FFFFFF","#000000")),
        "Zambia" to FlagSpec("D", listOf("#198A00","#EF7D00")),
        "Zimbabwe" to FlagSpec("H", listOf("#319208","#FFD200","#DE2010","#000000","#DE2010","#FFD200","#319208")),
        "Brunei Darussalam" to FlagSpec("H", listOf("#F7E017","#FFFFFF","#000000")),
        "Korea" to FlagSpec("KR", listOf("#FFFFFF","#CD2E3A")),
        "Lao People's Democratic Republic" to FlagSpec("H", listOf("#CE1126","#002868","#CE1126")),
        "Macao" to FlagSpec("D", listOf("#067662","#FFFFFF")),
        "Macedonia" to FlagSpec("D", listOf("#D20000","#FFE600")),
        "Palestine, State of" to FlagSpec("H", listOf("#000000","#FFFFFF","#007A3D")),
        "Russian Federation" to FlagSpec("H", listOf("#FFFFFF","#0039A6","#D52B1E")),
        "Syrian Arab Republic" to FlagSpec("H", listOf("#CE1126","#FFFFFF","#000000")),
        "United Arab Emirates" to FlagSpec("AE", listOf("#00732F","#FFFFFF","#000000")),
        "Czechia" to FlagSpec("CZ", listOf("#FFFFFF","#D7141A")),
        "Viet Nam" to FlagSpec("VN", listOf("#DA251D","#FFFF00")),
        "Moldova, Republic of" to FlagSpec("V", listOf("#003DA5","#FFD100","#C8102E")),
        "Bolivia (Plurinational State of)" to FlagSpec("H", listOf("#D52B1E","#F9E300","#007934")),
        "Venezuela (Bolivarian Republic of)" to FlagSpec("H", listOf("#FCE300","#0033A0","#EF3340")),
        "Iran (Islamic Republic of)" to FlagSpec("H", listOf("#239F40","#FFFFFF","#DA0000")),
        "Tanzania, United Republic of" to FlagSpec("D", listOf("#1EB53A","#00A3DD")),
)

private fun flagColor(hex: String): Color =
    Color(android.graphics.Color.parseColor(hex))

@Composable
fun PremiumFlag(
    country: String,
    size: Dp = 44.dp,
    modifier: Modifier = Modifier,
) {
    // Resolve code / case / city spellings ("FI", "finland",
    // "Helsinki") to the drawn flag; unknown draws a neutral
    // tonal disc — never an invented tricolour that reads as
    // another country's flag (Helsinki showed Lithuania-like).
    val spec = remember(country) {
        val resolved = com.trigco.nitrogen.core
            .ServerIdentityParser
            .resolveFlagCode(null, null, country, country)
        FLAG_SPECS[country]
            ?: com.trigco.nitrogen.core.ServerIdentityParser
                .countryNameForCode(resolved)
                ?.let { FLAG_SPECS[it] }
    }
    val colors = remember(spec) {
        spec?.colors?.map { flagColor(it) }.orEmpty()
    }
    val unknownBg =
        MaterialTheme.colorScheme.surfaceContainerHighest
    val unknownDot = MaterialTheme.colorScheme.primary
    val shape = remember(size) {
        RoundedCornerShape(size * 0.32f)
    }
    Canvas(
        modifier
            .size(size)
            .clip(shape)
            .border(
                1.dp,
                MaterialTheme.colorScheme.outline.copy(alpha = 0.35f),
                shape,
            ),
    ) {
        if (spec == null) {
            drawRect(unknownBg)
            drawCircle(
                unknownDot.copy(alpha = 0.35f),
                radius = this.size.minDimension * 0.22f,
                center = center,
            )
            return@Canvas
        }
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
                    radius = this.size.minDimension * 0.22f,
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

            "AU", "NZ" -> {
                drawRect(colors[0])
                // Union canton top-left
                val cw = this.size.width * 0.52f
                val ch = this.size.height * 0.5f
                drawRect(Color.White, size = Size(cw, ch))
                drawRect(Color(0xFF012169), size = Size(cw, ch))
                val bw = ch * 0.34f
                drawRect(Color.White, topLeft = Offset(cw/2-bw/2,0f), size = Size(bw,ch))
                drawRect(Color.White, topLeft = Offset(0f,ch/2-bw/2), size = Size(cw,bw))
                val rw = ch * 0.18f
                drawRect(Color(0xFFC8102E), topLeft = Offset(cw/2-rw/2,0f), size = Size(rw,ch))
                drawRect(Color(0xFFC8102E), topLeft = Offset(0f,ch/2-rw/2), size = Size(cw,rw))
                // stars
                val star = if (spec.kind == "AU") Color.White else Color(0xFFCC142B)
                listOf(0.26f to 0.75f, 0.76f to 0.30f, 0.84f to 0.55f, 0.72f to 0.72f, 0.80f to 0.86f)
                    .forEach { (x,y) -> drawCircle(star, this.size.minDimension*0.045f,
                        Offset(this.size.width*x, this.size.height*y)) }
            }
            "US" -> {
                repeat(7) { i -> drawRect(if (i%2==0) colors[0] else Color.White,
                    topLeft = Offset(0f, this.size.height*i/7),
                    size = Size(this.size.width, this.size.height/7)) }
                drawRect(Color(0xFF3C3B6E), size = Size(this.size.width*0.45f, this.size.height*0.54f))
                repeat(3) { r -> repeat(4) { c ->
                    drawCircle(Color.White, this.size.minDimension*0.03f,
                        Offset(this.size.width*(0.07f+c*0.11f), this.size.height*(0.12f+r*0.16f))) } }
            }
            "UK" -> {
                drawRect(Color(0xFF012169))
                val w = this.size.minDimension * 0.30f
                drawRect(Color.White, topLeft = Offset(center.x-w/2,0f), size = Size(w,this.size.height))
                drawRect(Color.White, topLeft = Offset(0f,center.y-w/2), size = Size(this.size.width,w))
                val r = this.size.minDimension * 0.17f
                drawRect(Color(0xFFC8102E), topLeft = Offset(center.x-r/2,0f), size = Size(r,this.size.height))
                drawRect(Color(0xFFC8102E), topLeft = Offset(0f,center.y-r/2), size = Size(this.size.width,r))
            }
            "GR", "MY" -> {
                val stripes = if (spec.kind=="GR") 9 else 7
                repeat(stripes) { i -> drawRect(if (i%2==0) colors[0] else Color.White,
                    topLeft = Offset(0f, this.size.height*i/stripes),
                    size = Size(this.size.width, this.size.height/stripes)) }
                val canton = if (spec.kind=="GR") colors[0] else Color(0xFF010066)
                drawRect(canton, size = Size(this.size.width*0.45f, this.size.height*0.55f))
                if (spec.kind=="GR") {
                    val w = this.size.minDimension*0.14f
                    drawRect(Color.White, topLeft = Offset(this.size.width*0.225f-w/2,0f), size = Size(w,this.size.height*0.55f))
                    drawRect(Color.White, topLeft = Offset(0f,this.size.height*0.275f-w/2), size = Size(this.size.width*0.45f,w))
                } else drawCircle(Color(0xFFFFCC00), this.size.minDimension*0.13f,
                    Offset(this.size.width*0.20f, this.size.height*0.27f))
            }
            "CA" -> {
                drawRect(Color.White)
                drawRect(Color(0xFFFF0000), size = Size(this.size.width*0.25f, this.size.height))
                drawRect(Color(0xFFFF0000), topLeft = Offset(this.size.width*0.75f,0f),
                    size = Size(this.size.width*0.25f, this.size.height))
                drawCircle(Color(0xFFFF0000), this.size.minDimension*0.16f, center)
                drawRect(Color(0xFFFF0000), topLeft = Offset(center.x-this.size.minDimension*0.03f, center.y),
                    size = Size(this.size.minDimension*0.06f, this.size.minDimension*0.22f))
            }
            "TR" -> {
                drawRect(colors[0])
                drawCircle(Color.White, this.size.minDimension*0.30f, Offset(this.size.width*0.42f, center.y))
                drawCircle(colors[0], this.size.minDimension*0.24f, Offset(this.size.width*0.50f, center.y))
                drawCircle(Color.White, this.size.minDimension*0.08f, Offset(this.size.width*0.72f, center.y))
            }
            "CN", "VN" -> {
                drawRect(colors[0])
                val c = if (spec.kind=="CN") Offset(this.size.width*0.28f, this.size.height*0.30f) else center
                drawCircle(Color(0xFFFFDE00), this.size.minDimension*0.14f, c)
                if (spec.kind=="CN") listOf(0.48f to 0.14f,0.52f to 0.30f,0.52f to 0.46f,0.46f to 0.60f)
                    .forEach { (x,y)-> drawCircle(Color(0xFFFFDE00), this.size.minDimension*0.05f,
                        Offset(this.size.width*x,this.size.height*y)) }
            }
            "BD", "JP", "KR" -> {
                drawRect(colors[0])
                val c = if (spec.kind=="BD") Offset(this.size.width*0.45f, center.y) else center
                drawCircle(colors[1], this.size.minDimension*0.30f, c)
                if (spec.kind=="KR") drawCircle(Color(0xFF0047A0), this.size.minDimension*0.30f,
                    Offset(c.x, c.y+this.size.minDimension*0.12f))
            }
            "PH" -> {
                drawRect(colors[0], size = Size(this.size.width, this.size.height/2))
                drawRect(colors[1], topLeft = Offset(0f,this.size.height/2),
                    size = Size(this.size.width, this.size.height/2))
                drawCircle(Color.White, this.size.minDimension*0.20f, Offset(this.size.width*0.20f, center.y))
                drawCircle(Color(0xFFFCD116), this.size.minDimension*0.09f, Offset(this.size.width*0.20f, center.y))
            }
            "CZ", "CL" -> {
                drawRect(Color.White, size = Size(this.size.width, this.size.height/2))
                drawRect(colors[1], topLeft = Offset(0f,this.size.height/2),
                    size = Size(this.size.width, this.size.height/2))
                val tri = if (spec.kind=="CZ") Color(0xFF11457E) else Color(0xFF0039A6)
                drawRect(tri, size = Size(this.size.width*0.38f, this.size.height/2))
                if (spec.kind=="CL") drawCircle(Color.White, this.size.minDimension*0.07f,
                    Offset(this.size.width*0.19f, this.size.height*0.25f))
            }
            "AE" -> {
                repeat(3) { i -> drawRect(colors[i],
                    topLeft = Offset(0f, this.size.height*i/3),
                    size = Size(this.size.width, this.size.height/3)) }
                drawRect(Color(0xFFFF0000), size = Size(this.size.width*0.30f, this.size.height))
            }
            "ZA" -> {
                drawRect(colors[0], size = Size(this.size.width, this.size.height*0.4f))
                drawRect(Color.White, topLeft = Offset(0f,this.size.height*0.4f),
                    size = Size(this.size.width, this.size.height*0.2f))
                drawRect(colors[2], topLeft = Offset(0f,this.size.height*0.6f),
                    size = Size(this.size.width, this.size.height*0.4f))
                drawRect(Color(0xFF007749), topLeft = Offset(0f,center.y-this.size.minDimension*0.09f),
                    size = Size(this.size.width, this.size.minDimension*0.18f))
                drawRect(Color.Black, size = Size(this.size.width*0.30f, this.size.height))
                drawCircle(Color(0xFFF7B500), this.size.minDimension*0.12f, Offset(this.size.width*0.15f, center.y))
            }
            "AL" -> {
                // Red field, black double-headed eagle (stylised
                // symmetric wings + body, never a plain disc).
                drawRect(colors[0])
                val ink = colors[1]
                val w = this.size.width; val h = this.size.height
                val eagle = androidx.compose.ui.graphics.Path().apply {
                    moveTo(center.x, h * 0.18f)
                    lineTo(w * 0.58f, h * 0.30f); lineTo(w * 0.86f, h * 0.16f)
                    lineTo(w * 0.80f, h * 0.42f); lineTo(w * 0.94f, h * 0.40f)
                    lineTo(w * 0.78f, h * 0.62f); lineTo(w * 0.62f, h * 0.56f)
                    lineTo(w * 0.66f, h * 0.86f); lineTo(center.x, h * 0.72f)
                    lineTo(w * 0.34f, h * 0.86f); lineTo(w * 0.38f, h * 0.56f)
                    lineTo(w * 0.22f, h * 0.62f); lineTo(w * 0.06f, h * 0.40f)
                    lineTo(w * 0.20f, h * 0.42f); lineTo(w * 0.14f, h * 0.16f)
                    lineTo(w * 0.42f, h * 0.30f); close()
                }
                drawPath(eagle, ink)
                drawCircle(ink, this.size.minDimension * 0.07f,
                    Offset(w * 0.40f, h * 0.20f))
                drawCircle(ink, this.size.minDimension * 0.07f,
                    Offset(w * 0.60f, h * 0.20f))
            }
            "DZ" -> {
                // Green/white halves, red crescent + star centre.
                drawRect(colors[0], size = Size(this.size.width / 2, this.size.height))
                drawRect(colors[1], topLeft = Offset(this.size.width / 2, 0f),
                    size = Size(this.size.width / 2, this.size.height))
                drawCircle(colors[2], this.size.minDimension * 0.30f, center)
                drawCircle(colors[1], this.size.minDimension * 0.25f,
                    Offset(center.x + this.size.minDimension * 0.10f, center.y))
                drawCircle(colors[2], this.size.minDimension * 0.10f,
                    Offset(center.x + this.size.minDimension * 0.06f, center.y))
            }
            "BA" -> {
                // Blue field, yellow right triangle, white stars
                // along the hypotenuse (never a yellow disc).
                drawRect(colors[0])
                val w = this.size.width; val h = this.size.height
                val tri = androidx.compose.ui.graphics.Path().apply {
                    moveTo(w * 0.42f, 0f); lineTo(w, 0f)
                    lineTo(w, h); close()
                }
                drawPath(tri, colors[1])
                listOf(0.50f to 0.10f, 0.58f to 0.28f, 0.66f to 0.46f,
                    0.74f to 0.64f, 0.82f to 0.82f)
                    .forEach { (x, y) ->
                        drawCircle(Color.White,
                            this.size.minDimension * 0.055f,
                            Offset(w * x, h * y))
                    }
            }
            "BR" -> {
                drawRect(colors[0])
                val path = androidx.compose.ui.graphics.Path().apply {
                    moveTo(center.x, this@Canvas.size.height * 0.08f)
                    lineTo(this@Canvas.size.width * 0.94f, center.y)
                    lineTo(center.x, this@Canvas.size.height * 0.92f)
                    lineTo(this@Canvas.size.width * 0.06f, center.y)
                    close()
                }
                drawPath(path, colors[1])
                drawCircle(colors[2], this.size.minDimension * 0.20f, center)
                drawRect(Color.White, topLeft = Offset(center.x - this.size.minDimension*0.20f, center.y - this.size.minDimension*0.035f),
                    size = Size(this.size.minDimension*0.40f, this.size.minDimension*0.07f))
                listOf(-0.10f to 0.10f, 0.02f to 0.13f, 0.11f to 0.08f)
                    .forEach { (x,y) -> drawCircle(Color.White, this.size.minDimension*0.028f,
                        Offset(center.x + this.size.minDimension*x, center.y + this.size.minDimension*y)) }
            }
            "BZ" -> {
                drawRect(colors[0])
                drawRect(colors[1], size = Size(this.size.width, this.size.height * 0.16f))
                drawRect(colors[1], topLeft = Offset(0f, this.size.height * 0.84f),
                    size = Size(this.size.width, this.size.height * 0.16f))
                drawCircle(Color.White, this.size.minDimension * 0.27f, center)
                drawCircle(Color(0xFF007A3D), this.size.minDimension * 0.13f,
                    Offset(center.x, center.y + this.size.minDimension * 0.05f))
                drawCircle(Color(0xFFF2A900), this.size.minDimension * 0.07f,
                    Offset(center.x, center.y - this.size.minDimension * 0.10f))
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
