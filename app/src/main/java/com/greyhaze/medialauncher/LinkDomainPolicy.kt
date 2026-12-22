package com.greyhaze.medialauncher

import java.net.URI
import java.util.Locale

object LinkDomainPolicy {
    private val TWO_PART_PUBLIC_SUFFIXES = setOf(
        "co.uk", "org.uk", "ac.uk", "gov.uk",
        "co.in", "org.in", "gov.in", "net.in",
        "com.au", "org.au", "net.au",
        "co.nz", "co.jp", "com.br", "com.mx",
        "co.za", "com.sg", "com.hk", "co.kr",
        "com.cn", "com.tw"
    )

    private val KNOWN_REDIRECTOR_BASE_DOMAINS = setOf(
        "bit.ly", "t.co", "tinyurl.com", "goo.gl", "a.co", "amzn.to",
        "g.co", "ow.ly", "rb.gy", "buff.ly", "shorturl.at", "cutt.ly",
        "is.gd", "v.gd", "rebrand.ly", "sendgrid.net", "mailchi.mp",
        "list-manage.com", "pstmrk.it", "urldefense.com"
    )

    private val EXTERNAL_APP_SCHEMES = setOf("tel", "mailto", "geo")
    private val IPV4_REGEX = Regex("^\\d{1,3}(\\.\\d{1,3}){3}$")

    fun extractScheme(url: String?): String? {
        if (url.isNullOrBlank()) return null
        val trimmed = url.trim()
        return try {
            URI(trimmed).scheme?.lowercase(Locale.ROOT)
        } catch (_: Exception) {
            val idx = trimmed.indexOf(':')
            if (idx > 0) trimmed.substring(0, idx).lowercase(Locale.ROOT) else null
        }
    }

    fun extractHost(url: String?): String? {
        if (url.isNullOrBlank()) return null
        val scheme = extractScheme(url) ?: return null
        if (scheme != "http" && scheme != "https") return null
        val trimmed = url.trim()
        return try {
            val rawHost = URI(trimmed).host ?: fallbackHost(trimmed) ?: return null
            rawHost.trim().trimEnd('.').lowercase(Locale.ROOT).substringBefore(':')
                .takeIf { it.isNotEmpty() }
        } catch (_: Exception) {
            fallbackHost(trimmed)?.trim()?.trimEnd('.')?.lowercase(Locale.ROOT)?.substringBefore(':')
                ?.takeIf { it.isNotEmpty() }
        }
    }

    private fun fallbackHost(url: String): String? {
        val afterScheme = url.substringAfter("://", "")
        if (afterScheme.isEmpty()) return null
        val authority = afterScheme.substringBefore('/').substringBefore('?').substringBefore('#')
        val hostPort = authority.substringAfterLast('@')
        return hostPort.substringBefore(':').takeIf { it.isNotEmpty() }
    }

    fun extractBaseDomain(host: String?): String? {
        if (host.isNullOrBlank()) return null
        val clean = host.trim().trimEnd('.').lowercase(Locale.ROOT).substringBefore(':')
        if (clean.isEmpty()) return null
        if (clean == "localhost" || IPV4_REGEX.matches(clean)) return clean

        val labels = clean.split('.').filter { it.isNotEmpty() }
        if (labels.size <= 2) return clean

        val lastTwo = "${labels[labels.size - 2]}.${labels[labels.size - 1]}"
        return if (TWO_PART_PUBLIC_SUFFIXES.contains(lastTwo)) {
            if (labels.size >= 3) {
                "${labels[labels.size - 3]}.$lastTwo"
            } else {
                clean
            }
        } else {
            lastTwo
        }
    }

    fun isKnownRedirector(baseDomain: String?): Boolean {
        if (baseDomain.isNullOrBlank()) return false
        return KNOWN_REDIRECTOR_BASE_DOMAINS.contains(baseDomain.lowercase(Locale.ROOT))
    }

    fun isKnownRedirectorHost(baseDomain: String?, host: String?): Boolean {
        if (isKnownRedirector(baseDomain)) return true
        if (host.isNullOrBlank()) return false
        val cleanHost = host.trim().trimEnd('.').lowercase(Locale.ROOT)
        return cleanHost == "safelinks.protection.outlook.com"
    }
}

class DomainLockSession(initialUrl: String?) {
    enum class Decision {
        ALLOW,
        BLOCK_EXTERNAL,
        ALLOW_EXTERNAL_APP,
        IGNORE
    }

    private var currentInitialHost: String? = LinkDomainPolicy.extractHost(initialUrl)

    var lockedBaseDomain: String? = LinkDomainPolicy.extractBaseDomain(currentInitialHost)
        private set

    var isLocked: Boolean = false
        private set

    fun evaluateNavigation(url: String, isRedirect: Boolean, hasGesture: Boolean): Decision {
        val scheme = LinkDomainPolicy.extractScheme(url) ?: return Decision.IGNORE
        if (scheme in setOf("tel", "mailto", "geo")) {
            return Decision.ALLOW_EXTERNAL_APP
        }
        if (scheme != "http" && scheme != "https") {
            return Decision.IGNORE
        }

        val targetHost = LinkDomainPolicy.extractHost(url) ?: return Decision.IGNORE
        val targetBase = LinkDomainPolicy.extractBaseDomain(targetHost) ?: return Decision.IGNORE

        if (!isLocked) {
            if (lockedBaseDomain == null ||
                isRedirect ||
                !hasGesture ||
                LinkDomainPolicy.isKnownRedirectorHost(lockedBaseDomain, currentInitialHost)
            ) {
                lockedBaseDomain = targetBase
                currentInitialHost = targetHost
                return Decision.ALLOW
            }
            isLocked = true
            return if (targetBase == lockedBaseDomain) Decision.ALLOW else Decision.BLOCK_EXTERNAL
        }

        return if (targetBase == lockedBaseDomain) Decision.ALLOW else Decision.BLOCK_EXTERNAL
    }

    fun onPageFinished(url: String?) {
        val host = LinkDomainPolicy.extractHost(url) ?: return
        val base = LinkDomainPolicy.extractBaseDomain(host) ?: return
        if (!isLocked) {
            lockedBaseDomain = base
            currentInitialHost = host
            if (!LinkDomainPolicy.isKnownRedirectorHost(base, host)) {
                isLocked = true
            }
        }
    }
}
