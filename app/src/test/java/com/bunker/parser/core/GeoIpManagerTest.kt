package com.bunker.parser.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GeoIpManagerTest {

    @Test
    fun mapsIsoCountryCodesToRussianNamesAndFlags() {
        assertEquals("Германия", GeoIpManager.getCountryName("de"))
        assertEquals("Нидерланды", GeoIpManager.getCountryName("NL"))
        assertEquals("🇩🇪", GeoIpManager.getFlagEmoji("DE"))
        assertEquals("Германия 🇩🇪", GeoIpManager.getCountryWithFlag("de"))
    }

    @Test
    fun extractsCountryFromRegionalIndicatorFlags() {
        assertEquals("DE", GeoIpManager.extractCountryFromFlagEmoji("🇩🇪 Frankfurt"))
        assertEquals("RU", GeoIpManager.extractCountryFromFlagEmoji("🇷🇺 Россия"))
        assertNull(GeoIpManager.extractCountryFromFlagEmoji("🌐 unknown"))
    }

    @Test
    fun extractsCountryFromLocalizedAndEnglishRemarks() {
        assertEquals("DE", GeoIpManager.extractCountryFromRemark("🇩🇪 Germany 01"))
        assertEquals("NL", GeoIpManager.extractCountryFromRemark("Netherlands | Amsterdam"))
        assertEquals("RU", GeoIpManager.extractCountryFromRemark("Россия — Москва"))
        assertEquals("GE", GeoIpManager.extractCountryFromRemark("Грузия #2"))
    }

    @Test
    fun extractsOnlyKnownSeparatedCountryCodesFromRemarks() {
        assertEquals("DE", GeoIpManager.extractCountryFromRemark("node [DE] Frankfurt"))
        assertEquals("DE", GeoIpManager.extractCountryFromRemark("Node IP TG MS OK [DE] Frankfurt"))
        assertEquals("US", GeoIpManager.extractCountryFromRemark("proxy-US-04"))
        assertNull(GeoIpManager.extractCountryFromRemark("Node IP TG MS OK NO"))
    }

    @Test
    fun detectsCountryFromHostPrefixAndCountryTld() {
        assertEquals("DE", GeoIpManager.extractCountryFromDomain("de-1.example.com"))
        assertEquals("US", GeoIpManager.extractCountryFromDomain("us2.example.net"))
        assertEquals("RU", GeoIpManager.extractCountryFromDomain("node.example.ru"))
        assertNull(GeoIpManager.extractCountryFromDomain("edge.example.com"))
    }

    @Test
    fun returnsStableFallbackForUnknownCountryCode() {
        assertEquals("ZZ", GeoIpManager.getCountryName("zz"))
        assertEquals("🌐", GeoIpManager.getFlagEmoji("unknown"))
        assertEquals("🌐", GeoIpManager.getFlagEmoji("zz"))
        assertEquals("🌐", GeoIpManager.getFlagEmoji("EU"))
        assertEquals("ZZ 🌐", GeoIpManager.getCountryWithFlag("zz"))
        assertEquals("Планета 🌐", GeoIpManager.getCountryWithFlag(null))
    }
}
