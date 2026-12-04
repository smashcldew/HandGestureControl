# HandGestureControl
仿照IOS系統的功能 並移植至Android平台

用前鏡頭辨識手勢，在**背景**操作手機：移動游標、點擊、長按、滑動、返回、回主畫面。

## 架構

```
前鏡頭 (CameraX)
   │  640x480 RGBA，轉正 + 鏡像
   ▼
MediaPipe HandLandmarker（21 個手部關鍵點，LIVE_STREAM）
   │
   ▼
GestureEngine（純 Kotlin 邏輯：游標平滑、捏合、握拳、YA）
   │  0..1 螢幕比例座標
   ▼
GestureAccessibilityService
   ├─ dispatchGesture()     → 點擊 / 長按 / 滑動
   ├─ performGlobalAction() → 返回 / 主畫面
   └─ TYPE_ACCESSIBILITY_OVERLAY → 畫游標
```

| 檔案 | 作用 |
|---|---|
| `GestureCameraService.kt` | 前景服務（type=camera），背景持續跑鏡頭 + MediaPipe |
| `GestureEngine.kt` | 手勢判斷邏輯，所有門檻參數都在 `companion object` |
| `GestureAccessibilityService.kt` | 模擬觸控、全域動作、游標 overlay |
| `CursorView.kt` | 游標與「按住進度」圓弧 |
| `MainActivity.kt` | 權限設定與開始/停止 |

## 手勢

| 手勢 | 動作 |
|---|---|
| 移動手 | 移動游標（追蹤食指根部） |
| 捏合後放開 | 點擊 |
| 捏合不動 ≥ 0.6 秒後放開 | 長按 |
| 捏合 → 移動 → 放開 | 滑動（像手指拖曳：手往上 = 畫面往下捲） |
| 握拳 0.5 秒 | 返回 |
| 比 YA 0.8 秒 | 回主畫面 |

游標顏色：藍 = 移動中、紅 = 捏合中、黃 = 正在按住靜態手勢（外圈會顯示進度）。

## 建置

1. 用 Android Studio 開啟此資料夾，等 Gradle Sync 完成。
2. 第一次建置會自動下載 `hand_landmarker.task`（約 7.5 MB）到 `app/src/main/assets/`。
   下載失敗的話，可以手動下載後放進去：
   https://storage.googleapis.com/mediapipe-models/hand_landmarker/hand_landmarker/float16/1/hand_landmarker.task
3. 接上手機（開啟 USB 偵錯）按 Run。

## 使用

1. 打開 App → 「授予相機／通知權限」
2. 「開啟無障礙服務」→ 找到「手勢控制」→ 開啟
3. 回到 App 按「開始手勢控制」，之後就可以切到其他 App

## 注意事項

- **Android 14+**：相機前景服務只能在 App 位於前景時啟動，所以必須從 App 內按「開始」。之後退到背景沒問題。
- **Android 13+ 側載限制**：如果是用檔案管理器安裝 APK（不是 Android Studio / adb），無障礙開關可能是灰色的。
  請到「設定 → 應用程式 → 手勢控制 → 右上角 ⋮ → 允許受限制的設定」。
- 小米、OPPO、vivo 等品牌可能會在背景殺掉服務：請把本 App 的電池設定改為「不限制」或「允許背景執行」。
- 執行時狀態列會一直顯示相機使用指示（綠點），這是系統行為。
- 持續使用鏡頭與模型推論很耗電，不用時記得按停止（通知列也有停止按鈕）。

## 調參數

全部集中在 `GestureEngine.kt` 的 `companion object`：

- `ACTIVE_MIN / ACTIVE_MAX`：手在鏡頭畫面中的有效範圍，範圍越小，手移動越少就能涵蓋全螢幕
- `SMOOTHING`：游標平滑程度（越小越穩，但越延遲）
- `PINCH_ON / PINCH_OFF`：捏合的觸發 / 放開門檻
- `TAP_MAX_MOVE`：點擊與滑動的分界
- `FIST_HOLD_MS / PEACE_HOLD_MS`：靜態手勢需要維持多久

## 可以加的功能

- 手勢暫停/恢復（例如比讚 1 秒切換），避免手在鏡頭前時誤觸
- 連續拖曳（API 26 的 `StrokeDescription.continueStroke`），可以邊捏邊即時捲動
- 設定頁讓使用者自訂手勢對應的動作
- 改用 GPU delegate（`BaseOptions.setDelegate(Delegate.GPU)`）降低延遲
