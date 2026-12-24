package dev.groceryledger.data.scan

import dev.groceryledger.domain.model.Categories
import dev.groceryledger.domain.scan.BillMediaPayload
import dev.groceryledger.domain.scan.BillScanContext
import dev.groceryledger.domain.scan.RawBillExtraction
import dev.groceryledger.domain.scan.RawBillItem
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.util.Base64

internal object GeminiBillJson {
    private const val MAX_KNOWN_ITEM_NAMES = 100
    private const val MIME_PDF = "application/pdf"

    private val systemInstruction = """
        You extract purchased grocery and household line items from bills, receipts, and quick-commerce order invoices (such as Blinkit, Zepto, Instamart, or supermarket receipts).
        Extract ONLY actual grocery/household product line items at their final item-level paid price in INR (after item-level discounts, without currency symbols).
        IGNORE delivery fee, handling charge, surge fee, rain fee, small-cart fee, bag/packaging fee, platform fee, convenience fee, tip, donation, GST/tax breakdown lines, subtotals, savings summaries, and grand totals. Briefly mention ignored charges in ignored_fees_note.
        Read the purchase/order date (including Indian formats like DD/MM/YYYY or DD MMM YYYY) and output it as YYYY-MM-DD, or empty string if missing.
        Include store_name and printed_total_inr (plain decimal string without currency symbol) when visible.
        Reuse exact spellings from the provided recent catalog item names when an item is clearly equivalent.
        Assign category strictly from the provided allowed categories list, or "Uncategorized" when unsure.
        Include numeric quantity and unit (one of kg, g, L, ml, piece) only when printed on the line item; otherwise return empty strings.
        Do not invent items or prices. If no grocery items are visible, return an empty items array.
    """.trimIndent()

    private val textSystemInstruction = """
        You extract purchased grocery and household items from short typed or spoken grocery notes, lists, and voice transcripts.
        Extract ONLY actual grocery/household items with their final paid price in INR (plain decimal string without currency symbols).
        Resolve relative or natural dates (such as "today", "yesterday", "last Sunday", or "28 Oct") against Today's date and output date as YYYY-MM-DD, or empty string if no date is mentioned.
        Include store_name and printed_total_inr (plain decimal string without currency symbol) when mentioned.
        IGNORE delivery fee, handling charge, surge fee, rain fee, small-cart fee, bag/packaging fee, platform fee, convenience fee, tip, donation, tax breakdown lines, subtotals, savings summaries, and grand totals. Briefly mention ignored charges in ignored_fees_note.
        Reuse exact spellings from the provided recent catalog item names when an item is clearly equivalent.
        Assign category strictly from the provided allowed categories list, or "Uncategorized" when unsure.
        Include numeric quantity and unit (one of kg, g, L, ml, piece) when mentioned (e.g., "half kg" -> quantity "0.5", unit "kg"); otherwise return empty strings.
        Do not invent items or prices. If no grocery items with prices are present, return an empty items array.
    """.trimIndent()

    fun buildExtractRequestBody(media: BillMediaPayload, context: BillScanContext): String {
        val mediaBlock = buildMediaBlock(media)
        val textBlock = JSONObject()
            .put("type", "text")
            .put("text", buildContextPrompt(context))

        val input = JSONArray()
            .put(mediaBlock)
            .put(textBlock)

        return buildInteractionRequest(
            modelId = context.model.modelId,
            instruction = systemInstruction,
            input = input,
        )
    }

    fun buildTextExtractRequestBody(rawText: String, context: BillScanContext): String {
        val textBlock = JSONObject()
            .put("type", "text")
            .put("text", buildTextContextPrompt(rawText, context))

        val input = JSONArray().put(textBlock)

        return buildInteractionRequest(
            modelId = context.model.modelId,
            instruction = textSystemInstruction,
            input = input,
        )
    }

    private fun buildInteractionRequest(
        modelId: String,
        instruction: String,
        input: JSONArray,
    ): String {
        val responseFormat = JSONObject()
            .put("type", "text")
            .put("mime_type", "application/json")
            .put("schema", buildResponseSchema())

        return JSONObject()
            .put("model", modelId)
            .put("store", false)
            .put("system_instruction", instruction)
            .put("input", input)
            .put("response_format", responseFormat)
            .toString()
    }

