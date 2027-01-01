package com.trigco.nitrogen.core

/**
 * Subscription body formats beyond base64/plain share links
 * (3x-ui slice): Xray JSON (3x-ui JSON output: one config or
 * an array of configs, each with remarks + outbounds), SIP008
 * (Shadowsocks JSON) and Clash/Mihomo YAML `proxies:`.
 *
 * Everything converts to a canonical share link (or, for Xray
 * JSON, a single-outbound JSON config the existing
 * [XrayConfig.parseJsonLink] extracts), so connect / ping /
 * favourite / locked-delivery paths stay one code path.
 * Unsupported proxy types (tuic, anytls, snell, mieru, ssh,
 * mtproto…) are counted as skipped, never guessed.
 *
 * No org.json here: it is a stub in JVM unit tests, and a
 * subscription body is untrusted input — the small parsers
 * below are bounded (caller caps body size / server count)
 * and never log (links carry secrets).
 */
internal object XraySubscriptionFormats {

    // ---- minimal JSON parser (objects/arrays/strings/numbers) ----

    class JsonParser(private val text: String) {
        private var i = 0

        fun parse(): Any? {
            val v = value()
            ws()
            return if (i >= text.length) v else null
        }

        private fun ws() {
            while (i < text.length && text[i] in " \t\r\n") i++
        }

        private fun value(): Any? {
            ws()
            if (i >= text.length) return null
            return when (text[i]) {
                '{' -> obj()
                '[' -> arr()
                '"' -> str()
                't' -> lit("true", true)
                'f' -> lit("false", false)
                'n' -> lit("null", null)
                else -> num()
            }
        }

        private fun lit(word: String, v: Any?): Any? {
            if (!text.startsWith(word, i)) return null
            i += word.length
            return v
        }

        private fun obj(): Map<String, Any?>? {
            i++ // {
            val out = LinkedHashMap<String, Any?>()
            ws()
            if (i < text.length && text[i] == '}') {
                i++; return out
            }
            while (i < text.length) {
                ws()
                val key = str() ?: return null
                ws()
                if (i >= text.length || text[i] != ':') return null
                i++
                out[key] = value()
                ws()
                if (i < text.length && text[i] == ',') {
                    i++; continue
                }
                if (i < text.length && text[i] == '}') {
                    i++; return out
                }
                return null
            }
            return null
        }

        private fun arr(): List<Any?>? {
            i++ // [
            val out = ArrayList<Any?>()
            ws()
            if (i < text.length && text[i] == ']') {
                i++; return out
            }
            while (i < text.length) {
                out += value()
                ws()
                if (i < text.length && text[i] == ',') {
                    i++; continue
                }
                if (i < text.length && text[i] == ']') {
                    i++; return out
                }
                return null
            }
            return null
        }

        private fun str(): String? {
            if (i >= text.length || text[i] != '"') return null
            i++
            val sb = StringBuilder()
            while (i < text.length) {
                val c = text[i++]
                when {
                    c == '"' -> return sb.toString()
                    c == '\\' && i < text.length -> {
                        when (val e = text[i++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (i + 4 > text.length) return null
                                val hex = text.substring(i, i + 4)
                                val code = hex.toIntOrNull(16)
                                    ?: return null
                                sb.append(code.toChar())
                                i += 4
                            }
                            else -> sb.append(e)
                        }
                    }
                    else -> sb.append(c)
                }
            }
            return null
        }

        private fun num(): Double? {
            val start = i
            while (i < text.length &&
                text[i] in "-+0123456789.eE"
            ) i++
            return text.substring(start, i).toDoubleOrNull()
        }
    }

    fun toJson(v: Any?): String = when (v) {
        null -> "null"
        is String -> "\"" + v.replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\n", "\\n").replace("\r", "\\r")
            .replace("\t", "\\t") + "\""
        is Boolean -> v.toString()
        is Double -> if (v == v.toLong().toDouble()) {
            v.toLong().toString()
        } else {
            v.toString()
        }
        is Map<*, *> -> v.entries.joinToString(
            ",", "{", "}",
        ) { (k, value) -> "${toJson(k.toString())}:${toJson(value)}" }
        is List<*> -> v.joinToString(",", "[", "]") { toJson(it) }
        else -> toJson(v.toString())
    }

