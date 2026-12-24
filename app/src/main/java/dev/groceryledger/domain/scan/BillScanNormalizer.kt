package dev.groceryledger.domain.scan

import dev.groceryledger.domain.model.Categories
import dev.groceryledger.domain.model.Expense
import dev.groceryledger.domain.model.Quantities
import dev.groceryledger.domain.model.QuantityUnit
import dev.groceryledger.domain.money.Money
import dev.groceryledger.domain.money.MoneyParseResult
import dev.groceryledger.domain.suggestion.ItemNames
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.time.format.DateTimeParseException
import java.time.format.ResolverStyle
import java.time.temporal.ChronoField
import java.util.Locale

object BillScanNormalizer {
    const val MAX_ITEM_NAME_LENGTH = 80

    private val whitespace = Regex("""\s+""")
    private val punctuation = Regex("""[-_:/(),.]+""")
    private val trailingCommaSpace = Regex(""",\s*""")

    private val dateFormatters: List<DateTimeFormatter> = listOf(
        strictFormatter("uuuu-M-d"),
        strictFormatter("d/M/uuuu"),
        strictFormatter("d-M-uuuu"),
        DateTimeFormatterBuilder()
            .appendValue(ChronoField.DAY_OF_MONTH, 1, 2, java.time.format.SignStyle.NOT_NEGATIVE)
            .appendLiteral('/')
            .appendValue(ChronoField.MONTH_OF_YEAR, 1, 2, java.time.format.SignStyle.NOT_NEGATIVE)
            .appendLiteral('/')
            .appendValueReduced(ChronoField.YEAR, 2, 2, 2000)
            .toFormatter(Locale.ENGLISH)
            .withResolverStyle(ResolverStyle.STRICT),
        DateTimeFormatterBuilder()
            .parseCaseInsensitive()
            .appendPattern("d MMM uuuu")
            .toFormatter(Locale.ENGLISH)
            .withResolverStyle(ResolverStyle.STRICT),
        DateTimeFormatterBuilder()
            .parseCaseInsensitive()
            .appendPattern("d-MMM-uuuu")
            .toFormatter(Locale.ENGLISH)
            .withResolverStyle(ResolverStyle.STRICT),
    )

    private val exactFeeNames: Set<String> = setOf(
        "delivery fee",
        "delivery charge",
        "delivery charges",
        "free delivery",
        "handling charge",
        "handling charges",
        "handling fee",
        "handling fees",
        "platform fee",
        "platform charge",
        "platform charges",
        "small cart fee",
        "small cart charge",
        "small order fee",
        "small order charge",
        "surge fee",
        "surge charge",
        "high demand fee",
        "late night fee",
        "rain fee",
        "rain surge fee",
        "rain charge",
        "packaging charge",
        "packaging charges",
        "packaging fee",
        "packing charge",
        "packing charges",
        "packing fee",
        "bag fee",
        "bag charge",
        "carry bag fee",
        "carry bag charge",
        "tip",
        "delivery tip",
        "partner tip",
        "driver tip",
        "rider tip",
        "tip for delivery partner",
        "donation",
        "feeding india donation",
        "charity donation",
    )

    private val feeLinePatterns: List<Regex> = listOf(
        Regex(
            """^(delivery|handling|platform|small\s+(cart|order)|surge|rain(\s+surge)?|packaging|packing|carry\s+bag|bag|late\s+night|high\s+demand|convenience|service)\s+(fee|fees|charge|charges)(\s+(incl|inc|with|for|gst|tax|waived|discount|partner|delivery).*)?$""",
        ),
        Regex("""^(tip(\s+for\s+(delivery\s+)?(partner|rider|driver))?|(delivery|partner|rider|driver)\s+tip)$"""),
        Regex("""^(donation|feeding\s+india(\s+donation)?|charity(\s+donation)?)$"""),
    )

