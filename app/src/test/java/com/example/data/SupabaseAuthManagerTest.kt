package com.example.data

import org.junit.Assert.assertEquals
import org.junit.Test

class SupabaseAuthManagerTest {
    @Test
    fun resolveLoginEmail_mapsPlainUsernameToStaffDomain() {
        assertEquals(
            "maria@${SupabaseAuthManager.STAFF_EMAIL_DOMAIN}",
            SupabaseAuthManager.resolveLoginEmail("  Maria  ")
        )
        assertEquals(
            "cashier_1@${SupabaseAuthManager.STAFF_EMAIL_DOMAIN}",
            SupabaseAuthManager.resolveLoginEmail("cashier_1")
        )
    }

    @Test
    fun resolveLoginEmail_preservesRealEmailAddresses() {
        assertEquals(
            "owner@example.com",
            SupabaseAuthManager.resolveLoginEmail("  Owner@Example.com ")
        )
    }

    @Test
    fun resolveLoginEmail_returnsBlankForEmptyInput() {
        assertEquals("", SupabaseAuthManager.resolveLoginEmail("   "))
    }
}
