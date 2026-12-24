package com.auvalys.music.feature.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

/** Which addresses a PC sync may connect to (security audit SEC-01): the local network only, public addresses never. */
class SyncHostsTest {
    private val key = ByteArray(32) { it.toByte() }
    private val k = Base64.getUrlEncoder().withoutPadding().encodeToString(key)

    private fun local(vararg hosts: String) = hosts.forEach { assertTrue("should be local: $it", SyncHosts.isLocalHost(it)) }

    private fun public(vararg hosts: String) = hosts.forEach { assertFalse("should be refused: $it", SyncHosts.isLocalHost(it)) }

    @Test
    fun homeNetworksHotspotsAndTailscaleStayAllowed() {
        // a normal home or office Wi-Fi (192.168 / 10 / 172.16-31), a phone hotspot (192.168.43 / 172.20.10), Tailscale and carrier NAT (100.64/10)
        local("192.168.1.5", "192.168.43.1", "10.0.0.2", "10.255.255.254", "172.16.0.9", "172.20.10.2", "172.31.255.1")
        local("100.64.0.1", "100.100.100.100", "100.127.255.254")
        // loopback and link-local
        local("127.0.0.1", "127.1.2.3", "169.254.10.20")
    }

    @Test
    fun publicIpv4AddressesAreRefused() {
        public("8.8.8.8", "1.1.1.1", "203.0.113.10", "172.15.0.1", "172.32.0.1", "100.63.255.255", "100.128.0.1", "192.167.1.1", "192.169.1.1", "169.253.1.1", "11.0.0.1", "0.0.0.0", "255.255.255.255")
    }

    @Test
    fun ipv6LocalRangesAreAllowed() {
        local("::1", "fe80::1", "fe80::a00:27ff:fe4e:66a1", "febf::1", "fc00::1", "fd12:3456:789a::1", "fdff:ffff:ffff:ffff:ffff:ffff:ffff:ffff")
        // a zone id of a link-local address, and the brackets the QR code may keep
        local("fe80::1%wlan0", "fe80::1%12", "[fd00::5]")
        // an IPv4 address inside IPv6 follows the IPv4 rules
        local("::ffff:192.168.1.5", "::ffff:10.0.0.1", "::ffff:c0a8:0105")
    }

    @Test
    fun publicIpv6AddressesAreRefused() {
        public("2001:4860:4860::8888", "2606:4700:4700::1111", "2a00:1450:4001:81b::200e", "fec0::1", "::", "2001:db8::1", "fe7f::1", "fb00::1", "fe00::1")
        public("::ffff:8.8.8.8", "::ffff:0808:0808", "64:ff9b::808:808")
    }

    @Test
    fun localNamesAreAllowedAndPublicNamesAreNot() {
        local("pc", "DESKTOP-4F7K2", "laptop_rizal", "localhost", "pc.local", "Rizal-PC.LOCAL", "nas.lan", "printer.home.arpa", "host.localdomain", "box.internal", "pc.local.")
        public("example.com", "evil.example.com", "srv.auvalys.id", "pc.local.evil.com", "localhost.com", "pc.lan.example.org", "a.b", "google.com.")
    }

    @Test
    fun oddNumericFormsAreNeverTakenAsNames() {
        // inet_aton reads these as other addresses (2130706433 = 127.0.0.1, 0x08080808 = 8.8.8.8, 010.0.0.1 = 8.0.0.1)
        public("2130706433", "0x7f000001", "0x08080808", "010.0.0.1", "08.8.8.8", "1.2.3", "10.1", "192.168.1", "300.1.1.1", "192.168.001.005", "1e5", "0x7f.1")
    }

    @Test
    fun brokenOrHostileTextIsRefused() {
        public("", " ", "a b", "pc/evil", "pc\\evil", "pc?x=1", "-pc", "pc-", ".local", "pc..local", "pc@evil.com", "192.168.1.5:80", "192.168.1.5/24", "::g", "1:2:3:4:5:6:7:8:9", "1::2::3", ":::", "12345::1", "1.2.3.4::")
        public("fe80::1%", "fe80::1%wlan 0", "fe80::1%" + "z".repeat(40))
        public("a".repeat(300), "pc." + "a".repeat(70) + ".local")
    }

