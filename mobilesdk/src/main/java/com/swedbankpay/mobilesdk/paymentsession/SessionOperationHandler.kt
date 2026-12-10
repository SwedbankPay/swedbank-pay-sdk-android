package com.swedbankpay.mobilesdk.paymentsession

import android.content.Context
import com.swedbankpay.mobilesdk.paymentsession.api.PaymentSessionAPIConstants
import com.swedbankpay.mobilesdk.paymentsession.api.model.request.FailPaymentAttempt
import com.swedbankpay.mobilesdk.paymentsession.api.model.request.util.RequestUtil.getRequestDataIfAny
import com.swedbankpay.mobilesdk.paymentsession.api.model.response.IntegrationTask
import com.swedbankpay.mobilesdk.paymentsession.api.model.response.IntegrationTaskRel
import com.swedbankpay.mobilesdk.paymentsession.api.model.response.KlarnaMethodModel
import com.swedbankpay.mobilesdk.paymentsession.api.model.response.MethodBaseModel
import com.swedbankpay.mobilesdk.paymentsession.api.model.response.OperationOutputModel
import com.swedbankpay.mobilesdk.paymentsession.api.model.response.OperationRel
import com.swedbankpay.mobilesdk.paymentsession.api.model.response.PaymentOutputModel
import com.swedbankpay.mobilesdk.paymentsession.api.model.response.ProblemDetails
import com.swedbankpay.mobilesdk.paymentsession.api.model.response.RequestMethod
import com.swedbankpay.mobilesdk.paymentsession.api.model.response.getStringValueFor
import com.swedbankpay.mobilesdk.paymentsession.api.model.response.getValueFor
import com.swedbankpay.mobilesdk.paymentsession.exposedmodel.AvailableInstrument
import com.swedbankpay.mobilesdk.paymentsession.exposedmodel.PaymentAttemptInstrument
import com.swedbankpay.mobilesdk.paymentsession.exposedmodel.SwedbankPayPaymentSessionSDKControllerMode
import com.swedbankpay.mobilesdk.paymentsession.exposedmodel.instrumentModeRequired
import com.swedbankpay.mobilesdk.paymentsession.exposedmodel.mapper.toAvailableInstrument
import com.swedbankpay.mobilesdk.paymentsession.exposedmodel.mapper.toSemiColonSeparatedString
import com.swedbankpay.mobilesdk.paymentsession.exposedmodel.toInstrument
import com.swedbankpay.mobilesdk.paymentsession.googlepay.model.GooglePayResult
import com.swedbankpay.mobilesdk.paymentsession.klarna.KlarnaService
import com.swedbankpay.mobilesdk.paymentsession.sca.ScaMethodService
import com.swedbankpay.mobilesdk.paymentsession.util.extension.safeLet
import java.net.URL

internal object SessionOperationHandler {

    private val alreadyUsedProblemUrls: MutableList<String> = mutableListOf()
    private val alreadyUsedSwishUrls: MutableList<String> = mutableListOf()
    private val scaMethodRequestDataPerformed: MutableMap<String?, String> = mutableMapOf()
    private val scaRedirectDataPerformed: MutableMap<String, String> = mutableMapOf()
    private var hasShownAvailableInstruments: Boolean = false
    private val launchedKlarnaClientTokens: MutableSet<String> = mutableSetOf()

