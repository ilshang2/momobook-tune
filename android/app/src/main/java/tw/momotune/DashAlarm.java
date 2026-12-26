package tw.momotune;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.PowerManager;
import java.io.File;
import java.io.FileOutputStream;

/**
 * 立架模式：每 N 分鐘把休眠中的閱讀器叫醒約 45 秒，讓 root 腳本更新待機儀表板。
 * 設定：am broadcast -n tw.momotune/.DashAlarm -a tw.momotune.DASH_ALARM --ei minutes 30（0 = 關閉）。
 * 沒接電源（也沒設 dash_always）時改排不喚醒的鬧鐘，不會白白把裝置叫醒；接上電源後由 powerCheck() 換回喚醒鬧鐘。
 * 每次觸發會寫 files/alarm_tick（時間戳），腳本看到新的 tick 就知道是這次鬧鐘叫醒的，可以重畫待機圖。
 */
public class DashAlarm extends BroadcastReceiver {
    static final String SET = "tw.momotune.DASH_ALARM", FIRE = "tw.momotune.DASH_FIRE";

    @Override public void onReceive(Context c, Intent i) {
        int min;
        if (SET.equals(i.getAction())) {
            min = DashAlarmPlan.clamp(i.getIntExtra("minutes", 0)); // 0，或 5–1440
            c.getSharedPreferences("dash", Context.MODE_PRIVATE).edit().putInt("minutes", min).apply();
        } else if (FIRE.equals(i.getAction())) {
            min = minutes(c);
            // 沒接電源（也沒設 dash_always）就只排下一次，不留 45 秒喚醒鎖：
            // 腳本只在充電時重畫，用電池時每 30 分鐘醒 45 秒一天會白白多醒 36 分鐘
            if (wake(c)) {
                PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
                pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "momotune:dash").acquire(45_000);
                try (FileOutputStream o = new FileOutputStream(new File(c.getFilesDir(), "alarm_tick"))) {
                    o.write(String.valueOf(System.currentTimeMillis() / 1000).getBytes());
                } catch (Exception ignored) {}
            }
        } else { // 開機、App 更新後（兩者都會清掉鬧鐘）
            min = minutes(c);
            // 每 App 的 DPI 只存在系統記憶體，重開機後要重新套用
            PendingResult pr = goAsync();
            new Thread(() -> { try { Eink.reapplyDpi(c.getApplicationContext()); } finally { pr.finish(); } }).start();
        }
        schedule(c, min);
    }

    static boolean plugged(Context c) {
        Intent b = c.registerReceiver(null, new android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        return b != null && b.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, 0) != 0;
    }

    private static int minutes(Context c) {
        return DashAlarmPlan.clamp(c.getSharedPreferences("dash", Context.MODE_PRIVATE).getInt("minutes", 0));
    }

    private static boolean wake(Context c) {
        return DashAlarmPlan.wake(plugged(c), new File(c.getFilesDir(), "dash_always").exists());
    }

    /** 接上或拔掉電源後，把鬧鐘換成該用的種類（種類沒變就不動，免得一直往後延）。狀態卡每次更新時順便檢查。 */
    static void powerCheck(Context c) {
        int min = minutes(c);
        SharedPreferences p = c.getSharedPreferences("dash", Context.MODE_PRIVATE);
        if (min > 0 && (!p.contains("wake") || p.getBoolean("wake", false) != wake(c))) schedule(c, min);
    }

    static void schedule(Context c, int min) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        PendingIntent pi = PendingIntent.getBroadcast(c, 0,
                new Intent(FIRE).setClass(c, DashAlarm.class), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        am.cancel(pi);
        min = DashAlarmPlan.clamp(min);
        if (min <= 0) return;
        long at = System.currentTimeMillis() + min * 60_000L;
        boolean wake = wake(c);
        if (wake) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
        else am.set(AlarmManager.RTC, at, pi);
        c.getSharedPreferences("dash", Context.MODE_PRIVATE).edit().putBoolean("wake", wake).apply();
    }
}
