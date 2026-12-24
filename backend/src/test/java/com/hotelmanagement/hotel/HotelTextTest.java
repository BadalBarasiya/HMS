package com.hotelmanagement.hotel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class HotelTextTest {

    @Test
    void stripsEveryKindOfLeadingAndTrailingWhitespace() {
        assertEquals("101", HotelText.strip(" \t\n101\r\f\u000b "));
        assertEquals("101", HotelText.strip("\u00a0101\u3000"));
        assertEquals("101", HotelText.strip("\u2003\u202f101\u2028\u2029\u0085"));
    }

    @Test
    void keepsWhitespaceBetweenWords() {
        assertEquals("Ground Floor", HotelText.strip("  Ground Floor  "));
        assertEquals("A\tB", HotelText.strip("A\tB"));
    }

    @Test
    void blankInputsBecomeEmptyOrNull() {
        assertEquals("", HotelText.strip(" \t\n\u00a0"));
        assertNull(HotelText.strip(null));
        assertNull(HotelText.stripToNull(" \t\n\u00a0"));
        assertNull(HotelText.stripToNull(""));
        assertNull(HotelText.stripToNull(null));
        assertTrue(HotelText.isBlank("\u3000"));
    }
}
