# 0.10.0 規格（第 1 輪）

依據 `2-requirements.md`。版本 0.10.0，versionCode 27。沒有需求要退回 pm。

第 2 版（2026-12-27）：併入 qa 找到的漏洞，以及 pm 新增的 R2-9、R2-10、S-1 至 S-3。改動在 3.1、3.3、3.4、4.1 至 4.4、4.6、第 5 至 9 節。

## 1. 為什麼 TRON 要等約 13 分鐘

**根本原因：每個代幣的名稱都要逐一查詢，而畫面、更新鎖和收款都等到最後一個名稱讀完才放行。**

| 環節 | 位置 | 說明 |
|---|---|---|
| 名稱逐一查詢 | `ChainBalances.tron()` 303–342 行 | 每種 TRC-20 查 3 次（`decimals`、`symbol`、`name`），每種 TRC-10 查 1 次 |
| 固定間隔 | `Http.pace()` 27–33 行 | 沒有金鑰時，所有 TronGrid 請求排同一隊，每 0.6 秒一次（有金鑰 0.25 秒） |
| 最後才寫入 | `PortfolioViewModel.refreshHoldings()` 299–311 行 | `balances.fetch()` 全部完成才更新畫面 |
| 整段鎖住 | `action{}` 204 行 | `busy` 從頭到尾是 true，更新圖示和新增帳戶頁都看它 |
| 收款也在等 | `refreshReceipts()` 458 行 | `state.first { !it.busy }` |
| 第二次一樣慢 | `ChainBalances` 19 行 | 名稱快取是 256 筆的 LRU。A 每次依相同順序讀 502 種，要用到的名稱總是剛被擠掉，命中率是 0 |
| 關掉就歸零 | 329 行 | 名稱在全部完成後才存檔 |

核對：對四個公開地址各查一次帳戶，算出請求數，再乘以 0.6 秒。

| 地址 | TRC-20（含 USDT） | TRC-10 | 請求數 | 推算 | pm 實測 |
|---|---|---|---|---|---|
| A | 365 | 138 | 1 + 364×3 + 138 = **1,231** | 739 秒 | 751–782 秒 |
| C | 25 | 115 | 1 + 24×3 + 115 = **188** | 113 秒 | 115 秒 |
| B | 0 | 0 | 1 | 1 秒 | 2.5 秒 |

TRX、USDT、質押和所有代幣的數量，在第 1 個請求（約 0.7 秒）就到齊了；有投票的帳戶多 1 個獎勵請求。

## 2. 做法總覽

- 餘額分兩段。**MAIN**：主要餘額一次寫入並存檔。**TOKENS**：背景補其他代幣的名稱，每 10 種寫入一次。
- 只有 TRON 有 TOKENS 段。BTC、ETH、ADA 的 MAIN 就是現在的完整查詢，結果與請求數不變。
- `busy` 只留給獨占操作（Ledger、準備交易、新增地址的驗證）。餘額更新改用每個帳戶各自的狀態，所以不再鎖畫面。
- 「傳送」維持 0.9.2 的規則：任何餘額工作（含 TOKENS）進行中都不能按。
- 收款只等同一條鏈的 MAIN，不等 TOKENS。

**不修改的檔案**：`ledger/`、`data/TransactionData.kt`、`assets/signing-engine.js`、`ui/TransferScreens.kt`、`data/EncryptedStore.kt`、`alerts/`、Manifest、相依套件。ViewModel 裡的三個傳送入口只換守衛條件（見 3.4），其他一行不動。

## 3. 資料與狀態

### 3.1 模型（`model/Models.kt`）

都只在記憶體，不存檔。**儲存格式不變**，不需要遷移。

| 新增 | 預設 | 用途 |
|---|---|---|
| `enum BalanceStage { MAIN, TOKENS }` | | |
| `PortfolioState.balanceWork: Map<String, BalanceStage>` | 空 | 哪些帳戶正在查餘額、在哪一段 |
| `PortfolioState.receiptWork: Set<String>` | 空 | 取代 `receiptsBusy`（現有測試沒有用到它） |
| `PortfolioState.sendLocked` | 計算 | `busy \|\| balanceWork.isNotEmpty()`，等同 0.9.2 的 `busy` |
| `AccountSnapshot.unread: Set<String>?` | `null` | 清單完整、但名稱還沒讀到的代幣 ID。`null` 表示不知道缺哪些 |
| `const TOKENS_UNREAD = "Other tokens not read yet"` | | 寫在既有的 `minor` 欄位 |
| `AccountSnapshot.tokensUnread` | 計算 | `minor?.endsWith(TOKENS_UNREAD) == true` |
| `PortfolioState.transferWork: Boolean` | false | 使用者按下的交易狀態查詢正在進行。自動查詢不設 |
| `PortfolioState.transferErrors: Map<String, String>` | 空 | 手動查詢失敗的原因，key 是 txid |

`minor` 是既有且會存檔的欄位，所以讀到一半就關掉 App，重開後仍知道清單不完整：

| 情況 | `complete` | `minor` |
|---|---|---|
| TOKENS 進行中，或途中被關掉 | false | `TOKENS_UNREAD` |
| 限流或斷線而提早停止 | false | `<原因>\n` + `TOKENS_UNREAD` |
| 讀完，但有個別合約讀不到名稱 | false | 第一個失敗原因（同 0.9.2），不帶標記 |
| 全部讀完 | true | null |

