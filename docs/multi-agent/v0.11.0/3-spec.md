# 0.11.0 規格（第 2 輪）

依據 `2-requirements.md`。版本 0.11.0，versionCode 28。沒有需求要退回 pm；需要在合併後特別核對的地方在第 7 節。

共同起點是鋪底提交 `b45b15c`（只搬程式，不改行為）。三位 dev 都從它開始，各在 `r2-a`、`r2-b`、`r2-c` 工作。

## 1. 分工

每個函式只有一位主人。要改別人的函式時先問 dev-leader。

| | a（R1） | b（R2） | c（R3） |
|---|---|---|---|
| `LensApp.kt` | `ListRow`、`DetailLine`、`ShareRow`、`AllocationCard`、`AllocationSheet`、`RateLine`、`Total`、`AssetScreen`、`Accounts`（帳戶列）、`AccountScreen`、金額格式函式 | `LensApp()`、`Activity`、`ReceiptDetail`、`TransferDetail`、`ChainChips`、`Settings` | `Home`、`AssetRow`、`PickAsset`、`TransferRow`、`ReceiptRow`、`Coin`、`UnknownCoin`、`missingBalance()` |
| 其他檔案 | `FitText.kt`、`HistoryChart.kt`、新檔 `model/AccountValue.kt` | `Newcomer.kt`、`DemoData.kt`、`AddAccountScreens.kt` | `FailureNotice.kt`、`TokenLabel.kt`、`ChainBalances.kt`、`Models.kt`、`Strings.kt` 的函式部分 |
| 新測試 | `AccountValueTests`、`FitTextUiTest`、`AccountBalanceUiTest` | `WordingTests`、`PreviewModeUiTest` | `FailureTests`、`FailureUiTest` |

- **唯一的例外**：`Accounts` 的函式簽名與清單開頭由 b 改（加 `preview`、`onPreview` 參數、示範標示與「離開預覽」）；帳戶列 `items { … }` 由 a 改。
- a 的第一個提交：移除鋪底加入的 `sameAddress()`（該需求已延後）。
- `Strings.kt` 新字串：a 加在 `assetActivity` 之後，前綴 `acct`；b 加在 `accountHint` 之後，前綴 `new`、`demo`；c 加在 `minorTokens` 之後，前綴 `fail`、`token`。順序是繁中、簡中、英文。不重排，不加在最後一列。
- 既有字串：a 不改；b 只改第 4 節的表；c 只改失敗與查詢狀態的字串。
- **不改的檔案**：`ledger/`、`TransactionData.kt`、`signing-engine.js`、`TransferScreens.kt`、`EncryptedStore.kt`、`Http.kt`、`PortfolioViewModel.kt`、`AccountSync.kt`、`alerts/`、Manifest、相依套件。
- 資料模型、儲存格式、預設值都不變。對外查詢的次數與快取時間都不變。

## 2. R1 長數字（a）

`FitText`：量出「最長的不可斷片段」寬度（`ParagraphIntrinsics.minIntrinsicWidth`）。大於可用寬度時，字級乘上「可用 ÷ 需要」，否則完全不變。這樣只會在空白換行，也就是數字與單位、`NT$` 與數字之間。

- 不用 `BasicText` 的 autoSize：從數字中間換行不算超出範圍，它抓不到。
- 下限是 Compose 的 `10.sp`（會跟著系統字體放大）。到下限仍放不下，才照一般方式換行。
- 先把 sp 轉成 px 再縮放，行高同比例。Android 14 以上的大字體不是線性放大。
- 可用寬度無限時用原字級。文字留在同一個節點、用一般空白，既有測試靠 `"2,400 TRX"` 整串尋找。
- 只量實際顯示的文字。隱私時傳進來的必須已經是 `••••`，不能另外傳入真實金額。
- 加參數 `singleLine: Boolean = false`：整段縮到一行，**高度維持原字級的行高**。帳戶詳情使用。

各處修改：
- `ListRow`：金額欄維持最寬 180dp。數字在 180dp 內要小於 10sp 才放得下時，金額改到名稱下方、使用整列寬度。否則 TRX、ADA 的大額在 2.0 倍會用到例外，違反 R1-10。
- `ShareRow`：百分比欄寬改為 `56dp × 字體倍率`。有金額的版本在字體 1.3 倍以上改成上下排列（名稱與百分比、長條、金額），所有列用同一種排法，長條才能比較。1.0 倍不變。
- `Total`：「 USDT」的 `18.sp` 改成相對單位 em，否則數字縮小後單位反而較大。
- `DetailLine` 加 `amount: Boolean = false`，只有單價、漲跌、參考匯率傳 `true`。**送出確認頁也用這個元件，不傳參數，所以畫面不變。**
- `HistoryChart.kt`：大字、區間變化、最大值、每日資料都用 `FitText`。

