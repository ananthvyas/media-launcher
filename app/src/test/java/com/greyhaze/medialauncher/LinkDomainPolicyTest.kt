package com.greyhaze.medialauncher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkDomainPolicyTest {

    @Test
    fun extractBaseDomain_handlesSubdomainsPublicSuffixesAndIps() {
        assertEquals("uwcu.org", LinkDomainPolicy.extractBaseDomain("www.uwcu.org"))
        assertEquals("github.com", LinkDomainPolicy.extractBaseDomain("m.docs.github.com"))
        assertEquals("bbc.co.uk", LinkDomainPolicy.extractBaseDomain("news.bbc.co.uk"))
        assertEquals("192.168.1.1", LinkDomainPolicy.extractBaseDomain("192.168.1.1"))
        assertEquals("localhost", LinkDomainPolicy.extractBaseDomain("localhost"))
        assertEquals("uwcu.org", LinkDomainPolicy.extractBaseDomain(LinkDomainPolicy.extractHost("https://AUTH.uwcu.org:8443/login?next=/home")))
    }

    @Test
    fun domainLockSession_allowsSameDomainAndSubdomainAfterLock() {
        val session = DomainLockSession("https://www.uwcu.org/account")
        session.onPageFinished("https://www.uwcu.org/account")

        assertTrue(session.isLocked)
        assertEquals("uwcu.org", session.lockedBaseDomain)
        assertEquals(
            DomainLockSession.Decision.ALLOW,
            session.evaluateNavigation("https://auth.uwcu.org/login", isRedirect = false, hasGesture = true)
        )
        assertEquals(
            DomainLockSession.Decision.ALLOW,
            session.evaluateNavigation("https://uwcu.org/branches", isRedirect = false, hasGesture = true)
        )
    }

    @Test
    fun domainLockSession_blocksExternalLinkAfterLock() {
        val session = DomainLockSession("https://www.uwcu.org/account")
        session.onPageFinished("https://www.uwcu.org/account")

        assertEquals(
            DomainLockSession.Decision.BLOCK_EXTERNAL,
            session.evaluateNavigation("https://www.youtube.com/watch?v=abc", isRedirect = false, hasGesture = true)
        )
        assertEquals(
            DomainLockSession.Decision.BLOCK_EXTERNAL,
            session.evaluateNavigation("https://reddit.com/r/all", isRedirect = false, hasGesture = false)
        )
    }

    @Test
    fun domainLockSession_followsInitialShortenerRedirectThenLocksDestination() {
        val session = DomainLockSession("https://bit.ly/xyz123")
        assertFalse(session.isLocked)

        // Server redirect from shortener to real destination
        assertEquals(
            DomainLockSession.Decision.ALLOW,
            session.evaluateNavigation("https://www.fedex.com/track?id=123", isRedirect = true, hasGesture = false)
        )
        assertEquals("fedex.com", session.lockedBaseDomain)
        assertFalse(session.isLocked)

        // Destination finishes loading -> locks to fedex.com
        session.onPageFinished("https://www.fedex.com/track?id=123")
        assertTrue(session.isLocked)
        assertEquals("fedex.com", session.lockedBaseDomain)

        // Same domain allowed, external blocked
        assertEquals(
            DomainLockSession.Decision.ALLOW,
            session.evaluateNavigation("https://tracking.fedex.com/details", isRedirect = false, hasGesture = true)
        )
        assertEquals(
            DomainLockSession.Decision.BLOCK_EXTERNAL,
            session.evaluateNavigation("https://www.reddit.com/r/shipping", isRedirect = false, hasGesture = true)
        )
    }

    @Test
    fun domainLockSession_shortenerPageFinishDoesNotLockTooEarly() {
        val session = DomainLockSession("https://bit.ly/xyz123")
        session.onPageFinished("https://bit.ly/xyz123")
        assertFalse(session.isLocked)

        assertEquals(
            DomainLockSession.Decision.ALLOW,
            session.evaluateNavigation("https://en.wikipedia.org/wiki/Cricket", isRedirect = false, hasGesture = false)
        )
        session.onPageFinished("https://en.wikipedia.org/wiki/Cricket")
        assertTrue(session.isLocked)
        assertEquals("wikipedia.org", session.lockedBaseDomain)
    }

    @Test
    fun domainLockSession_handlesExternalAppAndUnknownSchemes() {
        val session = DomainLockSession("https://www.uwcu.org/")
        session.onPageFinished("https://www.uwcu.org/")

        assertEquals(
            DomainLockSession.Decision.ALLOW_EXTERNAL_APP,
            session.evaluateNavigation("tel:+18005551212", isRedirect = false, hasGesture = true)
        )
        assertEquals(
            DomainLockSession.Decision.ALLOW_EXTERNAL_APP,
            session.evaluateNavigation("mailto:support@uwcu.org", isRedirect = false, hasGesture = true)
        )
        assertEquals(
            DomainLockSession.Decision.ALLOW_EXTERNAL_APP,
            session.evaluateNavigation("geo:43.0731,-89.4012", isRedirect = false, hasGesture = true)
        )
        assertEquals(
            DomainLockSession.Decision.IGNORE,
            session.evaluateNavigation("javascript:alert(1)", isRedirect = false, hasGesture = true)
        )
        assertEquals(
            DomainLockSession.Decision.IGNORE,
            session.evaluateNavigation("intent://scan/#Intent;scheme=zxing;end", isRedirect = false, hasGesture = true)
        )
    }
}
