package com.swedbankpay.mobilesdk.test.paymentsession

import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swedbankpay.mobilesdk.paymentsession.api.model.response.ExpectationModel
import com.swedbankpay.mobilesdk.paymentsession.klarna.KlarnaSessionData
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Verifies the mapping of the wallet-sdk task's Billing<Field> / Shipping<Field> values to
 * Klarna's billing_address / shipping_address, shared with the iOS SDK.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.P])
class KlarnaSessionDataTest {

    private fun expect(name: String, value: String) = ExpectationModel(name, "string", value)

    private fun stageAddress(prefix: String) = listOf(
        expect("${prefix}FirstName", "Testperson-se"),
        expect("${prefix}LastName", "Approved"),
        expect("${prefix}Email", "customer@email.se"),
        expect("${prefix}Msisdn", "+46765260000"),
        expect("${prefix}StreetAddress", "Stårgatan 1"),
        expect("${prefix}ZipCode", "12345"),
        expect("${prefix}City", "Ankeborg"),
        expect("${prefix}CountryCode", "SE")
    )

    @Test
    fun mapsBillingAndShippingFieldsToKlarnaKeys() {
        val sessionData = KlarnaSessionData.from(
            listOf(expect("ClientToken", "token")) + stageAddress("Billing") + stageAddress("Shipping")
        )

        val json = JSONObject(requireNotNull(sessionData))
        for (key in listOf("billing_address", "shipping_address")) {
            val address = json.getJSONObject(key)
            assertEquals("Testperson-se", address.getString("given_name"))
            assertEquals("Approved", address.getString("family_name"))
            assertEquals("customer@email.se", address.getString("email"))
            assertEquals("+46765260000", address.getString("phone"))
            assertEquals("Stårgatan 1", address.getString("street_address"))
            assertEquals("12345", address.getString("postal_code"))
            assertEquals("Ankeborg", address.getString("city"))
            assertEquals("SE", address.getString("country"))
            assertEquals(8, address.length())
        }
        assertEquals(2, json.length())
    }

    @Test
    fun leavesOutEmptyFieldsAndEmptyAddresses() {
        val sessionData = KlarnaSessionData.from(
            listOf(
                expect("BillingFirstName", "Testperson-se"),
                expect("BillingCity", ""),
                expect("ShippingCity", " ")
            )
        )

        val json = JSONObject(requireNotNull(sessionData))
        val billing = json.getJSONObject("billing_address")
        assertEquals("Testperson-se", billing.getString("given_name"))
        assertFalse(billing.has("city"))
        assertFalse(json.has("shipping_address"))
    }

    @Test
    fun noAddressFieldsGivesNoSessionData() {
        assertNull(KlarnaSessionData.from(listOf(expect("ClientToken", "token"))))
    }
}