    @Suppress("UNCHECKED_CAST")
    private fun asMap(v: Any?): Map<String, Any?>? =
        v as? Map<String, Any?>

    private fun Map<String, Any?>.s(vararg keys: String): String {
        for (k in keys) {
            val v = this[k] ?: continue
            val text = when (v) {
                is List<*> -> v.joinToString(",") { it.toString() }
                is Double -> if (v == v.toLong().toDouble()) {
                    v.toLong().toString()
                } else {
                    v.toString()
                }
                else -> v.toString()
            }.trim()
            if (text.isNotEmpty() && text != "null") return text
        }
        return ""
    }

    private fun Map<String, Any?>.i(vararg keys: String): Int =
        s(*keys).toDoubleOrNull()?.toInt() ?: 0

    private fun enc(v: String): String =
        java.net.URLEncoder.encode(v, "UTF-8")
            .replace("+", "%20")

    private fun query(params: Map<String, String>): String {
        val parts = params.entries
            .filter { it.value.isNotBlank() }
            .map { "${it.key}=${enc(it.value)}" }
        return if (parts.isEmpty()) "" else "?" + parts.joinToString("&")
    }

    private fun frag(name: String): String =
        if (name.isBlank()) "" else "#" + enc(name)

    private fun hostPort(host: String, port: Int): String =
        if (host.contains(':') && !host.startsWith("[")) {
            "[$host]:$port"
        } else {
            "$host:$port"
        }

    // ---- JSON bodies: 3x-ui JSON + SIP008 ----

    /** Converted (name, protocol, host, port, link) rows. */
    data class Row(
        val name: String,
        val protocol: String,
        val host: String,
        val port: Int,
        val link: String,
    )

    private val SUPPORTED = setOf(
        "vless", "vmess", "trojan", "shadowsocks",
        "hysteria", "socks", "http", "wireguard",
    )

    fun parseJsonBody(text: String): Pair<List<Row>, Int>? {
        val root = try {
            JsonParser(text).parse()
        } catch (_: Exception) {
            null
        } ?: return null
        val rows = ArrayList<Row>()
        var skipped = 0

        fun sip008(servers: List<Any?>) {
            for (entry in servers) {
                val m = asMap(entry)
                if (m == null) {
                    skipped++; continue
                }
                val host = m.s("server")
                val port = m.i("server_port", "port")
                val method = m.s("method")
                val password = m.s("password")
                val plugin = m.s("plugin")
                if (host.isBlank() || port !in 1..65535 ||
                    method.isBlank() || password.isBlank() ||
                    plugin.isNotBlank()
                ) {
                    // SIP008 plugin (obfs/v2ray-plugin) has no
                    // core equivalent here — named skip.
                    skipped++; continue
                }
                val userInfo = java.util.Base64.getUrlEncoder()
                    .withoutPadding().encodeToString(
                        "$method:$password"
                            .toByteArray(Charsets.UTF_8),
                    )
                val name = m.s("remarks", "name")
                rows += Row(
                    name, "shadowsocks", host, port,
                    "ss://$userInfo@${hostPort(host, port)}" +
                        frag(name),
                )
            }
        }

        fun xrayConfig(config: Map<String, Any?>) {
            val outbounds = config["outbounds"] as? List<*>
            if (outbounds == null) {
                // Bare outbound object.
                if (config.s("protocol").lowercase() in SUPPORTED) {
                    xrayConfig(mapOf("outbounds" to listOf(config)))
                } else {
                    skipped++
                }
                return
            }
            var done = false
            for (entry in outbounds) {
                val o = asMap(entry) ?: continue
                val protocol = o.s("protocol").lowercase()
                if (protocol !in SUPPORTED) continue
                val settings = asMap(o["settings"]) ?: continue
                val (host, port) = outboundHostPort(
                    protocol, settings,
                ) ?: continue
                val name = config.s("remarks", "name")
                    .ifBlank {
                        o.s("tag").takeIf { it != "proxy" }
                            .orEmpty()
                    }
                // Single-outbound config: parseJsonLink at
                // connect time extracts it (generated-config
                // only, routing/dns of the source dropped).
                val single = linkedMapOf<String, Any?>(
                    "outbounds" to listOf(o),
                )
                // Carry first inbound sniffing like parseJsonLink.
                (config["inbounds"] as? List<*>)?.firstOrNull()
                    ?.let { single["inbounds"] = listOf(it) }
                rows += Row(
                    name, protocol, host, port, toJson(single),
                )
                done = true
                break
            }
            if (!done) skipped++
        }

        when (root) {
            is List<*> -> for (entry in root) {
                val m = asMap(entry)
                if (m == null) skipped++ else xrayConfig(m)
            }
            is Map<*, *> -> {
                @Suppress("UNCHECKED_CAST")
                val m = root as Map<String, Any?>
                val servers = m["servers"] as? List<*>
                val configs = m["configs"] as? List<*>
                when {
                    servers != null &&
                        asMap(servers.firstOrNull())
                            ?.containsKey("server") == true ->
                        sip008(servers)
                    configs != null -> for (entry in configs) {
                        val c = asMap(entry)
                        if (c == null) skipped++ else xrayConfig(c)
                    }
                    else -> xrayConfig(m)
                }
            }
            else -> return null
        }
        return rows to skipped
    }

