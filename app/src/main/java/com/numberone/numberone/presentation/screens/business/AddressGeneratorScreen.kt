package com.numberone.numberone.presentation.screens.business

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.numberone.numberone.core.components.NOScaffold
import com.numberone.numberone.core.localization.tr
import kotlin.random.Random

// Brand palette (same tokens as the other business screens).
private val NoGold = Color(0xFFD4AF37)
private val NoGoldSoft = NoGold.copy(alpha = 0.16f)
private val NoGoldBorder = NoGold.copy(alpha = 0.45f)
private val NoOnGold = Color(0xFF1A1400)
private val NoCardBg = Color(0xFF0D0F14)
private val CardShape = RoundedCornerShape(20.dp)
private val PillShape = RoundedCornerShape(50)

// ---------- Local data (no external API). Every city carries its own region, postal codes and streets. ----------

private data class Place(
    val city: String,
    val region: String,
    val postalCodes: List<String>,
    val streets: List<String>,
)

private data class CountrySpec(
    val code: String,
    val nameAr: String,
    val flag: String,
    val firstNames: List<String>,
    val lastNames: List<String>,
    val streetFormat: (Int, String) -> String,
    val usesPoBox: Boolean,
    val places: List<Place>,
)

private data class GeneratedAddress(
    val fullName: String,
    val street: String,
    val city: String,
    val region: String,
    val postal: String,
)