    /**
     * This method will figure out what the next step in the payment session will be
     *
     * @param paymentOutputModel Current payment model
     * @param paymentAttemptInstrument Chosen [PaymentAttemptInstrument] for the payment.
     * @param sdkControllerMode Chosen [SwedbankPayPaymentSessionSDKControllerMode] for the payment.
     * @param currentContext Context to be used in various places
     * @param clearPaymentAttemptInstrument Callback to clear payment attempt instrument
     * @param onProblemOccurred Callback to send problem without interrupting session logic
     */
    suspend fun getNextStep(
        paymentOutputModel: PaymentOutputModel?,
        paymentAttemptInstrument: PaymentAttemptInstrument? = null,
        sdkControllerMode: SwedbankPayPaymentSessionSDKControllerMode? = null,
        currentContext: Context? = null,
        clearPaymentAttemptInstrument: () -> Unit,
        onProblemOccurred: (ProblemDetails, Boolean) -> Unit
    ): OperationStep? {

        var hasShowedError = false

        if (paymentOutputModel == null) {
            return OperationStep(
                instruction = StepInstruction.SessionNotFound
            )
        }

        // Extract every operation we have on the session object
        var operations: List<OperationOutputModel> =
            paymentOutputModel.operations.filterNotNull() +
                    paymentOutputModel.paymentSession.allMethodOperations

        // If we find a problem that we haven't used return it. Otherwise just acknowledge it and
        // add it to the instructions without informing the merchant app
        if (paymentOutputModel.problem != null) {
            val problemOperation = paymentOutputModel.problem.operation
            if (problemOperation?.rel == OperationRel.ACKNOWLEDGE_FAILED_ATTEMPT) {
                if (problemOperation.href != null) {
                    if (!alreadyUsedProblemUrls.contains(problemOperation.href)) {
                        hasShowedError = true
                        alreadyUsedProblemUrls.add(problemOperation.href)
                        onProblemOccurred.invoke(paymentOutputModel.problem, true)
                    } else {
                        onProblemOccurred.invoke(paymentOutputModel.problem, false)
                    }
                }
            }
        }

        // If we find a operation where next is true use that
        val op = operations.firstOrNull { it.next == true }
        if (op != null) {
            operations = listOf(op)
        }

        // Search for OperationRel.PREPARE_PAYMENT
        val preparePayment =
            operations.firstOrNull { it.rel == OperationRel.PREPARE_PAYMENT }
        if (preparePayment != null) {
            // Initial state of payment session, run preparePayment operation
            return OperationStep(
                requestMethod = preparePayment.method,
                url = URL(preparePayment.href),
                operationRel = preparePayment.rel,
                data = preparePayment.rel?.getRequestDataIfAny(
                    culture = paymentOutputModel.paymentSession.culture
                )
            )
        }

        // CUSTOMIZE_PAYMENT
        val customizePayment =
            paymentOutputModel.operations.filterNotNull()
                .firstOrNull { it.rel == OperationRel.CUSTOMIZE_PAYMENT }

        paymentAttemptInstrument?.let { attemptInstrument ->
            if (customizePayment != null && ((paymentOutputModel.paymentSession.instrumentModePaymentMethod != null
                        && paymentOutputModel.paymentSession.instrumentModePaymentMethod != paymentAttemptInstrument.paymentMethod) || !paymentOutputModel.paymentSession.allPaymentMethods.contains(
                    attemptInstrument.paymentMethod
                ))
            ) {
                // Resetting Instrument Mode session to Menu Mode (instrumentModePaymentMethod set to null),
                // if new payment attempt is made with an instrument other than the current
                // Instrument Mode instrument or with an instrument not in the list of methods (restricted menu)
                return OperationStep(
                    requestMethod = customizePayment.method,
                    url = URL(customizePayment.href),
                    operationRel = customizePayment.rel,
                    data = customizePayment.rel?.getRequestDataIfAny()
                )
            }

            if (customizePayment != null && attemptInstrument.instrumentModeRequired() && (paymentOutputModel.paymentSession.instrumentModePaymentMethod == null || paymentOutputModel.paymentSession.instrumentModePaymentMethod != attemptInstrument.paymentMethod)
            ) {
                // Switching to Instrument Mode from Menu Mode session (instrumentModePaymentMethod set to null) or from Instrument Mode with other instrument, if new payment attempt is made with an Instrument Mode required instrument (newCreditCard)
                return OperationStep(
                    requestMethod = customizePayment.method,
                    url = URL(customizePayment.href),
                    operationRel = customizePayment.rel,
                    data = customizePayment.rel?.getRequestDataIfAny(
                        paymentAttemptInstrument = attemptInstrument
                    )
                )
            }

            if (paymentAttemptInstrument.instrumentModeRequired() && paymentOutputModel.paymentSession.instrumentModePaymentMethod == paymentAttemptInstrument.paymentMethod
            ) {
                // Session is in Instrument Mode, and the set instrument is matching payment attempt, time to create a web based view and send to the merchant app
                clearPaymentAttemptInstrument.invoke()
                return OperationStep(
                    instruction = StepInstruction.CreatePaymentFragmentStep
                )
            }
        }


        sdkControllerMode?.let { mode ->
            if (customizePayment != null && mode is SwedbankPayPaymentSessionSDKControllerMode.InstrumentMode && (paymentOutputModel.paymentSession.instrumentModePaymentMethod == null
                        || paymentOutputModel.paymentSession.instrumentModePaymentMethod != mode.instrument.paymentMethod)
            ) {
                // Switching to Instrument Mode from Menu Mode session (instrumentModePaymentMethod set to nul) or from Instrument Mode with other instrument, if a SDK view controller is requested in instrument mode
                return OperationStep(
                    requestMethod = customizePayment.method,
                    url = URL(customizePayment.href),
                    operationRel = customizePayment.rel,
                    data = customizePayment.rel?.getRequestDataIfAny(
                        availableInstrument = mode.instrument
                    )
                )
            }

            if (mode is SwedbankPayPaymentSessionSDKControllerMode.InstrumentMode && paymentOutputModel.paymentSession.instrumentModePaymentMethod == mode.instrument.paymentMethod
            ) {
                // Session is in Instrument Mode, and the set SDK view controller mode is matching the instrument, time to create a web based view and send to the merchant app
                return OperationStep(
                    instruction = StepInstruction.CreatePaymentFragmentStep
                )
            }

            if (customizePayment != null && mode is SwedbankPayPaymentSessionSDKControllerMode.Menu && (paymentOutputModel.paymentSession.instrumentModePaymentMethod != null
                        || paymentOutputModel.paymentSession.restrictedToInstruments?.sorted()
                        != mode.restrictedToInstruments?.map { it.paymentMethod }
                    ?.sorted())
            ) {
                // Switching to Menu Mode with potential list of restricted instruments from Instrument Mode or when  list of restricted instruments doesn't match (different list of instruments)
                return OperationStep(
                    requestMethod = customizePayment.method,
                    url = URL(customizePayment.href),
                    operationRel = customizePayment.rel,
                    data = customizePayment.rel?.getRequestDataIfAny(
                        restrictToPaymentMethods = mode.restrictedToInstruments?.map { it.paymentMethod }
                    )
                )
            }

            if (mode is SwedbankPayPaymentSessionSDKControllerMode.Menu && paymentOutputModel.paymentSession.instrumentModePaymentMethod == null && paymentOutputModel.paymentSession.restrictedToInstruments?.sorted() == mode.restrictedToInstruments?.map { it.paymentMethod }
                    ?.sorted()
            ) {
                // Session is in Menu Mode, and the list of restricted instruments match the set SDK view controller mode, time to create a web based view and send to the merchant app
                return OperationStep(
                    instruction = StepInstruction.CreatePaymentFragmentStep
                )
            }
        }

        // Search for OperationRel.START_PAYMENT_ATTEMPT
        val startPaymentAttempt =
            paymentOutputModel.paymentSession.methods
                ?.firstOrNull { it?.paymentMethod == paymentAttemptInstrument?.toInstrument() }
                ?.operations
                ?.firstOrNull { it?.rel == OperationRel.START_PAYMENT_ATTEMPT }

        if (startPaymentAttempt != null) {
            // We have a startPaymentAttempt and it's matching the set instrument, time to make a payment attempt
            clearPaymentAttemptInstrument.invoke()
            return OperationStep(
                requestMethod = startPaymentAttempt.method,
                url = URL(startPaymentAttempt.href),
                operationRel = startPaymentAttempt.rel,
                data = startPaymentAttempt.rel?.getRequestDataIfAny(
                    paymentAttemptInstrument,
                    paymentOutputModel.paymentSession.culture
                )
            )
        }

        // Search for OperationRel.CREATE_ASSESSMENT (native adapter instrument, after expand-method)
        val createAssessment =
            operations.firstOrNull { it.rel == OperationRel.CREATE_ASSESSMENT }

        if (createAssessment != null) {
            // The payment attempt has been created by expand-method, so the instrument is consumed here,
            // like it is for startPaymentAttempt
            clearPaymentAttemptInstrument.invoke()
            return OperationStep(
                requestMethod = createAssessment.method,
                url = URL(createAssessment.href),
                operationRel = createAssessment.rel,
                data = createAssessment.rel?.getRequestDataIfAny()
            )
        }

        // Search for OperationRel.PREPARE_AUTHENTICATION (native adapter instrument, after create-assessment)
        val prepareAuthentication =
            operations.firstOrNull { it.rel == OperationRel.PREPARE_AUTHENTICATION }

        if (prepareAuthentication != null) {
            return OperationStep(
                requestMethod = prepareAuthentication.method,
                url = URL(prepareAuthentication.href),
                operationRel = prepareAuthentication.rel
            )
        }

        // Search for OperationRel.CREATE_AUTHORIZATION (native adapter instrument, after accomplish-authentication)
        val createAuthorization =
            operations.firstOrNull { it.rel == OperationRel.CREATE_AUTHORIZATION }

        if (createAuthorization != null) {
            return OperationStep(
                requestMethod = createAuthorization.method,
                url = URL(createAuthorization.href),
                operationRel = createAuthorization.rel
            )
        }

        // Search for OperationRel.FINALIZE_PAYMENT_ATTEMPT (native adapter instrument, after create-authorization).
        // Not in the ESY-9014 contract yet; seen on stage with the session already Paid. Sent without a body.
        val finalizePaymentAttempt =
            operations.firstOrNull { it.rel == OperationRel.FINALIZE_PAYMENT_ATTEMPT }

        if (finalizePaymentAttempt != null) {
            return OperationStep(
                requestMethod = finalizePaymentAttempt.method,
                url = URL(finalizePaymentAttempt.href),
                operationRel = finalizePaymentAttempt.rel
            )
        }

        // Search for IntegrationTaskRel.LAUNCH_CLIENT_APP
        val launchClientApp = operations.flatMap { it.tasks ?: listOf() }
            .firstOrNull { task -> task?.rel == IntegrationTaskRel.LAUNCH_CLIENT_APP }

        if (launchClientApp != null && !alreadyUsedSwishUrls.contains(launchClientApp.href) && launchClientApp.href != null) {
            // We have an active launchClientApp task, and the contained URL isn't in the list of already launched Client App URLs, launch the external app on the device

            alreadyUsedSwishUrls.add(launchClientApp.href)
            return OperationStep(
                instruction = StepInstruction.LaunchClientAppStep(launchClientApp.href),
                integrationRel = IntegrationTaskRel.LAUNCH_CLIENT_APP
            )
        }

        // Search for IntegrationTaskRel.SCA_METHOD_REQUEST
        val scaMethodRequest = operations.flatMap { it.tasks ?: listOf() }
            .firstOrNull { task -> task?.rel == IntegrationTaskRel.SCA_METHOD_REQUEST }

        if (scaMethodRequest != null
            && scaMethodRequest.expects?.any { it?.value in scaMethodRequestDataPerformed.keys } == false
        ) {
            // We have an active scaMethodRequest task and we haven't loaded the Method Request URL before (as identified by threeDSMethodData value as key), load the SCA Method Request in the "invisible web view"

            val completionIndicator = ScaMethodService.loadScaMethodRequest(
                task = scaMethodRequest,
                localStartContext = currentContext
            )

            scaMethodRequestDataPerformed[scaMethodRequest.getExpectValuesFor(
                PaymentSessionAPIConstants.THREE_DS_METHOD_DATA
            )?.value as String?] =
                completionIndicator

            return OperationStep(
                integrationRel = IntegrationTaskRel.SCA_METHOD_REQUEST,
                instruction = StepInstruction.OverrideApiCall(paymentOutputModel)
            )
        }

        // Search for OperationRel.CREATE_AUTHENTICATION
        val createAuth =
            operations.firstOrNull { it.rel == OperationRel.CREATE_AUTHENTICATION }

        val createAuthExpectationModel = createAuth?.tasks
            ?.firstOrNull { it?.rel == IntegrationTaskRel.SCA_METHOD_REQUEST }
            ?.getExpectValuesFor(PaymentSessionAPIConstants.THREE_DS_METHOD_DATA)

        val allowedToExecuteCreateAuthWithSCA =
            createAuthExpectationModel?.value in scaMethodRequestDataPerformed.keys

        if (createAuth != null
            && !createAuth.expects.isNullOrEmpty()
            && createAuthExpectationModel != null
            && allowedToExecuteCreateAuthWithSCA
        ) {
            // We have loaded the Method Request URL in the "invisible web view" before (as identified by threeDSMethodData value as key), so we can use the result and run the createAuthentication operation

            (createAuth.expects.getValueFor(PaymentSessionAPIConstants.TRAMPOLINE_NOTIFICATION_URL)
                    as String?)?.let { notificationUrl ->
                return OperationStep(
                    requestMethod = createAuth.method,
                    url = URL(createAuth.href),
                    operationRel = createAuth.rel,
                    data = createAuth.rel?.getRequestDataIfAny(
                        culture = paymentOutputModel.paymentSession.culture,
                        completionIndicator = scaMethodRequestDataPerformed[createAuthExpectationModel.value]
                            ?: "U",
                        notificationUrl = notificationUrl
                    )
                )
            } ?: kotlin.run {
                return OperationStep(
                    instruction = StepInstruction.InternalError
                )
            }
        } else if (createAuth != null
            && !createAuth.expects.isNullOrEmpty()
        ) {
            // The Session API has already provided us with a pre-defined Method Completion Indicator, so we take that and run the createAuthentication operation

            val trampolineNotificationUrl =
                createAuth.expects.getValueFor(PaymentSessionAPIConstants.TRAMPOLINE_NOTIFICATION_URL) as String?
            val methodCompletionIndicator =
                createAuth.expects.getValueFor(PaymentSessionAPIConstants.METHOD_COMPLETION_INDICATOR) as String?

            safeLet(
                trampolineNotificationUrl,
                methodCompletionIndicator
            ) { notificationUrl, completionIndicator ->
                return OperationStep(
                    requestMethod = createAuth.method,
                    url = URL(createAuth.href),
                    operationRel = createAuth.rel,
                    data = createAuth.rel?.getRequestDataIfAny(
                        culture = paymentOutputModel.paymentSession.culture,
                        completionIndicator = completionIndicator,
                        notificationUrl = notificationUrl
                    )
                )
            } ?: kotlin.run {
                return OperationStep(
                    instruction = StepInstruction.InternalError
                )
            }
        } else if (createAuth != null) {
            // We didn't have a result from a loaded Method Request URL, and we didn't get a pre-defined Method Completion Indicator, so we will have to send in the Unknown (U) indicator

            val trampolineNotificationUrl =
                createAuth.expects?.getValueFor(PaymentSessionAPIConstants.TRAMPOLINE_NOTIFICATION_URL) as String?

            trampolineNotificationUrl?.let { notificationUrl ->
                return OperationStep(
                    requestMethod = createAuth.method,
                    url = URL(createAuth.href),
                    operationRel = createAuth.rel,
                    data = createAuth.rel?.getRequestDataIfAny(
                        culture = paymentOutputModel.paymentSession.culture,
                        completionIndicator = "U",
                        notificationUrl = notificationUrl
                    )
                )
            } ?: kotlin.run {
                return OperationStep(
                    instruction = StepInstruction.InternalError
                )
            }
        }

        // Search for IntegrationTaskRel.SCA_REDIRECT
        val scaRedirect = operations.flatMap { it.tasks ?: listOf() }
            .firstOrNull { task -> task?.rel == IntegrationTaskRel.SCA_REDIRECT }

        if (scaRedirect != null
            && scaRedirect.expects?.any { it?.value in scaRedirectDataPerformed.keys } == false
        ) {
            // We have an active scaRedirect task, and the 3D secure page hasn't been shown to the user yet (as identified by creq as key), tell the merchant app to show a 3D Secure Fragment
            return OperationStep(
                instruction = StepInstruction.ScaRedirectStep(scaRedirect)
            )
        }

        // Search for OperationRel.COMPLETE_AUTHENTICATION
        val completeAuth =
            operations.firstOrNull { it.rel == OperationRel.COMPLETE_AUTHENTICATION }

        val completeAuthExpectationModel = completeAuth?.tasks
            ?.firstOrNull { it?.rel == IntegrationTaskRel.SCA_REDIRECT }
            ?.getExpectValuesFor(PaymentSessionAPIConstants.CREQ)

        val allowedToExecuteCompleteAuth =
            completeAuthExpectationModel?.value in scaRedirectDataPerformed.keys

        if (completeAuth != null
            && completeAuthExpectationModel != null
            && allowedToExecuteCompleteAuth
        ) {
            // We have an active scaRedirect task, and the 3D secure page has been shown to the user (as identified by creq as key), run the completeAuthentication operation with the result

            return OperationStep(
                requestMethod = completeAuth.method,
                url = URL(completeAuth.href),
                operationRel = completeAuth.rel,
                data = completeAuth.rel?.getRequestDataIfAny(
                    culture = paymentOutputModel.paymentSession.culture,
                    cRes = scaRedirectDataPerformed[completeAuthExpectationModel.value] ?: ""
                )
            )
        }

        // Search for IntegrationTaskRel.WALLET_SDK (Google Pay or Klarna)
        val walletSdk = operations.flatMap { it.tasks ?: listOf() }
            .firstOrNull { task -> task?.rel == IntegrationTaskRel.WALLET_SDK }

        if (walletSdk != null) {
            // We have an active walletSdk task. The method owning the task decides which wallet SDK to launch locally on the device
            val walletSdkMethod = paymentOutputModel.paymentSession.methods
                ?.firstOrNull { method ->
                    method?.operations?.any { it?.tasks?.contains(walletSdk) == true } == true
                }

            if (walletSdkMethod !is KlarnaMethodModel) {
                return OperationStep(
                    instruction = StepInstruction.GooglePayStep(walletSdk)
                )
            }

            // A Klarna wallet-sdk task is presented once per ClientToken; a repeated sighting
            // (refetch, duplicate response) must not open Klarna again
            val clientToken = walletSdk.expects?.filterNotNull()
                ?.getStringValueFor(PaymentSessionAPIConstants.KLARNA_CLIENT_TOKEN)
            if (clientToken == null || launchedKlarnaClientTokens.add(clientToken)) {
                return OperationStep(
                    instruction = StepInstruction.KlarnaStep(walletSdk)
                )
            }
        }

        // Search for OperationRel.REDIRECT_PAYER
        val redirectPayer =
            operations.firstOrNull { it.rel == OperationRel.REDIRECT_PAYER }
        if (redirectPayer?.href != null) {
            // We have a redirectPayer operation, this means the payment session has ended and we can look at the URL to determine the result
            clearPaymentAttemptInstrument.invoke()
            return OperationStep(
                instruction = StepInstruction.PaymentSessionCompleted(redirectPayer.href)
            )
        }

        if (paymentAttemptInstrument != null) {
            val paymentAttemptInstrumentOperation = paymentOutputModel.paymentSession.methods
                ?.firstOrNull { it?.paymentMethod == paymentAttemptInstrument.toInstrument() }
                ?.operations
                ?.firstOrNull {
                    it?.rel == OperationRel.EXPAND_METHOD
                            || it?.rel == OperationRel.START_PAYMENT_ATTEMPT
                }

            if (paymentAttemptInstrumentOperation != null) {
                // We have a method matching the set instrument, and it has one of the three supported method operations (expandMethod, startPaymentAttempt or getPayment)

                return OperationStep(
                    requestMethod = paymentAttemptInstrumentOperation.method,
                    url = URL(paymentAttemptInstrumentOperation.href),
                    operationRel = paymentAttemptInstrumentOperation.rel,
                    data = paymentAttemptInstrumentOperation.rel?.getRequestDataIfAny(
                        paymentAttemptInstrument,
                        paymentOutputModel.paymentSession.culture
                    )
                )
            }
        }

        if (!hasShownAvailableInstruments) {
            // No process has been initiated above, and we haven't sent the available instruments to the merchant app for this session yet, so send the list and wait for action

            val availableMethods = arrayListOf<MethodBaseModel>()

            if (!paymentOutputModel.paymentSession.methods.isNullOrEmpty()) {
                paymentOutputModel.paymentSession.methods.forEach { method ->
                    // Klarna is only offered when the app includes the Klarna Mobile SDK
                    if (method != null && (method !is KlarnaMethodModel || KlarnaService.isKlarnaSdkAvailable())) {
                        availableMethods.add(method)
                    }
                }

                val availableInstruments: MutableList<AvailableInstrument> =
                    availableMethods.map { it.toAvailableInstrument() }.toMutableList()

                if (availableInstruments.any { it is AvailableInstrument.CreditCard }) {
                    availableInstruments.add(AvailableInstrument.NewCreditCard("NewCreditCard"))
                }

                hasShownAvailableInstruments = true

                return OperationStep(
                    instruction = StepInstruction
                        .AvailableInstrumentStep(
                            availableInstruments = availableInstruments,
                            availableInstrumentsForLogging = availableMethods.toSemiColonSeparatedString()
                        )
                )
            }
        }

        // Search for OperationRel.GET_PAYMENT
        val getPayment = operations.firstOrNull { it.rel == OperationRel.GET_PAYMENT }
        if (getPayment != null) {
            // We're told to simply fetch the session again, wait until polling and fetch the session, running the session operation handling once again

            return OperationStep(
                requestMethod = getPayment.method,
                url = URL(getPayment.href),
                operationRel = getPayment.rel,
                data = getPayment.rel?.getRequestDataIfAny(
                    culture = paymentOutputModel.paymentSession.culture
                ),
                delayRequestDuration = 2000
            )
        }


        if (!hasShowedError) {
            return OperationStep(
                instruction = StepInstruction.StepNotFound
            )
        }


        return null
    }

