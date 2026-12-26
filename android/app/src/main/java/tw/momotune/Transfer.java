package tw.momotune;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.os.Environment;
import android.os.IBinder;
import android.os.SystemClock;
import android.provider.Settings;
import java.io.File;
import java.io.IOException;
import java.net.BindException;
import java.net.InetAddress;

/**
 * 無線傳書：在區網開一個網頁（http://閱讀器IP:8080），手機或電腦選檔上傳到 /sdcard/Books，也能下載書與 KOReader 書摘。
 * 要先輸入閱讀器畫面上的 6 位數驗證碼；閒置 30 分鐘、換網路或 Wi-Fi 斷線會自動關閉。
 * 傳輸沒有加密，只在可信任的家用網路使用，用完就關。網頁與檔案處理在 TransferServer。
 */
public class Transfer extends Service {
    private static final int[] PORTS = {8080, 8081, 8082, 8083, 8084, 8085};
    private static final long IDLE_MS = 30 * 60_000L;
    static final File DIR = new File("/sdcard/Books");
    /** KOReader 匯出書摘的預設位置（exporter.koplugin 的 default_clipping_dir）。 */
    static final File NOTES = new File("/sdcard/koreader/clipboard");
    static volatile boolean running;
    static volatile String pin = "", url = "";
    /** 開不起來或自動關閉的原因；空字串＝沒有問題。 */
    static volatile String error = "";
    private static volatile TransferServer current;

    private TransferServer server;
    private Thread watcher;
    private boolean started;
    private volatile boolean dead;

    /** 沒有檔案權限或 Wi-Fi 時不啟動，原因放在 error。 */
    static void start(Context c) {
        if (running) return;
        error = "";
        if (!hasStorageAccess(c)) { error = "還沒有「所有檔案」權限，無法存書，請先授權"; return; }
        if (wifiIp(c) == 0) { error = "沒有連上 Wi-Fi，請先連線再開啟"; return; }
        c.startForegroundService(new Intent(c, Transfer.class));
    }

    static void stop(Context c) { c.stopService(new Intent(c, Transfer.class)); }

    static boolean hasStorageAccess(Context c) { return Environment.isExternalStorageManager(); }

    /** 系統的「所有檔案存取權」頁；有些機器可能沒有這一頁，開啟時要接 ActivityNotFoundException。 */
    static Intent storageAccessIntent(Context c) {
        return new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + c.getPackageName()));
    }

    /** 最近一次收檔結果（成功或失敗原因），沒有就是空字串。 */
    static String lastResult() { TransferServer s = current; return s == null ? "" : s.lastResult; }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        synchronized (this) {
            // 由 startForegroundService 啟動就一定要顯示通知，重複啟動也一樣
            startForeground(1, note());
            if (!started) {
                started = true;
                new Thread(this::serve, "transfer").start();
            }
        }
        return START_NOT_STICKY;
    }

    private void serve() {
        int ip = wifiIp(this);
        if (ip == 0) { quit("沒有連上 Wi-Fi，請先連線再開啟"); return; }
        TransferServer s;
        try {
            // 只綁 Wi-Fi 位址，VPN 或其他網路介面連不進來
            byte[] a = {(byte) ip, (byte) (ip >> 8), (byte) (ip >> 16), (byte) (ip >> 24)};
            s = new TransferServer(InetAddress.getByAddress(a), PORTS, DIR, NOTES, TransferAuth.newPin(), SystemClock::elapsedRealtime, File::getUsableSpace);
        } catch (BindException e) { quit(e.getMessage()); return; }
        catch (IOException e) { quit("傳書開不起來：" + e.getMessage()); return; }
        synchronized (this) {
            if (dead) { s.close(); return; }
            server = current = s;
            pin = s.auth.pin;
            url = "http://" + s.host;
            error = "";
            running = true;
            watcher = new Thread(() -> watch(s, ip), "transfer-watch");
            watcher.start();
            getSystemService(NotificationManager.class).notify(1, note());
        }
        try { s.serve(); } catch (IOException e) { quit("傳書中斷，請重新開啟"); }
    }

    /** 每 10 秒看一次：卡住的連線、閒置、換網路。 */
    private void watch(TransferServer s, int ip) {
        long lost = 0;
        while (!dead) {
            try { Thread.sleep(10_000); } catch (InterruptedException e) { return; }
            s.reap();
            long now = SystemClock.elapsedRealtime();
            if (now - s.lastUse > IDLE_MS) { quit("閒置 30 分鐘，已自動關閉"); return; }
            int cur = wifiIp(this);
            if (cur == ip) { lost = 0; continue; }
            if (cur != 0) { quit("Wi-Fi 位址變了，請重新開啟傳書"); return; }
            if (lost == 0) lost = now; // 短暫斷線先等一下
            else if (now - lost > 60_000) { quit("Wi-Fi 斷線，已關閉傳書"); return; }
        }
    }

    private void quit(String why) {
        synchronized (this) {
            if (dead) return;
            error = why;
        }
        stopSelf();
    }

    @Override public void onDestroy() {
        synchronized (this) {
            dead = true;
            running = false;
            pin = url = "";
            current = null;
            if (server != null) server.close();
            if (watcher != null) watcher.interrupt();
        }
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent i) { return null; }

    private Notification note() {
        getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel("transfer", "無線傳書", NotificationManager.IMPORTANCE_LOW));
        return new Notification.Builder(this, "transfer")
                .setSmallIcon(R.drawable.ic_tile)
                .setContentTitle(running ? "無線傳書 " + url : "無線傳書啟動中")
                .setContentText(running ? "驗證碼 " + pin + "　閒置 30 分鐘自動關閉" : "")
                .setOngoing(true)
                .setContentIntent(PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE))
                .build();
    }

    /** Wi-Fi 的 IPv4（低位元組在前），沒連線是 0。 */
    @SuppressWarnings("deprecation")
    private static int wifiIp(Context c) {
        return ((WifiManager) c.getApplicationContext().getSystemService(WIFI_SERVICE)).getConnectionInfo().getIpAddress();
    }
}
