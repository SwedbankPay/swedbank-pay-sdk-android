package com.swedbankpay.mobilesdk.paymentsession.api.model.request.util

import android.util.Base64
import com.google.gson.GsonBuilder
import com.swedbankpay.mobilesdk.paymentsession.api.model.request.AdapterInstrumentView
import com.swedbankpay.mobilesdk.paymentsession.api.model.request.AttemptPayload
import com.swedbankpay.mobilesdk.paymentsession.api.model.request.Client
import com.swedbankpay.mobilesdk.paymentsession.api.model.request.ClientMinimum
import com.swedbankpay.mobilesdk.paymentsession.api.model.request.ClientWithType
import com.swedbankpay.mobilesdk.paymentsession.api.model.request.CompleteAuthentication
import com.swedbankpay.mobilesdk.paymentsession.api.model.request.CreateAuthentication
import com.swedbankpay.mobilesdk.paymentsession.api.model.request.CreditCardAttempt
import com.swedbankpay.mobilesdk.paymentsession.api.model.request.CreditCardCustomizePayment
import com.swedbankpay.mobilesdk.paymentsession.api.model.request.CreditCardWitchConsentCustomizePayment
import com.swedbankpay.mobilesdk.paymentsession.api.model.request.CustomizePayment
import com.swedbankpay.mobilesdk.paymentsession.api.model.request.FailPaymentAttempt
import com.swedbankpay.mobilesdk.paymentsession.api.model.request.FailPaymentAttemptProblemType
import com.swedbankpay.mobilesdk.paymentsession.api.model.request.GooglePayAttempt
import com.swedbankpay.mobilesdk.paymentsession.api.model.request.InstrumentView
import com.swedbankpay.mobilesdk.paymentsession.api.model.request.Integration
import com.swedbankpay.mobilesdk.paymentsession.api.model.request.SwishAttempt
import com.swedbankpay.mobilesdk.paymentsession.api.model.response.OperationRel
import com.swedbankpay.mobilesdk.paymentsession.api.model.response.OperationRel.ATTEMPT_PAYLOAD
import com.swedbankpay.mobilesdk.paymentsession.api.model.response.OperationRel.COMPLETE_AUTHENTICATION
import com.swedbankpay.mobilesdk.paymentsession.api.model.response.OperationRel.CREATE_ASSESSMENT
import com.swedbankpay.mobilesdk.paymentsession.api.model.response.OperationRel.CREATE_AUTHENTICATION
import com.swedbankpay.mobilesdk.paymentsession.api.model.response.OperationRel.CUSTOMIZE_PAYMENT
import com.swedbankpay.mobilesdk.paymentsession.api.model.response.OperationRel.EXPAND_METHOD
import com.swedbankpay.mobilesdk.paymentsession.api.model.response.OperationRel.FAIL_PAYMENT_ATTEMPT
import com.swedbankpay.mobilesdk.paymentsession.api.model.response.OperationRel.PREPARE_PAYMENT
import com.swedbankpay.mobilesdk.paymentsession.api.model.response.OperationRel.START_PAYMENT_ATTEMPT
import com.swedbankpay.mobilesdk.paymentsession.exposedmodel.AvailableInstrument
import com.swedbankpay.mobilesdk.paymentsession.exposedmodel.PaymentAttemptInstrument
import com.swedbankpay.mobilesdk.paymentsession.googlepay.model.GooglePayResult

/**
 * [RequestUtil] will get request data for the different [OperationRel]:s
 */
internal object RequestUtil {

    private val gson = GsonBuilder().serializeNulls().create()

    fun OperationRel.getRequestDataIfAny(
        paymentAttemptInstrument: PaymentAttemptInstrument? = null,
        culture: String? = null,
        paymentMethod: String? = null,
        availableInstrument: AvailableInstrument? = null,
        restrictToPaymentMethods: List<String>? = null,
        completionIndicator: String = "N",
        notificationUrl: String = "",
        cRes: String = "",
        googlePayResult: GooglePayResult? = null,
        failPaymentAttempt: FailPaymentAttempt? = null
    ) =
        when (this) {
            PREPARE_PAYMENT -> getIntegrationRequestData()
            START_PAYMENT_ATTEMPT -> getPaymentAttemptDataFor(paymentAttemptInstrument, culture)
            EXPAND_METHOD -> getInstrumentViewsData(paymentAttemptInstrument)
            CREATE_AUTHENTICATION -> getCreateAuthenticationData(
                completionIndicator,
                notificationUrl
            )

            COMPLETE_AUTHENTICATION -> getCompleteAuthenticationData(cRes)
            CUSTOMIZE_PAYMENT -> getCustomizePaymentData(
                paymentAttemptInstrument,
                availableInstrument,
                paymentMethod,
                restrictToPaymentMethods
            )

            ATTEMPT_PAYLOAD -> getAttemptPayloadData(googlePayResult)
            // instrumentPayload is optional and not defined by the contract yet, but the API needs a JSON
            // object: an empty body answers 500 "Value cannot be null. (Parameter 'instance')"
            CREATE_ASSESSMENT -> "{}"
            FAIL_PAYMENT_ATTEMPT -> getFailPaymentAttemptData(
                problemType = failPaymentAttempt?.problemType
                    ?: FailPaymentAttemptProblemType.TECHNICAL_ERROR.identifier,
                errorCode = failPaymentAttempt?.errorCode
            )

            else -> null
        }

