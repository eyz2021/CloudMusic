package com.cloudmusic.mod.ncm.math;

import java.nio.charset.StandardCharsets;

/**
 * Minimal Hex codec — only what CryptoUtil needs.
 */
public class Hex {

    private static final char[] DIGITS_LOWER = {'0','1','2','3','4','5','6','7','8','9','a','b','c','d','e','f'};

    public static char[] encodeHex(byte[] data) {
        return encodeHex(data, DIGITS_LOWER);
    }

    static char[] encodeHex(byte[] data, char[] toDigits) {
        int l = data.length;
        char[] out = new char[l << 1];
        for (int i = 0, j = 0; i < l; i++) {
            out[j++] = toDigits[(0xF0 & data[i]) >>> 4];
            out[j++] = toDigits[0x0F & data[i]];
        }
        return out;
    }

    public static String encodeHexString(byte[] data) {
        return new String(encodeHex(data));
    }

    public static byte[] decodeHex(String data) {
        int len = data.length();
        byte[] out = new byte[len >> 1];
        for (int i = 0, j = 0; j < len; i++) {
            int f = Character.digit(data.charAt(j), 16) << 4;
            j++;
            f |= Character.digit(data.charAt(j), 16);
            j++;
            out[i] = (byte) (f & 0xFF);
        }
        return out;
    }
}