    private fun outboundHostPort(
        protocol: String,
        settings: Map<String, Any?>,
    ): Pair<String, Int>? {
        if (protocol == "wireguard") {
            val peer = (settings["peers"] as? List<*>)
                ?.firstOrNull()?.let { asMap(it) } ?: return null
            val endpoint = peer.s("endpoint")
            val colon = endpoint.lastIndexOf(':')
            if (colon <= 0) return null
            val host = endpoint.substring(0, colon)
                .trim('[', ']')
            val port = endpoint.substring(colon + 1)
                .toIntOrNull() ?: return null
            return if (host.isBlank() || port !in 1..65535) {
                null
            } else {
                host to port
            }
        }
        val nested = ((settings["vnext"] as? List<*>)
            ?: (settings["servers"] as? List<*>))
            ?.firstOrNull()?.let { asMap(it) }
        val src = nested ?: settings
        val host = src.s("address", "server")
        val port = src.i("port", "server_port")
        return if (host.isBlank() || port !in 1..65535) {
            null
        } else {
            host to port
        }
    }

    // ---- Clash / Mihomo YAML proxies ----

    /**
     * Subset YAML parser for the `proxies:` list only: block
     * mappings, nested maps (ws-opts/headers/reality-opts),
     * scalar lists (alpn, allowed-ips, reserved) and one-line
     * flow maps. Anchors/aliases and multi-line strings are
     * not expanded — entries using them simply skip.
     */
    fun parseClashYaml(text: String): Pair<List<Row>, Int>? {
        val lines = text.lines()
        val start = lines.indexOfFirst {
            it.trim() == "proxies:" ||
                it.trim().startsWith("proxies: [")
        }
        if (start < 0) return null
        // Flow list on one line: proxies: [{...}, {...}]
        val first = lines[start].trim()
        val entries = ArrayList<Map<String, Any?>>()
        if (first.startsWith("proxies: [")) {
            val body = first.removePrefix("proxies:").trim()
            val parsed = parseFlow(body)
            (parsed as? List<*>)?.forEach { item ->
                asMap(item)?.let { entries += it }
            }
        } else {
            var current: MutableMap<String, Any?>? = null
            // Stack of (indent, map) for nested block maps.
            val stack = ArrayList<Pair<Int, MutableMap<String, Any?>>>()
            var listKey: Pair<Int, String>? = null
            var listTarget: MutableMap<String, Any?>? = null
            for (raw in lines.drop(start + 1)) {
                if (raw.isBlank() || raw.trimStart()
                        .startsWith("#")
                ) continue
                val indent = raw.length - raw.trimStart().length
                val line = raw.trim()
                if (indent == 0 && !line.startsWith("-")) break
                if (line.startsWith("- ") || line == "-") {
                    val rest = line.removePrefix("-").trim()
                    val lk = listKey
                    if (lk != null && indent >= lk.first &&
                        current != null && rest.isNotEmpty() &&
                        !rest.contains(": ")
                    ) {
                        // Scalar list item (alpn / allowed-ips).
                        val holder = listTarget
                        if (holder != null) {
                            @Suppress("UNCHECKED_CAST")
                            var list = holder[lk.second]
                                as? MutableList<String>
                            if (list == null) {
                                list = ArrayList()
                                holder[lk.second] = list
                            }
                            list.add(unquote(rest))
                        }
                        continue
                    }
                    listKey = null
                    current = LinkedHashMap()
                    entries += current
                    stack.clear()
                    stack += indent to current
                    if (rest.isEmpty()) continue
                    if (rest.startsWith("{")) {
                        asMap(parseFlow(rest))?.let {
                            current.putAll(it)
                        }
                        continue
                    }
                    putYamlPair(current, rest)
                    continue
                }
                val cur = current ?: continue
                // Pop nested maps deeper than this line.
                while (stack.size > 1 &&
                    stack.last().first >= indent
                ) stack.removeAt(stack.lastIndex)
                val target = stack.last().second
                val pair = splitYamlPair(line) ?: continue
                val (key, value) = pair
                when {
                    value.isEmpty() -> {
                        // Nested map or scalar list: decide by
                        // following lines; start as map, convert
                        // if scalar items arrive.
                        val nested = LinkedHashMap<String, Any?>()
                        target[key] = nested
                        stack += indent to nested
                        listKey = indent to key
                        listTarget = target
                    }
                    value.startsWith("[") -> {
                        target[key] = parseFlow(value)
                        listKey = null
                    }
                    value.startsWith("{") -> {
                        target[key] = parseFlow(value)
                        listKey = null
                    }
                    else -> {
                        target[key] = unquote(value)
                        listKey = null
                    }
                }
                @Suppress("UNUSED_EXPRESSION")
                cur
            }
        }
        if (entries.isEmpty()) return null
        val rows = ArrayList<Row>()
        var skipped = 0
        for (entry in entries) {
            val row = clashRow(entry)
            if (row == null) skipped++ else rows += row
        }
        return rows to skipped
    }

