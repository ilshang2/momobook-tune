// SRC: android/app/src/main/java/tw/momotune/StandbyCovers.java android/app/src/main/java/tw/momotune/DashAlarmPlan.java
package tw.momotune;

import java.io.File;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;

/** 書封挑選、縮圖倍率、立架鬧鐘判斷。 */
public class StandbyCoversTest {
    static void eq(Object a, Object b) { if (!java.util.Objects.equals(a, b)) throw new AssertionError("預期 " + b + "，得到 " + a); }

    static void put(File dir, String name, long time) throws Exception {
        File f = new File(dir, name);
        Files.write(f.toPath(), new byte[]{1});
        f.setLastModified(time);
    }

    static String names(List<File> l) { StringBuilder b = new StringBuilder(); for (File f : l) b.append(f.getName()).append(' '); return b.toString().trim(); }

    public static void main(String[] a) throws Exception {
        File dir = Files.createTempDirectory("covers").toFile();
        try {
            eq(names(StandbyCovers.candidates(dir, Map.of())), "");
            put(dir, "cover.jpg", 1_700_000_000_000L);
            put(dir, "cover_koreader.jpg", 1_700_000_300_000L);
            put(dir, "cover_momo.jpg", 1_700_000_100_000L);
            put(dir, "cover_momo.src", 1_800_000_000_000L);
            put(dir, "cover_Bad-1.jpg", 1_800_000_000_000L);
            new File(dir, "cover_kobo.jpg").createNewFile(); // 空檔
            eq(names(StandbyCovers.candidates(dir, Map.of())), "cover_koreader.jpg cover_momo.jpg cover.jpg");
            eq(names(StandbyCovers.candidates(dir, Map.of("momo", 1_700_000_900_000L))), "cover_momo.jpg cover_koreader.jpg cover.jpg");
        } finally {
            for (File f : dir.listFiles()) f.delete();
            dir.delete();
        }
        eq(StandbyCovers.millis(1_700_000_000L), 1_700_000_000_000L);
        eq(StandbyCovers.millis(1_700_000_000_000L), 1_700_000_000_000L);
        eq(StandbyCovers.millis(-1), 0L);
        eq(StandbyCovers.sampleSize(400, 410, 1184, 1350), 1);
        eq(StandbyCovers.sampleSize(2400, 3200, 1184, 1350), 2);
        eq(StandbyCovers.sampleSize(-1, -1, 1184, 1350), 0);
        for (int w = 100; w <= 30000; w += 700) for (int h = 100; h <= 30000; h += 700) {
            int s = StandbyCovers.sampleSize(w, h, 1184, 1350);
            if ((long) (w / s) * (h / s) > StandbyCovers.MAX_PIXELS) throw new AssertionError(w + "x" + h + " /" + s + " 太大");
        }
        eq(StandbyCovers.column(List.of("id", "OpenTime"), "lastReadTime", "openTime"), "OpenTime");
        eq(StandbyCovers.column(List.of("id"), "cover"), null);

        int[][] c = {{-5, 0}, {0, 0}, {1, 5}, {5, 5}, {30, 30}, {1440, 1440}, {99999, 1440}};
        for (int[] x : c) eq(DashAlarmPlan.clamp(x[0]), x[1]);
        eq(DashAlarmPlan.wake(false, false), false); eq(DashAlarmPlan.wake(true, false), true); eq(DashAlarmPlan.wake(false, true), true);
        System.out.println("StandbyCoversTest OK");
    }
}