    fun getOperationStepForAbortPayment(paymentOutputModel: PaymentOutputModel): OperationStep? {
        val abortPayment = paymentOutputModel.operations.firstOrNull {
            it?.rel == OperationRel.ABORT_PAYMENT
        }

        return if (abortPayment != null) {
            OperationStep(
                requestMethod = abortPayment.method,
                url = URL(abortPayment.href),
                operationRel = abortPayment.rel
            )
        } else {
            return null
        }
    }

    fun getOperationStepForAttemptPayload(
        paymentOutputModel: PaymentOutputModel,
        googlePayResult: GooglePayResult
    ): OperationStep? {
        val attemptPayload =
            paymentOutputModel.paymentSession.allMethodOperations.firstOrNull {
                it.rel == OperationRel.ATTEMPT_PAYLOAD
            }

        return if (attemptPayload != null) {
            OperationStep(
                requestMethod = attemptPayload.method,
                url = URL(attemptPayload.href),
                operationRel = attemptPayload.rel,
                data = attemptPayload.rel?.getRequestDataIfAny(googlePayResult = googlePayResult)
            )
        } else {
            null
        }
    }

    /**
     * The parent 'accomplish-authentication' of a completed Klarna wallet-sdk task. Sent without a body:
     * the Klarna authorization token stays on the device.
     */
    fun getOperationStepForAccomplishAuthentication(
        paymentOutputModel: PaymentOutputModel,
        walletSdkTask: IntegrationTask
    ): OperationStep? {
        val accomplishAuthentication =
            paymentOutputModel.paymentSession.allMethodOperations.firstOrNull {
                it.rel == OperationRel.ACCOMPLISH_AUTHENTICATION && it.tasks?.contains(walletSdkTask) == true
            }

        return accomplishAuthentication?.let {
            OperationStep(
                requestMethod = it.method,
                url = URL(it.href),
                operationRel = it.rel
            )
        }
    }