    private fun splitYamlPair(line: String): Pair<String, String>? {
        // key: value — key has no spaces in Clash proxies.
        val i = line.indexOf(':')
        if (i <= 0) return null
        val key = line.substring(0, i).trim()
        if (key.any { it == ' ' }) return null
        val rest = line.substring(i + 1)
        if (rest.isNotEmpty() && !rest.startsWith(" ")) {
            // e.g. a URL or host:port scalar, not a pair.
            if (!rest.startsWith("//")) return null
        }
        return key to rest.trim()
    }

    private fun putYamlPair(
        target: MutableMap<String, Any?>,
        line: String,
    ) {
        val pair = splitYamlPair(line) ?: return
        val (key, value) = pair
        target[key] = when {
            value.startsWith("[") || value.startsWith("{") ->
                parseFlow(value)
            else -> unquote(value)
        }
    }

    private fun unquote(v: String): String {
        var t = v.trim()
        // Strip trailing comment outside quotes (simple form).
        if (!t.startsWith("\"") && !t.startsWith("'")) {
            val hash = t.indexOf(" #")
            if (hash > 0) t = t.substring(0, hash).trim()
        }
        if (t.length >= 2 &&
            ((t.first() == '"' && t.last() == '"') ||
                (t.first() == '\'' && t.last() == '\''))
        ) {
            t = t.substring(1, t.length - 1)
                .replace("\\\"", "\"").replace("''", "'")
        }
        return t
    }

    /** Flow YAML: {k: v, k2: [a, b]} / [a, b] / scalar. */
    fun parseFlow(text: String): Any? = parseFlowValue(text)