private val COUNTRIES = listOf(
    CountrySpec(
        code = "US", nameAr = "أمريكا", flag = "🇺🇸",
        firstNames = listOf("James", "Emily", "Michael", "Olivia", "Daniel", "Sophia"),
        lastNames = listOf("Johnson", "Miller", "Brown", "Davis", "Wilson"),
        streetFormat = { n, s -> "$n $s" },
        usesPoBox = false,
        places = listOf(
            Place("New York", "New York", listOf("10001", "10016", "10025"), listOf("Broadway", "5th Avenue", "Lexington Avenue")),
            Place("Los Angeles", "California", listOf("90012", "90028", "90036"), listOf("Sunset Boulevard", "Wilshire Boulevard", "Hollywood Boulevard")),
            Place("Chicago", "Illinois", listOf("60601", "60614", "60622"), listOf("Michigan Avenue", "State Street", "Lake Shore Drive")),
            Place("Houston", "Texas", listOf("77002", "77030", "77056"), listOf("Westheimer Road", "Main Street", "Richmond Avenue")),
            Place("Miami", "Florida", listOf("33101", "33130", "33155"), listOf("Biscayne Boulevard", "Collins Avenue", "Brickell Avenue")),
        ),
    ),
    CountrySpec(
        code = "DE", nameAr = "ألمانيا", flag = "🇩🇪",
        firstNames = listOf("Lukas", "Anna", "Felix", "Mia", "Jonas", "Lea"),
        lastNames = listOf("Müller", "Schmidt", "Schneider", "Fischer", "Weber"),
        streetFormat = { n, s -> "$s $n" },
        usesPoBox = false,
        places = listOf(
            Place("Berlin", "Berlin", listOf("10115", "10178", "10243"), listOf("Unter den Linden", "Kastanienallee", "Friedrichstraße")),
            Place("München", "Bayern", listOf("80331", "80469", "80802"), listOf("Maximilianstraße", "Leopoldstraße", "Sendlinger Straße")),
            Place("Hamburg", "Hamburg", listOf("20095", "20457"), listOf("Jungfernstieg", "Reeperbahn", "Mönckebergstraße")),
            Place("Köln", "Nordrhein-Westfalen", listOf("50667", "50676"), listOf("Hohe Straße", "Schildergasse", "Venloer Straße")),
            Place("Frankfurt am Main", "Hessen", listOf("60311", "60325"), listOf("Zeil", "Goethestraße", "Kaiserstraße")),
            Place("Stuttgart", "Baden-Württemberg", listOf("70173", "70182"), listOf("Königstraße", "Calwer Straße", "Hauptstätter Straße")),
        ),
    ),
    CountrySpec(
        code = "GB", nameAr = "بريطانيا", flag = "🇬🇧",
        firstNames = listOf("Oliver", "Amelia", "Harry", "Isla", "George", "Grace"),
        lastNames = listOf("Smith", "Taylor", "Evans", "Thomas", "Roberts"),
        streetFormat = { n, s -> "$n $s" },
        usesPoBox = false,
        places = listOf(
            Place("London", "Greater London", listOf("W1D 3QU", "EC2A 4NE", "SE1 7PB"), listOf("Oxford Street", "Baker Street", "Regent Street")),
            Place("Manchester", "Greater Manchester", listOf("M1 1AE", "M2 4WU"), listOf("Deansgate", "Oxford Road", "Portland Street")),
            Place("Birmingham", "West Midlands", listOf("B1 1BB", "B2 4QA"), listOf("New Street", "Broad Street", "Bull Street")),
            Place("Edinburgh", "Scotland", listOf("EH1 1YZ", "EH2 4AB"), listOf("Princes Street", "George Street", "Queen Street")),
            Place("Cardiff", "Wales", listOf("CF10 1BH", "CF24 3AA"), listOf("Queen Street", "Castle Street", "Westgate Street")),
        ),
    ),
    CountrySpec(
        code = "NL", nameAr = "هولندا", flag = "🇳🇱",
        firstNames = listOf("Daan", "Sanne", "Bram", "Eva", "Sem", "Lotte"),
        lastNames = listOf("de Jong", "Jansen", "de Vries", "van den Berg", "Bakker"),
        streetFormat = { n, s -> "$s $n" },
        usesPoBox = false,
        places = listOf(
            Place("Amsterdam", "Noord-Holland", listOf("1011 AB", "1017 CA"), listOf("Kalverstraat", "Prinsengracht", "Herengracht")),
            Place("Rotterdam", "Zuid-Holland", listOf("3011 AD", "3012 CD"), listOf("Coolsingel", "Witte de Withstraat", "Oude Binnenweg")),
            Place("Utrecht", "Utrecht", listOf("3511 AA", "3512 BR"), listOf("Oudegracht", "Lange Viestraat", "Neude")),
            Place("Eindhoven", "Noord-Brabant", listOf("5611 AA", "5611 CD"), listOf("Stratumseind", "Heuvelstraat", "Kastanjelaan")),
        ),
    ),
    CountrySpec(
        code = "FR", nameAr = "فرنسا", flag = "🇫🇷",
        firstNames = listOf("Louis", "Chloé", "Hugo", "Camille", "Lucas", "Léa"),
        lastNames = listOf("Martin", "Bernard", "Dubois", "Moreau", "Laurent"),
        streetFormat = { n, s -> "$n $s" },
        usesPoBox = false,
        places = listOf(
            Place("Paris", "Île-de-France", listOf("75001", "75008", "75016"), listOf("rue de Rivoli", "boulevard Haussmann", "rue de la Paix")),
            Place("Lyon", "Auvergne-Rhône-Alpes", listOf("69001", "69003"), listOf("rue de la République", "rue Victor Hugo", "cours Lafayette")),
            Place("Marseille", "Provence-Alpes-Côte d'Azur", listOf("13001", "13008"), listOf("La Canebière", "rue Paradis", "boulevard Longchamp")),
            Place("Bordeaux", "Nouvelle-Aquitaine", listOf("33000", "33100"), listOf("cours de l'Intendance", "rue Sainte-Catherine", "cours Victor Hugo")),
        ),
    ),
    CountrySpec(
        code = "AE", nameAr = "الإمارات", flag = "🇦🇪",
        firstNames = listOf("Mohammed", "Fatima", "Ahmed", "Mariam", "Omar", "Noura"),
        lastNames = listOf("Al Mazrouei", "Al Hammadi", "Al Ketbi", "Al Nuaimi"),
        streetFormat = { n, s -> "Building $n, $s" },
        usesPoBox = true, // The UAE mainly uses P.O. Box numbers rather than postal codes.
        places = listOf(
            Place("Dubai", "Dubai", emptyList(), listOf("Sheikh Zayed Road", "Al Wasl Road", "Jumeirah Beach Road")),
            Place("Abu Dhabi", "Abu Dhabi", emptyList(), listOf("Corniche Road", "Hamdan Street", "Electra Street")),
            Place("Sharjah", "Sharjah", emptyList(), listOf("Al Wahda Street", "King Faisal Street", "Al Qasba Road")),
        ),
    ),
    CountrySpec(
        code = "TR", nameAr = "تركيا", flag = "🇹🇷",
        firstNames = listOf("Mehmet", "Ayşe", "Mustafa", "Elif", "Ahmet", "Zeynep"),
        lastNames = listOf("Yılmaz", "Kaya", "Demir", "Şahin", "Çelik"),
        streetFormat = { n, s -> "$s No: $n" },
        usesPoBox = false,
        places = listOf(
            Place("İstanbul", "İstanbul", listOf("34010", "34394"), listOf("İstiklal Caddesi", "Bağdat Caddesi", "Nispetiye Caddesi")),
            Place("Ankara", "Ankara", listOf("06010", "06420"), listOf("Atatürk Bulvarı", "Tunalı Hilmi Caddesi", "Çankaya Caddesi")),
            Place("İzmir", "İzmir", listOf("35210", "35250"), listOf("Cumhuriyet Bulvarı", "Gaziler Caddesi", "Kıbrıs Şehitleri Caddesi")),
            Place("Antalya", "Antalya", listOf("07010", "07100"), listOf("Atatürk Caddesi", "Lara Caddesi", "Konyaaltı Caddesi")),
        ),
    ),
    CountrySpec(
        code = "CA", nameAr = "كندا", flag = "🇨🇦",
        firstNames = listOf("Liam", "Chloe", "Noah", "Emma", "Ethan", "Ava"),
        lastNames = listOf("Tremblay", "Roy", "MacDonald", "Wilson", "Singh"),
        streetFormat = { n, s -> "$n $s" },
        usesPoBox = false,
        places = listOf(
            Place("Toronto", "Ontario", listOf("M5V 3L9", "M5H 2N2", "M4W 1A8"), listOf("King Street West", "Yonge Street", "Bloor Street West")),
            Place("Vancouver", "British Columbia", listOf("V6B 1A1", "V6Z 2H7"), listOf("Robson Street", "Granville Street", "Georgia Street")),
            Place("Montréal", "Québec", listOf("H2X 1Y4", "H3B 2Z9"), listOf("rue Sainte-Catherine", "boulevard Saint-Laurent", "rue Sherbrooke")),
            Place("Calgary", "Alberta", listOf("T2P 1J9", "T2G 0A5"), listOf("17 Avenue SW", "Stephen Avenue", "9 Avenue SE")),
        ),
    ),
)