    fun normalize(raw: RawBillExtraction, context: BillScanContext): ExtractedBill {
        val (date, dateStatus) = parseDate(raw.dateRaw, context.today)
        val categoryLookup = buildCategoryLookup(context.categories)
        val printedTotalPaise = (Money.parse(raw.printedTotalInr) as? MoneyParseResult.Valid)?.paise

        val normalizedItems = mutableListOf<ExtractedBillItem>()
        val droppedFees = mutableListOf<String>()

        for (item in raw.items) {
            val cleanedName = item.name
                .trim()
                .replace(whitespace, " ")
                .take(MAX_ITEM_NAME_LENGTH)
                .trim()
            if (cleanedName.isEmpty()) continue

            val amountPaise = (Money.parse(item.amountInr) as? MoneyParseResult.Valid)?.paise
                ?: continue

            if (isObviousFeeLine(cleanedName)) {
                droppedFees += cleanedName
                continue
            }

            val parsedQuantity = Quantities.parse(item.quantity)
            val parsedUnit = QuantityUnit.fromId(item.unit)
            val (quantityMilli, unitId) = if (parsedQuantity != null && parsedUnit != null) {
                parsedQuantity to parsedUnit.id
            } else {
                null to null
            }

            val aliasTarget = context.aliases[ItemNames.normalize(cleanedName)]
                ?.trim()
                ?.take(MAX_ITEM_NAME_LENGTH)
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
            val finalName = aliasTarget ?: cleanedName
            val matchedAliasFrom = if (aliasTarget != null && !aliasTarget.equals(cleanedName, ignoreCase = true)) {
                cleanedName
            } else {
                null
            }

            val aiCategory = resolveCategory(item.category, categoryLookup)
            val catalogCategory = context.catalogCategories[ItemNames.normalize(finalName)]
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
            val resolvedCategory = when {
                aliasTarget != null &&
                    catalogCategory != null &&
                    !catalogCategory.equals(Categories.UNCATEGORIZED, ignoreCase = true) -> catalogCategory
                aiCategory == Categories.UNCATEGORIZED -> catalogCategory ?: Categories.UNCATEGORIZED
                else -> aiCategory
            }

            normalizedItems += ExtractedBillItem(
                name = finalName,
                amountPaise = amountPaise,
                quantityMilli = quantityMilli,
                unit = unitId,
                category = resolvedCategory,
                rawName = cleanedName,
                matchedAliasFrom = matchedAliasFrom,
            )
        }

        val baseNote = raw.ignoredFeesNote.trim()
        val ignoredFeesNote = if (droppedFees.isEmpty()) {
            baseNote
        } else {
            val filteredNote = "Filtered: ${droppedFees.joinToString(", ")}"
            if (baseNote.isEmpty()) filteredNote else "$baseNote; $filteredNote"
        }

        return ExtractedBill(
            date = date,
            dateStatus = dateStatus,
            storeName = raw.storeName.trim().replace(whitespace, " "),
            printedTotalPaise = printedTotalPaise,
            ignoredFeesNote = ignoredFeesNote,
            items = normalizedItems,
        )
    }

    fun markDuplicates(
        items: List<ExtractedBillItem>,
        existingEntriesOnDate: List<Expense>,
    ): List<ExtractedBillItem> {
        val existingKeys = existingEntriesOnDate
            .mapTo(hashSetOf()) { ItemNames.normalize(it.name) to it.amountPaise }
        return items.map { item ->
            val key = ItemNames.normalize(item.name) to item.amountPaise
            item.copy(isPossibleDuplicate = key in existingKeys)
        }
    }

    private fun parseDate(rawDate: String, today: LocalDate): Pair<LocalDate, BillDateStatus> {
        val cleaned = rawDate
            .trim()
            .replace(trailingCommaSpace, " ")
            .replace(whitespace, " ")
        if (cleaned.isEmpty()) return today to BillDateStatus.DEFAULTED_TODAY

        val parsed = dateFormatters.firstNotNullOfOrNull { formatter ->
            try {
                LocalDate.parse(cleaned, formatter)
            } catch (_: DateTimeParseException) {
                null
            }
        } ?: return today to BillDateStatus.DEFAULTED_TODAY

        return if (parsed.isAfter(today)) {
            today to BillDateStatus.CLAMPED_FUTURE
        } else {
            parsed to BillDateStatus.EXTRACTED
        }
    }

    private fun buildCategoryLookup(categories: List<String>): Map<String, String> =
        buildMap {
            for (category in categories) {
                val normalized = Categories.normalize(category)
                if (normalized.isEmpty()) continue
                if (normalized.equals(Categories.UNCATEGORIZED, ignoreCase = true)) continue
                putIfAbsent(normalized.lowercase(Locale.ROOT), normalized)
            }
        }

    private fun resolveCategory(rawCategory: String, lookup: Map<String, String>): String {
        val normalized = Categories.normalize(rawCategory)
        if (normalized.isEmpty()) return Categories.UNCATEGORIZED
        if (normalized.equals(Categories.UNCATEGORIZED, ignoreCase = true)) {
            return Categories.UNCATEGORIZED
        }
        return lookup[normalized.lowercase(Locale.ROOT)] ?: Categories.UNCATEGORIZED
    }

    private fun isObviousFeeLine(name: String): Boolean {
        val normalized = name
            .lowercase(Locale.ROOT)
            .replace(punctuation, " ")
            .replace(whitespace, " ")
            .trim()
        if (normalized in exactFeeNames) return true
        return feeLinePatterns.any { it.matches(normalized) }
    }

    private fun strictFormatter(pattern: String): DateTimeFormatter =
        DateTimeFormatter.ofPattern(pattern, Locale.ENGLISH)
            .withResolverStyle(ResolverStyle.STRICT)
}