## 3. R1 帳戶餘額（a）

`model/AccountValue.kt`：`fun PortfolioState.accountValue(id: String): AccountValue`，`data class AccountValue(val total: BigDecimal?, val partial: Boolean)`。
- `total` 加總 `balanceKnown` 且有報價（`quote != null`、不是 `MISSING`）的資產，**包含手動隱藏與質押**。一項都沒有時是 `null`，不是 0。
- `partial` 用 `valuationComplete` 的同一套條件，只看這個帳戶。`MISSING` 不算部分；沒有報價物件、`STALE`、餘額未知、`error`、`warning`、`scanLimited` 才算。

帳戶列（`ListRow` 的 `end`／`endSub`）：

| 狀態 | 第一行 | 第二行 | 副標題 |
|---|---|---|---|
| 有估值 | 估值（依幣別） | `groupDigits(shortQuantity)` 與單位 | 餘額時間；`partial` 時加「部分估值」 |
| 沒有任何報價 | 主幣數量 | 無 | 餘額時間 |
| 從沒取得過 | `missingBalance()` | 無 | 不重複同一句 |
| 更新中 | 舊數字 | 舊數字 | 「正在查詢餘額…」 |
| 失敗、有舊資料 | 舊數字 | 舊數字 | 「沒有完整更新」**與**舊餘額的時間 |
| 隱私 | `••••` | `••••` | 狀態照常 |

帳戶詳情，由上而下：
1. 鏈名、地址。觀察的 BTC、ADA 地址加一句 `watchPartial`（文字由 b 改）。
2. **固定三行**，都用 `singleLine`：標籤（「估值」、「部分估值」、「正在查詢餘額…」或「餘額尚未取得」）、估值、主幣完整數量。沒有內容的行保留高度。
3. 接收、複製、餘額時間、進階資訊、改名、移除。
4. `AccountProblems`，再來是資產清單：主幣一律列出，加上質押與有報價的資產，依價值排序，總共最多 5 項。最後一句「其他資產請到『資產』頁查看」。

- 會變長的內容都在「移除帳戶」下方，這是 R1-7 的關鍵，也是既有測試 `accountButtonsStayInPlaceWhileTheStateChanges` 保護的行為。
- 隱私時清單只列主幣一項，並且**一律**顯示最後那句，才看不出代幣數目。
- `preview` 為真時：頂端顯示 `demoNotice`，隱藏接收、複製、進階資訊、改名、移除。`AssetScreen` 在預覽時也要顯示 `demoNotice`。

## 4. R2 新手與預覽（b）

- 推導值 `previewing = preview && state.accounts.isEmpty()`，所有判斷都用它。帳戶變成非空時把 `preview` 設回 `false`。這樣加入成功就離開，失敗或取消會留著，移除最後一個帳戶也不會跳回。
- `Accounts`、`Activity`、`AccountScreen`、`ReceiptDetail`、`TransferDetail` 與它們的查找都改讀 `shown`。`receiving`、`onSend`、`PickAsset` 仍只讀真實的 `state`，示範地址不能變成 QR 碼。
- `demoState()` 補上：固定 `twdRate`；每個帳戶都有 `ReceiptLog`（`at = 0`，否則會出現「還沒查詢」或假的查詢時間）；至少 2 筆收到、1 筆已確認的送出，分在不同鏈。交易 ID、付款地址都寫成 `DEMO…`。
- 預覽時不呼叫 `features.receipts` 與 `onStatus`，活動頁的更新圖示停用。示範資料只存在畫面層，不交給 ViewModel。
- `ReceiptDetail`、`TransferDetail` 加示範標示，隱藏複製與瀏覽器。`TransferDetail` 加 `preview: Boolean = false`。
- 「離開預覽」放在每頁 `LazyColumn` 的第一項。放在清單外面會讓既有測試的捲動尋找失敗。
- `AddAccountScreen` 的選擇頁：「從 Ledger 匯入」上方列出 R2-6 的三項準備與「不會要求輸入 24 個字」。`EmptyAccounts` 依 R2-7 改寫。
- `ChainChips` 改 `FlowRow`，按鈕高度不變，行距 0，少占高度（見第 7 節）。

