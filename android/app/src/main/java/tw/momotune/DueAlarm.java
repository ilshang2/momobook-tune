// SPDX-License-Identifier: Apache-2.0
package tw.momotune;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 借書到期提醒：到期前 3 天、1 天、當天各跳一次系統通知（不需要 HA、沒有聲音）。
 * 用不喚醒的鬧鐘：休眠中不會為了提醒把閱讀器叫醒，下次打開時才跳。
 */
public class DueAlarm extends BroadcastReceiver {
    static final String FIRE = "tw.momotune.DUE_FIRE", CHANNEL = "due";

    @Override public void onReceive(Context c, Intent i) { // 鬧鐘、開機、App 更新後
        try { check(c); } catch (Exception e) { android.util.Log.e("momotune", "到期提醒", e); }
        schedule(c);
    }

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences("due", Context.MODE_PRIVATE); }

    static boolean enabled(Context c) { return prefs(c).getBoolean("notify", true); }

    static void setEnabled(Context c, boolean on) {
        prefs(c).edit().putBoolean("notify", on).commit();
        if (!on) for (DueItem i : DueStore.load(c)) cancel(c, i);
        schedule(c);
    }

    private static void check(Context c) {
        HaCardWidget.refresh(c); // 跨日後剩餘天數要重算
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        LocalDateTime now = LocalDateTime.now();
        if (!enabled(c) || !nm.areNotificationsEnabled() || now.getHour() < DueRemind.HOUR) return;
        LocalDate today = now.toLocalDate();
        List<DueItem> items = DueStore.load(c);
        Set<String> sent = new HashSet<>(prefs(c).getStringSet("sent", new HashSet<>()));
        List<DueItem> todo = DueRemind.pending(items, today, sent);
        if (!todo.isEmpty()) nm.createNotificationChannel(new NotificationChannel(CHANNEL, "借書到期提醒", NotificationManager.IMPORTANCE_LOW));
        for (DueItem i : todo) {
            PendingIntent open = PendingIntent.getActivity(c, 0, new Intent(c, DueActivity.class),
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            nm.notify(tag(i), 1, new Notification.Builder(c, CHANNEL)
                    .setSmallIcon(R.drawable.ic_tile).setContentIntent(open).setAutoCancel(true)
                    .setContentTitle("《" + i.title + "》" + i.left(today))
                    .setContentText((i.library.isEmpty() ? "" : i.library + "，") + i.dateText(today) + " 到期")
                    .build());
        }
        prefs(c).edit().putStringSet("sent", DueRemind.record(items, today, sent)).commit();
    }

    private static String tag(DueItem i) { return i.title + "|" + i.library; }

    /** 書還了、續借或刪除後，收掉舊通知。 */
    static void cancel(Context c, DueItem i) { c.getSystemService(NotificationManager.class).cancel(tag(i), 1); }

    /** 排下一次檢查；沒有登記任何書就不排。 */
    static void schedule(Context c) {
        AlarmManager am = c.getSystemService(AlarmManager.class);
        PendingIntent pi = PendingIntent.getBroadcast(c, 0, new Intent(FIRE).setClass(c, DueAlarm.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        am.cancel(pi);
        if (DueStore.load(c).isEmpty()) return;
        am.set(AlarmManager.RTC, DueRemind.next(LocalDateTime.now()).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), pi);
    }
}
