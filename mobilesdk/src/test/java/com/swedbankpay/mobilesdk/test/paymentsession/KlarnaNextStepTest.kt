package com.swedbankpay.mobilesdk.test.paymentsession

import android.app.Activity
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nhaarman.mockitokotlin2.mock
import com.swedbankpay.mobilesdk.paymentsession.OperationStep
import com.swedbankpay.mobilesdk.paymentsession.SessionOperationHandler
import com.swedbankpay.mobilesdk.paymentsession.StepInstruction
import com.swedbankpay.mobilesdk.paymentsession.api.model.response.OperationRel
import com.swedbankpay.mobilesdk.paymentsession.api.model.response.PaymentOutputModel
import com.swedbankpay.mobilesdk.paymentsession.exposedmodel.AvailableInstrument
import com.swedbankpay.mobilesdk.paymentsession.exposedmodel.PaymentAttemptInstrument
import com.swedbankpay.mobilesdk.paymentsession.klarna.KlarnaErrorCode
import com.swedbankpay.mobilesdk.paymentsession.klarna.KlarnaOutcome
import com.swedbankpay.mobilesdk.paymentsession.klarna.KlarnaPaymentContract
import com.swedbankpay.mobilesdk.paymentsession.klarna.KlarnaService
import com.swedbankpay.mobilesdk.paymentsession.util.JsonUtil.toPaymentOutputModel
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Verifies the Klarna steps of [SessionOperationHandler.getNextStep] against the Mobile SDK boundary
 * contract (ESY-9014), using the response shapes returned by the Swedbank Pay stage environment.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.P])
class KlarnaNextStepTest {

    private val base = "https://api.example.com/psp/paymentsessions/session"

    @Before
    fun setUp() {
        SessionOperationHandler.clearState()
    }

    private fun session(methods: String) = """
        {
          "operations": [],
          "problem": null,
          "paymentSession": {
            "culture": "sv-SE", "currency": "SEK", "description": "Test", "id": "id",
            "payeeName": "Payee", "settings": null, "urls": null,
            "instrumentModePaymentMethod": null, "paymentMethod": null,
            "methods": [$methods]
          }
        }
    """.trimIndent().toPaymentOutputModel()

    private fun operation(rel: String, next: Boolean, tasks: String = "") = """
        {"rel": "$rel", "method": "POST", "href": "$base/$rel", "next": $next,
         "contentType": "application/json", "tasks": [$tasks]}
    """

    private fun walletSdkTask(clientToken: String = "client-token") = """
        {"rel": "wallet-sdk", "method": null, "href": null, "contentType": null,
         "expects": [{"name": "ClientToken", "type": "string", "value": "$clientToken"}]}
    """

    private fun method(paymentMethod: String, operations: String) =
        """{"paymentMethod": "$paymentMethod", "amount": 500, "operations": [$operations]}"""

    private fun nextStep(
        model: PaymentOutputModel,
        instrument: PaymentAttemptInstrument? = null,
        onClear: () -> Unit = {}
    ): OperationStep? = runBlocking {
        SessionOperationHandler.getNextStep(
            paymentOutputModel = model,
            paymentAttemptInstrument = instrument,
            clearPaymentAttemptInstrument = onClear,
            onProblemOccurred = { _, _ -> }
        )
    }

    private fun nextStep(methods: String, onClear: () -> Unit = {}) =
        nextStep(session(methods), onClear = onClear)

    @Test
    fun klarnaExpandMethodMarksAdapterInstrument() {
        val step = nextStep(
            session(method("Klarna", operation("expand-method", false))),
            instrument = PaymentAttemptInstrument.Klarna(mock<Activity>())
        )

        assertEquals(OperationRel.EXPAND_METHOD, step?.operationRel)
        val body = JSONObject(requireNotNull(step?.data))
        assertEquals("Klarna", body.getString("paymentMethod"))
        assertTrue(body.getBoolean("isAdapterInstrument"))
    }

