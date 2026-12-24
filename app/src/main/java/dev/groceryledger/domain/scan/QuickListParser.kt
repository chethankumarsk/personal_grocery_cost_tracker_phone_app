package dev.groceryledger.domain.scan

import dev.groceryledger.domain.model.Quantities
import dev.groceryledger.domain.money.Money
import dev.groceryledger.domain.money.MoneyParseResult
import java.util.Locale

data class QuickListParseResult(
    val items: List<RawBillItem>,
    val unparsedLines: List<String>,
)

object QuickListParser {
    private val segmentSplitRegex = Regex("""\r?\n|;|,(?!\d{3}\b)""")
    private val leadingBulletRegex = Regex("""^(?:-(?:\s+|$|(?=[A-Za-z₹]))|[•*]+\s*|\d+[.)](?:\s+|$))""")

    private const val AMOUNT_NUMBER = """(?:\d{1,3}(?:,\d{3})+|\d+)(?:\.\d+)?"""
    private const val CURRENCY_SUFFIX = """(?:\s*(?i:rupees?|rs\.?|inr|/-))?"""

    private val leadingPriceRegex = Regex(
        """^(?:₹|(?i:rs\.?|inr)\s*)\s*(?<amount>$AMOUNT_NUMBER)$CURRENCY_SUFFIX[\s\-:=@]+(?<rest>.+)$""",
    )

    private val trailingPriceRegex = Regex(
        """^(?<rest>.+?)(?:(?:\s+(?i:for|at)\s+|\s+[-:=@]\s+|[:=@]\s*|\s+)(?:(?:₹|(?i:rs\.?|inr))\s*)?|(?:\s*-\s*|\s*)₹)(?<amount>$AMOUNT_NUMBER)$CURRENCY_SUFFIX$""",
    )

    private val quantityUnitRegex = Regex(
        """(?i)(?:^|(?<=\s))(?:(?<wordQty>half|quarter)\s+(?<wordUnit>kilograms?|kilos?|kgs?|millilitres?|milliliters?|litres?|liters?|ltrs?|ltr|lt|l|grams?|gms?|ml|g)|(?<numQty>\d+(?:\.\d+)?)\s*(?<numUnit>kilograms?|kilos?|kgs?|millilitres?|milliliters?|litres?|liters?|ltrs?|ltr|lt|l|grams?|gms?|ml|packets?|pkts?|pieces?|pcs?|packs?|pc|g))(?=\s|$|[-:=@])""",
    )

    private val whitespaceRegex = Regex("""\s+""")
    private val leadingCleanupRegex = Regex("""^(?i:(?:for|at)\s+|[-:=@₹\s]+)+""")
    private val trailingCleanupRegex = Regex("""(?i)(?:\s+(?:for|at|inr|rs\.?)|[\s\-:=@₹]+)+$""")

    fun parse(rawText: String): QuickListParseResult {
        if (rawText.isBlank()) {
            return QuickListParseResult(emptyList(), emptyList())
        }

        val items = mutableListOf<RawBillItem>()
        val unparsedLines = mutableListOf<String>()

        for (rawSegment in rawText.split(segmentSplitRegex)) {
            val segment = rawSegment.trim().replaceFirst(leadingBulletRegex, "").trim()
            if (segment.isEmpty()) continue

            val parsed = parseSegment(segment)
            if (parsed != null) {
                items += parsed
            } else {
                unparsedLines += segment
            }
        }

        return QuickListParseResult(items = items, unparsedLines = unparsedLines)
    }

    private fun parseSegment(segment: String): RawBillItem? {
        val leadingMatch = leadingPriceRegex.matchEntire(segment)
        val priceMatch = leadingMatch ?: trailingPriceRegex.matchEntire(segment) ?: return null

        val cleanedAmount = priceMatch.groups["amount"]?.value?.replace(",", "") ?: return null
        if (Money.parse(cleanedAmount) !is MoneyParseResult.Valid) return null

        val remainder = priceMatch.groups["rest"]?.value?.trim().orEmpty()
        if (remainder.isEmpty()) return null

        val (nameCandidate, quantity, unit) = extractQuantityAndUnit(remainder)
        val name = cleanItemName(nameCandidate)
        if (name.isEmpty()) return null

        return RawBillItem(
            name = name,
            amountInr = cleanedAmount,
            quantity = quantity,
            unit = unit,
        )
    }

    private fun extractQuantityAndUnit(text: String): Triple<String, String, String> {
        val match = quantityUnitRegex.find(text) ?: return Triple(text, "", "")

        val wordQty = match.groups["wordQty"]?.value?.lowercase(Locale.ROOT)
        val rawQty = when (wordQty) {
            "half" -> "0.5"
            "quarter" -> "0.25"
            else -> match.groups["numQty"]?.value ?: return Triple(text, "", "")
        }
        val rawUnit = match.groups["wordUnit"]?.value
            ?: match.groups["numUnit"]?.value
            ?: return Triple(text, "", "")

        val parsedMillis = Quantities.parse(rawQty) ?: return Triple(text, "", "")
        val normalizedUnit = normalizeUnit(rawUnit) ?: return Triple(text, "", "")

        val remaining = buildString {
            append(text.substring(0, match.range.first))
            append(' ')
            append(text.substring(match.range.last + 1))
        }
        return Triple(remaining, Quantities.format(parsedMillis), normalizedUnit)
    }

    private fun normalizeUnit(rawUnit: String): String? =
        when (rawUnit.lowercase(Locale.ROOT)) {
            "kg", "kgs", "kilo", "kilos", "kilogram", "kilograms" -> "kg"
            "g", "gm", "gms", "gram", "grams" -> "g"
            "l", "lt", "ltr", "ltrs", "litre", "litres", "liter", "liters" -> "L"
            "ml", "millilitre", "millilitres", "milliliter", "milliliters" -> "ml"
            "pc", "pcs", "piece", "pieces", "pkt", "pkts", "pack", "packs", "packet", "packets" -> "piece"
            else -> null
        }

    private fun cleanItemName(raw: String): String =
        raw
            .replace(whitespaceRegex, " ")
            .trim()
            .replace(leadingCleanupRegex, "")
            .replace(trailingCleanupRegex, "")
            .replace(whitespaceRegex, " ")
            .trim()
}
