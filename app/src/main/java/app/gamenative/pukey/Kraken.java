package app.gamenative.pukey;

import java.io.IOException;
import java.util.Arrays;

/**
 * Unpacks the Kraken-compressed blocks of the player's game files. Covers the parts of the format that the
 * game's music uses; anything else is an IOException.
 */
final class Kraken {
    private final byte[] in;
    private byte[] out;

    private Kraken(byte[] in) {
        this.in = in;
    }

    static byte[] unpack(byte[] packed, int size) throws IOException {
        try {
            return new Kraken(packed).run(size);
        } catch (IndexOutOfBoundsException | NegativeArraySizeException e) {
            throw new IOException("Damaged block", e);
        }
    }

    private static void check(boolean ok, String what) throws IOException {
        if (!ok) throw new IOException("Kraken: " + what);
    }

    private int u8(int at) {
        return in[at] & 255;
    }

    private int be24(int at) {
        return u8(at) << 16 | u8(at + 1) << 8 | u8(at + 2);
    }

    private byte[] run(int size) throws IOException {
        out = new byte[size];
        int src = 0;
        for (int dst = 0; dst < size; ) {
            int head = u8(src);
            check((head & 15) == 12 && (u8(src + 1) & 127) == 6 && u8(src + 1) < 128, "unknown block");
            src += 2;
            int end = Math.min(size, dst + 0x40000);
            if ((head & 64) != 0) {
                System.arraycopy(in, src, out, dst, end - dst);
                src += end - dst;
            } else {
                int v = be24(src);
                src += 3;
                if ((v & 0x3FFFF) == 0x3FFFF) {
                    check(v >> 18 == 1, "unknown fill");
                    Arrays.fill(out, dst, end, in[src++]);
                } else {
                    int packed = (v & 0x3FFFF) + 1;
                    if (packed == end - dst) System.arraycopy(in, src, out, dst, packed);
                    else quantum(src, src + packed, dst, end);
                    src += packed;
                }
            }
            dst = end;
        }
        return out;
    }

    private void quantum(int src, int srcEnd, int dst, int dstEnd) throws IOException {
        while (dst < dstEnd) {
            int count = Math.min(0x20000, dstEnd - dst);
            int head = be24(src);
            if (head < 0x800000) {
                Bytes b = bytes(src, srcEnd);
                check(b.data.length == count, "wrong size");
                System.arraycopy(b.data, 0, out, dst, count);
                src = b.next;
            } else {
                src += 3;
                int used = head & 0x7FFFF;
                int mode = head >> 19 & 15;
                if (used < count) lz(mode, src, src + used, dst, dst + count);
                else System.arraycopy(in, src, out, dst, count);
                src += used;
            }
            dst += count;
        }
    }

    // ---- Matches

