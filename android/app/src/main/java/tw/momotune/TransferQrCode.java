package tw.momotune;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * 小型 QR 編碼器（依 ISO/IEC 18004 自行撰寫，沒有複製其他程式庫）。
 * 只做這裡用得到的：位元組模式、容錯等級 M、版本 1–10（最多 213 個位元組）。
 */
final class TransferQrCode {
    /** 每個版本：{每塊的容錯碼數, 第一組塊數, 第一組資料碼數, 第二組塊數, 第二組資料碼數}。 */
    private static final int[][] M = {
            {10, 1, 16, 0, 0}, {16, 1, 28, 0, 0}, {26, 1, 44, 0, 0}, {18, 2, 32, 0, 0}, {24, 2, 43, 0, 0},
            {16, 4, 27, 0, 0}, {18, 4, 31, 0, 0}, {22, 2, 38, 2, 39}, {22, 3, 36, 2, 37}, {26, 4, 43, 1, 44}};
    private static final int[][] ALIGN = {{}, {6, 18}, {6, 22}, {6, 26}, {6, 30}, {6, 34}, {6, 22, 38}, {6, 24, 42}, {6, 26, 46}, {6, 28, 50}};

    /** 回傳 [y][x]，true＝黑；不含四周留白。 */
    static boolean[][] encode(String text) {
        byte[] d = text.getBytes(StandardCharsets.UTF_8);
        int v = 1;
        while (4 + (v < 10 ? 8 : 16) + d.length * 8 > capacity(v) * 8)
            if (++v > 10) throw new IllegalArgumentException("內容太長，放不進 QR");
        TransferQrCode q = new TransferQrCode(v);
        q.place(q.codewords(d));
        return q.best();
    }

    private static int capacity(int v) { int[] m = M[v - 1]; return m[1] * m[2] + m[3] * m[4]; }

    private final int ver, n;
    private final boolean[][] on, fixed;

    private TransferQrCode(int v) {
        ver = v; n = 17 + 4 * v;
        on = new boolean[n][n]; fixed = new boolean[n][n];
        for (int i = 0; i < n; i++) { set(6, i, i % 2 == 0); set(i, 6, i % 2 == 0); }
        finder(3, 3); finder(n - 4, 3); finder(3, n - 4);
        int[] a = ALIGN[v - 1];
        for (int x : a) for (int y : a) {
            if (x == 6 && y == 6 || x == 6 && y == n - 7 || x == n - 7 && y == 6) continue;
            for (int dy = -2; dy <= 2; dy++) for (int dx = -2; dx <= 2; dx++)
                set(x + dx, y + dy, Math.max(Math.abs(dx), Math.abs(dy)) != 1);
        }
        format(0);
        if (v >= 7) {
            int r = v;
            for (int i = 0; i < 12; i++) r = r << 1 ^ (r >> 11) * 0x1F25;
            int bits = v << 12 | r;
            for (int i = 0; i < 18; i++) {
                boolean b = (bits >> i & 1) != 0;
                set(n - 11 + i % 3, i / 3, b); set(i / 3, n - 11 + i % 3, b);
            }
        }
    }

    private void set(int x, int y, boolean b) { on[y][x] = b; fixed[y][x] = true; }

    private void finder(int cx, int cy) {
        for (int dy = -4; dy <= 4; dy++) for (int dx = -4; dx <= 4; dx++) {
            int x = cx + dx, y = cy + dy, r = Math.max(Math.abs(dx), Math.abs(dy));
            if (x >= 0 && y >= 0 && x < n && y < n) set(x, y, r != 2 && r != 4);
        }
    }

    private void format(int mask) {
        int r = mask; // 容錯等級 M 的代號是 00
        for (int i = 0; i < 10; i++) r = r << 1 ^ (r >> 9) * 0x537;
        int bits = (mask << 10 | r) ^ 0x5412;
        for (int i = 0; i < 15; i++) {
            boolean b = (bits >> i & 1) != 0;
            if (i < 6) set(8, i, b); else if (i < 8) set(8, i + 1, b); else if (i == 8) set(7, 8, b); else set(14 - i, 8, b);
            if (i < 8) set(n - 1 - i, 8, b); else set(8, n - 15 + i, b);
        }
        set(8, n - 8, true);
    }