    fun getOperationStepForFailPaymentAttempt(
        paymentOutputModel: PaymentOutputModel,
        failPaymentAttempt: FailPaymentAttempt
    ): OperationStep? {
        val failPaymentAttemptOperation =
            paymentOutputModel.paymentSession.allMethodOperations.firstOrNull {
                it.rel == OperationRel.FAIL_PAYMENT_ATTEMPT
            }

        return if (failPaymentAttemptOperation != null) {
            OperationStep(
                requestMethod = failPaymentAttemptOperation.method,
                url = URL(failPaymentAttemptOperation.href),
                operationRel = failPaymentAttemptOperation.rel,
                data = failPaymentAttemptOperation.rel?.getRequestDataIfAny(failPaymentAttempt = failPaymentAttempt)
            )
        } else {
            null
        }

    }

    fun getBeaconUrl(paymentOutputModel: PaymentOutputModel?): String? =
        paymentOutputModel?.operations?.firstOrNull {
            it?.rel == OperationRel.EVENT_LOGGING
        }?.href

    fun scaRedirectComplete(cReq: String, cRes: String) {
        scaRedirectDataPerformed[cReq] = cRes
    }

    fun clearState() {
        alreadyUsedSwishUrls.clear()
        alreadyUsedProblemUrls.clear()
        hasShownAvailableInstruments = false
        scaMethodRequestDataPerformed.clear()
        scaRedirectDataPerformed.clear()
        launchedKlarnaClientTokens.clear()
    }
}


