package com.swedbankpay.mobilesdk.test.paymentsession

import com.swedbankpay.mobilesdk.paymentsession.api.model.request.util.RequestDataUtil
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The version sent to the Payment Session API decides which payment methods the backend offers
 * (Klarna from Android 5.0.7), so it must be the whole major.minor.patch.
 */
class SdkVersionNumberTest {

    @Test
    fun keepsTwoDigitParts() {
        assertEquals("5.0.10", RequestDataUtil.versionNumber("5.0.10"))
        assertEquals("5.10.0", RequestDataUtil.versionNumber("5.10.0"))
    }

    @Test
    fun dropsGitAndPreReleaseSuffixes() {
        assertEquals("5.0.8", RequestDataUtil.versionNumber("5.0.8-21-g1c93b23-dirty-SNAPSHOT"))
        assertEquals("5.0.10", RequestDataUtil.versionNumber("5.0.10-alpha"))
    }

    @Test
    fun sendsOtherVersionsAsTheyAre() {
        assertEquals("local", RequestDataUtil.versionNumber("local"))
    }
}
