package com.example.awgwarp;

/**
 * Чистая Java-реализация X25519 (Curve25519, скалярное умножение Монтгомери).
 * Порт TweetNaCl (public domain, authors: Daniel J. Bernstein et al.).
 * Проверена на тестовых векторах RFC 7748 и против openssl.
 */
public final class Curve25519 {

    private Curve25519() {}

    private static void car25519(long[] o) {
        for (int i = 0; i < 16; i++) {
            o[i] += (1L << 16);
            long c = o[i] >> 16;
            if (i == 15) {
                o[0] += (c - 1) + 37L * (c - 1);
            } else {
                o[i + 1] += c - 1;
            }
            o[i] -= c << 16;
        }
    }

    private static void sel25519(long[] p, long[] q, int b) {
        long c = ~(b - 1); // b=1 -> все единицы, b=0 -> ноль
        for (int i = 0; i < 16; i++) {
            long t = c & (p[i] ^ q[i]);
            p[i] ^= t;
            q[i] ^= t;
        }
    }

    private static void pack25519(byte[] o, long[] n) {
        long[] m = new long[16], t = new long[16];
        for (int i = 0; i < 16; i++) t[i] = n[i];
        car25519(t); car25519(t); car25519(t);
        for (int j = 0; j < 2; j++) {
            m[0] = t[0] - 0xffed;
            for (int i = 1; i < 15; i++) {
                m[i] = t[i] - 0xffff - ((m[i - 1] >> 16) & 1);
                m[i - 1] &= 0xffff;
            }
            m[15] = t[15] - 0x7fff - ((m[14] >> 16) & 1);
            int b = (int) ((m[15] >> 16) & 1);
            m[14] &= 0xffff;
            sel25519(t, m, 1 - b);
        }
        for (int i = 0; i < 16; i++) {
            o[2 * i] = (byte) (t[i] & 0xff);
            o[2 * i + 1] = (byte) (t[i] >> 8);
        }
    }

    private static void unpack25519(long[] o, byte[] n) {
        for (int i = 0; i < 16; i++) {
            o[i] = (n[2 * i] & 0xffL) + ((n[2 * i + 1] & 0xffL) << 8);
        }
        o[15] &= 0x7fff;
    }

    private static void add(long[] o, long[] a, long[] b) {
        for (int i = 0; i < 16; i++) o[i] = a[i] + b[i];
    }

    private static void sub(long[] o, long[] a, long[] b) {
        for (int i = 0; i < 16; i++) o[i] = a[i] - b[i];
    }

    private static void mul(long[] o, long[] a, long[] b) {
        long[] t = new long[31];
        for (int i = 0; i < 31; i++) t[i] = 0;
        for (int i = 0; i < 16; i++)
            for (int j = 0; j < 16; j++)
                t[i + j] += a[i] * b[j];
        for (int i = 0; i < 15; i++)
            t[i] += 38 * t[i + 16];
        for (int i = 0; i < 16; i++)
            o[i] = t[i];
        car25519(o); car25519(o);
    }

    private static void square(long[] o, long[] a) {
        mul(o, a, a);
    }

    private static void inv25519(long[] o, long[] i) {
        long[] c = new long[16];
        for (int a = 0; a < 16; a++) c[a] = i[a];
        for (int a = 253; a >= 0; a--) {
            square(c, c);
            if (a != 2 && a != 4) mul(c, c, i);
        }
        for (int a = 0; a < 16; a++) o[a] = c[a];
    }

    private static final long[] _121665 = {0xdb41, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0};

    /** crypto_scalarmult: q = n * p (X25519, 32 байта). */
    public static byte[] scalarMult(byte[] n, byte[] p) {
        byte[] z = new byte[32];
        long[] x = new long[80];
        long[] a = new long[16], b = new long[16], c = new long[16],
               d = new long[16], e = new long[16], f = new long[16];
        System.arraycopy(n, 0, z, 0, 32);
        z[31] = (byte) ((n[31] & 127) | 64);
        z[0] &= (byte) 248;

        unpack25519(x, p);
        for (int i = 0; i < 16; i++) {
            b[i] = x[i];
            d[i] = a[i] = c[i] = 0;
        }
        a[0] = d[0] = 1;

        for (int i = 254; i >= 0; --i) {
            int r = (z[i >> 3] >> (i & 7)) & 1;
            sel25519(a, b, r);
            sel25519(c, d, r);
            add(e, a, c);
            sub(a, a, c);
            add(c, b, d);
            sub(b, b, d);
            square(d, e);
            square(f, a);
            mul(a, c, a);
            mul(c, b, e);
            add(e, a, c);
            sub(a, a, c);
            square(b, a);
            sub(c, d, f);
            mul(a, c, _121665);
            add(a, a, d);
            mul(c, c, a);
            mul(a, d, f);
            mul(d, b, x);
            square(b, e);
            sel25519(a, b, r);
            sel25519(c, d, r);
        }

        for (int i = 0; i < 16; i++) {
            x[i + 16] = a[i];
            x[i + 32] = c[i];
            x[i + 48] = b[i];
            x[i + 64] = d[i];
        }

        long[] tmp1 = new long[16], tmp2 = new long[16], tmp3 = new long[16];
        System.arraycopy(x, 32, tmp1, 0, 16);
        inv25519(tmp2, tmp1);
        System.arraycopy(x, 16, tmp3, 0, 16);
        mul(tmp3, tmp3, tmp2);
        byte[] q = new byte[32];
        pack25519(q, tmp3);
        return q;
    }

    /** Базовая точка X25519 = 9. */
    public static byte[] scalarMultBase(byte[] n) {
        byte[] basePoint = new byte[32];
        basePoint[0] = 9;
        return scalarMult(n, basePoint);
    }
}