    private fun getIntegrationRequestData(): String {
        return Integration(
            integration = "App",
            deviceAcceptedWallets = "GooglePay;ClickToPay",
            browser = RequestDataUtil.getBrowser(),
            client = RequestDataUtil.getClient<Client>(),
            service = RequestDataUtil.getService(),
            presentationSdk = RequestDataUtil.getPresentationSdk()
        ).toJsonString()
    }

    private fun getInstrumentViewsData(instrument: PaymentAttemptInstrument?): String {
        return when (instrument) {
            is PaymentAttemptInstrument.Klarna -> AdapterInstrumentView(
                paymentMethod = instrument.paymentMethod
            ).toJsonString()

            else -> InstrumentView(
                paymentMethod = instrument?.paymentMethod ?: ""
            ).toJsonString()
        }
    }

    private fun getPaymentAttemptDataFor(
        instrument: PaymentAttemptInstrument?,
        culture: String?
    ): String {
        return when (instrument) {
            is PaymentAttemptInstrument.Swish -> SwishAttempt(
                culture = culture,
                client = RequestDataUtil.getClient<ClientWithType>(),
                msisdn = instrument.msisdn
            ).toJsonString()

            is PaymentAttemptInstrument.CreditCard -> CreditCardAttempt(
                culture = culture,
                client = RequestDataUtil.getClient<ClientWithType>(),
                paymentToken = instrument.prefill.paymentToken
            ).toJsonString()

            is PaymentAttemptInstrument.GooglePay -> GooglePayAttempt(
                culture = culture,
                client = RequestDataUtil.getClient<ClientWithType>()
            ).toJsonString()

            else -> ""
        }
    }

    private fun getCreateAuthenticationData(
        completionIndicator: String,
        notificationUrl: String
    ): String {
        return CreateAuthentication(
            methodCompletionIndicator = completionIndicator,
            notificationUrl = notificationUrl,
            requestWindowSize = "FULLSCREEN",
            client = RequestDataUtil.getClient<Client>(),
            browser = RequestDataUtil.getBrowser()
        ).toJsonString()
    }

    private fun getCompleteAuthenticationData(cRes: String): String {
        return CompleteAuthentication(
            cRes = cRes,
            client = RequestDataUtil.getClient<ClientMinimum>()
        ).toJsonString()
    }

    private fun getCustomizePaymentData(
        paymentAttemptInstrument: PaymentAttemptInstrument? = null,
        instrument: AvailableInstrument? = null,
        paymentMethod: String? = null,
        restrictToPaymentMethods: List<String>? = null,
    ): String {
        return when {
            restrictToPaymentMethods != null -> CustomizePayment(
                paymentMethod = null,
                restrictToPaymentMethods = restrictToPaymentMethods.ifEmpty { null }
            ).toJsonString()

            paymentAttemptInstrument is PaymentAttemptInstrument.NewCreditCard -> {
                if (paymentAttemptInstrument.enabledPaymentDetailsConsentCheckbox != null) {
                    CreditCardWitchConsentCustomizePayment(
                        paymentMethod = paymentAttemptInstrument.paymentMethod,
                        hideStoredPaymentOptions = true,
                        showConsentAffirmation = paymentAttemptInstrument.enabledPaymentDetailsConsentCheckbox,
                        restrictToPaymentMethods = null
                    ).toJsonString()
                } else {
                    CreditCardCustomizePayment(
                        paymentMethod = paymentAttemptInstrument.paymentMethod,
                        hideStoredPaymentOptions = true,
                        restrictToPaymentMethods = null
                    ).toJsonString()
                }
            }

            paymentMethod != null -> CustomizePayment(paymentMethod, null).toJsonString()

            instrument != null -> CustomizePayment(instrument.paymentMethod, null).toJsonString()
            else -> CustomizePayment(null, null).toJsonString()
        }
    }

    private fun getAttemptPayloadData(googlePayResult: GooglePayResult?): String {
        return AttemptPayload(
            paymentMethod = "GooglePay",
            paymentPayload = googlePayResult?.paymentMethodData?.tokenizationData?.token?.toBase64(),
        ).toJsonString()
    }

    private fun getFailPaymentAttemptData(problemType: String, errorCode: String?): String {
        return FailPaymentAttempt(
            problemType = problemType,
            errorCode = errorCode
        ).toJsonString()
    }

    fun String.toBase64(): String? = Base64.encodeToString(this.toByteArray(), Base64.NO_WRAP)

    private inline fun <reified T : Any> T.toJsonString(): String = gson.toJson(this, T::class.java)
}