    private fun parseFlowValue(text: String): Any? {
        val t = text.trim()
        if (t.startsWith("[")) {
            val inner = t.removePrefix("[").removeSuffix("]")
            if (inner.isBlank()) return emptyList<String>()
            return splitTopLevel(inner).map { parseFlowValue(it) }
        }
        if (t.startsWith("{")) {
            val inner = t.removePrefix("{").removeSuffix("}")
            val map = LinkedHashMap<String, Any?>()
            for (part in splitTopLevel(inner)) {
                val i = part.indexOf(':')
                if (i <= 0) continue
                val key = unquote(part.substring(0, i).trim())
                map[key] = parseFlowValue(
                    part.substring(i + 1).trim(),
                )
            }
            return map
        }
        return unquote(t)
    }

    private fun splitTopLevel(text: String): List<String> {
        val out = ArrayList<String>()
        var depth = 0
        var quote: Char? = null
        var start = 0
        for (i in text.indices) {
            val c = text[i]
            when {
                quote != null -> if (c == quote) quote = null
                c == '"' || c == '\'' -> quote = c
                c == '{' || c == '[' -> depth++
                c == '}' || c == ']' -> depth--
                c == ',' && depth == 0 -> {
                    out += text.substring(start, i).trim()
                    start = i + 1
                }
            }
        }
        val tail = text.substring(start).trim()
        if (tail.isNotEmpty()) out += tail
        return out
    }

