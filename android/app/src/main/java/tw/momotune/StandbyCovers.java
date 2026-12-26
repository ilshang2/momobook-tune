// SPDX-License-Identifier: Apache-2.0
package tw.momotune;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 書封模式挑圖：cover_<來源>.jpg（檔案時間＝最後閱讀時間）與舊的 cover.jpg（HyRead），新的排前面。不依賴 Android。 */
final class StandbyCovers {
    /** 解碼後的像素上限，超過就再縮小一半（ARGB 每像素 4 bytes，約 24 MB）。 */
    static final long MAX_PIXELS = 6_000_000;
    static final long MAX_BYTES = 30L << 20;

    private StandbyCovers() {}

    /**
     * 依最後閱讀時間由新到舊排好的封面檔，壞圖時換下一個。
     * known：已從書櫃資料庫查到的時間（來源 → 毫秒），比檔案時間優先。
     */
    static List<File> candidates(File dir, Map<String, Long> known) {
        List<File> r = new ArrayList<>();
        Map<File, Long> time = new HashMap<>();
        File[] all = dir.listFiles();
        if (all == null) return r;
        for (File f : all) {
            String src = source(f.getName());
            if (src == null || !f.isFile() || f.length() == 0 || f.length() > MAX_BYTES) continue;
            Long k = known.get(src);
            time.put(f, k != null && k > 0 ? k : f.lastModified());
            r.add(f);
        }
        r.sort((a, b) -> {
            int c = Long.compare(time.get(b), time.get(a));
            return c != 0 ? c : a.getName().compareTo(b.getName());
        });
        return r;
    }

    /** cover.jpg → hyread；cover_momo.jpg → momo；其他檔案 → null。 */
    static String source(String name) {
        if (name.equals("cover.jpg")) return "hyread";
        return name.matches("cover_[a-z0-9]{1,20}\\.jpg") ? name.substring(6, name.length() - 4) : null;
    }

    /** 秒 → 毫秒；無效的時間回傳 0。 */
    static long millis(long t) { return t <= 0 ? 0 : t < 100_000_000_000L ? t * 1000 : t; }

    /** BitmapFactory 的 inSampleSize：縮到仍不小於顯示尺寸，且不超過 MAX_PIXELS。0＝尺寸不合理，不要解碼。 */
    static int sampleSize(int w, int h, int boxW, int boxH) {
        if (w <= 0 || h <= 0 || w > 30000 || h > 30000) return 0;
        int s = 1;
        // 圖等比例縮進框裡，由縮得比較多的那一邊決定
        while (w / (s * 2) >= boxW || h / (s * 2) >= boxH) s *= 2;
        while ((long) (w / s) * (h / s) > MAX_PIXELS) s *= 2;
        return s;
    }

    /** 從欄位清單挑第一個存在的（不分大小寫），都沒有回傳 null。 */
    static String column(List<String> have, String... want) {
        for (String w : want) for (String h : have) if (h.equalsIgnoreCase(w)) return h;
        return null;
    }
}
