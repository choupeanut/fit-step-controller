# 2026-12-01 完整審查：UI / Code / CI&CD

審查基準：`main` @ `4370a0b`（v1.2.1）。基準建置：37 個單元測試全過、lint 無 error（22 個 warning）、debug/release APK 可建置。

嚴重度：**High** = 使用者可遇到的錯誤或安全問題；**Med** = 行為不正確但影響有限，或維運風險；**Low** = 程式品質、可維護性。

## UI

| ID | 嚴重度 | 問題 | 處理 |
| --- | --- | --- | --- |
| U1 | High | Health Connect 權限只在 App 啟動時檢查一次。依 README 到系統設定授權後返回 App，橫幅仍顯示「需要權限」；撤銷權限後也不會更新。授權狀態下橫幅標題「已連線」、副標卻是「請先設定 Health Connect 權限」，兩者矛盾。`hasPermissions()` IPC 例外沒有攔截，會讓 App 閃退。 | 每次 `ON_RESUME` 重新檢查並攔截例外；副標改成和實際狀態一致 |
| U2 | High | 所有畫面狀態都用 `remember` 保存，協程跑在 `rememberCoroutineScope`。旋轉螢幕、切換深色模式或調整字體大小時，輸入值會被重置，進行中的 Mode 2 補步批次也會被取消，畫面上看不到結果。 | 改用 ViewModel（見 C5） |
| U3 | High | 步幅無法解析時（例如逗號小數 `0,8`）會默默改用 0.75 開始步行。目標步數欄位可輸入非數字。計畫無效時預覽直接消失，沒有任何說明。 | 驗證輸入，以 `isError`/`supportingText` 顯示原因；計畫無效時停用「開始」 |
| U4 | Med | 配色表沒有定義 `surfaceContainer*`。Material3 1.2 的 Card 預設底色是 `surfaceContainerHighest`，於是落回 baseline 的紫灰色，「空檔補步」卡片和青綠主題不一致。 | 補齊 surface container 色階；兩張卡片使用同一種樣式 |
| U5 | Med | `targetSdk 35` 在 Android 15 會強制 edge-to-edge，`statusBarColor`/`navigationBarColor` 被忽略，鍵盤也可能蓋住輸入框。 | `enableEdgeToEdge()` 加上內容區 `imePadding()`，移除已失效的 theme 屬性 |
| U6 | Med | 前景服務通知點擊後沒有反應，文字是英文（UI 是繁中），圖示用的是系統的 `ic_dialog_info`。 | 加入開啟 App 的 `contentIntent`，文字改為繁中，換成專用的貓掌 small icon |
| U7 | Low | 掃描範圍和時間直接顯示 `LocalDateTime.toString()`，例如 `2026-12-01 20:34:56.789123`。 | 格式化為 `HH:mm` / `HH:mm:ss` |
| U8 | Low | 「只從今天 00:00 後…」只有方框可以點，文字不能點，觸控面積小且不利無障礙。 | 整列改為 `toggleable(role = Checkbox)` |
| U9 | Low | 自適應圖示缺少 monochrome layer，Android 13+ 的主題圖示無法套用（lint `MonochromeLauncherIcon`）。 | 加入 monochrome layer，與通知共用貓掌向量圖 |
| U10 | High | （模擬器實測發現）步行進度廣播把 `percent` 當 `Long` 送出，UI 卻用 `getIntExtra` 讀取，結果永遠是 0：執行中進度條不會動，完成時顯示「50/50 步（0%）」。logcat 有 `Key percent expected Integer but value was a java.lang.Long`。 | 改為送出 `Int` |
| U11 | Med | （模擬器實測發現）開啟鍵盤時視窗被整個上推（adjust pan），TopAppBar 疊到狀態列上。 | MainActivity 設定 `windowSoftInputMode="adjustResize"`，交給 `imePadding()` 處理 |
| U12 | Low | 失敗狀態 `FAILED` 沒有對應的中文標籤（原本只對應 `ERROR`），畫面會直接顯示英文。步行完成後橫幅仍停在「已開始」。 | 補上標籤；完成時更新橫幅文字 |

## Code

