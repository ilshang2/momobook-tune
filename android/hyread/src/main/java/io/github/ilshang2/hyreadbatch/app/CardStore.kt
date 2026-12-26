package io.github.ilshang2.hyreadbatch.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import io.github.ilshang2.hyreadbatch.core.CredentialProvider
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * 帳號密碼卡：帳密只放在本行程的記憶體（CharArray）。不寫檔、不寫設定、不進 log、不進剪貼簿（紅線 2）。
 * 到期（下一個中午 12:00）、按「清除」、重開機、強制停止或更新 App 即消失，消失前以 0 覆寫。
 */
object CardStore {
    private const val CHECK_MS = 5 * 60_000L   // Handler 在深度休眠時不計時，所以分段檢查，醒來 5 分鐘內必清
    private val main = Handler(Looper.getMainLooper())
    private var acct: CharArray? = null
    private var pw: CharArray? = null
    private var expiresAt = 0L
    /** 卡片內容變動（存入、清除、到期）；一律在主執行緒呼叫。 */
    private var onChanged: (() -> Unit)? = null

    private val expiryCheck = object : Runnable {
        override fun run() { if (!expireIfDue()) schedule() }
    }

    fun init(ctx: Context) {
        val app = ctx.applicationContext
        onChanged = { CardService.sync(app); BatchController.notifyUi() }
    }

    /** 取得兩個陣列的所有權，呼叫端不可再使用。 */
    @Synchronized fun set(account: CharArray, password: CharArray) {
        clearArrays()
        acct = account; pw = password
        expiresAt = Calendar.getInstance().apply {
            if (get(Calendar.HOUR_OF_DAY) >= 12) add(Calendar.DAY_OF_YEAR, 1)
            set(Calendar.HOUR_OF_DAY, 12); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        schedule()
        main.post { onChanged?.invoke() }
    }

    @Synchronized fun wipe() {
        if (acct == null && pw == null) return
        clearArrays()
        main.removeCallbacks(expiryCheck)
        main.post { onChanged?.invoke() }
    }

    private fun clearArrays() {
        acct?.fill('\u0000'); pw?.fill('\u0000')
        acct = null; pw = null; expiresAt = 0L
    }

    private fun schedule() {
        main.removeCallbacks(expiryCheck)
        main.postDelayed(expiryCheck, (expiresAt - System.currentTimeMillis()).coerceIn(1_000L, CHECK_MS))
    }

    /** 已到期或沒有內容時回 true（到期當場抹除）。 */
    @Synchronized private fun expireIfDue(): Boolean {
        if (acct != null && System.currentTimeMillis() >= expiresAt) wipe()
        return acct == null
    }

    @Synchronized private fun read(password: Boolean): String? =
        if (expireIfDue()) null else (if (password) pw else acct)?.takeIf { it.isNotEmpty() }?.let { String(it) }

    val loaded: Boolean get() = !expireIfDue()

    @Synchronized fun status(): String =
        if (expireIfDue()) "目前沒有帳密"
        else "已存入，" + SimpleDateFormat("M/d HH:mm", Locale.TAIWAN).format(Date(expiresAt)) + " 自動清除"

    /** clear() 只讓這一輪不能再取用；卡片本身由使用者按「清除」或到期才消失。 */
    fun provider(): CredentialProvider = object : CredentialProvider {
        @Volatile private var revoked = false
        override fun account(): String? = if (revoked) null else read(false)
        override fun password(): String? = if (revoked) null else read(true)
        override fun clear() { revoked = true }
    }
}

/** 卡片有帳密時的前景服務：讓行程不被回收，並在通知上提供「清除」。通知不含任何帳密內容。 */
class CardService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_WIPE) CardStore.wipe()
        // 由 startForegroundService 啟動後一定要先進前景，再決定要不要收掉
        val n = notification()
        if (Build.VERSION.SDK_INT >= 34) startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(NOTIFICATION_ID, n)
        if (!CardStore.loaded) { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf() }
        return START_NOT_STICKY
    }

    private fun notification(): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "圖書館登入：帳號密碼卡", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val wipe = PendingIntent.getService(this, 1, Intent(this, CardService::class.java).setAction(ACTION_WIPE),
            PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_lock_idle_lock)
            .setContentTitle("帳號密碼卡")
            .setContentText(CardStore.status() + "（只在記憶體）")
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "清除", wipe).build())
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val ACTION_WIPE = "wipe"
        // 和 momotune 同一個 App：無線傳書用 1，頻道有 transfer、due，這裡都要錯開
        private const val NOTIFICATION_ID = 4101
        private const val CHANNEL = "hyread_card"

        /** 依卡片狀態啟動或停止。Android 12+ 不准從背景啟動前景服務，失敗就等主畫面下次開啟再補。 */
        fun sync(ctx: Context) {
            val i = Intent(ctx, CardService::class.java)
            runCatching { if (CardStore.loaded) ctx.startForegroundService(i) else ctx.stopService(i) }
        }
    }
}
