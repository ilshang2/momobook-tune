package io.github.ilshang2.hyreadbatch.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BatchMachineTest {
    private fun lib(name: String) = Libraries.ALL.firstOrNull { it.name == name } ?: Library(name, name, false, "測試")

    private val TAICHUNG = lib("臺中市立圖書館")
    private val CHANGHUA = lib("彰化縣公共圖書館")
    private val PENGHU = lib("澎湖縣立圖書館")
    private val HUALIEN = lib("花蓮縣文化局")

    private class Rig(
        val fake: FakeHyRead = FakeHyRead(),
        val creds: FakeCreds = FakeCreds(),
        val clock: FakeClock = FakeClock(),
        val listener: RecordingListener = RecordingListener(),
    ) {
        lateinit var m: BatchMachine
        fun machine(vararg libs: Library) = BatchMachine(libs.toList(), fake, creds, listener, clock).also { m = it }
        fun totalLog() = listener.logs.lastOrNull { it.contains("總數") } ?: ""
        fun status(name: String) = m.progress.first { it.lib.name == name }.status
    }

    private fun neverClickedDangerous(f: FakeHyRead) {
        assertFalse(f.clicks.toString(), f.clicks.any { it.startsWith("logout:") || it.startsWith("more:") || it == "clear_all" })
    }

    // ── 成功路徑：成功後重開對話框處理下一館、總數核對一致 ──
    @Test fun rowCoveredByFooterIsNotClicked() {
        val r = Rig()
        r.fake.rowStartY = 1450          // 目標列 [1450,1530] 壓到底部按鈕（top 1500）
        r.machine(TAICHUNG).run()
        assertEquals(BatchState.STOPPED, r.m.state)
        assertTrue(r.m.message, r.m.message.contains("遮住"))
        assertFalse(r.fake.clicks.toString(), r.fake.clicks.any { it.startsWith("row:") || it == "confirm" })
        assertTrue(r.creds.cleared)
    }

    @Test fun trialRunPausesAtLoginFormBeforeFilling() {
        val r = Rig()
        r.m = BatchMachine(listOf(TAICHUNG), r.fake, r.creds, r.listener, r.clock, reviewLoginForm = true)
        r.m.run()
        assertEquals(BatchState.PAUSED_HUMAN, r.m.state)
        assertTrue(r.m.message, r.m.message.contains("試跑"))
        assertEquals(null, r.fake.submitCount[TAICHUNG.name])   // 尚未送出
        assertEquals(1, r.listener.dumps.size)
        assertFalse(r.creds.cleared)
        r.m.resume(); r.m.run()
        assertEquals(r.m.message, BatchState.DONE, r.m.state)
        assertEquals(LibStatus.SUCCESS, r.status(TAICHUNG.name))
        assertEquals(1, r.fake.submitCount[TAICHUNG.name])
        assertTrue(r.creds.cleared)
    }

    @Test fun successThenReopensDialogForNextLibrary() {
        val r = Rig()
        r.machine(TAICHUNG, CHANGHUA).run()
        assertEquals(r.m.message, BatchState.DONE, r.m.state)
        assertEquals(LibStatus.SUCCESS, r.status(TAICHUNG.name))
        assertEquals(LibStatus.SUCCESS, r.status(CHANGHUA.name))
        assertEquals(2, r.fake.clicks.count { it == "my_add" })
        assertEquals(1, r.fake.submitCount[TAICHUNG.name]); assertEquals(1, r.fake.submitCount[CHANGHUA.name])
        assertEquals(22, r.m.baseline); assertEquals(24, r.m.finalCount)
        assertTrue(r.listener.logs.toString(), r.totalLog().contains("一致"))
        assertTrue(r.creds.cleared)
        neverClickedDangerous(r.fake)
        // 登入頁形狀 dump 有回報，且不含憑證
        assertEquals(2, r.listener.dumps.size)
        assertFalse(r.listener.dumps.any { it.second.contains("reader01") || it.second.contains("s3cret") })
    }

    @Test fun confirmButtonIsDialogBottomNotMyPageButton() {
        val r = Rig()
        r.machine(TAICHUNG).run()
        val c = r.fake.clicks
        val rowIdx = c.indexOf("row:${TAICHUNG.name}")
        assertTrue(c.toString(), rowIdx >= 0)
        assertEquals("confirm", c[rowIdx + 1])
        assertEquals(1, c.count { it == "my_add" })
    }

    @Test fun filtersAppliedOnceAndPersist() {
        val r = Rig(); r.fake.fullNameSearchFails = true   // 全名找不到才會套篩選
        r.machine(TAICHUNG, CHANGHUA).run()
        assertEquals(r.m.message, BatchState.DONE, r.m.state)
        val c = r.fake.clicks.filter { it.startsWith("filter_") || it.startsWith("opt_") }
        assertEquals(listOf("filter_type", "opt_type", "filter_region", "opt_region"), c)
        assertEquals(Texts.TYPE_PUBLIC, r.fake.typeFilter); assertEquals(Texts.REGION_TAIWAN, r.fake.regionFilter)
    }

    @Test fun startsFromMyPageWithoutTabClick() {
        val r = Rig(); r.fake.page = FakeHyRead.Page.MY
        r.machine(TAICHUNG).run()
        assertEquals(BatchState.DONE, r.m.state)
        assertFalse(r.fake.clicks.contains("tab_personal"))
    }

    // ── 已加入跳過 ──
    @Test fun alreadyAddedIsSkipped() {
        val r = Rig(FakeHyRead(initialBound = listOf(HUALIEN.name) + (1..20).map { "既有館%02d".format(it) }))
        r.machine(HUALIEN, TAICHUNG).run()
        assertEquals(BatchState.DONE, r.m.state)
        assertEquals(LibStatus.SKIPPED, r.status(HUALIEN.name))
        assertEquals(LibStatus.SUCCESS, r.status(TAICHUNG.name))
        assertFalse(r.fake.clicks.contains("row:${HUALIEN.name}"))
        assertNull(r.fake.submitCount[HUALIEN.name])
        // 開始時掃過卡片 → 已登入的館完全不用開對話框
        assertEquals(1, r.fake.clicks.count { it == "my_add" })
        neverClickedDangerous(r.fake)
    }

    @Test fun onlySkippedLibrariesStillVerifiesTotal() {
        val r = Rig(FakeHyRead(initialBound = listOf(HUALIEN.name) + (1..20).map { "既有館%02d".format(it) }))
        r.machine(HUALIEN).run()
        assertEquals(BatchState.DONE, r.m.state)
        assertFalse(r.fake.clicks.contains("my_add"))
        assertEquals(22, r.m.finalCount)
        assertTrue(r.listener.logs.toString(), r.totalLog().contains("一致"))
    }

    @Test fun fullNameSearchSkipsFilters() {
        val r = Rig(); r.machine(TAICHUNG).run()
        assertEquals(BatchState.DONE, r.m.state)
        assertFalse(r.fake.clicks.any { it.startsWith("filter_") })
    }

    @Test fun scanOnlyReportsWithoutTouchingAnything() {
        val r = Rig(FakeHyRead(initialBound = (1..20).map { "既有館%02d".format(it) } + HUALIEN.name))
        r.fake.addedUnlogged += CHANGHUA.name
        r.m = BatchMachine(listOf(HUALIEN, CHANGHUA, TAICHUNG), r.fake, FakeCreds(null, null), r.listener, r.clock, scanOnly = true)
        r.m.run()
        assertEquals(r.m.message, BatchState.DONE, r.m.state)
        assertEquals(LibStatus.SKIPPED, r.status(HUALIEN.name))
        assertEquals(LibStatus.NEED_LOGIN, r.status(CHANGHUA.name))
        assertEquals(LibStatus.NOT_ADDED, r.status(TAICHUNG.name))
        assertEquals(listOf("tab_personal"), r.fake.clicks)
        assertTrue(r.fake.setTexts.isEmpty())
    }

    @Test fun addedCardIsLoggedInWithoutOpeningDialog() {
        val r = Rig(); r.fake.addedUnlogged += TAICHUNG.name
        r.machine(TAICHUNG).run()
        assertEquals(r.m.message, BatchState.DONE, r.m.state)
        assertEquals(LibStatus.SUCCESS, r.status(TAICHUNG.name))
        assertFalse(r.fake.clicks.contains("my_add"))
    }

    @Test fun startsFromLeftoverLoginPage() {
        val r = Rig(); r.fake.addedUnlogged += CHANGHUA.name
        r.fake.page = FakeHyRead.Page.LOGIN; r.fake.pendingLogin = CHANGHUA.name
        r.machine(TAICHUNG).run()
        assertEquals(r.m.message, BatchState.DONE, r.m.state)
        assertTrue(r.fake.clicks.contains("login_close"))
        assertNull(r.fake.submitCount[CHANGHUA.name])
    }

    @Test fun startsFromLeftoverDialogAndOtherTab() {
        for (pg in listOf(FakeHyRead.Page.DIALOG, FakeHyRead.Page.MY_DEVICES)) {
            val r = Rig(); r.fake.page = pg
            r.machine(TAICHUNG).run()
            assertEquals("$pg ${r.m.message}", BatchState.DONE, r.m.state)
            assertFalse(r.fake.clicks.contains("remove_device"))
        }
    }

    @Test fun failedLoginFormIsClosedSoCredentialsDoNotStayOnScreen() {
        val r = Rig(); r.fake.outcomes[TAICHUNG.name] = FakeHyRead.Outcome.FAIL
        r.machine(TAICHUNG, CHANGHUA).run()
        assertEquals(BatchState.STOPPED, r.m.state)
        assertEquals(FakeHyRead.Page.MY, r.fake.page)
        assertEquals(1, r.fake.submitCount[TAICHUNG.name])
        assertNull(r.fake.submitCount[CHANGHUA.name])
        assertTrue(r.m.lastSummary.any { it.contains("錯誤") })   // 摘要仍保留失敗當下的畫面
    }

    @Test fun temporaryServerErrorStopsQuicklyWithoutBlamingPassword() {
        for ((msg, prefix) in listOf("很抱歉，系統目前無法認證讀者身分，請稍後再試" to "館方系統暫時", "請先完成某某手續喔" to "登入失敗")) {
            val r = Rig(); r.fake.alertAfterSubmit = msg
            r.machine(TAICHUNG, CHANGHUA).run()
            assertEquals(BatchState.STOPPED, r.m.state)
            val note = r.m.progress[0].note
            assertTrue(note, note.startsWith(prefix) && note.contains(msg))
            assertEquals(1, r.fake.submitCount[TAICHUNG.name])
            assertEquals(FakeHyRead.Page.MY, r.fake.page)          // 提示框、登入頁都收掉
            assertFalse(r.fake.alertOpen)
        }
    }

    @Test fun waitsForCardsToFinishLoadingBeforeCounting() {
        val r = Rig(); r.fake.loadingMissing = 7
        r.machine(TAICHUNG).run()
        assertEquals(r.m.message, BatchState.DONE, r.m.state)
        assertEquals(22, r.m.baseline)
        assertTrue(r.totalLog(), r.totalLog().contains("一致"))
    }

    @Test fun cardClickSwallowedDuringLoadingIsRepeated() {
        val r = Rig(); r.fake.addedUnlogged += TAICHUNG.name; r.fake.ignoreCardClicks = 1
        r.machine(TAICHUNG).run()
        assertEquals(r.m.message, BatchState.DONE, r.m.state)
        assertEquals(1, r.fake.submitCount[TAICHUNG.name])
    }

    @Test fun systemWindowInFrontPausesThenResumes() {
        val r = Rig(); r.fake.blocked = true
        r.machine(TAICHUNG).run()
        assertEquals(BatchState.PAUSED_HUMAN, r.m.state)
        assertTrue(r.m.message, r.m.message.contains("系統視窗"))
        r.fake.blocked = false
        r.m.resume(); r.m.run()
        assertEquals(r.m.message, BatchState.DONE, r.m.state)
        assertEquals(LibStatus.SUCCESS, r.status(TAICHUNG.name))
    }

    @Test fun leftoverLoginBoxOfPreviousLibraryIsNeverFilledAgain() {
        val r = Rig(); r.fake.loginBoxStays = true; r.fake.successPopup = true
        r.fake.addedUnlogged += listOf(TAICHUNG.name, CHANGHUA.name)
        r.machine(TAICHUNG, CHANGHUA).run()
        assertEquals(r.m.message, BatchState.DONE, r.m.state)
        assertEquals(1, r.fake.submitCount[TAICHUNG.name])
        assertEquals(1, r.fake.submitCount[CHANGHUA.name])
    }

    @Test fun otherLibrarysLoginPageIsClosedNotFilled() {
        val r = Rig(); r.fake.addedUnlogged += listOf(TAICHUNG.name, CHANGHUA.name)
        r.m = BatchMachine(listOf(TAICHUNG), r.fake, r.creds, r.listener, r.clock, reviewLoginForm = true)
        r.m.run()
        assertEquals(BatchState.PAUSED_HUMAN, r.m.state)
        r.fake.pendingLogin = CHANGHUA.name          // 暫停期間使用者改開別館的登入頁
        r.m.resume(); r.m.run()
        assertEquals(BatchState.PAUSED_HUMAN, r.m.state)
        assertNull(r.fake.submitCount[CHANGHUA.name])
        assertFalse(r.fake.setTexts.any { it.first == "pwd" })
    }

    @Test fun stopWhileFillingNeverSubmits() {
        val r = Rig(); r.fake.addedUnlogged += TAICHUNG.name; r.fake.requireConsent = true
        r.machine(TAICHUNG)
        r.clock.onSleep = { if (r.fake.passwordField.isNotEmpty()) r.m.requestStop() }
        r.m.run()
        assertEquals(BatchState.STOPPED, r.m.state)
        assertNull(r.fake.submitCount[TAICHUNG.name])
        assertEquals(LibStatus.PENDING, r.status(TAICHUNG.name))
        assertEquals(FakeHyRead.Page.MY, r.fake.page)    // 填好的登入頁已關掉
    }

    @Test fun confirmationQuestionsAreLeftToTheUser() {
        val r = Rig(); r.fake.alertAfterSubmit = "您確定要登出並移除此圖書館嗎？"; r.fake.askRemove = true
        r.machine(TAICHUNG).run()
        assertEquals(BatchState.STOPPED, r.m.state)
        assertFalse(r.fake.clicks.contains("alert_ok"))
    }

    @Test fun noticeThatNeverClosesStillTimesOut() {
        val r = Rig(); r.fake.videoDialogs = Int.MAX_VALUE
        r.machine(TAICHUNG).run()
        assertTrue(r.m.state.toString(), r.m.state == BatchState.STOPPED || r.m.state == BatchState.PAUSED_HUMAN)
    }

    @Test fun resumeFromHelperAppWaitsForHyReadToComeBack() {
        val r = Rig()
        r.m = BatchMachine(listOf(TAICHUNG), r.fake, r.creds, r.listener, r.clock, reviewLoginForm = true)
        r.m.run()
        r.fake.blocked = true; var n = 0
        r.clock.onSleep = { if (++n > 5) r.fake.blocked = false }
        r.m.resume(); r.m.run()
        assertEquals(r.m.message, BatchState.DONE, r.m.state)
        assertEquals(LibStatus.SUCCESS, r.status(TAICHUNG.name))
    }

    @Test fun captchaLibraryGoesLastAndManualLoginCounts() {
        val ncl = lib("國家圖書館")
        val r = Rig(); r.fake.outcomes[ncl.name] = FakeHyRead.Outcome.CAPTCHA_FORM
        r.machine(ncl, TAICHUNG).run()
        assertEquals(BatchState.PAUSED_HUMAN, r.m.state)
        assertEquals(LibStatus.SUCCESS, r.status(TAICHUNG.name))
        assertEquals(LibStatus.MANUAL, r.status(ncl.name))
        // 使用者自己輸入驗證碼登入
        r.fake.addedUnlogged -= ncl.name; r.fake.bound += ncl.name; r.fake.page = FakeHyRead.Page.MY
        r.m.resume(); r.m.run()
        assertEquals(r.m.message, BatchState.DONE, r.m.state)
        assertEquals(LibStatus.SUCCESS, r.status(ncl.name))
        assertNull(r.fake.submitCount[ncl.name])
        assertTrue(r.totalLog(), r.totalLog().contains("一致"))
    }

    @Test fun probeModeAddsAndLeavesLoginWithoutCredentials() {
        val r = Rig()
        r.fake.outcomes[CHANGHUA.name] = FakeHyRead.Outcome.CAPTCHA_FORM
        r.m = BatchMachine(listOf(TAICHUNG, CHANGHUA), r.fake, r.creds, r.listener, r.clock, probeOnly = true)
        r.m.run()
        assertEquals(r.m.message, BatchState.DONE, r.m.state)
        assertEquals(LibStatus.PROBED, r.status(TAICHUNG.name))
        assertEquals(LibStatus.PROBED, r.status(CHANGHUA.name))
        assertTrue(r.m.progress[1].note.contains("驗證碼"))
        assertTrue(r.fake.submitCount.isEmpty())
        assertTrue(r.fake.setTexts.none { it.first == "acct" || it.first == "pwd" })
        assertEquals(2, r.listener.dumps.size)
    }

    @Test fun loginErrorShownOnlyAsToastStopsBatch() {
        val r = Rig(); r.fake.errorAsToast = true; r.fake.expectedPassword = "別的密碼"
        r.machine(TAICHUNG, CHANGHUA).run()
        assertEquals(BatchState.STOPPED, r.m.state)
        assertEquals(LibStatus.FAILED, r.status(TAICHUNG.name))
        assertEquals(LibStatus.PENDING, r.status(CHANGHUA.name))
        assertEquals(1, r.fake.submitCount[TAICHUNG.name])
        assertTrue(r.creds.cleared)
    }

    @Test fun repeatedVideoErrorDialogsAreDismissed() {
        val r = Rig(); r.fake.videoDialogs = 4
        r.machine(TAICHUNG).run()
        assertEquals(r.m.message, BatchState.DONE, r.m.state)
        assertEquals(4, r.fake.clicks.count { it == "video_ok" })
    }

    @Test fun consentCheckboxIsTickedOnceBeforeSubmit() {
        val r = Rig(); r.fake.requireConsent = true
        r.machine(TAICHUNG, CHANGHUA).run()
        assertEquals(r.m.message, BatchState.DONE, r.m.state)
        assertEquals(2, r.fake.clicks.count { it == "consent" })   // 每館各一次
        assertEquals(1, r.fake.submitCount[TAICHUNG.name])
    }

    @Test fun loginSuccessPopupIsDismissedAndCounted() {
        val r = Rig(); r.fake.successPopup = true
        r.machine(TAICHUNG, CHANGHUA).run()
        assertEquals(r.m.message, BatchState.DONE, r.m.state)
        assertEquals(LibStatus.SUCCESS, r.status(TAICHUNG.name))
        assertEquals(LibStatus.SUCCESS, r.status(CHANGHUA.name))
        assertEquals(2, r.fake.clicks.count { it == "popup_ok" })
    }

    @Test fun missedRowClickIsRetriedUsingSelectionChip() {
        val r = Rig(); r.fake.ignoreRowClicks = 1
        r.machine(TAICHUNG).run()
        assertEquals(r.m.message, BatchState.DONE, r.m.state)
        assertEquals(2, r.fake.clicks.count { it == "row:${TAICHUNG.name}" })
        assertEquals(1, r.fake.clicks.count { it == "confirm" })
    }

    @Test fun rowThatNeverSelectsStopsWithoutConfirm() {
        val r = Rig(); r.fake.ignoreRowClicks = 99
        r.machine(TAICHUNG).run()
        assertEquals(BatchState.STOPPED, r.m.state)
        assertFalse(r.fake.clicks.contains("confirm"))
    }

    @Test fun addedButNotLoggedInGetsLoggedInViaCard() {
        val f = FakeHyRead()
        f.addedUnlogged += TAICHUNG.name          // 上一輪新增了但沒登入
        val r = Rig(f)
        r.machine(TAICHUNG).run()
        assertEquals(r.m.message, BatchState.DONE, r.m.state)
        assertEquals(LibStatus.SUCCESS, r.status(TAICHUNG.name))
        assertFalse(f.clicks.contains("row:${TAICHUNG.name}"))   // 沒有重複新增
        assertTrue(f.clicks.contains("login:${TAICHUNG.name}"))
        assertEquals(1, f.submitCount[TAICHUNG.name])
    }

    @Test fun offscreenCardIsScrolledIntoView() {
        val r = Rig(FakeHyRead(initialBound = (1..21).map { "既有館%02d".format(it) }))
        r.machine(TAICHUNG).run()                 // 新卡片排在第 23 張，要往下捲才看得到
        assertEquals(r.m.message, BatchState.DONE, r.m.state)
        assertEquals(LibStatus.SUCCESS, r.status(TAICHUNG.name))
        assertTrue(r.fake.swipeCount > 0)
    }

    @Test fun missingCardLoginButtonPausesForHuman() {
        val r = Rig(); r.fake.outcomes[TAICHUNG.name] = FakeHyRead.Outcome.NO_LOGIN_PAGE
        r.machine(TAICHUNG).run()
        assertEquals(BatchState.PAUSED_HUMAN, r.m.state)
        assertEquals(LibStatus.MANUAL, r.status(TAICHUNG.name))
        assertNull(r.fake.submitCount[TAICHUNG.name])
    }

    // ── 驗證碼暫停 ──
    @Test fun captchaPausesAndMarksManual() {
        val r = Rig(); r.fake.outcomes[TAICHUNG.name] = FakeHyRead.Outcome.CAPTCHA_FORM
        r.machine(TAICHUNG, CHANGHUA).run()
        assertEquals(BatchState.PAUSED_HUMAN, r.m.state)
        assertEquals(LibStatus.MANUAL, r.status(TAICHUNG.name))
        assertEquals(LibStatus.PENDING, r.status(CHANGHUA.name))
        assertTrue(r.fake.setTexts.none { it.first == "acct" || it.first == "pwd" })   // 沒填帳密
        assertNull(r.fake.submitCount[TAICHUNG.name])
        assertFalse(r.creds.cleared)   // 暫停未逾時不清
        assertTrue(r.m.lastSummary.isNotEmpty())

        // 人工處理完回到「我的」，按繼續 → 處理下一館
        r.fake.captcha = false; r.fake.page = FakeHyRead.Page.MY
        r.m.resume(); r.m.run()
        assertEquals(r.m.message, BatchState.DONE, r.m.state)
        assertEquals(LibStatus.SUCCESS, r.status(CHANGHUA.name))
        assertNull(r.fake.submitCount[TAICHUNG.name])
        // 臺中被加入但未登入：總數落在 succ..succ+manual 範圍內
        assertTrue(r.listener.logs.toString(), r.totalLog().contains("一致"))
    }

    @Test fun captchaAfterSubmitPausesWithoutRetry() {
        val r = Rig(); r.fake.outcomes[TAICHUNG.name] = FakeHyRead.Outcome.CAPTCHA_AFTER_SUBMIT
        r.machine(TAICHUNG).run()
        assertEquals(BatchState.PAUSED_HUMAN, r.m.state)
        assertEquals(LibStatus.MANUAL, r.status(TAICHUNG.name))
        assertEquals(1, r.fake.submitCount[TAICHUNG.name])
    }

    @Test fun noLoginPagePausesForHuman() {
        val r = Rig(); r.fake.outcomes[TAICHUNG.name] = FakeHyRead.Outcome.NO_LOGIN_PAGE
        r.machine(TAICHUNG).run()
        assertEquals(BatchState.PAUSED_HUMAN, r.m.state)
        assertEquals(LibStatus.MANUAL, r.status(TAICHUNG.name))
    }

    @Test fun pauseTimeoutClearsCredentialsAndStops() {
        val r = Rig(); r.fake.outcomes[TAICHUNG.name] = FakeHyRead.Outcome.CAPTCHA_FORM
        r.machine(TAICHUNG, CHANGHUA).run()
        assertEquals(BatchState.PAUSED_HUMAN, r.m.state)
        assertFalse(r.m.checkPauseTimeout())
        r.clock.t += 11 * 60_000
        assertTrue(r.m.checkPauseTimeout())
        assertEquals(BatchState.STOPPED, r.m.state)
        assertTrue(r.creds.cleared)
        r.m.resume()
        assertEquals(BatchState.STOPPED, r.m.state)
    }

    @Test fun resumeAfterTimeoutStopsInsteadOfContinuing() {
        val r = Rig(); r.fake.outcomes[TAICHUNG.name] = FakeHyRead.Outcome.CAPTCHA_FORM
        r.machine(TAICHUNG, CHANGHUA).run()
        r.clock.t += 11 * 60_000
        r.m.resume()
        assertEquals(BatchState.STOPPED, r.m.state)
        assertTrue(r.creds.cleared)
    }

    // ── 失敗整批停止、不重試 ──
    @Test fun loginFailureStopsWholeBatchNoRetry() {
        val r = Rig(); r.fake.outcomes[TAICHUNG.name] = FakeHyRead.Outcome.FAIL
        r.machine(TAICHUNG, CHANGHUA, PENGHU).run()
        assertEquals(BatchState.STOPPED, r.m.state)
        assertEquals(LibStatus.FAILED, r.status(TAICHUNG.name))
        assertEquals(LibStatus.PENDING, r.status(CHANGHUA.name))
        assertEquals(LibStatus.PENDING, r.status(PENGHU.name))
        assertEquals(1, r.fake.submitCount[TAICHUNG.name])
        assertEquals(1, r.fake.clicks.count { it == "login_submit" })
        assertTrue(r.creds.cleared)
        assertTrue(r.m.message, r.m.message.contains("登入失敗"))
        assertFalse(r.m.lastSummary.any { it.contains("reader01") })
    }

    @Test fun wrongPasswordCountsAsFailure() {
        val r = Rig(creds = FakeCreds(pw = "wrong"))
        r.machine(TAICHUNG, CHANGHUA).run()
        assertEquals(BatchState.STOPPED, r.m.state)
        assertEquals(1, r.fake.submitCount.values.sum())
    }

    @Test fun sameLibraryNeverRetriedInOneRound() {
        // 第一次：驗證碼 → 交人工（記為已嘗試）；同一輪清單裡又出現同館 → 不可再填帳密送出
        val r = Rig(); r.fake.outcomes[TAICHUNG.name] = FakeHyRead.Outcome.CAPTCHA_FORM
        r.machine(TAICHUNG, TAICHUNG).run()
        assertEquals(BatchState.PAUSED_HUMAN, r.m.state)
        r.fake.outcomes[TAICHUNG.name] = FakeHyRead.Outcome.SUCCESS
        r.fake.captcha = false
        r.fake.addedUnlogged.clear(); r.fake.page = FakeHyRead.Page.MY
        r.m.resume(); r.m.run()
        assertEquals(BatchState.STOPPED, r.m.state)
        assertTrue(r.m.message, r.m.message.contains("禁止重試"))
        assertNull(r.fake.submitCount[TAICHUNG.name])
        assertTrue(r.fake.setTexts.none { it.first == "acct" || it.first == "pwd" })
    }

    @Test fun setTextNotAcceptedStopsBeforeSubmit() {
        val r = Rig(); r.fake.acceptSetText = false
        r.machine(TAICHUNG).run()
        assertEquals(BatchState.STOPPED, r.m.state)
        assertTrue(r.fake.submitCount.isEmpty())
    }

    // ── 未知畫面停止 ──
    @Test fun unknownScreenStopsWithoutClicking() {
        val r = Rig(); r.fake.page = FakeHyRead.Page.UNKNOWN
        r.machine(TAICHUNG).run()
        assertEquals(BatchState.STOPPED, r.m.state)
        assertTrue(r.fake.clicks.isEmpty())
        assertTrue(r.m.lastSummary.contains("發現新版本"))
        assertTrue(r.creds.cleared)
    }

    @Test fun libraryNotInSearchResultStops() {
        val r = Rig()
        r.machine(lib("不存在的圖書館")).run()
        assertEquals(BatchState.STOPPED, r.m.state)
        assertTrue(r.m.message, r.m.message.contains("找不到"))
        assertEquals(LibStatus.FAILED, r.m.progress[0].status)
    }

    @Test fun offscreenRowIsNotClicked() {
        val r = Rig(); r.fake.offscreenOnly += PENGHU.name
        r.machine(PENGHU).run()
        assertEquals(BatchState.STOPPED, r.m.state)
        assertTrue(r.m.message, r.m.message.contains("不在可視範圍"))
        assertFalse(r.fake.clicks.contains("row:${PENGHU.name}"))
    }

    // ── 拒點「登出」 ──
    @Test fun refusesToClickLogoutLabel() {
        val r = Rig()
        r.machine(Library("登出測試館", "登出測試館", false, "測試")).run()
        assertEquals(BatchState.STOPPED, r.m.state)
        assertTrue(r.m.message, r.m.message.contains("拒絕點擊"))
        assertFalse(r.fake.clicks.contains("row:登出測試館"))
        neverClickedDangerous(r.fake)
    }

    // ── 總數核對不符只報告 ──
    @Test fun totalMismatchIsReportedNotFixed() {
        val r = Rig(); r.fake.countBonusOnSuccess = 1
        r.machine(TAICHUNG).run()
        assertEquals(BatchState.DONE, r.m.state)
        assertTrue(r.listener.logs.toString(), r.totalLog().contains("不符"))
        assertEquals(24, r.m.finalCount)
    }

    /** 已知 core bug：DONE 的 setState(next, describe(next)) 把 verifyTotal 寫好的核對結果蓋成空字串。 */
    @Test fun doneMessageKeepsTotalCheckResult() {
        val r = Rig()
        r.machine(TAICHUNG).run()
        assertEquals(BatchState.DONE, r.m.state)
        assertTrue("DONE 時 message 應保留總數核對結果，實際為「${r.m.message}」", r.m.message.contains("總數"))
    }

    // ── 控制 ──
    @Test fun userStopWhileIdleClearsCredentials() {
        val r = Rig()
        r.machine(TAICHUNG).requestStop()
        assertEquals(BatchState.STOPPED, r.m.state)
        assertTrue(r.creds.cleared)
    }

    @Test fun userPauseHappensAtSafePointAndResumes() {
        val r = Rig()
        r.machine(TAICHUNG)
        r.m.requestPause()
        r.m.run()
        assertEquals(BatchState.PAUSED_HUMAN, r.m.state)
        assertTrue(r.fake.clicks.isEmpty())
        r.m.resume(); r.m.run()
        assertEquals(BatchState.DONE, r.m.state)
    }

    @Test fun emptySelectionStops() {
        val r = Rig()
        r.machine().run()
        assertEquals(BatchState.STOPPED, r.m.state)
    }
}