`TOKENS_UNREAD` 是內部標記，不能出現在畫面上。判斷一律用 `tokensUnread`，不要直接比對字串；顯示一律經過 `explain`（5.4）。

### 3.2 合併規則（`mergeSnapshot`）

舊資料裡有、新結果沒有的列：

- `complete`，或 `unread` 不是 null 且不含這個代幣：確定沒有了，數量改為 0。
- 其他情況：保留舊數量。

**這一條一定要做。** MAIN 的 `complete` 是 false。沒有這條規則時，已經花光的 USDT、已領取的獎勵會繼續顯示舊金額，並算進總額，最長 12 分鐘；名稱讀取失敗時會一直錯下去。有任何 `warning`（USDT 清單或質押查詢失敗）時，`unread` 必須是 null，全部保留。

### 3.3 不完整的資料不能當成完整

| 用途 | 規則 |
|---|---|
| 總額 | MAIN 一次寫入 TRX、USDT、質押，**不能先寫 TRX 再寫 USDT**。TRON 只有這些有報價，所以金額在 TOKENS 期間不會變。**`valuationComplete` 維持 0.9.2，不改**：只有 `minor` 時仍算完整，標題是「錢包總估值」。沒讀到名稱的代幣都沒有報價，總額是準確的；現有測試 `tokenNamesSurviveRestartAndUnpricedGapsKeepTheTotalComplete` 也這樣規定 |
| 代幣清單 | 不完整只用 `tokensLoading`、`tokensUnread` 兩句文字表達。讀取中、提早停止、關掉重開，三種情況標題都一樣 |
| 24 小時漲跌、佔比 | 只用有報價的列，程式不改。以不變量測試保證 MAIN 與讀完後的結果相同 |
| 走勢圖 | `unknownBalances` 維持 0.9.2，只算餘額未知的列。理由同總額 |
| 傳送 | `sendLocked` |
| 查詢失敗 | 沿用 `refreshHoldingsSnapshot`：舊餘額與 `at` 不動，只加 `error` |

### 3.4 `busy` 改用的地方

| 位置 | 改成 |
|---|---|
| `openTransfer`、`prepareTransfer`、`confirmTransfer` 的守衛 | `sendLocked`，只改這個條件 |
| `checkTransfers` 裡確認後更新餘額的 `if (busy) break` | `sendLocked` |
| 首頁與資產詳情的「傳送」按鈕 | `!sendLocked` |
| 其他（連接、匯入、核對地址、接收頁、移除帳戶） | 維持 `busy`。餘額更新期間因此可以使用（S-3） |

S-3 的三個前提，審查時逐一檢查：

1. 一次只有一個 Ledger 操作：每個入口仍先檢查 `busy`，並在同一段不中斷的程式裡設為 true。
2. 匯入或移除時，背景更新不會蓋掉帳戶，也不會讓移除的帳戶復活：先 `cancel`，寫入前再確認帳戶還在。所有狀態用 `update {}` 從最新值改，不能寫回先前取出的整份狀態。
3. 移除前的確認，以及有未確認交易時不能移除，都不變。

## 4. 查詢流程

### 4.1 `data/ChainBalances.kt`

- `class BalanceRead(val snapshot: AccountSnapshot, val rest: Map<String, String>)`，`rest` 是「代幣 ID → 原始數量」。
- `main(a, p): BalanceRead`：BTC、ETH、ADA 直接包裝現有結果，`rest` 為空。TRON 查帳戶、質押、USDT；名稱已在快取的代幣直接列出，其餘放進 `rest`。數量是 0 又沒有快取名稱的代幣不查也不列（最後結果與 0.9.2 相同）。
- `names(a, p, main, onBatch): AccountSnapshot`：依現在的順序逐一查（先 TRC-20 再 TRC-10），每 10 種呼叫一次 `onBatch`。`at` 沿用 MAIN 的時間。
- `fetch(a, p)`：簽名與結果不變，等於 `main` 加 `names`。`freshAccount`（準備交易用）和現有測試繼續用它。
- 讀名稱失敗時，分清楚是連線問題還是合約問題。`ApiException` 也是 `IOException`，要先判斷：

  | 失敗 | 處理 |
  |---|---|
  | 401、403、429 | 立刻停止，`minor` 帶標記（同 0.9.2） |
  | 沒有 HTTP 回應（`IOException` 但不是 `ApiException`） | 連續 3 種代幣就停止，帶標記。避免斷網後空轉好幾分鐘 |
  | 其他 HTTP 錯誤（例如 500） | 跳過並記住，繼續讀。連續 10 種就當成服務中斷而停止。還有沒試過的代幣才帶標記；剩下的都失敗過時不帶 |
  | 有回應但內容不能用（合約沒有名稱、格式錯誤） | 跳過並記住，繼續讀 |

  兩個連續次數分開計算。讀到一個名稱，兩個都歸零；有任何 HTTP 回應，斷線次數歸零。
- **記住**：`ChainBalances` 在記憶體保留失敗過的代幣 ID，`names` 把它們排到最後。它們仍會再試，所以暫時的錯誤可以恢復，但不會再擋住其他代幣。讀到後移除。不存檔，請求數不比 0.9.2 多。
- 名稱快取上限 256 改為 2,000。存入前截短為符號 32 字、名稱 128 字，與畫面用的長度相同。
- 啟動時的快取改用 `PortfolioState.knownTokens()`：既有 TRON 資產列的名稱與小數位，再加上 `tokenMeta`。從 0.9.2 升級、已經讀完 A 的人，第一次更新就只要 1 個請求。

