package me.tamkungz.nativecache.internal.library;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class NativePlatformTest {
    @Test
    void namesEveryBundledPlatform() {
        assertEquals("linux-x86_64", NativePlatform.classifier("Linux", "amd64", false));
        assertEquals("linux-aarch64", NativePlatform.classifier("Linux", "aarch64", false));
        assertEquals("linux-musl-x86_64", NativePlatform.classifier("Linux", "amd64", true));
        assertEquals("linux-musl-aarch64", NativePlatform.classifier("Linux", "aarch64", true));
        assertEquals("windows-x86_64", NativePlatform.classifier("Windows 11", "amd64", false));
        assertEquals("windows-aarch64", NativePlatform.classifier("Windows 11", "aarch64", false));
        assertEquals("macos-x86_64", NativePlatform.classifier("Mac OS X", "x86_64", false));
        assertEquals("macos-aarch64", NativePlatform.classifier("Darwin", "aarch64", false));
    }

    @Test
    void doesNotPassOffAnUnknownArchitectureAsX86_64() {
        assertEquals("linux-x86", NativePlatform.classifier("Linux", "x86", false));
        assertEquals("linux-riscv64", NativePlatform.classifier("Linux", "riscv64", false));
        assertEquals("windows-x86", NativePlatform.classifier("Windows 10", "x86", false));
    }
}