    private fun clashRow(m: Map<String, Any?>): Row? {
        val type = m.s("type").lowercase()
        val name = m.s("name")
        val host = m.s("server")
        val port = m.i("port")
        if (host.isBlank() || port !in 1..65535) return null
        val tls = m.s("tls").lowercase() in
            setOf("true", "1", "yes")
        val sni = m.s("servername", "sni")
        val fingerprint = m.s("client-fingerprint", "fingerprint")
        val alpn = m.s("alpn")
        val network = when (m.s("network").lowercase()) {
            "ws", "websocket" -> "ws"
            "grpc" -> "grpc"
            "h2" -> "xhttp"
            "httpupgrade" -> "httpupgrade"
            "xhttp" -> "xhttp"
            else -> "tcp"
        }
        val wsOpts = asMap(m["ws-opts"]) ?: emptyMap()
        val grpcOpts = asMap(m["grpc-opts"]) ?: emptyMap()
        val reality = asMap(m["reality-opts"]) ?: emptyMap()
        val wsHeaders = asMap(wsOpts["headers"]) ?: emptyMap()
        val wsHost = wsHeaders.s("Host", "host")
        val streamParams = LinkedHashMap<String, String>()
        fun stream(security: String) {
            streamParams["type"] = network
            streamParams["security"] = security
            if (security != "none") {
                streamParams["sni"] = sni.ifBlank { host }
                streamParams["fp"] = fingerprint
                streamParams["alpn"] = alpn
            }
            when (network) {
                "ws", "httpupgrade", "xhttp" -> {
                    streamParams["host"] = wsHost
                    streamParams["path"] = wsOpts.s("path")
                        .ifBlank { "/" }
                }
                "grpc" -> {
                    streamParams["serviceName"] =
                        grpcOpts.s("grpc-service-name")
                    streamParams["authority"] = wsHost
                }
            }
            if (reality.isNotEmpty()) {
                streamParams["security"] = "reality"
                streamParams["pbk"] = reality.s("public-key")
                streamParams["sid"] = reality.s("short-id")
            }
            if (m.s("skip-cert-verify").lowercase() == "true") {
                // Go translates insecure=1 to verify-by-name,
                // never to skipped verification (honest limit:
                // a self-signed server still needs pcs= pin).
                streamParams["insecure"] = "1"
            }
        }
        val hp = hostPort(host, port)
        return when (type) {
            "vless" -> {
                val uuid = m.s("uuid").ifBlank { return null }
                stream(if (tls || reality.isNotEmpty()) {
                    "tls"
                } else {
                    "none"
                })
                streamParams["encryption"] =
                    m.s("encryption").ifBlank { "none" }
                streamParams["flow"] = m.s("flow")
                Row(
                    name, "vless", host, port,
                    "vless://${enc(uuid)}@$hp" +
                        query(streamParams) + frag(name),
                )
            }
            "vmess" -> {
                val uuid = m.s("uuid").ifBlank { return null }
                val o = linkedMapOf<String, Any?>(
                    "v" to "2", "ps" to name, "add" to host,
                    "port" to port.toString(), "id" to uuid,
                    "aid" to m.i("alterId", "alterid").toString(),
                    "scy" to m.s("cipher").ifBlank { "auto" },
                    "net" to network, "type" to "none",
                    "host" to wsHost,
                    "path" to when (network) {
                        "grpc" -> grpcOpts.s("grpc-service-name")
                        else -> wsOpts.s("path")
                    },
                    "tls" to if (tls) "tls" else "",
                    "sni" to sni, "alpn" to alpn,
                    "fp" to fingerprint,
                )
                val b64 = java.util.Base64.getEncoder()
                    .encodeToString(
                        toJson(o).toByteArray(Charsets.UTF_8),
                    )
                Row(name, "vmess", host, port, "vmess://$b64")
            }
            "trojan" -> {
                val password = m.s("password")
                    .ifBlank { return null }
                stream("tls")
                Row(
                    name, "trojan", host, port,
                    "trojan://${enc(password)}@$hp" +
                        query(streamParams) + frag(name),
                )
            }
            "ss", "shadowsocks" -> {
                val cipher = m.s("cipher").ifBlank { return null }
                val password = m.s("password")
                    .ifBlank { return null }
                if (m.s("plugin").isNotBlank()) return null
                val userInfo = java.util.Base64.getUrlEncoder()
                    .withoutPadding().encodeToString(
                        "$cipher:$password"
                            .toByteArray(Charsets.UTF_8),
                    )
                Row(
                    name, "shadowsocks", host, port,
                    "ss://$userInfo@$hp" + frag(name),
                )
            }
            "hysteria2", "hy2" -> {
                val password = m.s("password", "auth")
                    .ifBlank { return null }
                val params = linkedMapOf(
                    "sni" to sni.ifBlank { host },
                    "obfs" to m.s("obfs"),
                    "obfs-password" to m.s("obfs-password"),
                    "mport" to m.s("ports"),
                    "upmbps" to m.s("up").filter { it.isDigit() },
                    "downmbps" to
                        m.s("down").filter { it.isDigit() },
                    "insecure" to if (
                        m.s("skip-cert-verify")
                            .lowercase() == "true"
                    ) {
                        "1"
                    } else {
                        ""
                    },
                )
                Row(
                    name, "hysteria", host, port,
                    "hysteria2://${enc(password)}@$hp" +
                        query(params) + frag(name),
                )
            }
            "socks5", "socks" -> {
                val user = m.s("username")
                val pass = m.s("password")
                val cred = if (user.isNotBlank()) {
                    "${enc(user)}:${enc(pass)}@"
                } else {
                    ""
                }
                Row(
                    name, "socks", host, port,
                    "socks5://$cred$hp" + frag(name),
                )
            }
            "http" -> {
                val user = m.s("username")
                val pass = m.s("password")
                val cred = if (user.isNotBlank()) {
                    "${enc(user)}:${enc(pass)}@"
                } else {
                    ""
                }
                val scheme = if (tls) "https-proxy" else {
                    "http-proxy"
                }
                Row(
                    name, "http", host, port,
                    "$scheme://$cred$hp" +
                        query(mapOf("sni" to sni)) + frag(name),
                )
            }
            "wireguard" -> {
                val secret = m.s("private-key")
                    .ifBlank { return null }
                val peer = m.s("public-key")
                    .ifBlank { return null }
                val local = listOf(m.s("ip"), m.s("ipv6"))
                    .filter { it.isNotBlank() }
                    .joinToString(",")
                val params = linkedMapOf(
                    "publickey" to peer,
                    "presharedkey" to m.s("pre-shared-key"),
                    "address" to local,
                    "allowedips" to m.s("allowed-ips"),
                    "reserved" to m.s("reserved"),
                    "mtu" to m.s("mtu"),
                )
                Row(
                    name, "wireguard", host, port,
                    "wireguard://${enc(secret)}@$hp" +
                        query(params) + frag(name),
                )
            }
            // tuic / anytls / snell / mieru / ssh / mtproto:
            // no engine in Nitrogen — counted skip upstream.
            else -> null
        }
    }
}
