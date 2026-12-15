# Nitrogen Tunnel
# Engine diagnostics/logs are reached reflectively (see EngineDiagnostics.kt)
-keep class mobile.Mobile { public static java.lang.String diagnostics(); public static java.lang.String logs(); }