### 4.2 新檔 `data/AccountSync.kt`

ViewModel 無法在 JVM 測試，所以協調邏輯放在可以測試的類別，以建構參數傳入 scope、`MutableStateFlow<PortfolioState>`、查詢函式、`save` 和錯誤回報。

**`BalanceSync.start(accounts, afterMain)`**

1. 略過已在 MAIN 的帳戶。在 TOKENS 的帳戶先取消舊工作，再從 MAIN 重來；已讀到的名稱在快取裡，最多浪費 2 個請求。
2. 沒有資產列的帳戶先放 `nativePlaceholder`，全部標為 MAIN。
3. 每個帳戶一個 `Job`，登記在 `jobs[id]`。MAIN 用**每條鏈一把 `Mutex`** 依序執行。TOKENS 不持有這把鎖，所以第二個 TRON 地址不必等第一個的名稱讀完。
4. MAIN 完成：寫入 → `save()` → `afterMain(新出現的列)` → 有 `rest` 才進 TOKENS，否則結束。
5. TOKENS 每批：寫入並更新 `tokenMeta` → `save()`。
6. 結束、失敗或取消：從 `balanceWork` 移除。

**`BalanceSync.cancel(ids)`**：移除帳戶，以及匯入 Ledger 帳戶取代觀察地址（`addAccount` 的 `replaced`）時呼叫。

匯入取代觀察地址時，被取代的帳戶不再寫入，新帳戶照常取得餘額（S-3）。

**`ReceiptSync.start(force)`**：挑出不在 `receiptWork`、且 `force` 或 `receiptsDue` 的帳戶，立刻標記並用 `refreshByChain` 查詢。每條鏈一把 `Mutex`。查每個帳戶前，等到同鏈沒有帳戶在 MAIN。已有查詢進行時仍可加入新帳戶；0.9.2 會直接忽略，造成新帳戶一直顯示查詢中。

**`TransferSync.check(manual)`**：把 `checkTransfers` 的第一段（查狀態的迴圈）搬過來。查詢仍由 ViewModel 傳入既有的 `transactions.status(...)`，**不改 `data/TransactionData.kt`**。

- 自動：同 0.9.2。已有查詢在進行就略過；每筆間隔 30 秒（ADA 60 秒），每次最多 20 筆。
- 手動：`transferWork` 已是 true 就不動作。否則立刻設為 true、清空 `transferErrors`，等進行中的那次結束，再不看間隔查一次。按下之後才開始查的交易不重複查。最後設回 false。
- 失敗：交易狀態不變，原因照舊寫入 `TransferRecord.error`。`transferWork` 是 true 時也記到 `transferErrors`，不論是哪一次查詢失敗的。
- 任何一次查詢成功，就從 `transferErrors` 移除那一筆。
- 不能用 `TransferRecord.error` 判斷這次查詢失敗，因為送出時的錯誤也存在那裡。

**最短顯示時間**：斷網時查詢幾毫秒就失敗，文字一閃而過，等於沒有反應。三個類別都加建構參數 `minVisibleMs: Long = 600`（測試傳 0）。結果先寫入並存檔，查詢中的狀態從開始算起至少維持 0.6 秒才清除；MAIN 是在換成 TOKENS 或清除之前。等待時不能持有 `Mutex`。

實作時要注意：

- `launch` 前先登記 `Job`（用 `CoroutineStart.LAZY`），因為 `Main.immediate` 會立刻執行。
- `finally` 只有在 `jobs[id]` 還是自己時才清狀態，否則會清掉後來那次的狀態，讓「傳送」提早開放。
- 不要 `cancelAndJoin`：OkHttp 的阻塞請求不會中斷，最長要等 30 秒。取消後 `withContext` 返回時會丟出取消例外，舊工作不會再寫入。
- 狀態更新都在主執行緒。寫入前確認帳戶還在，不能讓已移除的帳戶復活。
- `save()` 或 `afterMain` 失敗要回報訊息，不能讓 App 閃退，也不能留下「查詢中」。

### 4.3 寫入畫面（純函式，放 `data/BalanceRefresh.kt`）

- `PortfolioState.withBalances(account, fresh)`：合併後保留最新的 `hidden` 與 `quote`（同現在 303–310 行）。沒有對應報價的新代幣直接給 `MISSING`，不呼叫報價服務。帳戶不存在就原樣返回。
- `PortfolioState.withQuotes(batch, asked)`：只更新這次問過的資產，沒問到的列不動。現在 167 行與 296 行會把查價期間新增的列改成 `STALE`，沒有報價的代幣會因此顯示成 `0.00 USDT`。分批寫入後這種情況會常常發生，必須一起修。
- `PriceBatch.live: Boolean = false`：這次有任何一個報價來自網路時為 true（USDT 固定值與快取的「沒有這個交易對」不算）。`updatedAt` 只在 true 時更新；現在 167 行與 329 行是無條件更新（R1-7）。

### 4.4 ViewModel