| 改寫的鍵（R2-9） | 注意 |
|---|---|
| `emptyBody`、`referenceRateBasis`、`watchPartial`、`currencyHint` | 內容照需求表；`watchPartial` 在新增頁與帳戶詳情都要讀得通 |
| `receiptHint`、`activityHint` | 不列入的項目（找零、質押獎勵等）全部保留 |
| `accountEmpty` | 接收的選資產清單也用到，保持一句短話；準備說明用新的鍵 |
| 「 · Mainnet」 | 寫死在程式：`AssetScreen`、`AccountScreen` 由 a 拿掉，`ReceiptDetail`、`TransferDetail` 由 b 拿掉。送出確認頁不動 |

`emptyTitle`、`demo`、`exitDemo`、`demoNotice`、`addWatch`、`watchAdd`、`watchAddress` 有既有測試整串比對，不改。

## 5. R3 查詢中與失敗（c）

- **還沒開始查**：`missingBalance()` 在 `at == 0`、`lastAttemptAt == 0` 且沒有 `error` 時也回「正在查詢餘額…」。App 開啟時會自動補查這種帳戶，所以不會一直停在這句。`AssetRow` 在餘額未知又沒有報價時，不寫「無報價」；有報價時照常顯示單價。
- **`Strings.plain(error)`**：只回白話與解法，不含原文；沒有對應時回「原因不明」。`explain()` 維持不變，訊息視窗、提醒設定與送出頁繼續用它，所以 `ExplainTests` 不用改。
- **首頁**：餘額失敗與報價失敗合併成一張卡：哪些鏈（或「報價」）→ 原因（去重）→ 資料有沒有保留 → 怎麼重試 → 「檢查資料來源」。完全不放原文。
- **保留的說法**：`at > 0` 才說保留餘額，有任何舊報價才說保留價格。帳戶詳情的 `syncError`、首頁的 `priceError` 都要分成有、沒有舊資料兩種。
- **技術細節**：`FailureNotice`、`AccountProblems`、`HistoryFailure` 用同一個收合元件，預設收合，按鈕高度至少 48dp。
- **隱私維持現在的規則，逐處不變**：`FailureNotice` 繼續濾掉沒有翻譯的原文；`AccountProblems` 與 `HistoryFailure` 現在沒有濾，也不改。全部被濾掉時不顯示展開按鈕。
- **讀不到的代幣**：只從 `minor` 的文字判斷，不加欄位。`Zero length BigInteger`、`TRON token metadata call failed`、`Integer overflow in token metadata`、`TRC-10 metadata unavailable`、`Failed requirement.` 視為合約資料不完整，說明照 R3-7，**也不提供技術細節**。只在 `minor` 使用這個判斷。
- `names()` 目前只留第一個原因，壞合約可能蓋掉斷線。改成最多留兩行：第一個 `IOException` 與第一個其他錯誤。只有一種時內容和現在相同，`TronStageTests` 不用改。
- **未命名代幣**：名稱去掉空白、控制字元與零寬字元後是空的，`tokenLabel()` 回「未命名代幣」，副標題加縮短的合約地址，圖示用 `UnknownCoin`。只在顯示時處理。

## 6. 驗收對照

「手動」由 qa 用正式簽章版在模擬器確認。

