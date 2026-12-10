package com.swedbankpay.mobilesdk.paymentsession.klarna

import android.app.Activity
import android.content.Context
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContract

/**
 * Outcome of the Klarna view. The Klarna authorization token is not part of it: it stays on the device.
 */
internal enum class KlarnaOutcome {
    /** Approved, token present and any required finalization complete */
    AUTHORIZED,

    /** The payer left the Klarna view, or Klarna did not approve */
    CANCELLED,

    /** Missing token, setup problem or Klarna error */
    FAILED
}

internal data class KlarnaResult(
    val outcome: KlarnaOutcome,
    /** One of [KlarnaErrorCode], sent to Swedbank Pay with fail-payment-attempt */
    val errorCode: String? = null
)

/**
 * The errorCode values sent to Swedbank Pay when a Klarna attempt fails. Short codes only, never a provider
 * message or a token. The codes shared with the iOS SDK must stay spelled the same.
 */
internal object KlarnaErrorCode {
    /** The Klarna Mobile SDK is not in the app (same on iOS) */
    const val NOT_AVAILABLE = "KlarnaNotAvailable"

    /** The wallet-sdk task has no ClientToken (same on iOS) */
    const val INVALID_CLIENT_TOKEN = "KlarnaInvalidClientToken"

    /** Klarna approved without an authorization token (same on iOS) */
    const val MISSING_AUTH_TOKEN = "KlarnaMissingAuthToken"

    /** No activity to show the Klarna view from (Android only) */
    const val NO_ACTIVITY = "KlarnaNoActivity"

    /** The activity can't launch the Klarna view: not a ComponentActivity (Android only) */
    const val UNSUPPORTED_ACTIVITY = "KlarnaUnsupportedActivity"

    /** The Klarna view ended without a result, e.g. the system closed it (Android only) */
    const val NO_OUTCOME = "KlarnaNoOutcome"

    /** An error reported by the Klarna Mobile SDK, by its short error name (same on iOS) */
    fun sdkError(errorName: String) = "Klarna$errorName"
}

internal data class KlarnaPaymentInput(
    val clientToken: String,
    val returnUrl: String?,
    /** Billing and shipping address JSON for authorize, see [KlarnaSessionData] */
    val sessionData: String?
)

/**
 * Launches Klarna Payments through the Klarna Mobile SDK.
 *
 * The Klarna Mobile SDK is a compileOnly dependency of this SDK, so the merchant app must
 * include it to use Klarna. [isKlarnaSdkAvailable] checks that before anything Klarna is loaded.
 */
internal object KlarnaService {

    private const val KLARNA_PAYMENT_VIEW_CLASS =
        "com.klarna.mobile.sdk.api.payments.KlarnaPaymentView"

    fun isKlarnaSdkAvailable(): Boolean = try {
        Class.forName(KLARNA_PAYMENT_VIEW_CLASS)
        true
    } catch (e: ClassNotFoundException) {
        false
    }

    fun launchKlarna(
        input: KlarnaPaymentInput,
        activity: Activity,
        onKlarnaResult: (KlarnaResult) -> Unit
    ) {
        if (activity !is ComponentActivity) {
            onKlarnaResult(KlarnaResult(KlarnaOutcome.FAILED, KlarnaErrorCode.UNSUPPORTED_ACTIVITY))
            return
        }

        lateinit var launcher: ActivityResultLauncher<KlarnaPaymentInput>
        launcher = activity.activityResultRegistry.register(
            "Klarna",
            KlarnaPaymentContract()
        ) { result ->
            launcher.unregister()
            onKlarnaResult(result)
        }
        launcher.launch(input)
    }
}

internal class KlarnaPaymentContract : ActivityResultContract<KlarnaPaymentInput, KlarnaResult>() {

    override fun createIntent(context: Context, input: KlarnaPaymentInput): Intent =
        Intent(context, KlarnaPaymentActivity::class.java)
            .putExtra(KlarnaPaymentActivity.EXTRA_CLIENT_TOKEN, input.clientToken)
            .putExtra(KlarnaPaymentActivity.EXTRA_RETURN_URL, input.returnUrl)
            .putExtra(KlarnaPaymentActivity.EXTRA_SESSION_DATA, input.sessionData)

    override fun parseResult(resultCode: Int, intent: Intent?): KlarnaResult {
        val outcome = intent?.getStringExtra(KlarnaPaymentActivity.EXTRA_OUTCOME)
            ?.let { name -> KlarnaOutcome.values().firstOrNull { it.name == name } }
            // The activity ended without reporting an outcome, e.g. it was killed by the system
            ?: return KlarnaResult(KlarnaOutcome.FAILED, KlarnaErrorCode.NO_OUTCOME)
        return KlarnaResult(
            outcome = outcome,
            errorCode = intent.getStringExtra(KlarnaPaymentActivity.EXTRA_ERROR_CODE)
        )
    }
}
