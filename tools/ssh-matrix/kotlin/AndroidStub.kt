// JVM stubs so the production SSH sources compile and run
// off-device unchanged. Only the Android surface the SSH
// code touches is stubbed: Build.VERSION.SDK_INT (settable
// via -Dnitrogen.sdk=27 to exercise the pre-API-29 ALPN
// reflection path), AppLog, CrashLog, TunnelStatus and the
// profile-icon default constant.
package android.os

object Build {
    object VERSION {
        @JvmField
        val SDK_INT: Int =
            System.getProperty("nitrogen.sdk", "29").toInt()
    }
}