private fun generateAddress(spec: CountrySpec): GeneratedAddress {
    val place = spec.places.random()
    val postal = if (spec.usesPoBox) {
        "P.O. Box ${Random.nextInt(1000, 99999)}"
    } else {
        place.postalCodes.random()
    }
    return GeneratedAddress(
        fullName = "${spec.firstNames.random()} ${spec.lastNames.random()}",
        street = spec.streetFormat(Random.nextInt(1, 300), place.streets.random()),
        city = place.city,
        region = place.region,
        postal = postal,
    )
}

// ---------- Screen ----------

@Composable
fun AddressGeneratorScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val clipboard = LocalClipboardManager.current

    var countryCode by rememberSaveable { mutableStateOf("US") }
    val spec = COUNTRIES.first { it.code == countryCode }

    // Regenerates automatically when the country changes.
    var address by remember(countryCode) { mutableStateOf(generateAddress(spec)) }

    fun copy(label: String, value: String) {
        clipboard.setText(AnnotatedString(value))
        Toast.makeText(ctx, "${tr("تم نسخ")} $label", Toast.LENGTH_SHORT).show()
    }

    NOScaffold(title = tr("مولّد العناوين الدولية"), onBack = onBack) {
        Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Text(
                tr("توليد بيانات عناوين عشوائية ومتطابقة جغرافياً للدولة المختارة، للتعبئة والاختبار فقط. تعمل محلياً ولا تحتاج إلى اتصال."),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            SectionTitle(tr("الدولة"))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(COUNTRIES) { c ->
                    CountryPill(
                        label = "${c.flag} ${tr(c.nameAr)}",
                        selected = c.code == countryCode,
                        onClick = { countryCode = c.code },
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(CardShape)
                    .background(NoCardBg)
                    .border(1.dp, NoGoldBorder, CardShape)
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                AddressField(tr("الاسم الكامل"), address.fullName) { copy(tr("الاسم الكامل"), address.fullName) }
                HorizontalDivider(color = NoGoldBorder, thickness = 0.5.dp)
                AddressField(tr("عنوان الشارع"), address.street) { copy(tr("عنوان الشارع"), address.street) }
                HorizontalDivider(color = NoGoldBorder, thickness = 0.5.dp)
                AddressField(tr("المدينة"), address.city) { copy(tr("المدينة"), address.city) }
                HorizontalDivider(color = NoGoldBorder, thickness = 0.5.dp)
                AddressField(tr("الولاية / المنطقة"), address.region) { copy(tr("الولاية / المنطقة"), address.region) }
                HorizontalDivider(color = NoGoldBorder, thickness = 0.5.dp)
                AddressField(
                    if (spec.usesPoBox) tr("صندوق البريد") else tr("الرمز البريدي"),
                    address.postal,
                ) { copy(tr("الرمز البريدي"), address.postal) }
            }

            Button(
                onClick = { address = generateAddress(spec) },
                modifier = Modifier.fillMaxWidth().height(50.dp),
                shape = PillShape,
                colors = ButtonDefaults.buttonColors(containerColor = NoGold, contentColor = NoOnGold),
            ) {
                Icon(Icons.Filled.Refresh, null, modifier = Modifier.size(18.dp))
                Text("  " + tr("توليد عنوان جديد"), fontWeight = FontWeight.Black)
            }

            OutlinedButton(
                onClick = {
                    val all = listOf(
                        address.fullName,
                        address.street,
                        address.city,
                        address.region,
                        address.postal,
                    ).joinToString("\n")
                    copy(tr("العنوان كاملاً"), all)
                },
                modifier = Modifier.fillMaxWidth().height(50.dp),
                shape = PillShape,
                border = androidx.compose.foundation.BorderStroke(1.dp, NoGoldBorder),
            ) {
                Icon(Icons.Filled.ContentCopy, null, modifier = Modifier.size(16.dp), tint = NoGold)
                Text("  " + tr("نسخ الكل"), color = NoGold, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Black, color = NoGold)
}

@Composable
private fun CountryPill(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(PillShape)
            .background(if (selected) NoGold else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
            .border(1.dp, if (selected) NoGold else NoGoldBorder, PillShape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 9.dp),
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            color = if (selected) NoOnGold else MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun AddressField(label: String, value: String, onCopy: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
        }
        IconButton(onClick = onCopy) {
            Icon(
                Icons.Filled.ContentCopy,
                contentDescription = "${tr("نسخ")} $label",
                tint = NoGold,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}
