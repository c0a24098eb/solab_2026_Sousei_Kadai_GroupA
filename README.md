# GPT VoiceVox Application（学習用サンプル）

テキストを入力すると、**LLM（Azure OpenAI Responses API）が回答を生成**し、
**VOICEVOX がその回答を音声合成して読み上げる** Android アプリのサンプルです。

```
[EditText に入力] → [Send] → (1) LLM へ HTTP POST → 回答テキストを受信
                              (2) 画面に表示
                              (3) VOICEVOX で音声合成（audio_query → synthesis）
                              (4) MediaPlayer で再生
```

## 必要環境

| 項目 | 条件 |
|---|---|
| Android Studio | AGP 9.x が扱える新しい版（Narwhal 以降を推奨） |
| JDK | Gradle daemon が JVM 21 を自動でダウンロードして使います（導入不要） |
| Android SDK | compileSdk 34 以上（Android Studio が自動取得可） |
| 実機 | minSdk 23（Android 6.0）以上 |

> [!IMPORTANT]
> **最初にビルドが失敗する主な原因**は local.properties の未設定です。
> 次の「セットアップ」を必ず順番どおり行ってください。

## セットアップ（初回のみ）

### 1. local.properties を作る

プロジェクトのルートに `local.properties.sample` があります。
これを `local.properties` にコピーします。

```powershell
# Windows PowerShell
Copy-Item local.properties.sample local.properties
```

```bash
# macOS / Linux
cp local.properties.sample local.properties
```

### 2. local.properties を編集する

```properties
sdk.dir=C\:\\Users\\<自分のユーザー名>\\AppData\\Local\\Android\\Sdk

AI_API_KEY=<Azure OpenAI のキー>
AI_URL=https://<リソース名>.openai.azure.com/openai/responses?api-version=2025-04-01-preview
AI_MODEL=<Azure OpenAI のデプロイ名>

VOICEVOX_API_KEY=<VOICEVOX プロキシのキー>
VOICEVOX_BASE_URL=https://<VOICEVOX プロキシのホスト>/voicevox
```

| キー | 入手元 |
|---|---|
| `AI_API_KEY` / `AI_URL` | Azure ポータル → Azure OpenAI リソース →「キーとエンドポイント」 |
| `AI_MODEL` | 同上 → Azure OpenAI Studio の「モデルのデプロイ」で作成した**デプロイ名**（モデル名ではない点に注意） |
| `VOICEVOX_API_KEY` / `VOICEVOX_BASE_URL` | VOICEVOX プロキシの運営者から受け取る |

`local.properties` は `.gitignore` 済みなので、キーを書いて Git にコミットしても漏れません。

> [!WARNING]
> **キーを変えたら必ず Rebuild（Build > Rebuild Project）してください。**
> キーはビルド時に `BuildConfig` クラスへ焼き込まれるため、Run だけだと古い値が使われることがあります。

### 3. Android Studio で開いて Run

いつもどおり ▶️ ボタンで実行できます。キーが未設定のままだと
ビルド中に `[警告] API キーが未設定です` と表示されます。

## コードの読みどころ（教材ポイント）

### MainActivity.java — LLM との通信

- **非同期通信**: `OkHttpClient.newCall().enqueue()` はバックグラウンドで走る。
  ネット通信をメインスレッドでやると ANR（アプリ固まり）になる
- **UI 更新はメインスレッドへ**: 受信後に `runOnUiThread()` で画面を更新している
- **Responses API の形**: リクエストは `model` / `instructions` / `input`。
  Chat Completions API の `messages` 配列とは違うので注意
- **レスポンスの取り出し方** (`extractOutputText`): `output[]` 配列に
  `type:"reasoning"`（推論の途中経過）と `type:"message"`（発話）が混在する。
  間違えて reasoning を拾うと内部思考が画面に表示される

### VoicevoxPlayer.java — 音声合成と再生

- **VOICEVOX Engine は 2 段リクエスト**:
  1. `POST /audio_query?text=...&speaker=...` → 合成用クエリ（JSON）を取得
  2. `POST /synthesis?speaker=...` → 1 の JSON を body に送ると WAV が返る
- **URL エンコード**: 改行・スペース・日本語を含むテキストは
  `URLEncoder.encode()` しないと URL が壊れる
- **スレッドの使い分け**: HTTP は Executor（バックグラウンド）、
  `MediaPlayer` の操作は `Handler(Looper.getMainLooper())`（メイン）
- **生命周期ガード**: `release()` 後に遅れて届いた結果は無視する。
  `volatile` フラグで `NullPointerException` を防いでいる
- **ByteArrayMediaDataSource**: VOICEVOX はファイルではなく WAV のバイト列を
  返すので、バイト列を「ファイルのように」見せるアダプターを実装している

### 設定ファイル

| ファイル | 役割 |
|---|---|
| `app/build.gradle` | `local.properties` を読み、`buildConfigField` で `BuildConfig` に注入 |
| `app/src/main/res/xml/network_security_config.xml` | 平文 HTTP を禁止し HTTPS を強制（鍵が平文で漏れる事故を防ぐ） |

## よくあるエラー

| 症状 | 原因と対処 |
|---|---|
| `401` が画面に出る | local.properties のキー/URL/デプロイ名が間違っている。キー変更後は Rebuild |
| `CLEARTEXT communication ... not permitted` | コードに `http://` の URL を書いた。`https://` に直す |
| 音声が出ないが画面には表示される | VOICEVOX サーバー側の問題。`adb logcat -s VoicevoxPlayer:V` で Step 1/2 を確認 |
| 古い Android 実機だけ接続失敗 | サーバーの証明書のルート CA がその端末の信頼ストアにない可能性。アプリは https 必須 |

## ライセンス・注意事項

- このサンプルは教育目的の無償提供です
- `local.properties`（実キー入り）を絶対に配布物に含めないでください
- API キーは他人に知られると悪用されます。配布・コミット前に `.gitignore` を確認してください
