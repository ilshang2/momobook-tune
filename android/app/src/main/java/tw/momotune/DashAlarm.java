package tw.momotune;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.PowerManager;
import java.io.File;
import java.io.FileOutputStream;

/**
 * 立架模式：每 N 分鐘把休眠中的閱讀器叫醒約 45 秒，讓 root 腳本更新待機儀表板。
 * 設定：am broadcast -n tw.momotune/.DashAlarm -a tw.momotune.DASH_ALARM --ei minutes 30（0 = 關閉）。
 * 每次觸發會寫 files/alarm_tick（時間戳），腳本看到新的 tick 就知道是這次鬧鐘叫醒的，可以重畫待機圖。
 */
public class DashAlarm extends BroadcastReceiver {
    static final String SET = "tw.momotune.DASH_ALARM", FIRE = "tw.momotune.DASH_FIRE";

    @Override public void onReceive(Context c, Intent i) {
        int min;
        if (SET.equals(i.getAction())) {
            min = i.getIntExtra("minutes", 0);
            c.getSharedPreferences("dash", Context.MODE_PRIVATE).edit().putInt("minutes", min).apply();
        } else if (FIRE.equals(i.getAction())) {
            min = c.getSharedPreferences("dash", Context.MODE_PRIVATE).getInt("minutes", 0);
            // 沒接電源（也沒設 dash_always）就只排下一次，不留 45 秒喚醒鎖：
            // 腳本只在充電時重畫，用電池時每 30 分鐘醒 45 秒一天會白白多醒 36 分鐘
            if (plugged(c) || new File(c.getFilesDir(), "dash_always").exists()) {
                PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
                pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "momotune:dash").acquire(45_000);
                try (FileOutputStream o = new FileOutputStream(new File(c.getFilesDir(), "alarm_tick"))) {
                    o.write(String.valueOf(System.currentTimeMillis() / 1000).getBytes());
                } catch (Exception ignored) {}
            }
        } else { // 開機、App 更新後（兩者都會清掉鬧鐘）
            min = c.getSharedPreferences("dash", Context.MODE_PRIVATE).getInt("minutes", 0);
        }
        schedule(c, min);
    }

    static boolean plugged(Context c) {
        Intent b = c.registerReceiver(null, new android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        return b != null && b.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, 0) != 0;
    }

    static void schedule(Context c, int min) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        PendingIntent pi = PendingIntent.getBroadcast(c, 0,
                new Intent(FIRE).setClass(c, DashAlarm.class), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        am.cancel(pi);
        if (min > 0) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, System.currentTimeMillis() + min * 60_000L, pi);
    }
}
