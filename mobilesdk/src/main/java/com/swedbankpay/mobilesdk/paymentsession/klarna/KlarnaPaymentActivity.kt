package com.swedbankpay.mobilesdk.paymentsession.klarna

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ProgressBar
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.klarna.mobile.sdk.api.payments.KlarnaPaymentView
import com.klarna.mobile.sdk.api.payments.KlarnaPaymentViewCallback
import com.klarna.mobile.sdk.api.payments.KlarnaPaymentsSDKError
import com.swedbankpay.mobilesdk.BuildConfig
import com.swedbankpay.mobilesdk.internal.LOG_TAG

/**
 * Runs one Klarna authorization through the Klarna Mobile SDK, without showing the Klarna widget:
 * initialize(clientToken) -> authorize (Klarna's purchase flow) -> finalize when required -> result.
 *
 * The Klarna authorization token is only checked for presence here; it is never returned, logged or
 * sent to Swedbank Pay. Only started by [KlarnaService] after it has checked that the Klarna Mobile SDK
 * is on the classpath.
 */
internal class KlarnaPaymentActivity : AppCompatActivity(), KlarnaPaymentViewCallback {

    companion object {
        const val EXTRA_CLIENT_TOKEN = "com.swedbankpay.mobilesdk.klarna.CLIENT_TOKEN"
        const val EXTRA_RETURN_URL = "com.swedbankpay.mobilesdk.klarna.RETURN_URL"
        const val EXTRA_SESSION_DATA = "com.swedbankpay.mobilesdk.klarna.SESSION_DATA"
        const val EXTRA_OUTCOME = "com.swedbankpay.mobilesdk.klarna.OUTCOME"
        const val EXTRA_ERROR_CODE = "com.swedbankpay.mobilesdk.klarna.ERROR_CODE"

        private const val KLARNA_PAYMENT_CATEGORY = "klarna"
    }

    private var isFinishingWithOutcome = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val clientToken = intent.getStringExtra(EXTRA_CLIENT_TOKEN)
        if (clientToken.isNullOrEmpty()) {
            finishWith(KlarnaOutcome.FAILED, KlarnaErrorCode.INVALID_CLIENT_TOKEN)
            return
        }

        // The merchant shows its own Klarna button, so the Klarna widget is never loaded. The view stays
        // attached (and empty) because Klarna's purchase flow is driven through it.
        val paymentView = KlarnaPaymentView(this, KLARNA_PAYMENT_CATEGORY, this)
        val content = FrameLayout(this).apply {
            addView(
                paymentView,
                FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            )
            addView(
                ProgressBar(this@KlarnaPaymentActivity),
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.CENTER
                )
            )
        }
        setContentView(content)

        // Apps targeting Android 15+ are drawn edge-to-edge: keep the content clear of the system bars
        ViewCompat.setOnApplyWindowInsetsListener(content) { view, windowInsets ->
            val insets = windowInsets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            view.setPadding(insets.left, insets.top, insets.right, insets.bottom)
            WindowInsetsCompat.CONSUMED
        }

        // Dark status and navigation bar icons on the light background
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = true
            isAppearanceLightNavigationBars = true
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                finishWith(KlarnaOutcome.CANCELLED)
            }
        })

        paymentView.initialize(clientToken, intent.getStringExtra(EXTRA_RETURN_URL))
    }

    override fun onInitialized(view: KlarnaPaymentView) {
        // Billing and shipping address from the wallet-sdk task, or null when it has none
        view.authorize(true, intent.getStringExtra(EXTRA_SESSION_DATA))
    }

    override fun onLoaded(view: KlarnaPaymentView) = Unit

    override fun onLoadPaymentReview(view: KlarnaPaymentView, showForm: Boolean) = Unit

    override fun onAuthorized(
        view: KlarnaPaymentView,
        approved: Boolean,
        authToken: String?,
        finalizedRequired: Boolean?
    ) {
        when {
            // Not approved: the payer left or declined in Klarna's flow
            !approved -> finishWith(KlarnaOutcome.CANCELLED)
            authToken.isNullOrEmpty() -> finishWith(KlarnaOutcome.FAILED, KlarnaErrorCode.MISSING_AUTH_TOKEN)
            finalizedRequired == true -> view.finalize(null)
            else -> finishWith(KlarnaOutcome.AUTHORIZED)
        }
    }

    override fun onReauthorized(view: KlarnaPaymentView, approved: Boolean, authToken: String?) =
        Unit

    override fun onFinalized(view: KlarnaPaymentView, approved: Boolean, authToken: String?) {
        when {
            !approved -> finishWith(KlarnaOutcome.CANCELLED)
            authToken.isNullOrEmpty() -> finishWith(KlarnaOutcome.FAILED, KlarnaErrorCode.MISSING_AUTH_TOKEN)
            else -> finishWith(KlarnaOutcome.AUTHORIZED)
        }
    }

    override fun onErrorOccurred(view: KlarnaPaymentView, error: KlarnaPaymentsSDKError) {
        if (BuildConfig.DEBUG) {
            // Klarna's message stays on the device; only the short error name is sent to Swedbank Pay
            Log.d(LOG_TAG, "Klarna error: ${error.name}: ${error.message}")
        }
        finishWith(KlarnaOutcome.FAILED, KlarnaErrorCode.sdkError(error.name))
    }

    /**
     * Reports exactly one outcome; later or duplicate Klarna callbacks are ignored.
     */
    private fun finishWith(outcome: KlarnaOutcome, errorCode: String? = null) {
        if (isFinishingWithOutcome) return
        isFinishingWithOutcome = true

        val data = Intent()
            .putExtra(EXTRA_OUTCOME, outcome.name)
            .putExtra(EXTRA_ERROR_CODE, errorCode)
        setResult(if (outcome == KlarnaOutcome.AUTHORIZED) Activity.RESULT_OK else Activity.RESULT_CANCELED, data)
        finish()
    }
}