    @Test
    fun theRawBytesDecideForBothFamilies() {
        assertTrue(SyncHosts.isLocalAddress(byteArrayOf(192.toByte(), 168.toByte(), 0, 1)))
        assertFalse(SyncHosts.isLocalAddress(byteArrayOf(8, 8, 8, 8)))
        assertFalse(SyncHosts.isLocalAddress(ByteArray(0)))
        assertFalse(SyncHosts.isLocalAddress(ByteArray(5)))
        val loopback6 = ByteArray(16).also { it[15] = 1 }
        assertTrue(SyncHosts.isLocalAddress(loopback6))
        assertFalse(SyncHosts.isLocalAddress(ByteArray(16)))
        // ::ffff:8.8.8.8
        val mapped = ByteArray(16).also { it[10] = 0xff.toByte(); it[11] = 0xff.toByte(); it[12] = 8; it[13] = 8; it[14] = 8; it[15] = 8 }
        assertFalse(SyncHosts.isLocalAddress(mapped))
        mapped[12] = 10; mapped[13] = 0; mapped[14] = 0; mapped[15] = 1
        assertTrue(SyncHosts.isLocalAddress(mapped))
    }

    @Test
    fun theIpv6ParserReadsWhatItShould() {
        assertEquals(16, SyncHosts.parseV6("::1")!!.size)
        assertEquals(1, SyncHosts.parseV6("::1")!![15].toInt())
        assertEquals(0xfe, SyncHosts.parseV6("fe80::1")!![0].toInt() and 0xff)
        assertEquals(192, SyncHosts.parseV6("::ffff:192.168.1.5")!![12].toInt() and 0xff)
        assertEquals(8, SyncHosts.parseV6("1:2:3:4:5:6:7:8")!![15].toInt())
        assertNull(SyncHosts.parseV6("1:2:3:4:5:6:7"))
        assertNull(SyncHosts.parseV6("1:2:3:4:5:6:7:8::"))
        assertNull(SyncHosts.parseV6("1.2.3.4::1"))
    }

    // ---------------------------------------------------------------------------------------------- the codes

    @Test
    fun aCodeKeepsOnlyItsLocalAddresses() {
        val r = SyncCodes.parse("auralys://sync?v=1&h=8.8.8.8,192.168.1.5,evil.example.com,10.0.0.2,100.100.1.1&p=45123&k=$k&n=Laptop")
        val code = (r as SyncCodeResult.Ok).code
        assertEquals(listOf("192.168.1.5", "10.0.0.2", "100.100.1.1"), code.hosts)
    }

    @Test
    fun aCodeWithoutAnyLocalAddressIsRefused() {
        assertSame(SyncCodeResult.NotLocal, SyncCodes.parse("auvalys://sync?v=1&h=evil.example&p=443&k=$k&n=Auvalys%20PC"))
        assertSame(SyncCodeResult.NotLocal, SyncCodes.parse("auvalys://sync?v=1&h=8.8.8.8,2001:4860:4860::8888&p=443&k=$k"))
        assertSame(SyncCodeResult.NotLocal, SyncCodes.parse("zaneva://sync?v=1&h=2130706433&p=443&k=$k"))
    }

    @Test
    fun aBrokenCodeStaysInvalidAndAnOtherVersionStaysOther() {
        assertSame(SyncCodeResult.Invalid, SyncCodes.parse("auvalys://sync?v=1&h=8.8.8.8&p=0&k=$k"))
        assertSame(SyncCodeResult.Invalid, SyncCodes.parse("auvalys://sync?v=1&h=8.8.8.8&p=443&k=short"))
        assertSame(SyncCodeResult.WrongVersion, SyncCodes.parse("auvalys://sync?v=2&h=8.8.8.8&p=443&k=$k"))
    }

    @Test
    fun theNameFallsBackToTheFirstLocalAddress() {
        val code = (SyncCodes.parse("auvalys://sync?v=1&h=8.8.8.8,192.168.1.9&p=1&k=$k") as SyncCodeResult.Ok).code
        assertEquals("192.168.1.9", code.pcName)
    }
}
