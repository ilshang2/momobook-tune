package io.github.ilshang2.hyreadbatch.core

/**
 * 館別清單。name 必須與 HyRead「新增圖書館」對話框的 content-desc 完全一致。
 * verified = true：館名寫法已核對；false：推測寫法，還沒核對。
 * keyword：搜尋欄輸入的關鍵字（縣市名即可，台／臺可互通）。
 */
/** captcha = true：登入頁有圖形驗證碼，一定要人工登入 → 批次排到最後，不擋住其他館。 */
data class Library(
    val name: String, val keyword: String, val verified: Boolean, val group: String, val captcha: Boolean = false,
)

object Libraries {
    val ALL: List<Library> = listOf(
        Library("臺北市立圖書館", "臺北市", true, "縣市"),
        Library("新北市立圖書館", "新北市", true, "縣市"),
        Library("基隆市文化觀光局", "基隆市", true, "縣市"),
        Library("桃園市立圖書館", "桃園市", true, "縣市"),
        Library("新竹市圖書館", "新竹市", true, "縣市"),
        Library("新竹縣公共圖書館", "新竹縣", true, "縣市"),
        Library("苗栗縣立圖書館", "苗栗縣", true, "縣市"),
        Library("臺中市立圖書館", "臺中市", true, "縣市"),
        Library("彰化縣公共圖書館", "彰化縣", true, "縣市"),
        Library("南投縣公共圖書館", "南投縣", true, "縣市"),
        Library("雲林縣公共圖書館", "雲林縣", true, "縣市"),
        Library("嘉義市政府文化局", "嘉義市", true, "縣市"),
        Library("嘉義縣公共圖書館", "嘉義縣", true, "縣市"),
        Library("臺南市立圖書館", "臺南市", true, "縣市"),
        Library("高雄市立圖書館", "高雄市", true, "縣市"),
        Library("屏東縣公共圖書館", "屏東縣", true, "縣市"),
        Library("宜蘭縣政府文化局", "宜蘭縣", true, "縣市"),
        Library("花蓮縣文化局", "花蓮縣", true, "縣市"),
        Library("臺東縣立圖書館", "臺東縣", true, "縣市"),
        Library("澎湖縣立圖書館", "澎湖縣", true, "縣市"),
        Library("金門縣文化局", "金門縣", true, "縣市"),
        Library("連江縣公共圖書館", "連江縣", true, "縣市"),
        Library("國家圖書館", "國家圖書館", true, "國家級", captcha = true),
        Library("國立臺灣圖書館", "國立臺灣圖書館", true, "國家級"),
        Library("電子書服務平台(國資圖)", "電子書服務平台", true, "國家級"),
    )
}
