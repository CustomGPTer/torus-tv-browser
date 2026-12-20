// SPDX-License-Identifier: GPL-3.0-only
// Torus TV Browser – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torustvbrowser

import java.io.File
import java.net.URL
import java.security.MessageDigest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class SelfUpdateTest {
    private fun hex(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    /** RFC 8032 test 1, so the seal check on the catalogue is known to be right. */
    @Test
    fun ed25519MatchesTheStandardAndRefusesChanges() {
        val key = hex("d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a")
        val sig = hex("e5564300c360ac729086e2cc806e828a84877f1eb8e5d974d873e065224901555fb8821590a33bacc61e39701cf9b46bd25bf5f0595bbe24655141438e7a100b")
        assertTrue(Ed25519Verify.verify(key, ByteArray(0), sig))
        assertFalse(Ed25519Verify.verify(key, byteArrayOf(1), sig))
        sig[5] = (sig[5] + 1).toByte()
        assertFalse(Ed25519Verify.verify(key, ByteArray(0), sig))
    }

    @Test
    fun versionsCompareNumerically() {
        assertTrue(TorusCatalogue.newer("1.0.10", "1.0.9"))
        assertTrue(TorusCatalogue.newer("1.1", "1.0.7"))
        assertFalse(TorusCatalogue.newer("1.0.7", "1.0.7"))
        assertFalse(TorusCatalogue.newer("1.0.6", "1.0.7"))
    }

    @Test
    fun aBrokenSealIsRefused() {
        assertFalse(TorusCatalogue.sealed("{}".toByteArray(), "not a signature"))
        assertFalse(TorusCatalogue.sealed("{}".toByteArray(), ""))
    }

    /** Live check against torusapps.com: the signed catalogue verifies and the listed file matches its size, hash and key. */
    @Test
    fun liveCatalogueSealDownloadAndKey() {
        assumeTrue(System.getenv("LIVE") == "1")
        val body = URL("https://torusapps.com/catalogue.json").readBytes()
        val sig = String(URL("https://torusapps.com/catalogue.json.sig").readBytes())
        assertTrue("catalogue seal", TorusCatalogue.sealed(body, sig))
        val text = String(body)
        val at = text.indexOf("\"id\": \"torus-tv-browser\"").let { if (it < 0) text.indexOf("\"id\":\"torus-tv-browser\"") else it }
        assertTrue(at >= 0)
        val part = text.substring(at)
        val url = Regex("\"url\":\\s*\"([^\"]+TorusTVBrowser.apk)\"").find(part)!!.groupValues[1]
        val size = Regex("\"size\":\\s*(\\d+)").find(part)!!.groupValues[1].toLong()
        val sha = Regex("\"sha256\":\\s*\"([0-9a-f]{64})\"").find(part)!!.groupValues[1]
        val signer = Regex("\"signer_sha256\":\\s*\"([0-9a-f]{64})\"").find(part)!!.groupValues[1]
        assertTrue(url.startsWith(HOME_SITE))
        val f = File.createTempFile("ttb", ".apk")
        TorusCatalogue.download(url, f) {}
        assertEquals(size, f.length())
        assertEquals(sha, MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString("") { "%02x".format(it) })
        assertTrue("signer", signer in ApkSigner.signers(f))
        println("LIVE OK $url $signer")
    }
}
