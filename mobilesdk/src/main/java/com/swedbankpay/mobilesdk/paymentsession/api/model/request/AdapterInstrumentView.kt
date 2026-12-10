package com.swedbankpay.mobilesdk.paymentsession.api.model.request

import androidx.annotation.Keep
import com.google.gson.annotations.SerializedName

/**
 * Body for 'expand-method' on a native adapter instrument (Klarna).
 * The contract requires `isAdapterInstrument: true` next to the payment method.
 */
@Keep
internal data class AdapterInstrumentView(
    @SerializedName("paymentMethod")
    val paymentMethod: String,
    @SerializedName("isAdapterInstrument")
    val isAdapterInstrument: Boolean = true
)
