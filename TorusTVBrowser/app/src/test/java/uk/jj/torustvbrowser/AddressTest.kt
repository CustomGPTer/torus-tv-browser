// SPDX-License-Identifier: GPL-3.0-only
// Torus TV Browser – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torustvbrowser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AddressTest {
    @Test fun favouriteDomainsDefaultToHttps() {
        assertEquals(Destination.Web("https://example.com/"), Address.interpret(" Example.COM "))
        assertEquals(Destination.Web("https://xn--bcher-kva.de/"), Address.interpret("bücher.de"))
        assertEquals(Destination.Web("https://localhost:8080/test"), Address.interpret("localhost:8080/test"))
    }

    @Test fun addressNormalisationPreservesPathQueryAndFragment() {
        assertEquals("https://example.com/a%2Fb?x=1#part", Address.validated("HTTPS://example.com:443/a%2Fb?x=1#part"))
        assertEquals("http://[::1]:8080", Address.origin("http://[::1]:8080/some/path"))
        assertEquals("http://192.168.1.40", Address.origin("http://192.168.1.40:80/"))
    }

    @Test fun internationalDomainsUseNonTransitionalHostConversion() {
        assertEquals(Destination.Web("https://xn--fa-hia.example/"), Address.interpret("faß.example"))
        assertEquals("https://xn--fa-hia.example", Address.origin("HTTPS://FAß。example:443/path"))
        assertEquals("https://fass.example", Address.origin("https://fass.example/"))
    }

    @Test fun equivalentIpv6AuthoritiesShareTheSameOrigin() {
        assertEquals(Address.origin("http://[::1]/"), Address.origin("http://[0:0:0:0:0:0:0:1]:80/path"))
        assertEquals("https://[2001:db8::1:0:0:1]", Address.origin("https://[2001:0DB8:0:0:1:0:0:1]/"))
        assertEquals("http://[::ffff:c0a8:101]:8080", Address.origin("http://[::ffff:192.168.1.1]:8080/"))
    }

    @Test fun legacyNumericHostsMatchTheWebEngine() {
        assertEquals("https://127.0.0.1", Address.origin("https://127.1/"))
        assertEquals("https://127.0.0.1", Address.origin("https://0177.0.0.1/"))
        assertEquals("https://127.0.0.1", Address.origin("https://0x7f000001/"))
        assertEquals("https://2.0.3.231", Address.origin("https://2.999/"))
        assertEquals("https://255.255.255.255", Address.origin("https://4294967295/"))
        assertNull(Address.origin("https://example.123/"))
        assertNull(Address.origin("https://127.0.0.08/"))
        assertNull(Address.origin("https://1.2.3.256/"))
        assertNull(Address.origin("https://4294967296/"))
        assertNull(Address.origin("https://0x-0.1/"))
    }

    @Test fun searchIsEncodedAndNeverMistakenForAWebsite() {
        assertEquals(Destination.Search("android tv web browsers"), Address.interpret("android tv web browsers"))
        assertEquals("https://duckduckgo.com/?q=site%3Aexample.com+%26+cookies", SearchEngine.DUCK.url("site:example.com & cookies"))
    }

    @Test fun nonWebAndAmbiguousAuthoritiesAreRejected() {
        for (value in listOf("javascript:alert(1)", "file:///storage/page.html", "content://files/path",
            "https://good.example@other.example/", "https://examp%6Ce.org/", "https://example.org:99999/",
            "https://example.org\\other.test/", "https://invalid host/")) {
            assertNull(value, Address.validated(value))
        }
        assertTrue(Address.interpret("file:///storage/page.html") is Destination.Unsupported)
        assertFalse(Address.external("intent://other.example"))
        assertTrue(Address.external("mailto:hello@torusapps.com"))
    }
    @Test fun malformedPortsStayLocal() {
        assertTrue(Address.interpret("router.example:abc") is Destination.Unsupported)
        assertTrue(Address.interpret("router.example:99999") is Destination.Unsupported)
        assertEquals(Destination.Search("site:example.com"), Address.interpret("site:example.com"))
    }

    @Test fun encodedSearchHasItsOwnUrlLimit() {
        val query = "é".repeat(1450)
        assertEquals(Destination.Search(query), Address.interpret(query))
        val encoded = SearchEngine.DUCK.addressFor(query).orEmpty()
        assertTrue(encoded.length > MAX_ADDRESS_INPUT)
        assertTrue(encoded.startsWith("https://duckduckgo.com/?q="))
        assertNull(SearchEngine.DUCK.addressFor("漢".repeat(3900)))
    }

    @Test fun redirectResolutionPreservesTheCurrentPathForQueryOrFragment() {
        val initial = "https://example.com/files/package?original=1"
        assertEquals("https://example.com/files/package?v=2", Address.redirect(initial, "?v=2"))
        assertEquals("https://example.com/files/package?original=1#bottom", Address.redirect(initial, "#bottom"))
        assertEquals("https://example.com/files/next", Address.redirect(initial, "next"))
        assertEquals("https://another.example/file", Address.redirect(initial, "//another.example/file"))
        assertNull(Address.redirect(initial, "file:///local"))
    }
}
