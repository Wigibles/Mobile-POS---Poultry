package com.example

import com.example.data.CashOutEntry
import com.example.data.Product
import com.example.data.ProductVariation
import com.example.data.TransactionItem
import com.example.data.TransactionRecord
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards the Supabase column mapping. PostgREST returns snake_case columns plus audit
 * columns the app entities don't model (created_at, created_by, client_uuid, …), so
 * unknown keys must be ignored and nullable/defaulted fields must survive a round trip.
 */
class SupabaseSerializationTest {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Test
    fun productDecodesSnakeCaseAndIgnoresAuditColumns() {
        val raw = """
            [
              {"id":7,"name":"Broiler","category":"Feeds","supply_count":12.5,
               "image_uri":null,"created_at":"2026-12-25T00:00:00Z","updated_at":"2026-12-25T00:00:00Z"}
            ]
        """.trimIndent()

        val rows = json.decodeFromString(ListSerializer(Product.serializer()), raw)

        assertEquals(1, rows.size)
        assertEquals(7, rows[0].id)
        assertEquals("Broiler", rows[0].name)
        assertEquals(12.5, rows[0].supplyCount!!, 0.0)
        assertNull(rows[0].imageUri)
    }

    @Test
    fun variationDecodesProductIdAndMultiplierDefaults() {
        val raw = """[{"id":4,"product_id":7,"name":"per kilo","price":100.0,"multiplier":1.0}]"""
        val rows = json.decodeFromString(ListSerializer(ProductVariation.serializer()), raw)

        assertEquals(7, rows[0].productId)
        assertEquals(100.0, rows[0].price, 0.0)
        assertEquals(1.0, rows[0].multiplier, 0.0)
    }

    @Test
    fun transactionDecodesSettledTimestampAndUnknownColumns() {
        val raw = """
            [
              {"id":42,"client_uuid":"00000000-0000-0000-0000-000000000042","customer_name":"Mang Juan",
               "timestamp":1790000000000,"status":"PAID","subtotal":200.0,"tax":0.0,"discount":0.0,
               "total_amount":200.0,"settled_timestamp":1790000005000,"created_at":"2026-12-25T00:00:00Z",
               "created_by":"00000000-0000-0000-0000-000000000001"}
            ]
        """.trimIndent()

        val rows = json.decodeFromString(ListSerializer(TransactionRecord.serializer()), raw)

        assertEquals(42, rows[0].id)
        assertEquals("Mang Juan", rows[0].customerName)
        assertEquals(1790000000000L, rows[0].timestamp)
        assertEquals(200.0, rows[0].totalAmount, 0.0)
        assertEquals(1790000005000L, rows[0].settledTimestamp)
    }

    @Test
    fun transactionItemRoundTripKeepsSnakeCaseColumnNames() {
        val item = TransactionItem(
            id = 9,
            transactionId = 42,
            productId = 7,
            productName = "Broiler",
            variationName = "per kilo",
            price = 100.0,
            quantity = 2.0,
            multiplier = 1.0
        )
        val encoded = json.encodeToString(ListSerializer(TransactionItem.serializer()), listOf(item))

        // The payload sent to PostgREST / cached in Room must use the SQL column names.
        assertTrue(encoded, encoded.contains("\"transaction_id\":42"))
        assertTrue(encoded, encoded.contains("\"product_name\":\"Broiler\""))
        assertTrue(encoded, encoded.contains("\"variation_name\":\"per kilo\""))
        assertEquals(listOf(item), json.decodeFromString(ListSerializer(TransactionItem.serializer()), encoded))
    }

    @Test
    fun cashOutRoundTripHandlesNullNote() {
        val entry = CashOutEntry(id = 3, cashierName = "Maria", amount = 50.0, note = null)
        val encoded = json.encodeToString(CashOutEntry.serializer(), entry)
        val decoded = json.decodeFromString(CashOutEntry.serializer(), encoded)

        assertEquals(entry, decoded)
        assertNull(decoded.note)
        assertTrue(encoded, encoded.contains("\"cashier_name\":\"Maria\""))
    }
}