internal sealed class StepInstruction(
    val waitForAction: Boolean = false,
) {
    class AvailableInstrumentStep(
        val availableInstruments: List<AvailableInstrument>,
        val availableInstrumentsForLogging: String
    ) :
        StepInstruction(true)

    class LaunchClientAppStep(val href: String) : StepInstruction(true)

    object CreatePaymentFragmentStep : StepInstruction(true)

    class ScaRedirectStep(val task: IntegrationTask) : StepInstruction(true)

    class GooglePayStep(val task: IntegrationTask) : StepInstruction(true)

    class KlarnaStep(val task: IntegrationTask) : StepInstruction(true)

    class PaymentSessionCompleted(val url: String) : StepInstruction(true)

    object StepNotFound : StepInstruction(true)

    object SessionNotFound : StepInstruction(true)

    object InternalError : StepInstruction(true)

    class OverrideApiCall(
        val paymentOutputModel: PaymentOutputModel
    ) : StepInstruction(false)

}

/**
 * This class holds what the next step will be in the payment session
 */
internal data class OperationStep(
    val requestMethod: RequestMethod? = RequestMethod.GET,
    val url: URL? = null,
    val operationRel: OperationRel? = null,
    val integrationRel: IntegrationTaskRel? = null,
    val data: String? = null,
    val instruction: StepInstruction? = null,
    val delayRequestDuration: Long = 0,
)