    private void lz(int mode, int src, int end, int dst, int dstEnd) throws IOException {
        check(mode <= 1, "unknown mode");
        if (dst == 0) {
            System.arraycopy(in, src, out, 0, 8);
            src += 8;
            dst = 8;
        }
        Bytes lit = bytes(src, end);
        Bytes cmd = bytes(lit.next, end);
        src = cmd.next;
        int scale = 0;
        byte[] low = null;
        if (u8(src) >= 128) scale = u8(src++) - 127;
        Bytes off = bytes(src, end);
        src = off.next;
        if (scale > 1) {
            Bytes l = bytes(src, end);
            low = l.data;
            src = l.next;
        }
        Bytes len = bytes(src, end);
        src = len.next;

        // Two bit streams: one from the front, one from the back.
        Bits a = new Bits(src, 1);
        Bits b = new Bits(end - 1, -1);
        int n = b.zeros();
        b.take(n);
        int bigCount = b.take(n + 1) - 1;
        int[] offs = new int[off.data.length];
        for (int i = 0; i < offs.length; i++) {
            Bits s = (i & 1) == 0 ? a : b;
            int v = off.data[i] & 255;
            if (scale == 0) {
                if (v < 0xF0) {
                    int k = (v >> 4) + 4;
                    offs[i] = -((((1 << k) | s.take(k)) << 4) + (v & 15) - 248);
                } else {
                    int k = v - 0xF0 + 4;
                    int top = (1 << k) | s.take(k);
                    offs[i] = -(8322816 + (top << 12) + s.take(12));
                }
            } else {
                int k = v >> 3;
                offs[i] = 8 - (((8 + (v & 7)) << k) | s.take(k));
                if (low != null) offs[i] = scale * offs[i] - low[i];
            }
        }
        int[] big = new int[bigCount];
        for (int i = 0; i < bigCount; i++) {
            Bits s = (i & 1) == 0 ? a : b;
            int z = s.zeros();
            s.take(z);
            big[i] = s.take(z + 7) - 64;
        }
        int[] lens = new int[len.data.length];
        for (int i = 0, k = 0; i < lens.length; i++) {
            int v = len.data[i] & 255;
            lens[i] = (v == 255 ? big[k++] + 255 : v) + 3;
        }

        int r0 = -8;
        int r1 = -8;
        int r2 = -8;
        int li = 0;
        int oi = 0;
        int ni = 0;
        boolean delta = mode == 0;
        for (byte c : cmd.data) {
            int f = c & 255;
            int lits = f & 3;
            if (lits == 3) lits = lens[ni++];
            for (int i = 0; i < lits; i++, dst++) out[dst] = (byte) (lit.data[li++] + (delta ? out[dst + r0] : 0));
            int offset;
            switch (f >> 6) {
                case 0: offset = r0; break;
                case 1: offset = r1; r1 = r0; break;
                case 2: offset = r2; r2 = r1; r1 = r0; break;
                default: offset = offs[oi++]; r2 = r1; r1 = r0;
            }
            r0 = offset;
            int match = f >> 2 & 15;
            match = match == 15 ? 14 + lens[ni++] : match + 2;
            check(offset < 0 && dst + offset >= 0 && dst + match <= dstEnd, "bad match");
            for (int i = 0; i < match; i++, dst++) out[dst] = out[dst + offset];
        }
        check(dstEnd - dst == lit.data.length - li && oi == offs.length && ni == lens.length, "leftovers");
        for (; dst < dstEnd; dst++) out[dst] = (byte) (lit.data[li++] + (delta ? out[dst + r0] : 0));
    }

    /** Bits from the top of each byte, reading forwards or backwards. */
    private final class Bits {
        int at;
        final int step;
        int used;

        Bits(int at, int step) {
            this.at = at;
            this.step = step;
        }

        int take(int n) {
            int v = 0;
            while (n > 0) {
                int got = Math.min(n, 8 - used);
                v = v << got | (u8(at) >> 8 - used - got & (1 << got) - 1);
                used += got;
                n -= got;
                if (used == 8) {
                    used = 0;
                    at += step;
                }
            }
            return v;
        }

        /** Zeros up to the next one, which stays unread. */
        int zeros() {
            int a = at;
            int u = used;
            int n = 0;
            while ((u8(a) >> 7 - u & 1) == 0) {
                n++;
                if (++u == 8) {
                    u = 0;
                    a += step;
                }
            }
            return n;
        }
    }

    // ---- Runs of bytes

    private static final class Bytes {
        final byte[] data;
        final int next;

        Bytes(byte[] data, int next) {
            this.data = data;
            this.next = next;
        }
    }

    private Bytes bytes(int src, int end) throws IOException {
        int type = u8(src) >> 4 & 7;
        boolean small = u8(src) >= 128;
        int size;
        if (type == 0) {
            if (small) {
                size = (u8(src) << 8 | u8(src + 1)) & 0xFFF;
                src += 2;
            } else {
                size = be24(src);
                src += 3;
            }
            check(src + size <= end, "too long");
            return new Bytes(Arrays.copyOfRange(in, src, src + size), src + size);
        }
        int count;
        if (small) {
            int v = be24(src);
            size = v & 0x3FF;
            count = size + (v >> 10 & 0x3FF) + 1;
            src += 3;
        } else {
            int v = u8(src + 1) << 24 | be24(src + 2);
            size = v & 0x3FFFF;
            count = ((v >>> 18 | u8(src) << 14) & 0x3FFFF) + 1;
            src += 5;
        }
        check(src + size <= end, "too long");
        byte[] data = new byte[count];
        if (type == 2 || type == 4) huffman(src, src + size, data, type == 4);
        else if (type == 5) pieces(src, src + size, data);
        else if (type == 3) runs(src, src + size, data);
        else throw new IOException("Kraken: coding " + type);
        return new Bytes(data, src + size);
    }

    /** Several runs after each other. */
    private void pieces(int src, int end, byte[] to) throws IOException {
        int n = u8(src++);
        int at = 0;
        if (n >= 128) {
            mixed(n & 63, src, end, to);
            return;
        }
        for (int i = 0; i < n; i++) {
            Bytes b = bytes(src, end);
            System.arraycopy(b.data, 0, to, at, b.data.length);
            at += b.data.length;
            src = b.next;
        }
        check(at == to.length, "wrong size");
    }

