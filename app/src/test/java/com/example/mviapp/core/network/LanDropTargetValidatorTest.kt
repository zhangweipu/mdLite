package com.example.mviapp.core.network

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 明文请求只能发给本机 / 私有网段，公网地址与域名一律拒绝。 */
class LanDropTargetValidatorTest {

    @Test
    fun `loopback and mdns hostnames are allowed`() {
        listOf("127.0.0.1", "localhost", "LOCALHOST", "MacBook.local", "::1", "[::1]")
            .forEach { assertTrue(it, LanDropTargetValidator.isAllowed(it)) }
    }

    @Test
    fun `private ipv4 ranges are allowed`() {
        listOf(
            "10.0.0.1", "10.255.255.254",
            "172.16.0.1", "172.31.255.255",
            "192.168.1.10",
            "169.254.3.4",
        ).forEach { assertTrue(it, LanDropTargetValidator.isAllowed(it)) }
    }

    @Test
    fun `public ipv4 and out of range private prefixes are rejected`() {
        listOf(
            "8.8.8.8", "1.1.1.1", "172.15.0.1", "172.32.0.1",
            "192.169.0.1", "11.0.0.1", "0.0.0.0", "256.1.1.1",
        ).forEach { assertFalse(it, LanDropTargetValidator.isAllowed(it)) }
    }

    @Test
    fun `private ipv6 and link local addresses are allowed`() {
        listOf("fd00::1", "fc12:3456::a", "fe80::1", "febf::9", "[fe80::1%wlan0]")
            .forEach { assertTrue(it, LanDropTargetValidator.isAllowed(it)) }
    }

    @Test
    fun `public ipv6 is rejected`() {
        listOf("2001:4860:4860::8888", "2606:4700::1111")
            .forEach { assertFalse(it, LanDropTargetValidator.isAllowed(it)) }
    }

    @Test
    fun `hostnames that could resolve to the internet are rejected`() {
        listOf("example.com", "evil.local.evil.com", "http://192.168.1.1", "192.168.1.1:8080")
            .forEach { assertFalse(it, LanDropTargetValidator.isAllowed(it)) }
    }

    @Test
    fun `blank or malformed hosts are rejected`() {
        listOf("", "  ", "1.2.3", "abc.def", "[", "999.1.1.1.1")
            .forEach { assertFalse(it, LanDropTargetValidator.isAllowed(it)) }
    }
}
