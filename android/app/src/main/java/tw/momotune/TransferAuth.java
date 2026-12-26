package tw.momotune;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.LongSupplier;

/**
 * 無線傳書的登入：6 位數驗證碼、全域錯誤計數與鎖定、工作階段與 CSRF 權杖。
 * 計數不分來源 IP：同網段的人可以換 IP，分開算等於沒有上限。
 */
final class TransferAuth {
    static final int MAX_FAILS = 5, MAX_SESSIONS = 10;
    static final long LOCK_MS = 5 * 60_000L, LOCK_MAX_MS = 24 * 3600_000L;
    private static final SecureRandom RND = new SecureRandom();

    final String pin;
    /** 登入表單用的權杖，別的網站讀不到登入頁就拿不到，不能拿使用者的瀏覽器來亂猜。 */
    final String loginToken = token();
    private final LongSupplier clock;
    private final Map<String, String> sessions = new LinkedHashMap<>(); // 工作階段 → CSRF
    private int fails, rounds;
    private long lockedUntil;

    TransferAuth(String pin, LongSupplier clock) { this.pin = pin; this.clock = clock; }

    static String newPin() { return String.format(Locale.ROOT, "%06d", RND.nextInt(1_000_000)); }

    static String token() {
        byte[] b = new byte[24];
        RND.nextBytes(b);
        StringBuilder s = new StringBuilder();
        for (byte x : b) s.append(String.format(Locale.ROOT, "%02x", x & 255));
        return s.toString();
    }

    /** 固定時間比較，不會從回應快慢看出對了幾個字。 */
    static boolean same(String a, String b) {
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }

    /** 還要鎖多久（毫秒），0＝沒有鎖。 */
    synchronized long lockedMs() { return Math.max(0, lockedUntil - clock.getAsLong()); }

    synchronized int triesLeft() { return MAX_FAILS - fails; }

    /** 驗證碼正確回傳新的工作階段；錯誤或鎖定中回傳 null（鎖定時連正確的碼也不收）。 */
    synchronized String login(String given) {
        if (lockedMs() > 0) return null;
        if (!same(pin, given)) {
            if (++fails >= MAX_FAILS) {
                fails = 0;
                lockedUntil = clock.getAsLong() + Math.min(LOCK_MAX_MS, LOCK_MS << Math.min(rounds++, 16));
            }
            return null;
        }
        fails = 0; // rounds 不歸零：主人登入成功，不代表猜碼的人可以重新計算
        if (sessions.size() >= MAX_SESSIONS) sessions.remove(sessions.keySet().iterator().next());
        String s = token();
        sessions.put(s, token());
        return s;
    }

    /** 工作階段有效就回傳它的 CSRF 權杖，否則 null。 */
    synchronized String csrf(String session) {
        String hit = null;
        for (Map.Entry<String, String> e : sessions.entrySet()) if (same(e.getKey(), session)) hit = e.getValue();
        return hit;
    }

    synchronized void logout(String session) { sessions.remove(session); }
}