    /** 資料位元 → 補滿 → 分塊算容錯碼 → 交錯排列。 */
    private byte[] codewords(byte[] d) {
        int[] m = M[ver - 1];
        int cap = capacity(ver);
        byte[] data = new byte[cap];
        int[] p = {0};
        put(data, p, 4, 4); put(data, p, d.length, ver < 10 ? 8 : 16);
        for (byte b : d) put(data, p, b & 255, 8);
        int used = (Math.min(cap * 8, p[0] + 4) + 7) / 8;
        for (int i = used; i < cap; i++) data[i] = (byte) ((i - used) % 2 == 0 ? 0xEC : 0x11);

        int blocks = m[1] + m[3], ec = m[0], off = 0, o = 0;
        byte[][] ds = new byte[blocks][], es = new byte[blocks][];
        for (int i = 0; i < blocks; i++) {
            int len = i < m[1] ? m[2] : m[4];
            ds[i] = Arrays.copyOfRange(data, off, off + len);
            es[i] = ecc(ds[i], ec);
            off += len;
        }
        byte[] out = new byte[cap + blocks * ec];
        for (int i = 0; i < Math.max(m[2], m[4]); i++) for (byte[] b : ds) if (i < b.length) out[o++] = b[i];
        for (int i = 0; i < ec; i++) for (byte[] b : es) out[o++] = b[i];
        return out;
    }

    private static void put(byte[] a, int[] p, int v, int len) {
        for (int i = len - 1; i >= 0; i--, p[0]++) if ((v >> i & 1) != 0) a[p[0] >> 3] |= (byte) (128 >> (p[0] & 7));
    }

    /** GF(256) 乘法，生成多項式 0x11D。 */
    private static int mul(int a, int b) {
        int r = 0;
        for (; b > 0; b >>= 1) { if ((b & 1) != 0) r ^= a; a <<= 1; if (a > 255) a ^= 0x11D; }
        return r;
    }

    /** Reed–Solomon 餘式。 */
    private static byte[] ecc(byte[] d, int n) {
        int[] g = new int[n]; // 首項 1 省略，次數由高到低
        g[n - 1] = 1;
        for (int i = 0, root = 1; i < n; i++, root = mul(root, 2))
            for (int j = 0; j < n; j++) g[j] = mul(g[j], root) ^ (j + 1 < n ? g[j + 1] : 0);
        int[] r = new int[n];
        for (byte b : d) {
            int f = (b & 255) ^ r[0];
            System.arraycopy(r, 1, r, 0, n - 1);
            r[n - 1] = 0;
            for (int j = 0; j < n; j++) r[j] ^= mul(g[j], f);
        }
        byte[] o = new byte[n];
        for (int i = 0; i < n; i++) o[i] = (byte) r[i];
        return o;
    }

    /** 從右下角開始，兩欄一組上下來回填。 */
    private void place(byte[] c) {
        int i = 0;
        boolean up = true;
        for (int right = n - 1; right > 0; right -= 2, up = !up) {
            if (right == 6) right--;
            for (int k = 0; k < n; k++) for (int x = right; x > right - 2; x--) {
                int y = up ? n - 1 - k : k;
                if (fixed[y][x]) continue;
                on[y][x] = i < c.length * 8 && (c[i >> 3] >> (7 - (i & 7)) & 1) != 0;
                i++;
            }
        }
    }

    private static boolean mask(int m, int x, int y) {
        switch (m) {
            case 0: return (x + y) % 2 == 0;
            case 1: return y % 2 == 0;
            case 2: return x % 3 == 0;
            case 3: return (x + y) % 3 == 0;
            case 4: return (x / 3 + y / 2) % 2 == 0;
            case 5: return x * y % 2 + x * y % 3 == 0;
            case 6: return (x * y % 2 + x * y % 3) % 2 == 0;
            default: return ((x + y) % 2 + x * y % 3) % 2 == 0;
        }
    }

    private void flip(int m) {
        for (int y = 0; y < n; y++) for (int x = 0; x < n; x++) if (!fixed[y][x] && mask(m, x, y)) on[y][x] ^= true;
    }

    /** 八種遮罩都試，挑扣分最少的。 */
    private boolean[][] best() {
        int pick = 0, low = Integer.MAX_VALUE;
        for (int m = 0; m < 8; m++) {
            flip(m); format(m);
            int s = penalty();
            if (s < low) { low = s; pick = m; }
            flip(m);
        }
        flip(pick); format(pick);
        return on;
    }

    private int penalty() {
        int s = 0, dark = 0;
        for (int dir = 0; dir < 2; dir++) for (int i = 0; i < n; i++) {
            int run = 0, hist = 0;
            for (int j = 0; j < n; j++) {
                boolean b = dir == 0 ? on[i][j] : on[j][i];
                run = j > 0 && b == (dir == 0 ? on[i][j - 1] : on[j - 1][i]) ? run + 1 : 1;
                if (run == 5) s += 3; else if (run > 5) s++;
                hist = (hist << 1 | (b ? 1 : 0)) & 0x7FF;
                if (j >= 10 && (hist == 0x05D || hist == 0x5D0)) s += 40;
            }
        }
        for (int y = 0; y < n; y++) for (int x = 0; x < n; x++) {
            boolean b = on[y][x];
            if (b) dark++;
            if (x + 1 < n && y + 1 < n && b == on[y][x + 1] && b == on[y + 1][x] && b == on[y + 1][x + 1]) s += 3;
        }
        return s + Math.abs(dark * 20 - n * n * 10) / (n * n) * 10;
    }
}