    @Test
    fun createAssessmentIsPostedAsEmptyObject() {
        var cleared = false
        val step = nextStep(
            method(
                "Klarna",
                operation("abort-payment-attempt", false) + "," + operation("create-assessment", true)
            ),
            onClear = { cleared = true }
        )

        assertEquals(OperationRel.CREATE_ASSESSMENT, step?.operationRel)
        assertEquals("$base/create-assessment", step?.url.toString())
        // No invented instrumentPayload, but a JSON object: an empty body gives HTTP 500 on stage
        assertEquals("{}", step?.data)
        assertTrue(cleared)
    }

    @Test
    fun prepareAuthenticationIsPostedWithoutBody() {
        val step = nextStep(method("Klarna", operation("prepare-authentication", true)))

        assertEquals(OperationRel.PREPARE_AUTHENTICATION, step?.operationRel)
        assertNull(step?.data)
    }

    @Test
    fun walletSdkTaskOnKlarnaLaunchesKlarna() {
        val step = nextStep(
            method("Klarna", operation("accomplish-authentication", true, walletSdkTask()))
        )

        val instruction = step?.instruction
        assertTrue(instruction is StepInstruction.KlarnaStep)
        assertEquals(
            "client-token",
            (instruction as StepInstruction.KlarnaStep).task.expects?.firstOrNull()?.value
        )
    }

    @Test
    fun klarnaWalletSdkTaskIsPresentedOnlyOnce() {
        val methods = method("Klarna", operation("accomplish-authentication", true, walletSdkTask()))

        assertTrue(nextStep(methods)?.instruction is StepInstruction.KlarnaStep)
        assertFalse(nextStep(methods)?.instruction is StepInstruction.KlarnaStep)
    }

    @Test
    fun walletSdkTaskOnGooglePayStillLaunchesGooglePay() {
        val step = nextStep(
            method("GooglePay", operation("attempt-payload", true, walletSdkTask()))
        )

        assertTrue(step?.instruction is StepInstruction.GooglePayStep)
    }

    @Test
    fun accomplishAuthenticationIsTheTaskParentWithoutBody() {
        val model = session(
            method("Klarna", operation("accomplish-authentication", true, walletSdkTask()))
        )
        val task = requireNotNull(
            (nextStep(model)?.instruction as StepInstruction.KlarnaStep).task
        )

        val step = SessionOperationHandler.getOperationStepForAccomplishAuthentication(model, task)

        assertEquals(OperationRel.ACCOMPLISH_AUTHENTICATION, step?.operationRel)
        assertEquals("$base/accomplish-authentication", step?.url.toString())
        assertNull(step?.data)
    }

    @Test
    fun finalizePaymentAttemptIsPostedWithoutBody() {
        val step = nextStep(method("Klarna", operation("finalize-payment-attempt", true)))

        assertEquals(OperationRel.FINALIZE_PAYMENT_ATTEMPT, step?.operationRel)
        assertNull(step?.data)
    }

    @Test
    fun klarnaIsNotOfferedWithoutKlarnaSdk() {
        // The Klarna Mobile SDK is compileOnly, so unit tests run without it like an app that leaves it out
        assertFalse(KlarnaService.isKlarnaSdkAvailable())

        val step = nextStep(method("Swish", "") + "," + method("Klarna", ""))

        val instruction = step?.instruction as StepInstruction.AvailableInstrumentStep
        assertTrue(instruction.availableInstruments.any { it is AvailableInstrument.Swish })
        assertFalse(instruction.availableInstruments.any { it is AvailableInstrument.Klarna })
    }

    @Test
    fun klarnaResultWithoutOutcomeFailsWithShortCode() {
        val result = KlarnaPaymentContract().parseResult(Activity.RESULT_CANCELED, null)

        assertEquals(KlarnaOutcome.FAILED, result.outcome)
        assertEquals(KlarnaErrorCode.NO_OUTCOME, result.errorCode)
    }

    @Test
    fun klarnaSdkErrorCodeUsesTheShortErrorName() {
        assertEquals("KlarnaInvalidClientTokenError", KlarnaErrorCode.sdkError("InvalidClientTokenError"))
    }

    @Test
    fun createAuthorizationIsPostedWithoutBody() {
        val step = nextStep(method("Klarna", operation("create-authorization", true)))

        assertEquals(OperationRel.CREATE_AUTHORIZATION, step?.operationRel)
        assertNull(step?.data)
    }
}