    /** Several runs that take turns: a list says whose turn it is and for how many bytes. */
    private void mixed(int n, int src, int end, byte[] to) throws IOException {
        byte[][] from = new byte[n][];
        int[] at = new int[n];
        for (int i = 0; i < n; i++) {
            Bytes b = bytes(src, end);
            from[i] = b.data;
            src = b.next;
        }
        int q = u16(src);
        boolean joined = q >= 0x8000;
        Bytes turns = bytes(src + 2, end);
        byte[] turn = turns.data;
        byte[] size = new byte[turn.length];
        src = turns.next;
        if (joined) {
            for (int i = 0; i < turn.length; i++) {
                size[i] = (byte) (turn[i] >> 4 & 15);
                turn[i] &= 15;
            }
        } else {
            Bytes s = bytes(src, end);
            size = s.data;
            src = s.next;
        }
        Bits a = new Bits(src, 1);
        Bits b = new Bits(src + (q & 0x3FFF) - 1, -1);
        int[] count = new int[size.length];
        for (int i = 0; i < count.length; i++) count[i] = 1 << size[i] | ((i & 1) == 0 ? a : b).take(size[i]);
        int dst = 0;
        int last = turn.length - 1;
        check(turn[last] == 0, "no end");
        for (int i = 0; i < last; i++) {
            int k = turn[i] - 1;
            System.arraycopy(from[k], at[k], to, dst, count[i]);
            at[k] += count[i];
            dst += count[i];
        }
        check(dst == to.length, "wrong size");
    }

    /** Literal and repeat commands from the back, literals from the front. */
    private void runs(int src, int end, byte[] to) throws IOException {
        if (end - src <= 1) {
            Arrays.fill(to, in[src]);
            return;
        }
        byte[] b = in;
        int from = src + 1;
        int last = end;
        if (u8(src) != 0) {
            Bytes head = bytes(src, end);
            b = Arrays.copyOf(head.data, head.data.length + end - head.next);
            System.arraycopy(in, head.next, b, head.data.length, end - head.next);
            from = 0;
            last = b.length;
        }
        int at = 0;
        byte fill = 0;
        while (from < last) {
            int c = b[last - 1] & 255;
            int copy;
            int repeat;
            if (c == 0 || c >= 0x30) {
                last--;
                copy = ~c & 15;
                repeat = c >> 4;
            } else if (c >= 0x10) {
                int v = ((b[last - 1] & 255) << 8 | b[last - 2] & 255) - 4096;
                last -= 2;
                copy = v & 63;
                repeat = v >> 6;
            } else if (c == 1) {
                fill = b[from++];
                last--;
                continue;
            } else if (c >= 9) {
                copy = 0;
                repeat = (((b[last - 1] & 255) << 8 | b[last - 2] & 255) - 0x8FF) * 128;
                last -= 2;
            } else {
                copy = (((b[last - 1] & 255) << 8 | b[last - 2] & 255) - 511) * 64;
                repeat = 0;
                last -= 2;
            }
            System.arraycopy(b, from, to, at, copy);
            from += copy;
            at += copy;
            Arrays.fill(to, at, at + repeat, fill);
            at += repeat;
        }
        check(from == last && at == to.length, "wrong runs");
    }

    private void huffman(int src, int end, byte[] to, boolean halves) throws IOException {
        int[][] syms = new int[12][];
        int[] have = new int[12];
        for (int i = 1; i < 12; i++) syms[i] = new int[256];
        Bits s = new Bits(src, 1);
        int n;
        if (s.take(1) == 0) n = oldLengths(s, syms, have);
        else {
            check(s.take(1) == 0, "unknown lengths");
            n = newLengths(s, syms, have);
        }
        src = s.at + (s.used > 0 ? 1 : 0);
        if (n == 1) {
            Arrays.fill(to, (byte) syms[1][0]);
            return;
        }
        // Codes of up to 11 bits; the streams are read from the low bit, so the table is bit-reversed.
        short[] table = new short[2048];
        int slot = 0;
        for (int len = 1; len < 12; len++) {
            for (int i = 0; i < have[len]; i++) {
                for (int k = 0; k < 1 << 11 - len; k++) table[Integer.reverse(slot++) >>> 21] = (short) (len << 8 | syms[len][i]);
            }
        }
        check(slot == 2048, "bad code");
        if (halves) {
            int half = to.length + 1 >> 1;
            int mid = src + 3 + (u8(src) | u8(src + 1) << 8 | u8(src + 2) << 16);
            src += 3;
            streams(table, src + 2, src + 2 + u16(src), mid, to, 0, half);
            streams(table, mid + 2, mid + 2 + u16(mid), end, to, half, to.length);
        } else {
            streams(table, src + 2, src + 2 + u16(src), end, to, 0, to.length);
        }
    }