| ID | 嚴重度 | 問題 | 處理 |
| --- | --- | --- | --- |
| C1 | High | 步行途中只要調整過速度，完成或失敗後前景服務就不會停止：`stopSelf(startId)` 用的是迴圈啟動時的舊 startId，而速度更新會把 startId 往前推。結果是常駐通知殘留，Android 15 的 `dataSync` 6 小時配額持續被消耗；逾時後 `onTimeout` 還會把 **COMPLETED 改寫成 FAILED**。 | 追蹤迴圈目前對應的 startId，速度更新時一併更新；`fail()` 不再覆寫終態 |
| C2 | High | `minSdk 28`，但缺少 Android 13 以下必要的 `androidx.health.ACTION_SHOW_PERMISSIONS_RATIONALE` intent-filter。Health Connect（APK 版）可能直接拒絕顯示權限畫面。 | Manifest 補上 intent-filter |
| C3 | Med | 一段紀錄寫入有延遲或重試時，下一段的開始時間取 `confirmedAt`，步數卻從 `tickAt` 開始累積。紀錄之間會出現空隙，下一段的步數密度也會偏高（重試 2s+5s 時約 +12%）。 | 下一段改從上一段的 `end` 接續（半開區間，彼此不重疊） |
| C4 | Med | `WalkingSessionController.fail()` 會覆寫 COMPLETED/STOPPED 等終態（C1 的連帶後果）。 | 只允許 RUNNING/PAUSED 進入 FAILED |
| C5 | Med | `MainActivity.kt` 有 1,176 行，約 20 個 state 和 Health Connect 寫入邏輯都寫在 composable 的 lambda 裡。`lifecycle-viewmodel-compose` 已經引入卻沒有使用。 | 抽出 `FitStepViewModel`，UI 只負責呈現 |
| C6 | Low | 殘留未使用的程式：legacy `StepWriter.write()`/`StepWriteResult`、`StepPlanner.nextWalkingChunk`、`readTodayMidnightAvailability`、`fail(Throwable)`、Service 的空 `onCreate`。`FakeStepWriter` 放在 main source set，會被打包進 APK。ProGuard 規則保留了根本沒有依賴的 GMS sign-in 類別。 | 刪除；`FakeStepWriter` 移到 test |
| C7 | Low | `retryDelaysMillis` 規定要 3 個值，但第 3 個永遠用不到（3 次嘗試只需要 2 次等待）。 | 改為 `MAX_WRITE_ATTEMPTS - 1` 個 |
| C8 | Low | `android.suppressUnsupportedCompileSdk=35` 已過時（compileSdk 是 36，AGP 也沒有警告）。lint 回報 `AutoboxingStateCreation`、`UseKtx`、`UnusedResources`、`ObsoleteSdkInt`。 | 清除 |

## CI/CD

| ID | 嚴重度 | 問題 | 處理 |
| --- | --- | --- | --- |
| D1 | High | 整個 workflow 都設 `permissions: contents: write`，所有事件、所有第三方 action 都拿到可寫入 repo 的 token。 | 預設 `contents: read`，只有 tag 觸發的 release job 才有寫入權限 |
| D2 | High | Release APK 用 repo 內公開的 keystore 和密碼簽章，任何人都能簽出可覆蓋安裝的「更新版」。公開 Release 還附上 debuggable 的 debug APK。 | 支援從 GitHub Secrets 注入正式金鑰（沒設定時沿用測試金鑰，現有流程不受影響）；Release 只附 release APK |
| D3 | Med | CI 沒有跑 lint，但 README 和 AI_USAGE 寫的驗證指令包含 `lintDebug`。 | 加入 lint，並上傳報告 |
| D4 | Med | 所有 action 都落後 2–3 個 major（v4 系列跑在已淘汰的 Node 20），而且沒有釘 SHA，也沒有自動更新機制。 | 升到最新版並釘 SHA；新增 Dependabot（github-actions + gradle） |
| D5 | Med | 推 tag 時不檢查 tag 和 `versionName` 是否一致；Release notes 用自動產生的內容，而不是維護中的 `RELEASE_NOTES.md`。 | 檢查版本一致性，並從 `RELEASE_NOTES.md` 擷取對應段落 |
| D6 | Low | 沒有 `concurrency`，同一分支會重複執行；Gradle 分三次呼叫；上傳產物時找不到檔案也不會失敗。 | 加上 `concurrency`，合併成一次 Gradle 呼叫，設定 `if-no-files-found: error` |

## 驗證

- 單元測試 41 個全過（新增：寫入延遲不留空隙、`fail()` 不覆寫終態、輸入驗證 3 個；刪除已移除 API 的測試 1 個）。
- `lintDebug` 0 error，warning 從 22 個降到 18 個（剩下的是依賴版本、`targetSdk`、圖示 PNG，以及 `ObsoleteSdkInt`：aapt2 仍需要 `mipmap-anydpi-v26` 的 PNG fallback，無法合併）。
- debug 與 release APK 都能建置。
- 在 Android 15 模擬器（API 35）上實機驗證：
  - App 在背景時授權，回到前景後橫幅立即變成「已連線」（U1）
  - 旋轉螢幕後分頁與輸入值都保留（U2）
  - 步幅 `abc` 顯示錯誤並停用「開始」，`0,8` 可以被接受（U3）
  - 鍵盤開啟時版面正常（U5/U11）
  - 通知為繁中、可點擊、使用貓掌圖示（U6）
  - 50 步的 session 途中調整速度（`lastStartId=3`），完成時前景服務確實停止（C1）
  - 完成時顯示 100%（U10）

## 這次不做（建議後續處理）

- **依賴升級**：Kotlin 1.9.22 → 2.x 需要改用 Compose compiler Gradle plugin；Compose BOM 2024.02、activity 1.8、lifecycle 2.7、`targetSdk 36`。這是獨立且需要實機回歸的工作，交給 Dependabot 逐項提出 PR。
- **字串資源化 / i18n**：App 目前只有繁中，等需要第二語系時再抽到 `strings.xml`。
- **深色主題**：目前固定淺色。
- **R8 縮減**：`isMinifyEnabled = false`，開啟後要在實機驗證 Health Connect 反射路徑。
- **Instrumented / UI 測試**：`androidTest` 依賴已宣告，但沒有任何測試。
- **`.superpowers/sdd/task-1-report.md`**：內容已過時（描述的是尚未整合前的狀態），建議刪除或移到 `docs/`。
