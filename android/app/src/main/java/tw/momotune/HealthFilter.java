// SPDX-License-Identifier: Apache-2.0
package tw.momotune;

import java.util.regex.Pattern;

/**
 * 健康報告唯一的去識別化出口：每個值放進報告之前都要經過這裡。
 * 遮掉 MAC、IP、網址、Email、權杖、序號；看起來像帳號、網路名稱、序號的欄位整個不收。
 */
final class HealthFilter {
    private HealthFilter() {}

    static final String MASK = "[已隱藏]";

    private static final Pattern SECRET_KEY = Pattern.compile(
            "(?i)serial|序號|imei|meid|android_?id|\\bmac\\b|macaddr|bssid|ssid|網路名稱|ip ?位址|ipaddr|token|權杖|password|passwd|密碼|secret|account|帳號|驗證碼|\\bpin\\b");
    /** 文字裡的「ssid=xxx」「token: xxx」：連同後面的值一起遮。 */
    private static final Pattern PAIR = Pattern.compile(
            "(?i)(serial(?:no)?|bssid|ssid|imei|meid|android_?id|access_?token|token|password|passwd|secret|序號|權杖|密碼|驗證碼|bearer)(\\s*[=:：]\\s*|\\s+)(\"[^\"]*\"|\\S+)");
    private static final Pattern URL = Pattern.compile("(?i)\\b[a-z][a-z0-9+.-]*://\\S+");
    private static final Pattern EMAIL = Pattern.compile("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}");
    private static final Pattern MAC = Pattern.compile("(?i)(?<![0-9a-f])[0-9a-f]{2}(?:[:-][0-9a-f]{2}){5}(?![0-9a-f])");
    private static final Pattern IPV6 = Pattern.compile(
            "(?i)(?<![0-9a-z:])(?:(?:[0-9a-f]{1,4}:){7}[0-9a-f]{1,4}|(?:[0-9a-f]{1,4}(?::[0-9a-f]{1,4})*)?::(?:[0-9a-f]{1,4}(?::[0-9a-f]{1,4})*)?)(?:%\\w+)?(?![0-9a-z:])");
    private static final Pattern IPV4 = Pattern.compile("(?<![0-9.])(?:\\d{1,3}\\.){3}\\d{1,3}(?![0-9.])");
    private static final Pattern JWT = Pattern.compile("eyJ[A-Za-z0-9_-]{5,}(?:\\.[A-Za-z0-9_-]+)*");
    /** 32 字以上、同時有英文和數字的連續字串：權杖、雜湊。 */
    private static final Pattern LONG = Pattern.compile("(?<![A-Za-z0-9_-])(?=[A-Za-z0-9_-]*[0-9])(?=[A-Za-z0-9_-]*[A-Za-z])[A-Za-z0-9_-]{32,}");
    /** 12 字以上、沒有分隔、至少 6 個數字的大寫英數：常見的裝置序號。 */
    private static final Pattern SERIAL = Pattern.compile("(?<![A-Za-z0-9_])(?=(?:[A-Z]*[0-9]){6})(?=[0-9]*[A-Z])[A-Z0-9]{12,}(?![A-Za-z0-9_])");
    private static final Pattern VERSION = Pattern.compile("[0-9A-Za-z._+() -]{1,80}");

    /** 這個欄位名稱本身就代表私人資料，不該出現在報告裡。 */
    static boolean secretKey(String key) { return key != null && SECRET_KEY.matcher(key).find(); }

    static String text(String s) {
        if (s == null) return null;
        s = PAIR.matcher(s).replaceAll("$1=" + MASK);
        s = URL.matcher(s).replaceAll(MASK);
        s = EMAIL.matcher(s).replaceAll(MASK);
        s = MAC.matcher(s).replaceAll(MASK);
        s = IPV6.matcher(s).replaceAll(MASK);
        s = IPV4.matcher(s).replaceAll(MASK);
        s = JWT.matcher(s).replaceAll(MASK);
        s = LONG.matcher(s).replaceAll(MASK);
        return SERIAL.matcher(s).replaceAll(MASK);
    }

    /** PackageManager 給的版本字串：四段版本（例如 8.154.0.100）長得像 IP，所以不套 IP 規則，只限制字元。 */
    static String version(String s) {
        if (s == null) return null;
        if (!VERSION.matcher(s).matches()) return text(s);
        return LONG.matcher(JWT.matcher(s).replaceAll(MASK)).replaceAll(MASK);
    }
}