- `refresh()`：`busy` 時不動作；否則查一次現有資產報價，並呼叫 `balanceSync.start(全部帳戶)`。`afterMain` 等第一次報價完成後，只查新出現且有對應報價的列。Binance 請求數與 0.9.2 相同。
- `watchAddress`、`finishWizard`、`closeWizard`：改呼叫同一個入口，不再包在 `action{}` 內。`watchAddress` 的 `busy` 只涵蓋地址驗證與存檔。
- **自動補查（R1-8）**：`setForeground(true)` 第一次被呼叫時，對 `at == 0` 的帳戶執行一次。不要放在 `init`，後面的屬性還沒初始化。
- `removeAccount`、`addAccount`：先 `cancel`。
- `refreshTransfers()` 呼叫 `TransferSync.check(manual = true)`，前景迴圈傳 false。
- `checkTransfers` 的第二段（確認後更新餘額）留在 ViewModel，在狀態查詢結束、放開鎖之後才執行。它可能要讀好幾分鐘的代幣名稱，留在鎖內會讓手動查詢一直顯示查詢中。「檢查 `sendLocked` → 設 `busy` → 標記 `balanceUpdateAttempted`」之間不能有暫停點，所以同一筆不會更新兩次。
- `generateReceiveAddress`：帳戶在 `balanceWork` 時丟出 `Account balance update in progress`，避免新地址編號與掃描結果互相覆蓋。

### 4.5 TronGrid 額度

- 間隔不變（0.6／0.25 秒），名稱、餘額、收款、交易狀態都走 `Http` 的同一個公平佇列。每個 TOKENS 工作同時最多只有 1 個請求在排隊，所以 MAIN 或收款的每個請求只會多等約 0.6 秒。不另做優先權。
- `Http.request`：`pace()` 之後再檢查一次 `cooldowns`。若等待時有別的請求收到 429，就回到等待，不送出也不算重試次數。原本排隊中的請求會在暫停期間送出，又收到 429。
- 暫停 5 秒以內：等完再試。更長（有金鑰時約 30 秒）：TOKENS 停止並標示沒讀完；MAIN 與收款沿用現有的失敗訊息。

### 4.6 查詢次數（R1-12）

| 動作 | 0.9.2 | 0.10.0 |
|---|---|---|
| A 第一次 | 1,231 | 1,231（MAIN 1） |
| A 第二次 | 1,231 | **1** |
| C 第一次／第二次 | 188／1 | 188／1 |
| TRON 收款 | 每帳戶 2 | 2 |
| 自動補查 | 無 | 每次開啟 App 最多一次，只限從沒取得過餘額的帳戶，次數等於一次一般更新。沒有計時重試 |

收款的重用時間不變：成功 10 分鐘，失敗 1 分鐘。交易狀態的自動間隔與每次上限不變；手動每按一次，每筆最多查一次，同 0.9.2。

### 4.7 關閉、背景與提醒

- MAIN 途中關閉：`at` 還是 0，重開後自動補查。
- TOKENS 途中關閉：主要餘額與已讀到的名稱都已存檔，最多損失 10 種。重開後不自動續查，畫面說明還沒讀完；按更新會從剩下的繼續。
- App 退到背景但沒被關閉：工作繼續（同 0.9.2）。
- **背景提醒不受影響**：`PriceAlertWorker` 只讀存檔、不查餘額，而且只看有報價的資產。MAIN 寫入後就齊全。

## 5. 畫面

### 5.1 餘額狀態

| 狀態 | 首頁資產列、資產詳情 | 首頁提示 | 帳戶列表 |
|---|---|---|---|
| MAIN，從沒取得 | `balanceLoading` | 頂端進度條 | `balanceLoading` |
| MAIN，已有餘額 | 舊餘額 | 頂端進度條 | `balanceLoading` |
| TOKENS | 餘額 | `tokensLoading` + 鏈名 | 餘額時間 · `tokensLoadingShort` |
| 沒在查，`tokensUnread` | 餘額 | `tokensUnread` | 餘額時間 |
| 沒在查，`at == 0` | `餘額尚未取得`（不變） | 失敗卡片 | `餘額尚未取得`；有錯誤時同現在 |

- 頂端進度條：`busy` 或任一帳戶在 MAIN。活動頁的收款進度條移到活動頁內（R2-8）。
- 首頁更新圖示：`!busy` 且（沒有帳戶，或至少一個帳戶不在 MAIN）才能按。按下後進入 MAIN，進度條出現、圖示變灰，看得出反應。
- 失敗卡片（既有的 `sourceIncomplete`）：排除正在 MAIN 的帳戶。加上原因 `s.explain(...)`、`balanceKept`（有 `error` 且 `at > 0` 時）、`balanceRetry`。隱私模式下，沒有對應白話文字的原始錯誤不顯示。
- `tokensLoading` 後面加 `sendWaits`，條件是有 Ledger 匯入的帳戶（非觀察）。TOKENS 結束時兩者一起消失。只有觀察地址時不出現（S-1）。
- 所有新文字都不含金額與代幣數目（C-1）。
- 資產詳情新增一列 `balanceTime`，值是該帳戶快照的 `at`，未知為「—」。排在報價時間之前。
- 首頁的餘額時間（`balanceAt`）：沒有計入總額的帳戶時，改用所有帳戶，取最舊的時間；都沒取得過是「—」。有計入的帳戶時不變（S-2）。
- 帳戶詳情：MAIN 顯示 `balanceLoading`，TOKENS 顯示 `tokensLoading`，取代 `minor` 提示。沒在查而 `tokensUnread` 時只顯示 `explain(minor)`，不加 `minorTokens`；其他 `minor` 同 0.9.2。移除按鈕在餘額更新期間可以按。
- `AddAccountScreen`：`TransferWindow` 的 `locked` 固定傳 false。
- `ImportWizardScreen`：尾端加參數 `work: Map<String, BalanceStage> = emptyMap()`。完成頁依匯入帳戶顯示 `wizFetching`＋進度條（MAIN）、`tokensLoading`（TOKENS）或 `wizFetched`。

