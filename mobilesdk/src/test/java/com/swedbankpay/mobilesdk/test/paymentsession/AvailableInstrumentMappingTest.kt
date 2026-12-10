package com.swedbankpay.mobilesdk.test.paymentsession

import com.google.gson.GsonBuilder
import com.google.gson.reflect.TypeToken
import com.swedbankpay.mobilesdk.paymentsession.api.model.response.KlarnaMethodModel
import com.swedbankpay.mobilesdk.paymentsession.api.model.response.MethodBaseModel
import com.swedbankpay.mobilesdk.paymentsession.api.model.response.PaymentMethod
import com.swedbankpay.mobilesdk.paymentsession.api.model.response.WebBasedMethodModel
import com.swedbankpay.mobilesdk.paymentsession.exposedmodel.AvailableInstrument
import com.swedbankpay.mobilesdk.paymentsession.exposedmodel.mapper.toAvailableInstrument
import com.swedbankpay.mobilesdk.paymentsession.util.gson.InstrumentDeserializer
import com.swedbankpay.mobilesdk.paymentsession.util.gson.MethodBaseModelDeserializer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Verifies how payment session methods are deserialized and exposed as available instruments
 */
class AvailableInstrumentMappingTest {

    private val gson = GsonBuilder()
        .registerTypeAdapter(MethodBaseModel::class.java, MethodBaseModelDeserializer())
        .registerTypeAdapter(PaymentMethod::class.java, InstrumentDeserializer())
        .create()

    private fun parseMethod(paymentMethod: String): MethodBaseModel {
        val json = """[{"paymentMethod":"$paymentMethod","operations":[]}]"""
        val type = object : TypeToken<List<MethodBaseModel>>() {}.type
        return gson.fromJson<List<MethodBaseModel>>(json, type).single()
    }

    @Test
    fun klarnaIsDeserializedAsKlarnaMethod() {
        val method = parseMethod("Klarna")

        assertTrue(method is KlarnaMethodModel)
        assertEquals(PaymentMethod.Klarna("Klarna"), method.paymentMethod)
    }

    @Test
    fun klarnaIsExposedAsKlarnaInstrument() {
        assertEquals(
            AvailableInstrument.Klarna(paymentMethod = "Klarna"),
            parseMethod("Klarna").toAvailableInstrument()
        )
    }

    @Test
    fun unknownMethodIsStillExposedAsWebBased() {
        val method = parseMethod("Trustly")

        assertTrue(method is WebBasedMethodModel)
        assertEquals(PaymentMethod.WebBased("Trustly"), method.paymentMethod)
        assertEquals(
            AvailableInstrument.WebBased(paymentMethod = "Trustly"),
            method.toAvailableInstrument()
        )
    }
}
