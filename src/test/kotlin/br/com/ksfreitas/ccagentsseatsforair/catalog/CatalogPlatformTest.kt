package br.com.ksfreitas.ccagentsseatsforair.catalog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CatalogPlatformTest {
    @Test
    fun windowsWithAmd64OrX86_64ResolvesToWindowsX86_64() {
        assertEquals("windows-x86_64", CatalogPlatform.key("Windows 11", "amd64"))
        assertEquals("windows-x86_64", CatalogPlatform.key("Windows 11", "x86_64"))
    }

    @Test
    fun windowsWithAarch64OrArm64ResolvesToWindowsAarch64() {
        assertEquals("windows-aarch64", CatalogPlatform.key("Windows 11", "aarch64"))
        assertEquals("windows-aarch64", CatalogPlatform.key("Windows 11", "arm64"))
    }

    @Test
    fun macWithAmd64OrX86_64ResolvesToDarwinX86_64() {
        assertEquals("darwin-x86_64", CatalogPlatform.key("Mac OS X", "amd64"))
        assertEquals("darwin-x86_64", CatalogPlatform.key("Mac OS X", "x86_64"))
    }

    @Test
    fun macWithAarch64OrArm64ResolvesToDarwinAarch64() {
        assertEquals("darwin-aarch64", CatalogPlatform.key("Mac OS X", "aarch64"))
        assertEquals("darwin-aarch64", CatalogPlatform.key("Mac OS X", "arm64"))
    }

    @Test
    fun linuxWithAmd64OrX86_64ResolvesToLinuxX86_64() {
        assertEquals("linux-x86_64", CatalogPlatform.key("Linux", "amd64"))
        assertEquals("linux-x86_64", CatalogPlatform.key("Linux", "x86_64"))
    }

    @Test
    fun linuxWithAarch64OrArm64ResolvesToLinuxAarch64() {
        assertEquals("linux-aarch64", CatalogPlatform.key("Linux", "aarch64"))
        assertEquals("linux-aarch64", CatalogPlatform.key("Linux", "arm64"))
    }

    @Test
    fun osNameMatchIsCaseInsensitive() {
        assertEquals("windows-x86_64", CatalogPlatform.key("WINDOWS 10", "amd64"))
        assertEquals("darwin-aarch64", CatalogPlatform.key("mac", "aarch64"))
        assertEquals("linux-x86_64", CatalogPlatform.key("LINUX", "x86_64"))
    }

    @Test
    fun unknownOsResolvesToNull() {
        assertNull(CatalogPlatform.key("FreeBSD", "amd64"))
        assertNull(CatalogPlatform.key("FreeBSD", "aarch64"))
    }

    @Test
    fun unknownArchResolvesToNull() {
        assertNull(CatalogPlatform.key("Windows 11", "sparc"))
        assertNull(CatalogPlatform.key("Mac OS X", "sparc"))
        assertNull(CatalogPlatform.key("Linux", "sparc"))
    }

    @Test
    fun currentMatchesTheKeyOfTheRunningJvm() {
        assertEquals(
            CatalogPlatform.key(System.getProperty("os.name"), System.getProperty("os.arch")),
            CatalogPlatform.current()
        )
    }
}
