package com.mancat.engine.net;

public final class Base64Util {
    private static final int[] DECODE = new int[128];

    static {
        java.util.Arrays.fill(DECODE, -1);
        String alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
        for (int i = 0; i < alphabet.length(); i++) DECODE[alphabet.charAt(i)] = i;
        DECODE['-'] = 62;
        DECODE['_'] = 63;
    }

    private Base64Util() {
    }

    public static byte[] decode(String s) {
        if (s == null) return new byte[0];
        int len = s.length();
        byte[] out = new byte[len * 3 / 4 + 3];
        int outLen = 0;
        int buffer = 0;
        int bits = 0;
        for (int i = 0; i < len; i++) {
            char c = s.charAt(i);
            if (c == '=') break;
            if (c >= 128) continue;
            int v = DECODE[c];
            if (v < 0) continue;
            buffer = (buffer << 6) | v;
            bits += 6;
            if (bits >= 8) {
                bits -= 8;
                out[outLen++] = (byte) (buffer >> bits);
            }
        }
        byte[] result = new byte[outLen];
        System.arraycopy(out, 0, result, 0, outLen);
        return result;
    }
}
