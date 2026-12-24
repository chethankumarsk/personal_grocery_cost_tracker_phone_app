package dev.groceryledger.domain.scan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QuickListParserTest {

    @Test
    fun returnsEmptyResultForBlankInput() {
        val result = QuickListParser.parse("   \n\t ; ,  ")
        assertTrue(result.items.isEmpty())
        assertTrue(result.unparsedLines.isEmpty())
    }

    @Test
    fun splitsNewlinesSemicolonsAndNonThousandCommas() {
        val input = "Milk 60, Onions 1 kg 45; Dal 1,250\r\nBread 45, Curd 35"
        val result = QuickListParser.parse(input)

        assertTrue(result.unparsedLines.isEmpty())
        assertEquals(
            listOf(
                RawBillItem(name = "Milk", amountInr = "60"),
                RawBillItem(name = "Onions", amountInr = "45", quantity = "1", unit = "kg"),
                RawBillItem(name = "Dal", amountInr = "1250"),
                RawBillItem(name = "Bread", amountInr = "45"),
                RawBillItem(name = "Curd", amountInr = "35"),
            ),
            result.items,
        )
    }

    @Test
    fun stripsLeadingBulletsAndNumberingWithoutBreakingDecimals() {
        val input = """
            - Milk 60
            • Bread 45
            * Coriander 10
            1. Onions 1 kg 45
            2) Eggs 6 pcs @ 48
            1.5L milk 90
            -
            1.
        """.trimIndent()

        val result = QuickListParser.parse(input)

        assertTrue(result.unparsedLines.isEmpty())
        assertEquals(
            listOf(
                RawBillItem(name = "Milk", amountInr = "60"),
                RawBillItem(name = "Bread", amountInr = "45"),
                RawBillItem(name = "Coriander", amountInr = "10"),
                RawBillItem(name = "Onions", amountInr = "45", quantity = "1", unit = "kg"),
                RawBillItem(name = "Eggs", amountInr = "48", quantity = "6", unit = "piece"),
                RawBillItem(name = "milk", amountInr = "90", quantity = "1.5", unit = "L"),
            ),
            result.items,
        )
    }

    @Test
    fun parsesTrailingPriceFormatsAndCurrencyVariants() {
        val input = """
            Milk 60
            Coriander 10
            Tomatoes - ₹40
            Curd: Rs. 35
            Milk 500ml for 30
            Eggs 6 pcs @ 48
            Bread 45 rupees
            Paneer = INR 110
            Rice 1,250.50
            Butter 100g 58.5
            Ghee 500ml for ₹350
            Salt 1kg Rs. 28
            Sugar - 45 rs.
            Oil 1L 160/-
        """.trimIndent()

        val result = QuickListParser.parse(input)

        assertTrue(result.unparsedLines.isEmpty())
        assertEquals(
            listOf(
                RawBillItem(name = "Milk", amountInr = "60"),
                RawBillItem(name = "Coriander", amountInr = "10"),
                RawBillItem(name = "Tomatoes", amountInr = "40"),
                RawBillItem(name = "Curd", amountInr = "35"),
                RawBillItem(name = "Milk", amountInr = "30", quantity = "500", unit = "ml"),
                RawBillItem(name = "Eggs", amountInr = "48", quantity = "6", unit = "piece"),
                RawBillItem(name = "Bread", amountInr = "45"),
                RawBillItem(name = "Paneer", amountInr = "110"),
                RawBillItem(name = "Rice", amountInr = "1250.50"),
                RawBillItem(name = "Butter", amountInr = "58.5", quantity = "100", unit = "g"),
                RawBillItem(name = "Ghee", amountInr = "350", quantity = "500", unit = "ml"),
                RawBillItem(name = "Salt", amountInr = "28", quantity = "1", unit = "kg"),
                RawBillItem(name = "Sugar", amountInr = "45"),
                RawBillItem(name = "Oil", amountInr = "160", quantity = "1", unit = "L"),
            ),
            result.items,
        )
    }

    @Test
    fun parsesLeadingPrices() {
        val input = """
            ₹50 bread
            Rs 60 milk 500 ml
            Rs. 1,250 Atta 10 kg
            INR 45 - curd
            ₹30 for 250g tomatoes
        """.trimIndent()

        val result = QuickListParser.parse(input)

        assertTrue(result.unparsedLines.isEmpty())
        assertEquals(
            listOf(
                RawBillItem(name = "bread", amountInr = "50"),
                RawBillItem(name = "milk", amountInr = "60", quantity = "500", unit = "ml"),
                RawBillItem(name = "Atta", amountInr = "1250", quantity = "10", unit = "kg"),
                RawBillItem(name = "curd", amountInr = "45"),
                RawBillItem(name = "tomatoes", amountInr = "30", quantity = "250", unit = "g"),
            ),
            result.items,
        )
    }

    @Test
    fun normalizesAllUnitSynonymsAndFractionalWords() {
        val input = """
            Rice 2 kgs 140
            Sugar 1 kilo 45
            Dal 1 kilogram 160
            Atta 5 kilograms 250
            Ginger 250 gm 40
            Turmeric 100 gms 35
            Tea 500 gram 220
            Pepper 50 grams 60
            Oil 1 lt 150
            Oil 2 ltr 300
            Oil 3 ltrs 450
            Milk 1.5 liter 90
            Juice 2 liters 240
            Milk 1 litre 60
            Milk 2 litres 120
            Water 500 millilitre 20
            Water 500 millilitres 20
            Water 500 milliliter 20
            Soap 1 pc 35
            Eggs 12 pieces 90
            Noodles 1 pkt 14
            Cookies 2 pkts 60
            Juice 1 pack 110
            Juice 2 packs 220
            Chips 1 packet 20
            Milk 2 packets 64
            Onions half kg 25
            Garlic quarter kg 40
            Milk half litre 32
            Milk half l 32
            Biscuits 2pcs 40
            Onions 1kg 45
            Tea 500g 180
        """.trimIndent()

        val result = QuickListParser.parse(input)

        assertTrue(result.unparsedLines.isEmpty())
        assertEquals(
            listOf(
                RawBillItem("Rice", "140", "2", "kg"),
                RawBillItem("Sugar", "45", "1", "kg"),
                RawBillItem("Dal", "160", "1", "kg"),
                RawBillItem("Atta", "250", "5", "kg"),
                RawBillItem("Ginger", "40", "250", "g"),
                RawBillItem("Turmeric", "35", "100", "g"),
                RawBillItem("Tea", "220", "500", "g"),
                RawBillItem("Pepper", "60", "50", "g"),
                RawBillItem("Oil", "150", "1", "L"),
                RawBillItem("Oil", "300", "2", "L"),
                RawBillItem("Oil", "450", "3", "L"),
                RawBillItem("Milk", "90", "1.5", "L"),
                RawBillItem("Juice", "240", "2", "L"),
                RawBillItem("Milk", "60", "1", "L"),
                RawBillItem("Milk", "120", "2", "L"),
                RawBillItem("Water", "20", "500", "ml"),
                RawBillItem("Water", "20", "500", "ml"),
                RawBillItem("Water", "20", "500", "ml"),
                RawBillItem("Soap", "35", "1", "piece"),
                RawBillItem("Eggs", "90", "12", "piece"),
                RawBillItem("Noodles", "14", "1", "piece"),
                RawBillItem("Cookies", "60", "2", "piece"),
                RawBillItem("Juice", "110", "1", "piece"),
                RawBillItem("Juice", "220", "2", "piece"),
                RawBillItem("Chips", "20", "1", "piece"),
                RawBillItem("Milk", "64", "2", "piece"),
                RawBillItem("Onions", "25", "0.5", "kg"),
                RawBillItem("Garlic", "40", "0.25", "kg"),
                RawBillItem("Milk", "32", "0.5", "L"),
                RawBillItem("Milk", "32", "0.5", "L"),
                RawBillItem("Biscuits", "40", "2", "piece"),
                RawBillItem("Onions", "45", "1", "kg"),
                RawBillItem("Tea", "180", "500", "g"),
            ),
            result.items,
        )
    }

    @Test
    fun keepsWordBoundariesInItemNamesAndCleansSeparators() {
        val input = """
            Green gram 120
            Oat 50
            Pears 80
            2 min noodles 40
            7up 40
            50-50 biscuits 30
            Milk - 500ml - 30
            Curd - 400g = Rs 35
        """.trimIndent()

        val result = QuickListParser.parse(input)

        assertTrue(result.unparsedLines.isEmpty())
        assertEquals(
            listOf(
                RawBillItem(name = "Green gram", amountInr = "120"),
                RawBillItem(name = "Oat", amountInr = "50"),
                RawBillItem(name = "Pears", amountInr = "80"),
                RawBillItem(name = "2 min noodles", amountInr = "40"),
                RawBillItem(name = "7up", amountInr = "40"),
                RawBillItem(name = "50-50 biscuits", amountInr = "30"),
                RawBillItem(name = "Milk", amountInr = "30", quantity = "500", unit = "ml"),
                RawBillItem(name = "Curd", amountInr = "35", quantity = "400", unit = "g"),
            ),
            result.items,
        )
    }

    @Test
    fun collectsUnparsedLinesAndRejectsInvalidZeroNegativeAndTooLargeAmounts() {
        val input = """
            Milk 60
            Milk
            Milk 500ml
            Onions 1 kg
            2 bread
            ₹50
            Rs. 50 -
            123
            Milk 0
            Bread 0.00
            ₹0 curd
            Tomatoes -40
            -50 sugar
            Cheese 12.345
            Gold Rice 1,500,000
            Milk 500ml for
        """.trimIndent()

        val result = QuickListParser.parse(input)

        assertEquals(listOf(RawBillItem(name = "Milk", amountInr = "60")), result.items)
        assertEquals(
            listOf(
                "Milk",
                "Milk 500ml",
                "Onions 1 kg",
                "2 bread",
                "₹50",
                "Rs. 50 -",
                "123",
                "Milk 0",
                "Bread 0.00",
                "₹0 curd",
                "Tomatoes -40",
                "-50 sugar",
                "Cheese 12.345",
                "Gold Rice 1,500,000",
                "Milk 500ml for",
            ),
            result.unparsedLines,
        )
    }

    @Test
    fun dropsInvalidQuantityWhenPriceIsValid() {
        val result = QuickListParser.parse("Milk 0kg 30\nSugar 1.2345 kg 50")

        assertTrue(result.unparsedLines.isEmpty())
        assertEquals(
            listOf(
                RawBillItem(name = "Milk 0kg", amountInr = "30", quantity = "", unit = ""),
                RawBillItem(name = "Sugar 1.2345 kg", amountInr = "50", quantity = "", unit = ""),
            ),
            result.items,
        )
    }
}
