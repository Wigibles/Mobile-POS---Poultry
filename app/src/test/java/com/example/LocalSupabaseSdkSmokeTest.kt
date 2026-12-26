package com.example

import com.example.data.Product
import com.example.data.TransactionRecord
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.auth.MemoryCodeVerifierCache
import io.github.jan.supabase.auth.MemorySessionManager
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.providers.builtin.Email
import io.github.jan.supabase.createSupabaseClient
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.rpc
import io.github.jan.supabase.realtime.PostgresAction
import io.github.jan.supabase.realtime.Realtime
import io.github.jan.supabase.realtime.channel
import io.github.jan.supabase.realtime.postgresChangeFlow
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * OPTIONAL end-to-end smoke test of the real supabase-kt SDK against a local Supabase
 * stack. It is skipped unless these env vars are set:
 *
 *   SUPABASE_LOCAL_URL, SUPABASE_LOCAL_ANON_KEY,
 *   SUPABASE_LOCAL_EMAIL, SUPABASE_LOCAL_PASSWORD
 *
 * The user must have the admin role (see build/verify-supabase.mjs for the
 * REST-level tests that cover the whole schema/RLS contract).
 */
class LocalSupabaseSdkSmokeTest {

    @Serializable
    private data class CreateCategoryArgs(@SerialName("p_name") val name: String)

    @Serializable
    private data class CreatedRow(val created: Boolean)

    @Test
    fun sdkWorksAgainstLocalSupabase(): Unit = runBlocking {
        val url = System.getenv("SUPABASE_LOCAL_URL")
        val key = System.getenv("SUPABASE_LOCAL_ANON_KEY")
        val email = System.getenv("SUPABASE_LOCAL_EMAIL")
        val password = System.getenv("SUPABASE_LOCAL_PASSWORD")
        assumeTrue(
            "local Supabase env not set; skipping SDK smoke test",
            !url.isNullOrBlank() && !key.isNullOrBlank() && !email.isNullOrBlank() && !password.isNullOrBlank()
        )

        val client = createSupabaseClient(url!!, key!!) {
            install(Auth) {
                sessionManager = MemorySessionManager()
                codeVerifierCache = MemoryCodeVerifierCache()
                autoLoadFromStorage = false
                alwaysAutoRefresh = false
                enableLifecycleCallbacks = false
            }
            install(Postgrest)
            install(Realtime)
        }

        client.auth.signInWith(Email, redirectUrl = null) {
            this.email = email!!
            this.password = password!!
        }

        val products = client.from("products").select { limit(3) }.decodeList<Product>()
        assertTrue("expected imported products", products.isNotEmpty())
        assertTrue(products.all { it.name.isNotEmpty() })

        val transactions = client.from("transactions").select { limit(1) }.decodeList<TransactionRecord>()
        assertTrue("expected imported transactions", transactions.isNotEmpty())
        assertTrue(transactions.first().totalAmount >= 0.0)

        // Realtime: listen for an INSERT on categories while we create one through an RPC.
        val channel = client.channel("smoke-${System.nanoTime()}")
        val insertFlow = channel.postgresChangeFlow<PostgresAction.Insert>("public") {
            this.table = "categories"
        }
        // Collect the flow FIRST so the callback is registered before the channel joins —
        // it is what adds `postgres_changes` to the join payload (same order as production).
        val awaited = async(start = CoroutineStart.UNDISPATCHED) {
            withTimeout(20_000) { insertFlow.first() }
        }
        withTimeout(15_000) { channel.subscribe(blockUntilSubscribed = true) }
        val categoryName = "SDK smoke ${System.nanoTime()}"
        val created = client.postgrest.rpc("create_category", CreateCategoryArgs(categoryName))
            .decodeSingle<CreatedRow>()
        assertTrue(created.created)
        val event = awaited.await()
        assertTrue("Realtime INSERT payload should contain the new category name",
            event.record.toString().contains(categoryName))
        channel.unsubscribe()
    }
}
