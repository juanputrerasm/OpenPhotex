package openphotex.internal;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import openphotex.Windows1252;
import org.junit.jupiter.api.Test;

/** Expected values are what Node gives. */
class JsTest {
    @Test
    void numbers() {
        assertEquals(-2, Js.round(-2.5));
        assertEquals(3, Js.round(2.5));
        assertEquals(0, Js.round(0.49999999999999994));
        assertEquals(-1, Js.toInt32(4294967295.0));
        assertEquals(-1, Js.toInt32(-1.5));
        assertEquals(4294967295L, Js.toUint32(-1));
        assertEquals(1661992960, Js.toInt32(1e20));
        assertEquals(7, Js.toUint8(256 + 7.9));
        assertEquals(2, Js.toUint8Clamp(2.5));
        assertEquals(4, Js.toUint8Clamp(3.5));
    }

    @Test
    void readsNumbers() {
        assertEquals(1.5, Js.parseFloat("  1.5abc"));
        assertEquals(-0.5, Js.parseFloat("-.5"));
        assertEquals(1, Js.parseFloat("1e"));
        assertEquals(Double.NaN, Js.parseFloat("."));
        assertEquals(12, Js.parseInt("12.9"));
        assertEquals(Double.NaN, Js.parseInt("x1"));
        assertEquals(0, Js.number("  "));
        assertEquals(31, Js.number("0x1F"));
        assertEquals(Double.NaN, Js.number("1.5f"));
        assertEquals(5, Js.number("5."));
    }

    @Test
    void writesNumbers() {
        assertEquals("0", Js.string(-0.0));
        assertEquals("2e-323", Js.string(2.0e-323));
        assertEquals("0.1", Js.string(0.1));
        assertEquals("20000000000000000", Js.string(2.0e16));
        assertEquals("1e+21", Js.string(1e21));
        assertEquals("1.5e-7", Js.string(1.5e-7));
        assertEquals("0.000001", Js.string(0.000001));
        assertEquals("-123.456", Js.string(-123.456));
        assertEquals("1.00", Js.toFixed(1.005, 2));
        assertEquals("0.13", Js.toFixed(0.125, 2));
        assertEquals("-0.00", Js.toFixed(-0.001, 2));
        assertEquals("3", Js.toFixed(2.5, 0));
    }

    @Test
    void text() {
        byte[] all = new byte[256];
        for (int i = 0; i < 256; i++) all[i] = (byte) i;
        assertArrayEquals(all, Windows1252.encode(Windows1252.decode(all)));
        assertEquals("a \u0085", Js.trim("\u00A0 a \u0085"));
    }
}
