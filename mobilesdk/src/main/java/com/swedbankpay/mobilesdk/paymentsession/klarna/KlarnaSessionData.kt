package com.swedbankpay.mobilesdk.paymentsession.klarna

import com.swedbankpay.mobilesdk.paymentsession.api.model.response.ExpectationModel
import com.swedbankpay.mobilesdk.paymentsession.api.model.response.getStringValueFor
import org.json.JSONObject

/**
 * Builds the Klarna Payments session data passed to authorize from the wallet-sdk task's
 * Billing<Field> and Shipping<Field> values, as billing_address and shipping_address.
 * Same mapping as the iOS SDK.
 *
 * Empty or missing fields are left out, an address with no fields is left out, and with
 * neither address there is no session data. The data is personal: never log it.
 */
internal object KlarnaSessionData {

    private const val BILLING_PREFIX = "Billing"
    private const val SHIPPING_PREFIX = "Shipping"

    /** Swedbank Pay field name (after the prefix) to Klarna address key */
    private val ADDRESS_FIELDS = listOf(
        "FirstName" to "given_name",
        "LastName" to "family_name",
        "Email" to "email",
        "Msisdn" to "phone",
        "StreetAddress" to "street_address",
        "ZipCode" to "postal_code",
        "City" to "city",
        "CountryCode" to "country"
    )

    fun from(expects: List<ExpectationModel>): String? {
        val sessionData = JSONObject()
        address(expects, BILLING_PREFIX)?.let { sessionData.put("billing_address", it) }
        address(expects, SHIPPING_PREFIX)?.let { sessionData.put("shipping_address", it) }
        return if (sessionData.length() == 0) null else sessionData.toString()
    }

    private fun address(expects: List<ExpectationModel>, prefix: String): JSONObject? {
        val address = JSONObject()
        for ((field, klarnaKey) in ADDRESS_FIELDS) {
            val value = expects.getStringValueFor(prefix + field)
            if (!value.isNullOrBlank()) address.put(klarnaKey, value)
        }
        return if (address.length() == 0) null else address
    }
}
