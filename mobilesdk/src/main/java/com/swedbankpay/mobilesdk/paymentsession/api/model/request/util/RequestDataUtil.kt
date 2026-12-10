package com.swedbankpay.mobilesdk.paymentsession.api.model.request.util

import android.content.res.Resources
import android.util.DisplayMetrics
import com.swedbankpay.mobilesdk.BuildConfig
import com.swedbankpay.mobilesdk.paymentsession.api.model.request.Browser
import com.swedbankpay.mobilesdk.paymentsession.api.model.request.Client
import com.swedbankpay.mobilesdk.paymentsession.api.model.request.ClientMinimum
import com.swedbankpay.mobilesdk.paymentsession.api.model.request.ClientWithType
import com.swedbankpay.mobilesdk.paymentsession.api.model.request.PresentationSdk
import com.swedbankpay.mobilesdk.paymentsession.api.model.request.Service
import org.threeten.bp.ZonedDateTime
import org.threeten.bp.format.DateTimeFormatter
import org.threeten.bp.format.DateTimeFormatterBuilder
import java.net.NetworkInterface
import java.util.*
import java.util.concurrent.TimeUnit

internal object RequestDataUtil {

    const val SDK_NAME = "SwedbankPaySDK-Android"

    inline fun <reified T> getClient(): T {
        return when (T::class) {
            Client::class -> Client(
                userAgent = "${SDK_NAME}/${getVersion()}",
                screenHeight = getPhoneSize().heightPixels,
                screenWidth = getPhoneSize().widthPixels,
                screenColorDepth = 24,
            ) as T

            ClientWithType::class -> ClientWithType(
                userAgent = "${SDK_NAME}/${getVersion()}",
                screenHeight = getPhoneSize().heightPixels,
                screenWidth = getPhoneSize().widthPixels,
                screenColorDepth = 24,
                clientType = "Native"
            ) as T

            ClientMinimum::class -> ClientMinimum(
                userAgent = "${SDK_NAME}/${getVersion()}",
            ) as T

            else -> throw IllegalStateException("Type must be of Client, ClientWithType or ClientMinimum")
        }
    }

    fun getBrowser() = Browser(
        acceptHeader = "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,image/apng,*/*;q=0.8,application/signed-exchange;v=b3;q=0.7",
        language = getLanguage(),
        timeZoneOffset = getTimeZoneOffsetInMinutes(),
        javascriptEnabled = true
    )

    fun getService() = Service(
        name = SDK_NAME,
        version = getVersion()
    )

    fun getPresentationSdk() = PresentationSdk(
        name = "Android",
        version = getVersion()
    )

    /**
     * Get IP address from first non-localhost interface
     * @return  address or empty string
     */
    private fun getIPAddress(): String {
        try {
            val interfaces = Collections.list(NetworkInterface.getNetworkInterfaces())
            for (intf in interfaces) {
                val addresses = Collections.list(intf.inetAddresses)
                for (address in addresses) {
                    if (!address.isLoopbackAddress && !address.isLinkLocalAddress) {
                        val hostAddress = address.hostAddress
                        val delimiter = hostAddress?.indexOf('%') //
                        delimiter?.let {
                            return if (it < 0) {
                                hostAddress
                            } else {
                                hostAddress.substring(0, delimiter)
                            }
                        }
                    }
                }
            }
        } catch (e: java.lang.Exception) {
            return ""
        }
        return ""
    }

    private fun getTimeZoneOffsetInMinutes(): Int {
        val mCalendar: Calendar = GregorianCalendar()
        val mTimeZone: TimeZone = mCalendar.timeZone

        // Get the timezone offset with the function getRawOffset and add the daylight savings
        val mGMTOffset: Int =
            mTimeZone.rawOffset + (if (mTimeZone.inDaylightTime(Date())) mTimeZone.dstSavings else 0)

        // Return the converted offset to minutes
        return TimeUnit.MINUTES.convert(mGMTOffset.toLong(), TimeUnit.MILLISECONDS).toInt()
    }

    // 2024-09-25T16:46:46.923+02:00
    fun nowAsIsoString(): String {
        val now = ZonedDateTime.now()

        val dateTimeFormatter: DateTimeFormatter? = DateTimeFormatterBuilder()
            .appendPattern("yyyy-MM-dd'T'HH:mm:ss.SSS")
            .appendOffset("+HH:MM", "")
            .toFormatter()
        return now.format(dateTimeFormatter)
    }


    private fun getPhoneSize(): DisplayMetrics = Resources.getSystem().displayMetrics

    private fun getVersion() = versionNumber(BuildConfig.SDK_VERSION)

    private val VERSION_NUMBER = Regex("""^\d+\.\d+\.\d+""")

    /**
     * The major.minor.patch part of the SDK version, without git or pre-release suffixes
     * (5.0.8-21-g1c93b23-SNAPSHOT -> 5.0.8, 5.0.10 -> 5.0.10). The backend offers some payment methods
     * (Klarna) only from certain versions, so the number must never be cut short.
     * A version without that pattern (e.g. "local" outside git) is sent as it is.
     */
    internal fun versionNumber(sdkVersion: String): String =
        VERSION_NUMBER.find(sdkVersion)?.value ?: sdkVersion

    private fun getLanguage() = Locale.getDefault().toLanguageTag()
}