### 5.2 活動頁

依目前選的分類與鏈顯示，由上而下。1 到 5 是收款，選「送出」時都不顯示；6、7 是送出交易，選「收到」時都不顯示。選「全部」時各自顯示，互不取代。

1. 缺金鑰提示：不變。
2. 收款失敗：現有文字加 `receiptRetry`。排除正在查的帳戶。
3. 正在查收款：進度條 + `receiptLoading` + 鏈名。
4. 沒查過也沒在查：`receiptNotChecked`。
5. 查詢時間：`receiptCheckedAt` + 各帳戶成功時間中最早的一個（`receivedAt` 格式）。
6. 正在查交易：`transferWork` 時顯示進度條 + `transferLoading`，不看選了哪條鏈。
7. 交易查詢失敗：沒在查，且顯示中的未確認交易有 `transferErrors` 時，顯示 `transferError` + 換行 + 原因（`explain`，去重複）。

「沒有查到收款紀錄」與「還沒有交易紀錄」只有在收款沒有失敗、缺金鑰、正在查、沒查過時才顯示。選「送出」時不看收款狀態。

**更新圖示**：規則寫成純函式 `activityRefresh(state, kind, chain)`，放在 `model/Receipts.kt`，回傳兩個布林值：

| 值 | 成立條件 |
|---|---|
| 查收款 | 不是「送出」，而且顯示中的帳戶至少有一個可以查、又不在 `receiptWork`。Ethereum 沒有金鑰時不算可以查 |
| 查交易 | 不是「收到」，而且顯示中的送出紀錄有未確認的（送出中、待確認、狀態未確定），又不是 `transferWork`。`LensApp` 的私有常數 `unresolved` 移到 `model/Transactions.kt` 共用 |

- 兩個都不成立時停用。按下只呼叫成立的那一個：`features.receipts(true)`、`onStatus()`。所以「全部」的收款都在查時，只查交易。
- 選擇的鏈只決定圖示能不能按，查詢範圍同 0.9.2（全部帳戶、全部未確認交易）。能按就表示目前看得到的項目會改變。
- 圖示在頂端列，所以分類與鏈的選擇要移到 `LensApp`，用 `rememberSaveable(tab)`，離開活動頁後恢復預設，同 0.9.2。圖示的說明文字 `checkStatus` 不改。

### 5.3 千分位（R3）

- 新增 `groupDigits(plain: String)`：只處理一般十進位字串的整數部分，保留正負號與小數，其他字串原樣返回。用字串處理，不受語言影響。
- **`shortQuantity` 不能改**，現有測試規定 `2400` 回傳 `2400`。在顯示處包一層 `groupDigits(shortQuantity(x))`。
- 套用：`quantity()`（單價、詳情數量、台幣匯率）、`AssetRow`、`TransferRow`、`TransferDetail`、`ReceiptRow`、`ReceiptDetail`。送出紀錄直接處理原字串，不去尾端的 0。
- `ListRow` 右欄加 `Modifier.widthIn(max = 180.dp)`，讓長數字換行，不擠掉左欄。

### 5.4 文字（繁中｜簡中｜英文）

| key | 內容 |
|---|---|
| `balanceLoading` | 正在查詢餘額…｜正在查询余额…｜Checking balance… |
| `tokensLoading` | 主要餘額已更新。其他代幣還在讀取，清單還沒列完：｜主要余额已更新。其他代币仍在读取，列表还没列完：｜Main balances are up to date. Other tokens are still loading, so the list is not complete:␠ |
| `tokensLoadingShort` | 其他代幣讀取中｜其他代币读取中｜other tokens loading |
| `sendWaits` | 讀完之前不能傳送。｜读完之前不能发送。｜Sending is available when this finishes. |
| `tokensUnread` | 其他代幣還沒讀完，清單不完整，不影響總估值。按首頁右上角的更新圖示繼續讀取。｜其他代币还没读完，列表不完整，不影响总估值。点击首页右上角的更新图标继续读取。｜Other tokens were not fully read, so the list is incomplete. The total is unaffected. Tap refresh at the top right of Portfolio to continue. |
| `balanceKept` | 先前的餘額與更新時間沒有改變。｜之前的余额与更新时间没有改变。｜Earlier balances and their update time are unchanged. |
| `balanceRetry` | 按首頁右上角的更新圖示重試。｜点击首页右上角的更新图标重试。｜Tap refresh at the top right of Portfolio to try again. |
| `networkDown` | 連不上查詢服務，請檢查網路連線。｜无法连接查询服务，请检查网络连接。｜Cannot reach the data service. Check your network connection. |
| `accountBusy` | 這個帳戶正在更新餘額，完成後再試一次。｜这个账户正在更新余额，完成后再试一次。｜This account's balance is updating. Try again when it finishes. |
| `receiptNotChecked` | 還沒查詢收款紀錄。按右上角的更新圖示查詢。｜还没有查询收款记录。点击右上角的更新图标查询。｜Received payments have not been checked yet. Tap refresh at the top right. |
| `receiptRetry` | 先前查到的紀錄會保留。按右上角的更新圖示重試。｜之前查到的记录会保留。点击右上角的更新图标重试。｜Earlier records are kept. Tap refresh at the top right to try again. |
| `receiptCheckedAt` | 收款查詢時間：｜收款查询时间：｜Payments last checked:␠ |
| `transferLoading` | 正在查詢交易狀態…｜正在查询交易状态…｜Checking transaction status… |
| `transferError` | 交易狀態沒有更新，交易維持原本的狀態。按右上角的更新圖示重試。｜交易状态没有更新，交易维持原来的状态。点击右上角的更新图标重试。｜Transaction status was not updated. Your transactions keep their last known status. Tap refresh at the top right to try again. |
| `receiptLoading`（改） | 正在查詢收款紀錄：｜正在查询收款记录：｜Checking received payments:␠ |
| `balanceTime`（改） | 餘額更新時間｜余额更新时间｜Balance updated |