| 條件 | 主人 | 自動測試 | 手動 |
|---|---|---|---|
| R1-1、R1-2、R1-3 | a | `AccountValueTests`；`AccountBalanceUiTest`：上表每一列各一例，含真正的 0 | 公開 BTC、ETH 地址 |
| R1-4 | a | `AccountBalanceUiTest`：只有 USDT 的 TRON、300 種代幣、`TOKENS` 階段 | 指定的人測 TRON |
| R1-5 | a | `AccountBalanceUiTest`：四種帳戶，只有觀察的 BTC、ADA 出現 | |
| R1-6 | a | `AccountBalanceUiTest`：3 種與 300 種代幣的畫面文字相同；`FitTextUiTest`：遮蔽後字級相同 | |
| R1-7 | a | `AccountBalanceUiTest`：四種狀態 × 1.0、2.0 倍比對按鈕位置 | 系統字體 2.0 倍 |
| R1-8、R1-9 | a | `FitTextUiTest`：取 `GetTextLayoutResult`，每行結尾必須是空白或文字結尾，沒有超出、沒有刪節號。1.0、1.3、1.5、2.0 倍 × 320、411dp × R1-9 每一處 | 系統字體四種倍率 |
| R1-10 | a | `FitTextUiTest`：11 位整數加 6 位小數的 TRX、ADA 與 12 位台幣在 2.0 倍不斷行；40 位代幣才換行 | |
| R1-11 | a | `FitTextUiTest`：1.0 倍一般金額字級不變 | 指定的長地址；與 0.10.0 截圖比對 |
| R2-1、R2-2、R2-3 | b | `PreviewModeUiTest`：三頁與四種詳情的標示、沒有的按鈕、`receipts` 與 `onStatus` 回呼 0 次、離開後沒有示範文字 | 重開 App；合併後看帳戶數字 |
| R2-4、R2-5 | b | `PreviewModeUiTest`：加入、失敗、移除最後一個；台幣 | |
| R2-6、R2-7、R2-8 | b | `PreviewModeUiTest`：三種語言；五個篩選鈕在 1.0、2.0 倍都 `assertIsDisplayed` 並可按 | |
| R2-9 | b | `WordingTests`：七項的三種語言都不含指定術語，且重要提醒仍在 | pm 讀過 |
| R2-10 | b | `PreviewModeUiTest`：隱私時沒有示範金額 | 2.0 倍截圖 |
| R3-1 | c | `FailureUiTest`：未開始、查詢中、失敗 × 三個畫面 | 加入地址後連續截圖 |
| R3-2、R3-5 | c | `FailureUiTest`：兩條鏈加報價只有一張卡、相同原因一次、只有一項失敗時不提其他 | 斷網更新，看第一個資產 |
| R3-3、R3-9 | c | `FailureUiTest`：首頁沒有原文；三處預設收合、展開才有；隱私時逐處與 0.10.0 相同 | |
| R3-4、R3-6 | c | `FailureTests`：每種已知錯誤三語都不含原文、解法還在；`FailureUiTest`：沒有舊資料時不說「保留」 | |
| R3-7 | c | `FailureTests`：壞合約、斷線、兩者都有；`FailureUiTest`：畫面沒有 `BigInteger` | 指定的人測 TRON |
| R3-8 | c | `FailureTests`：空白、控制、零寬字元；`FailureUiTest`：列與詳情 | |
| R3-10、C-1 | c、全部 | 各自的介面測試含 2.0 倍 | 深色、淺色、三語 |
| C-2 | 全部 | 既有的儲存與查詢次數測試不改 | 0.10.0 直接升級 |
| C-3 | 全部 | 只准 c 改 `FeatureUiTest` 的三處（下面） | |

必須跟著需求更新的既有測試，都要改成同樣嚴格，並列在 `4-review.md`：
1. `anUnknownBalanceSaysWhetherItIsBeingRead`：「從沒查過」現在要顯示查詢中；「餘額尚未取得」改用查過但失敗的狀態檢查。
2. `privateModeHidesAmountsButNotTheState` 最後一行：原文先是 0 處，展開兩處後才是 2 處。
3. `accountDetailsExplainAnUnfinishedListWithoutTheMarker`：白話看得到、原文展開後才看得到。

新的介面測試要先在鋪底版本上確認會失敗，證明抓得到問題。

## 7. 合併與核對

- 每位 dev 交件前：單元測試、lint 與自己的介面測試通過。誰先完成就先合併到 `main-agent`（`--no-ff`），每次合併後重跑單元測試與 lint；三個都合併後跑全部介面測試。
- **R3-2 與 R2-8 會搶高度**：篩選列改成兩行後約多 48dp，「1.0 倍不捲動就看到第一個資產」變緊。c 的失敗卡以 1.0 倍不超過 6 行為目標，合併後用兩條鏈斷網實測。放不下時退回 c 縮短文字，不放寬條件。
- R2-1 的帳戶數字與 R2-3 的帳戶詳情由 a 的畫面負責，合併後由 b 的 `PreviewModeUiTest` 補上檢查。
- R3-1 的帳戶列表部分要等 a 改用 `missingBalance()` 才會通過（現在 `Accounts` 直接寫 `unknownBalance`）。c 在自己的分支先測首頁，帳戶列表的檢查照寫，交件時註明等合併。
- 送出確認頁合併前後截圖要相同。
