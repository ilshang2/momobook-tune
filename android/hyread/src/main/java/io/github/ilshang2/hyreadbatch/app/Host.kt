package io.github.ilshang2.hyreadbatch.app

import android.content.Context
import android.content.Intent

/** 給 momotune 用的唯一接口（獨立版沒有這個檔）。只透露「批次是否進行中」，不提供帳密或紀錄。 */
object Host {
    private var listener: Runnable? = null

    @JvmStatic fun intent(ctx: Context): Intent = Intent(ctx, MainActivity::class.java)

    /** 批次進行中，包含暫停等人工。 */
    @JvmStatic fun batchRunning(): Boolean = BatchController.running

    /** 批次狀態可能改變時在主執行緒呼叫；null＝取消。 */
    @JvmStatic fun setListener(r: Runnable?) { listener = r }

    internal fun changed() { listener?.run() }
}