␠ 是結尾空格。`Strings.explain` 新增三條：

- 結尾是 `TOKENS_UNREAD`（最先判斷）：去掉標記；前面有原因時先顯示 `explain(原因)`，再換行顯示 `tokensUnread`。
- `Account balance update in progress` → `accountBusy`。
- 連線類錯誤 → `networkDown` + 換行 + 原文。
  - 不分大小寫，包含任一個：`unable to resolve host`、`failed to connect`、`timeout`、`timed out`、`network is unreachable`、`no route to host`、`connection abort`、`connection reset`、`connection refused`、`connection closed`、`socket closed`、`broken pipe`、`unexpected end of stream`、`stream was reset`。
  - 排在 Blockscout 規則**之前**、TronGrid 429 規則之後。否則查 ETH 途中斷網，會說成 Blockscout 拒絕連線。
  - 含有 `binance`，或 `ledgerProblem(error)` 不是 null 時不套用，沿用舊規則。例如 `Ledger confirmation timed out` 不是網路問題。
  - `eth.blockscout.com: HTTP 403` 這類有狀態碼的訊息不含上面的字，仍走舊規則。

## 6. 測試

不改、不刪現有的 120 個單元測試與 37 個介面測試。標 ★ 的在 0.9.2 的邏輯下必須失敗，dev 要實際確認一次。

### 6.1 單元測試

| # | 內容 |
|---|---|
| U1 | TRON `main()` 只用 1 個請求（有投票 2 個）就有 TRX、USDT、質押；`complete` 是 false，`unread` 正確，沒讀到的代幣不在列表 |
| U2 | `names()` 每批最多 10 種，`at` 不變；全部請求數是 `1 + 3n + m`；最後結果與 `fetch()` 相同 |
| U3 ★ | 300 種代幣，第二次更新只用 1 個請求 |
| U4 | `knownTokens()`：只有資產列、沒有 `tokenMeta` 時也不重查名稱 |
| U5 | 429 停止且保留已讀到的；連續 3 次沒有回應的 `IOException` 停止；單一合約失敗會繼續，`minor` 不帶標記 |
| U5b ★ | 清單最前面 5 種一直回 HTTP 500：後面的全部讀到，`minor` 不帶標記。第二次更新多一種新代幣：先查新的，再試那 5 種。前面 12 種一直回 500：第一次停止並帶標記，第二次讀到其餘全部，不帶標記。先失敗、後來正常的代幣會補上 |
| U6 ★ | 舊資料有 USDT 與獎勵，新清單沒有，名稱還沒讀完：兩者立刻是 0。仍在 `unread` 的舊代幣保留 |
| U7 | 清單或質押查詢失敗：所有舊列保留。整個查詢失敗：餘額與 `at` 不變 |
| U8 | 不變量：MAIN 與讀完後的總額、24 小時漲跌、佔比、走勢圖金額、`monitoredPriceAssets` 相同。`valuationComplete`、`unknownBalances` 在讀取中、限流停止、存檔重開、讀完四種情況都相同 |
| U9 | `BalanceSync`：MAIN→TOKENS→結束；MAIN 後就存檔；`sendLocked` 全程 true，結束才 false |
| U10 | 同一帳戶在 MAIN 再按：只有一次查詢。在 TOKENS 再按：舊工作不再寫入，也不清掉新狀態，`sendLocked` 沒有中斷 |
| U11 | 同鏈 MAIN 依序；第一個 TRON 在 TOKENS 時，第二個的 MAIN 可以完成；慢的 BTC 不擋 ETH |
| U12 | TOKENS 途中移除帳戶：不復活，狀態清空。`save` 丟例外：回報訊息，狀態清空。TOKENS 途中匯入 Ledger 帳戶取代觀察地址：舊的不復活，新的有餘額，其他帳戶不變 |
| U13 ★ | `withQuotes`：查價期間新增的列不變成 `STALE`。`withBalances` 保留查詢期間改的隱藏設定與報價 |
| U14 ★ | 報價全部失敗時 `live` 是 false（含有 USDT 時）；部分成功是 true |
| U15 ★ | `ReceiptSync`：同鏈在 TOKENS 時立刻查；在 MAIN 時等待。查詢中加入新帳戶也會查；同一帳戶不重複查 |
| U16 | 收款失敗保留舊紀錄與 `at`；移除的帳戶不復活 |
| U17 | `Http`：兩個同時的請求，第一個收到暫停 1 秒的 429，第二個在暫停結束前沒有送出 |
| U18 | `groupDigits`：`62000`、`6574.060561`、`-1234567.0001234`、`200000.000000`、`999`、`0.2863`、`<0.000001`、非數字 |
| U19 | 存檔：讀到一半的快照存後讀回，仍是 `tokensUnread`、`complete` 為 false；`balanceWork`、`receiptWork`、`transferWork`、`transferErrors` 不在 JSON；超過 256 筆名稱可存取 |
| U20 | 新文字三語都有，且沒有數字。`explain`：小寫的 `failed to connect to … after 10000ms`、`Software caused connection abort`、`Unable to resolve host "eth.blockscout.com"` 都是 `networkDown`；Binance 斷線、TronGrid 429、`eth.blockscout.com: HTTP 403`、`Ledger confirmation timed out` 仍走舊規則 |
| U21 ★ | `explain`：只有標記、原因加標記，三語的結果都不含 `Other tokens not read yet` |
| U22 ★ | `TransferSync`：手動查詢立刻設 `transferWork`，結束後清除；自動查詢不設。自動進行中按下：狀態立刻出現，等它結束再查，按下後已查的不重複。連按兩次只查一輪 |
| U23 | `TransferSync` 失敗：狀態與其他欄位不變（送出中、待確認、狀態未確定各一筆），`transferErrors` 有原因；重試成功後清除；自動查詢失敗不記。自動間隔與 20 筆上限同 0.9.2 |
| U24 ★ | `activityRefresh`：三種分類 × 收款（可查、都在查、沒有帳戶、只有沒金鑰的 ETH）× 交易（有未確認、都有結果、正在查）；切換鏈時只看顯示中的項目 |
| U25 | 最短顯示時間：查詢立刻失敗時，三種狀態都維持到設定的時間，結果先寫入；這段期間取消，不留下狀態 |