    private int u16(int at) {
        return u8(at) | u8(at + 1) << 8;
    }

    /** Three streams taking turns: from the start, backwards from the end, and from the middle. */
    private void streams(short[] table, int a, int c, int b, byte[] to, int at, int end) {
        int middle = c;
        int last = b;
        int av = 0;
        int an = 0;
        int bv = 0;
        int bn = 0;
        int cv = 0;
        int cn = 0;
        while (at < end) {
            while (an < 11) {
                if (a < middle) av |= u8(a) << an;
                a++;
                an += 8;
            }
            int t = table[av & 2047];
            av >>>= t >> 8;
            an -= t >> 8;
            to[at++] = (byte) t;
            if (at >= end) break;
            while (bn < 11) {
                b--;
                if (b >= middle) bv |= u8(b) << bn;
                bn += 8;
            }
            t = table[bv & 2047];
            bv >>>= t >> 8;
            bn -= t >> 8;
            to[at++] = (byte) t;
            if (at >= end) break;
            while (cn < 11) {
                if (c < last) cv |= u8(c) << cn;
                c++;
                cn += 8;
            }
            t = table[cv & 2047];
            cv >>>= t >> 8;
            cn -= t >> 8;
            to[at++] = (byte) t;
        }
    }

    private int oldLengths(Bits s, int[][] syms, int[] have) throws IOException {
        if (s.take(1) == 0) {
            int n = s.take(8);
            check(n > 0, "no symbols");
            if (n == 1) {
                syms[1][0] = s.take(8);
                return 1;
            }
            int bits = s.take(3);
            for (int i = 0; i < n; i++) {
                int sym = s.take(8);
                int len = s.take(bits) + 1;
                syms[len][have[len]++] = sym;
            }
            return n;
        }
        int sym = 0;
        int total = 0;
        int average = 32;
        int forced = s.take(2);
        boolean skip = s.take(1) == 1;
        do {
            if (!skip) {
                sym += s.take(2 * (s.zeros() + 1)) - 1;
                if (sym >= 256) break;
            }
            skip = false;
            int n = s.take(2 * (s.zeros() + 1)) - 1;
            total += n;
            for (; n > 0; n--) {
                int z = s.zeros();
                int v = s.take(z + forced + 1) + (z - 1 << forced);
                int len = (-(v & 1) ^ v >> 1) + (average + 2 >> 2);
                average = len + (3 * average + 2 >> 2);
                syms[len][have[len]++] = sym++;
            }
        } while (sym != 256);
        return total;
    }

    private int newLengths(Bits s, int[][] syms, int[] have) throws IOException {
        int forced = s.take(2);
        int n = s.take(8) + 1;
        int extra = 0;
        if (n != 256) {
            int x = 2 * Math.min(257 - n, n);
            int y = 32 - Integer.numberOfLeadingZeros(x - 1);
            int z = (1 << y) - x;
            int v = s.take(y - 1);
            extra = v >= z ? (v << 1 | s.take(1)) - z : v;
        }
        int[] code = new int[n + extra];
        for (int i = 0; i < code.length; i++) {
            code[i] = s.zeros();
            s.take(code[i]);
            s.take(1);
        }
        if (forced > 0) for (int i = 0; i < n; i++) code[i] = code[i] << forced | s.take(forced);
        int sum = 0x1E;
        for (int i = 0; i < n; i++) {
            int v = -(code[i] & 1) ^ code[i] >> 1;
            code[i] = v + (sum >> 2) + 1;
            sum += v;
        }
        // The used symbols as ranges with gaps between them.
        int sym = 0;
        int k = n;
        if ((extra & 1) == 1) {
            int v = code[k++];
            sym = s.take(v + 1) + (1 << v + 1) - 1;
        }
        int done = 0;
        for (int i = 0; i <= extra >> 1; i++) {
            int num = n - done;
            int gap = 0;
            if (i < extra >> 1) {
                int v = code[k++];
                num = s.take(v) + (1 << v);
                v = code[k++];
                gap = s.take(v + 1) + (1 << v + 1) - 1;
            }
            for (int j = 0; j < num; j++) {
                int len = code[done++];
                syms[len][have[len]++] = sym++;
            }
            sym += gap;
        }
        return n;
    }
}
