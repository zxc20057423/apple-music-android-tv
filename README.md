# AMTV — Android TV / Google TV 版 Apple Music（非官方 fork）

AMTV 是一個非官方、開源的 Apple Music 用戶端，適用於 Android TV 與 Google TV。它在 WebView 中載入 Apple 官方的網頁版播放器（[music.apple.com](https://music.apple.com)），並在上面疊一層適合遙控器操作的介面；播放、DRM 與帳號都由 Apple 處理。

> 本專案與 Apple Inc. 無任何關聯，也未獲其授權或背書。使用前需要有效的 **Apple Music 訂閱**。音質與格式取決於 Apple 網頁播放器提供的串流，不保證 Lossless 或杜比全景聲（Dolby Atmos）；本 App 的 TV 介面不提供音樂影片。

本專案的原始碼儲存庫是 [megarohas/apple-music-android-tv](https://github.com/megarohas/apple-music-android-tv)（上游版本 v1.0.9）的 fork。

## 這個 fork 改了什麼

與上游 v1.0.9 相比，本 fork 只做了以下變更：

1. **關閉 WebView 內容除錯**：上游在 `MainActivity` 無條件呼叫 `WebView.setWebContentsDebuggingEnabled(true)`；本版改為 `false`，已登入的工作階段無法再透過 adb／WebView DevTools 檢視。
   - 連帶影響：Makefile 的 `make devtools` 與 `tools/cdp.mjs` 在本版 APK 上無法連線；要做這類除錯需自行改回 `true` 再建置。
2. **新增繁體中文（zh-Hant，台灣用語）介面**：
   - 翻譯 AMTV 自己疊加的介面字串表共 97 條（含下述更新功能的 10 條）；另有登入頁的遙控器操作提示 1 條、啟動畫面 7 條字串（`res/values-b+zh+Hant/strings.xml`），兩者不在這 97 條內；
   - Apple 網頁提供的內容（歌名、編輯精選、Apple 頁面文字等）不由此字串表翻譯；
   - 自動偵測可辨識連字號寫法的 `zh-TW`、`zh-HK`、`zh-MO`、`zh-Hant`；底線寫法 `zh_TW` 會退回簡體中文。也可在「設定」中手動選擇。
3. **新增應用程式內更新**：「設定 → 檢查更新」可檢查本 fork 的 GitHub Releases，有新版時按 OK 並在原生對話框確認後即可下載並安裝，不必再用 Downloader 手動側載；啟動時也會靜默檢查一次，有新版只跳出提示，不會自動下載或安裝。其他語言的更新字串暫以英文顯示。
4. **版本號調整為 1.0.9.2**（versionCode 111）。
5. **`.gitignore` 新增排除 `*.apk` 與 `*.keystore`**，避免誤把安裝檔與簽章金鑰提交進版本庫。
6. **重寫本 README 為繁體中文**，並記錄本 fork 的變更、安全審閱與建置說明。

**簽章注意事項**：本 fork 散布的 APK 由 fork 擁有者自行建置，並以自己的金鑰簽署（`CN=AMTV self-build`），不是上游作者的金鑰。Android 要求更新時簽章必須一致，因此：用上游 APK 無法覆蓋安裝本 fork 版本，反之亦然，切換時需先解除安裝（本機登入狀態與資料會一併清除）。

## 安全／稽核說明

本 fork 在使用前已審閱過原始碼，結果如下：

- **權限**：宣告 `INTERNET`、`ACCESS_NETWORK_STATE` 與 `REQUEST_INSTALL_PACKAGES`，另有一個自訂的簽章級權限 `UPDATE_STATUS`（僅供 AMTV 自己使用）；`allowBackup` 為 `false`。其中 `REQUEST_INSTALL_PACKAGES` 是 1.0.9.2 為應用程式內更新新增的：它讓 AMTV 自己能把更新檔交給系統安裝程式，沒有它就只能回到 Downloader 手動側載。
- **更新來源與驗證**：更新只會查詢本 fork 的 Releases（`zxc20057423/apple-music-android-tv`）；查詢請求不跟隨轉址。下載網址必須以 `https://github.com/zxc20057423/apple-music-android-tv/releases/download/` 開頭，下載時每一次轉址都檢查主機必須是 `github.com` 或 `*.githubusercontent.com`（這是主機白名單，**不是**憑證綁定／公鑰釘選，仍依賴系統的 TLS 信任），並限制檔案大小（50 MB）。檔案下載到 App 私有快取目錄中每次嘗試各自獨立的暫存檔，驗證與交給安裝程式都使用同一個檔案，完成或失敗後即刪除；同一時間只允許一個檢查／下載／安裝流程（行程內的全域鎖，不受畫面重建影響；從開始檢查直到安裝程式回報結果、或安裝會話閒置超過 10 分鐘、且在下一次更新動作／按 OK 時確認已放棄才釋放，行程被終止則一併重置）。安裝前會驗證：套件名稱為 `com.megarohas.amtv`、versionCode 大於目前版本、簽章憑證與目前已安裝的 AMTV 完全相同，任一項不符即中止。真正的把關是這個簽章驗證加上系統安裝程式的確認，而不是下載來源。
- **更新的同意流程**：「檢查更新」只會查詢版本；要下載前，AMTV 會跳出**原生對話框**請你確認，網頁內容無法代為按下。注意：JS 橋接介面（`addJavascriptInterface`）會暴露給該 WebView 內的所有框架，橋接方法本身只在頂層頁面為 Apple 網域時才執行，但**不保證**子框架無法呼叫；即使被呼叫，最多只是觸發版本查詢或跳出確認對話框，不經你確認不會下載。啟動時的靜默檢查只會顯示提示。
- **安裝狀態廣播**：接收器註冊在 Application context，不隨畫面（Activity）重建而遺失；畫面被銷毀時，下載與安裝會話照常進行；最新的狀態／結果會靜態保留，新的畫面（WebView）就緒時重播給介面，所以重建後的設定畫面會顯示保留的狀態（可用、安裝中、錯誤等），不會因當時沒有畫面而遺失。若安裝狀態卡在「安裝中」，在設定按 OK 會重新叫出尚存的安裝程式確認畫面；閒置超過 10 分鐘的安裝會話，則在下一次更新動作（檢查／安裝）或按 OK 時才評估並清理（沒有計時器），清理後可重試。會話從建立當下就被追蹤；無論是清理，或是建立後在開啟／寫入／提交階段發生例外，只要放棄會話（abandonSession）失敗，就會繼續追蹤並保持鎖定，只有確認已放棄（或會話確實已不存在）、或收到安裝結果才釋放鎖，因此不會重試出第二個未追蹤的會話。每一次檢查／下載／安裝都有各自的「嘗試編號」：只有編號仍是目前這一次的流程，才能更新狀態、釋放鎖或清除會話追蹤；清理閒置會話時編號會一併作廢，因此即使被清掉的那次嘗試的背景執行緒還在寫入、之後才失敗，它的後續動作（狀態通知、清除追蹤、釋放鎖）全部無效，不會影響之後重試所建立的新會話；這種過期的執行緒唯一仍可能做的，是對它自己當初建立的舊會話編號呼叫 abandonSession（只放棄自己的會話，無害）。每則狀態通知（包括重播）都在持有鎖的情況下，交給同一個主執行緒 Handler 排隊（一律 post、絕不在呼叫端直接執行，即使呼叫端本身就是主執行緒），介面更新因此嚴格依排隊順序執行，過期嘗試的舊錯誤不會排在較新嘗試的狀態之後而蓋掉它（例如重試已進入「安裝中」後，設定的 OK 仍正確導向安裝程式）。回報使用隨機動作名稱，並以本 App 宣告的簽章級權限（`com.megarohas.amtv.permission.UPDATE_STATUS`）保護，Android 13 以上另標示為不匯出，以避免 Android 10–12 上其他 App 偽造狀態。這降低但不代表完全消除風險；這不是沙箱隔離。
- **登入方式**：登入發生在 WebView 內 Apple 自己的頁面上。注入的登入腳本（`res/raw/signin.js`）只負責調整樣式與焦點（紅框、方向鍵選取、按 OK 叫出鍵盤），不會讀取你輸入的帳號密碼。
- **憑證流向**：狀態 Token 以標頭（header）形式送往 `amp-api.music.apple.com`；部分 Apple 工作階段 Cookie 可能被複製到 `.apple.com` 範圍。
- **WebView 的限制並不嚴格**：WebView 接受第三方 Cookie，且 HTTP(S) 導覽並未限制在 Apple 網域白名單內。
- **追蹤與分析**：AMTV 沒有加入任何追蹤服務，並封鎖 `xp.apple.com` 的分析請求。
- **第三方程式碼**：APK 不內含第三方程式碼函式庫；但執行時會使用 Apple MusicKit、經由 Apple 網站取得的 hls.js，圖示美術則源自 Material Icons。

請注意不要過度解讀：在**任何** App 的 WebView 裡登入 Apple ID，本質上仍需要你信任該 App，因為 App 擁有該 WebView 的控制權。這也是本 fork 選擇從已審閱的原始碼自行建置的原因。上述審閱是針對本 repo 的原始碼，並不保證其他來源的 APK 與此相同。

## 功能總覽

以下功能皆來自上游 README 的說明，實際內容會依 Apple 的回應而不同：

- **為遙控器設計**：方向鍵在卡片間移動，OK 播放或開啟，返回鍵回上一頁；每一列都會記住焦點位置。
- **主要分頁**：正在播放、首頁、瀏覽、廣播、資料庫、搜尋、設定。
  - **首頁**：個人化推薦（如為你打造的播放清單、最近播放、新發行）；列的內容取決於 Apple 的地區（storefront）與回應。
  - **瀏覽與廣播**：Apple 編輯精選、排行榜、直播電台與廣播節目，同樣取決於地區與回應。
  - **資料庫**：最近加入、播放清單、專輯、藝人、歌曲。
  - **搜尋**：藝人、歌曲、專輯、播放清單與電台，並保留搜尋紀錄。
- **專輯、播放清單與藝人頁面**：專輯與播放清單可播放、隨機播放、加入資料庫；藝人頁沒有「加入資料庫」，其播放／隨機播放作用於頁面上可取得的熱門歌曲。專輯頁標示歌曲熱門度，藝人頁則列出熱門歌曲。
- **正在播放**：大張封面、依封面調色的背景；控制列會自動隱藏，隱藏時按 ←／→ 可切歌；選取進度條後，按左／右鍵可跳轉 10 秒；播放時封面、標題與時鐘會緩慢飄移以避免烙印，且播放期間電視螢幕保護程式不會啟動。
- **喜愛項目**：播放器中的星號（等同 Apple Music 的 ⭐）。
- **歌詞**：有提供時為逐字或逐行同步，預設關閉，可由播放器的歌詞按鈕開啟。
- **長按 OK 選單**：可用的動作依項目類型而異（如播放、隨機播放、接著播放、最後播放、加入資料庫、建立電台）。
- **語音／自動化指令**：可透過 Android intent 從外部啟動電台或控制播放（上游文件有說明）。
- **網頁模式**：附螢幕游標的完整 Apple Music 網站，用於 TV 介面尚未涵蓋的功能。
- **多語言介面**：跟隨電視系統語言，也可在「設定 → 語言」手動選擇（見下方「語言」）。

## 需求與安裝

### 需求

- 一台 **Android 10 以上**的 **Android TV／Google TV** 裝置（電視、電視盒、電視棒皆可），且支援 **Widevine**（Google 認證裝置基本上都有）。
- **Apple ID** 與有效的 **Apple Music 訂閱**。

### 安裝（側載）

已簽署的 APK 由本 fork 擁有者直接提供（本 README 不附公開下載連結）；請勿混用上游 APK，原因見上方簽章說明。每次發行的 APK 雜湊值都不同，請到該版本的 Release 頁面核對 SHA-256（例如 `sha256sum amtv.apk`），README 不再固定列出。也可以自行從原始碼建置，見下方。

**更新（1.0.9.2 起）**：首次安裝後，之後的版本可直接在應用程式內更新：「設定 → 檢查更新」，有新版時按 OK，再於跳出的確認對話框選「下載並安裝」。第一次更新時，系統會要求你對 **AMTV 本身**開啟一次「不明的來源／安裝不明應用程式」權限（AMTV 會自動開啟該設定頁）；允許後回到 AMTV，再按一次 OK 並重新在確認對話框中確認，才會開始下載（只要 AMTV 行程沒被系統結束，更新仍處於「可用」狀態，不需重新檢查；確認對話框綁定的是跳出當下的那個版本，若期間候選版本改變則會拒絕並要求重新檢查）。新版 APK 必須與目前安裝的 AMTV 使用相同簽章，驗證失敗不會安裝。1.0.9.1 以前的版本沒有此功能，須先以下列方式手動安裝 1.0.9.2。

**方式一：Downloader 應用程式**

1. 在電視的 Google Play 安裝 **Downloader**（AFTVnews 出品）。
2. 到「設定 → 應用程式 → 安全性與限制 → 不明的來源」，**只對 Downloader 開啟**（路徑依電視品牌略有不同，可在設定中搜尋「不明的來源」）。
3. 開啟 Downloader，輸入 **fork 擁有者提供的 APK 下載網址**後前往（沒有該網址就無法使用此方式），下載完成按「安裝」。
   - 若擁有者給你的是 APK **檔案**而非下載網址，請改用下方的方式二（adb）。
4. 安裝完成後，**回到設定把 Downloader 的「不明的來源」關閉**。

**方式二：adb**

```bash
adb connect 192.168.1.50:5555          # 範例 IP，請換成你電視的位址
adb -s 192.168.1.50:5555 install /path/to/amtv.apk
```

- 5555 埠僅適用於電視**已啟用**的傳統 TCP ADB。
- 若使用「無線偵錯」，配對埠與連線埠是**兩個不同的連接埠**。以下 IP 與埠號（`192.168.1.50`、`37123`、`41567`）都只是範例，請換成你電視畫面上顯示的值：

  ```bash
  adb pair 192.168.1.50:37123         # 配對埠；依提示輸入電視畫面上的配對碼
  adb devices                         # 確認電視是否已出現在清單中
  adb connect 192.168.1.50:41567      # 若清單中沒有，再用「無線偵錯」主畫面顯示的連線埠連線
  adb devices                         # 記下電視在 SERIAL 欄顯示的序號
  adb -s 192.168.1.50:41567 install /path/to/amtv.apk   # -s 後請填 adb devices 實際列出的序號
  ```

  `adb -s` 要用 `adb devices` 列出的序號，不一定等於你輸入的 IP:埠號（例如電視可能以 `adb-XXXX._adb-tls-connect._tcp` 形式出現）。

- 安裝完成後請關閉電視上的網路偵錯，並確認沒有留下不必要的「不明的來源」授權。

### 第一次啟動

開啟 AMTV，按「登入」，會出現 Apple 自己的登入頁面（已調整為遙控器可用）：**↑／↓** 選擇欄位或按鈕，**OK** 在欄位上叫出螢幕鍵盤、在按鈕上則是按下。輸入 Apple ID、密碼；Apple 可能要求輸入驗證碼（照常送到你的 iPhone／Mac）。App 會嘗試還原先前的登入工作階段。

## 從原始碼建置

本專案**不使用 Gradle**，由 Makefile 直接呼叫 Android SDK 工具（aapt2 → javac → d8 → zipalign → apksigner）。

需求：Android SDK（build-tools 36.0.0、平台 `android-36`）、**JDK 17 以上**、`make`、`adb`、`zip`，以及存在的 debug keystore（`~/.android/debug.keystore`；若沒有，可用 Android Studio 產生，或先 `mkdir -p ~/.android`，再以 `keytool -genkeypair -keystore ~/.android/debug.keystore -storepass android -alias androiddebugkey -keypass android -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Android Debug,O=Android,C=US"` 建立）。

```bash
git clone --branch release https://github.com/zxc20057423/apple-music-android-tv.git amtv
cd amtv
make                                # → build/amtv.apk（預設以 debug 金鑰簽署）
make install TV=192.168.1.50:5555   # 以 adb 安裝到電視（需先有可用的 adb 連線，見上方「安裝」；也可把 TV = … 寫進 local.mk）
make start TV=192.168.1.50:5555     # 除非 TV 已寫在 local.mk，否則同樣需要 TV=
```

`make install` 安裝的是 `build/amtv.apk`（預設為 debug 簽章）；若要安裝擁有者簽署的正式版，須另行以 `adb -s <裝置> install -r <APK 路徑>` 明確安裝。

Makefile 預設的 SDK 路徑（`~/Library/Android/sdk`）與 JDK 查找（`/usr/libexec/java_home`）是 **macOS 預設值**。在 Linux 上請覆寫，例如：

```bash
# 每次在指令列傳入（建置與安裝都要帶）：
make SDK=$HOME/Android/Sdk JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
make install SDK=$HOME/Android/Sdk JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64 TV=192.168.1.50:5555

# 或寫進 local.mk 一次設定（Makefile 會 -include 它；已被 git 忽略，路徑請依自己的環境調整）：
cat > local.mk <<'EOF'
SDK       = $(HOME)/Android/Sdk
JAVA_HOME = /usr/lib/jvm/java-17-openjdk-amd64
TV        = 192.168.1.50:5555
EOF
# 也可用 BT=/path/to/sdk/build-tools/36.0.0 指定 build-tools
```

> ⚠️ **簽章警告**：Makefile 預設用 `~/.android/debug.keystore` 簽署，且 keystore 密碼與別名（`android`／`androiddebugkey`）是**寫在 Makefile 裡**的。這只適合自己測試。要做正式發行版，請對 `build/app.aligned.apk` 改用**你自己的金鑰庫**，以 `apksigner sign` 重新簽署，並妥善保管金鑰（`*.keystore` 已列入 `.gitignore`，請勿提交）。

## 語言

目前介面語言：English、Deutsch、Español、Français、Português、Русский、हिन्दी、日本語、简体中文、**繁體中文（zh-Hant）**。（上游 README 的其他語言版本與其語言列未涵蓋繁體中文。）

其他語言版本的 README（內容為上游說明，未涵蓋本 fork 的變更）：[Deutsch](README.de.md)・[Español](README.es.md)・[Français](README.fr.md)・[हिन्दी](README.hi.md)・[日本語](README.ja.md)・[Português (BR)](README.pt-BR.md)・[Русский](README.ru.md)・[简体中文](README.zh-CN.md)

### 新增語言

依上游說明，大致需要：

1. `res/raw/tv_i18n.js`：複製英文表、翻譯其值，並把語言（代碼與該語言自己的名稱）加進 `LANGS`。
2. `res/values-<代碼>/strings.xml`：啟動畫面的七行文字（一般語言用這種目錄名；帶文字系統的語言改用 BCP 47 格式，如 `res/values-b+zh+Hant/`）。
3. `res/raw/signin.js`：Apple 登入頁上的一行遙控器提示。
4. 視需要新增 `README.<代碼>.md`。新增後請一併在上方「語言」區段加入連結。

字串長度請盡量與英文相近（頂端列與播放器空間有限）；完成後執行 `make`，並在電視上逐一檢查每個分頁。若是像 zh-Hant 這種在語言標籤中標示文字系統的語言，另需留意 `tv_core.js`、`signin.js` 的語言偵測與 `MainActivity` 中儲存語言設定的格式檢查（本 fork 已為 zh-Hant 處理）。

## 致謝與授權

- 法文翻譯：[NeoNathoon](https://github.com/NeoNathoon)（來自上游）。
- 上游作者：[megarohas](https://github.com/megarohas)，原專案：[megarohas/apple-music-android-tv](https://github.com/megarohas/apple-music-android-tv)。
- 授權：[MIT](LICENSE)，© 2026 megarohas。
- 圖示基礎來自 [Material Icons](https://github.com/google/material-design-icons)（Apache License 2.0），詳見 [NOTICE](NOTICE)。
- 上游致謝：[JObersi10/apple-music-tv](https://github.com/JObersi10/apple-music-tv) 對 Apple 網頁 API 的研究（上游表示未複製其程式碼）。
- Apple、Apple Music、Apple ID 為 Apple Inc. 的商標，此處僅用於說明本 App 的運作對象。