### 6.2 介面測試（加在 `FeatureUiTest`）

| # | 內容 |
|---|---|
| I1 | 同一列：MAIN 顯示「正在查詢餘額…」，沒在查時顯示「餘額尚未取得」 |
| I2 | TOKENS：出現清單還沒列完與 `sendWaits`，更新圖示可按，首頁與資產詳情的「傳送」不能按；結束後兩句都消失、可以傳送。只有觀察地址時沒有 `sendWaits`（S-1） |
| I3 | 全部在 MAIN：更新圖示停用、有進度條 |
| I4 | 失敗卡片有原因與重試方式，沒有「0 TRX」；重試中卡片消失 |
| I5 | 資產詳情同時有餘額更新時間與報價時間；未知是「—」。首頁：只有觀察地址時顯示最舊的時間（S-2） |
| I6 | `AddAccountScreen` 在 `busy` 時，返回箭頭與系統返回鍵都有效 |
| I7 | 匯入完成頁的三種狀態 |
| I8 | 活動頁：正在查的鏈名；切到已查完的鏈就消失；顯示查詢時間 |
| I9 | 活動頁失敗時沒有兩種空白文字，舊紀錄還在；缺金鑰時同樣沒有。同時有收款查詢中、失敗、查詢時間時，「送出」都不出現收款狀態（R2-8） |
| I10 | 更新圖示：「收到」全部在查時停用，部分在查時可按；「送出」沒有未確認交易時停用；三種分類按下時，只呼叫該呼叫的（R2-3） |
| I11 | 預覽：`62,000 USDT`、詳情 `62,000`、`2,400 TRX`；活動列表與詳情有千分位及正負號 |
| I12 | 隱私模式：金額都是 `••••`，狀態文字仍在，原始錯誤不顯示 |
| I13 | 字體 2.0、英文：長數量、TOKENS 提示、失敗卡片可見，按鈕按得到 |
| I14 | 「送出」有未確認交易：按更新後出現 `transferLoading`、圖示停用；結束後文字消失、圖示恢復、列上是新狀態。失敗時有 `transferError` 與原因，列上仍是原狀態、不是「失敗」，可以再按（R2-9） |
| I15 | 收款都在查、有未確認交易：「送出」與「全部」的圖示可按，只呼叫 `onStatus`；「全部」同時顯示兩種查詢文字（R2-10） |
| I16 | 帳戶詳情 `minor` 是「原因 + 標記」：有原因與 `tokensUnread`，沒有內部英文 |
| I17 | 更新中（`balanceWork` 不空、`busy` 為 false）：移除、核對地址可以按，移除仍要確認；`busy` 時不能按（S-3） |

## 7. 驗收對照

「實機」指 QA 在指定模擬器用公開地址計時，單元測試無法取代。測 TRON 時，同一網路一次只跑一台，否則額度會互相影響。