    fun parseExtractResponse(responseBody: String): RawBillExtraction {
        val root = JSONObject(responseBody)
        val steps = root.optJSONArray("steps") ?: throw JSONException("Missing steps array")

        var lastModelOutput: JSONObject? = null
        for (index in steps.length() - 1 downTo 0) {
            val step = steps.optJSONObject(index) ?: continue
            if (step.optCleanString("type") == "model_output") {
                lastModelOutput = step
                break
            }
        }
        val modelStep = lastModelOutput ?: throw JSONException("Missing model_output step")
        val content = modelStep.optJSONArray("content") ?: throw JSONException("Missing content array")

        val jsonText = buildString {
            for (index in 0 until content.length()) {
                val block = content.optJSONObject(index) ?: continue
                if (block.optCleanString("type") == "text" && !block.isNull("text")) {
                    append(block.optString("text", ""))
                }
            }
        }.trim()

        if (jsonText.isEmpty()) {
            throw JSONException("Empty model_output text")
        }

        val payload = JSONObject(jsonText)
        if (!payload.has("items") || payload.isNull("items")) {
            throw JSONException("Missing items array")
        }
        val itemsArray = payload.getJSONArray("items")
        val items = mutableListOf<RawBillItem>()
        for (index in 0 until itemsArray.length()) {
            val itemObj = itemsArray.optJSONObject(index) ?: continue
            items += RawBillItem(
                name = itemObj.optCleanString("name"),
                amountInr = itemObj.optCleanString("amount_inr"),
                quantity = itemObj.optCleanString("quantity"),
                unit = itemObj.optCleanString("unit"),
                category = itemObj.optCleanString("category"),
            )
        }

        return RawBillExtraction(
            dateRaw = payload.optCleanString("date"),
            storeName = payload.optCleanString("store_name"),
            printedTotalInr = payload.optCleanString("printed_total_inr"),
            ignoredFeesNote = payload.optCleanString("ignored_fees_note"),
            items = items,
        )
    }

    private fun buildMediaBlock(media: BillMediaPayload): JSONObject {
        val mime = media.mimeType.trim()
        val encoded = Base64.getEncoder().encodeToString(media.bytes)
        return when {
            mime.equals(MIME_PDF, ignoreCase = true) -> JSONObject()
                .put("type", "document")
                .put("data", encoded)
                .put("mime_type", MIME_PDF)

            mime.startsWith("image/", ignoreCase = true) -> JSONObject()
                .put("type", "image")
                .put("data", encoded)
                .put("mime_type", mime)
                .put("resolution", "high")

            else -> throw IllegalArgumentException("Unsupported media MIME type: $mime")
        }
    }

    private fun buildContextPrompt(context: BillScanContext): String = buildString {
        appendContextLines(context)
        append("Extract the bill as JSON matching the response schema.")
    }

    private fun buildTextContextPrompt(rawText: String, context: BillScanContext): String = buildString {
        appendContextLines(context)
        appendLine()
        appendLine("Grocery note:")
        appendLine(rawText.trim())
        appendLine()
        append("Extract the purchased grocery items as JSON matching the response schema.")
    }

    private fun StringBuilder.appendContextLines(context: BillScanContext) {
        val categories = context.categories
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .let { list ->
                if (list.any { it.equals(Categories.UNCATEGORIZED, ignoreCase = true) }) {
                    list
                } else {
                    list + Categories.UNCATEGORIZED
                }
            }
        val knownNames = context.knownItemNames
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .take(MAX_KNOWN_ITEM_NAMES)

        appendLine("Today's date: ${context.today}")
        appendLine("Allowed categories: ${categories.joinToString(", ")}")
        if (knownNames.isNotEmpty()) {
            appendLine("Recent catalog item names: ${knownNames.joinToString(", ")}")
        }
    }

    private fun buildResponseSchema(): JSONObject {
        val unitEnum = JSONArray()
            .put("kg")
            .put("g")
            .put("L")
            .put("ml")
            .put("piece")
            .put("")

        val itemProperties = JSONObject()
            .put("name", JSONObject().put("type", "string"))
            .put("amount_inr", JSONObject().put("type", "string"))
            .put("quantity", JSONObject().put("type", "string"))
            .put("unit", JSONObject().put("type", "string").put("enum", unitEnum))
            .put("category", JSONObject().put("type", "string"))

        val itemSchema = JSONObject()
            .put("type", "object")
            .put("properties", itemProperties)
            .put("required", JSONArray().put("name").put("amount_inr"))

        val rootProperties = JSONObject()
            .put("date", JSONObject().put("type", "string"))
            .put("store_name", JSONObject().put("type", "string"))
            .put("printed_total_inr", JSONObject().put("type", "string"))
            .put("ignored_fees_note", JSONObject().put("type", "string"))
            .put("items", JSONObject().put("type", "array").put("items", itemSchema))

        return JSONObject()
            .put("type", "object")
            .put("properties", rootProperties)
            .put("required", JSONArray().put("items"))
    }

    private fun JSONObject.optCleanString(key: String): String =
        if (isNull(key)) "" else optString(key, "").trim()
}