| 條件 | 做法 | 測試 |
|---|---|---|
| R1-1 | 4.1、4.2 MAIN 先寫入 | U1、U9；實機 A 三次、C |
| R1-2 | 5.1 `tokensLoading`；沒讀到的不列 | U1、I2 |
| R1-3 | 4.1 `fetch` 結果不變 | U2；實機比對 C、記錄 A 與 C 的時間 |
| R1-4 | 5.1 圖示規則；4.1 快取；4.2 最短顯示 | U3、U10、U25、I2、I3；實機 |
| R1-5 | `balanceWork` 不存檔 | U9、U12、I1 |
| R1-6 | 失敗卡片、`networkDown` | U7、U20、I4；實機斷網。40 秒以飛航模式、單一帳戶為準：沒有回應的網路，每個請求最長 30 秒，同鏈帳戶又依序查 |
| R1-7 | 3.3、4.3 `live` | U7、U14；實機斷網 |
| R1-8 | 4.4 自動補查 | U19；實機關閉重開，並確認已有餘額的帳戶沒有查詢 |
| R1-9 | 5.1 `locked = false`；4.4 `busy` 縮小 | U11、I6；實機 |
| R1-10 | 5.1 | I5 |
| R1-11 | 沿用現有查詢 | 現有測試；實機 B、ETH、BTC |
| R1-12 | 4.6 | U1、U2、U3、U5b |
| R2-1 | `ReceiptSync` 只等 MAIN；共用佇列 | U15、U17；實機三次 |
| R2-2 | 5.2 第 3 項 | I8 |
| R2-3 | 5.2 圖示規則；4.2 最短顯示 | U24、U25、I10 |
| R2-4 | 既有的 `ReceiptLog.at` | I8、U16；實機重開 |
| R2-5 | 5.2 空白規則 | I8；實機 D |
| R2-6 | 5.2 第 2 項與空白規則 | U16、I9；實機斷網 |
| R2-7 | 5.2 第 1 項與空白規則 | I9，現有測試 |
| R2-8 | 5.2；進度條移到活動頁內 | I9 |
| R2-9 | 4.2 `TransferSync`；5.2 第 6、7 項 | U22、U23、I14；沒有 Ledger，實機未測 |
| R2-10 | 5.2 圖示規則；兩種查詢各自的狀態 | U24、I15；實機未測 |
| R3-1 至 R3-5 | 5.3 | U18、I11；A 實機 |
| C-1 | 5.1 | U20、I12 |
| C-2 | 5.3 右欄寬度 | I13；實機截圖 |
| C-3 | 狀態都有文字 | 實機淺色、深色截圖 |
| C-4 | 5.4 | U20 |
| C-5 | 格式不變；4.1 `knownTokens` | U4、U19；實機從 0.9.2 升級 |
| C-6 | 不改現有測試 | 全部重跑 |
| S-1 | 5.1 `sendWaits` | I2 |
| S-2 | 5.1 `balanceAt` | I5；實機 |
| S-3 | 3.4、4.2、4.4 `generateReceiveAddress` | U12、I17；沒有 Ledger 的部分實機未測 |

## 8. 實作順序

每個提交都要能編譯，並通過單元測試與 lint。

1. **R3 千分位**：`LensApp.kt`。U18、I11。
2. **報價時間與網路**：`Http.kt`、`BinancePrices.kt`、`BalanceRefresh.kt`、ViewModel 的報價寫入。U13、U14、U17。
3. **兩段查詢**：`ChainBalances.kt`、`Models.kt`。ViewModel 仍用 `fetch`，行為不變。U1–U8（含 U5b）、U19。
4. **協調**：`AccountSync.kt`、`Models.kt`、ViewModel。**「傳送」的 `sendLocked` 必須在同一個提交**，不能有「傳送」提早開放的中間版本。U9–U12、U15、U16、U25。
5. **交易狀態查詢**：`AccountSync.kt` 的 `TransferSync`、ViewModel、`model/Receipts.kt` 的 `activityRefresh`。U22–U24。
6. **畫面與文字**：`LensApp.kt`、`AddAccountScreens.kt`、`Strings.kt`、`MainActivity.kt`（只在需要時）。U20、U21、I1–I10、I12–I17。
7. **版本**：`app/build.gradle.kts` 改為 0.10.0／27。

## 9. 風險與限制

1. **最高風險：「傳送」提早開放。** 原本一個布林值就擋住，現在要靠每個帳戶的狀態。審查會逐一檢查 3.4 與 4.2 的 `finally`。
2. **金額錯誤**：MAIN 沒有套用 3.2 的規則，就會重複計算或留下已花掉的餘額。
3. **舊工作覆蓋新資料**：見 U10、U12。
4. A 第一次讀完全部名稱仍要約 12 到 13 分鐘。請求數沒有減少，只是不再擋住使用者。
5. 有 Alchemy 金鑰的 ETH 帳戶、有 Blockfrost 金鑰的 ADA 帳戶仍會逐一查代幣資料，MAIN 可能較久。這次只保證不鎖畫面。
6. 「儲存並測試連線」使用獨立的 `Http`，不排隊。讀取名稱時按下，可能顯示查詢太頻繁。這次不改。
7. 名稱沒讀完就停止或重開後，「傳送」可以按，但準備交易會重跑完整查詢，A 這種地址最長約 12 分鐘，期間視窗關不掉。0.9.2 每次都是這樣。這屬於傳送流程，這次不改，請 pm 併入擁有者決定事項第 1 點。
8. 失敗過的代幣只記在記憶體。重開 App 後會重試一次；要連續 10 種都回 HTTP 500 才會停，再按一次更新就會跳過它們。
9. R2-9、R2-10 與 S-3 的 Ledger 部分，只有單元測試與介面測試，沒有實機驗證。

給 pm 的後續候選：TronGrid 的收款清單已附代幣名稱與小數位，也許能大幅減少名稱查詢，需要先驗證內容一致。
