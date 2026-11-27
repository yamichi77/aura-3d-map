# タスク指示書（Sol 向け）

オーケストレーター（Opus）が書き、実装担当の Sol（Codex CLI）が実行する。1ファイル = 1タスク。

## すべてのタスクに共通するルール

### 最初に読むもの

- [AGENTS.md](../../AGENTS.md): 守るべきルール（必読）
- [PLAN.md](../PLAN.md): 計画全体。§8（安全）は特に重要
- [UI.md](../UI.md): 見た目の仕様
- 参考アプリ [aura-walk-info](https://github.com/yamichi77/aura-walk-info)（同じ AURA 向けに実機で確かめたコード。ローカルではこのリポジトリと同じフォルダーの `../aura-walk-info`）。特に `docs/device-capabilities.md` と、指示書で名前を挙げたファイル。**移植するときは、移植元のファイル名をコメントで残す**

### やってはいけないこと

- PLAN.md §8 の安全のルールと数値を変えない。仕様に迷ったら、勝手に決めずに最終報告で「未決」として書く
- `git commit` と `git push` をしない。コミットはオーケストレーターがレビュー後に行う
- `local.properties` に API キーを書かない（ユーザー自身が書く）。`sdk.dir` だけは書いてよい
- API キー、署名鍵、実在の個人の位置ログをリポジトリに置かない。テストの位置データは合成データか公共の場所のもの
- ドキュメントに書かれていない挙動（回転の符号、入力イベントの種類、描画できるか）を推測で決めない。分からないことは自己診断にして、最終報告の「ユーザーに確認してほしいこと」に書く
- 指示書の範囲の外のファイルを大きく作り変えない（並行して別のタスクが動いていることがある）

### この PC の環境

- PATH 上の `java` は Java 8。Gradle を使うときは必ず `JAVA_HOME` を Android Studio 同梱の JDK 21 に向ける
  - Git Bash: `export JAVA_HOME="/c/Program Files/Android/Android Studio/jbr"`
  - PowerShell: `$env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'`
- Android SDK: `%LOCALAPPDATA%\Android\Sdk`（platforms: android-33 / 35 / 36 / 36.1、build-tools 〜36.0.0）。`local.properties` に `sdk.dir` を書いてよい
- Gradle のキャッシュに Gradle 9.2.1、AGP 9.0.1、aura-walk-info と同じ版の `androidx.xr.*` がある。依存は aura-walk-info の `gradle/libs.versions.toml` と同じ版を使う（オフラインでも解決できるように）
- 実機 XREAL AURA（コンピュートパック）はワイヤレスデバッグで接続済み（`adb devices` で `model:Android_XR_Puck`）。adb: `%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe`。Git Bash で adb を打つときは `export MSYS_NO_PATHCONV=1`
  - **T7 まで実機は使わない**（指示書で求めたときだけ使う）。ユーザーはグラスをかけていないことが多い

### 確かめ方

- 純粋なロジックは JVM の単体テスト（`./gradlew testDebugUnitTest`）
- Compose の表示は Robolectric + Compose UI テスト
- 見た目は `PreviewRenderer`（T3 で作る）で PNG に描いて、自分で開いて確かめる。PNG は `build/previews/` に置く（コミットしない）
- 実機でしか分からないことは、デバッグビルドの自己診断にして logcat に `PASS` / `FAIL` と数値を出す

### 最終報告の形式（最後のメッセージに必ず含める）

1. やったこと（変更・追加したファイルの一覧）
2. 実行したコマンドと結果（`assembleDebug`、`testDebugUnitTest` など。失敗したものも書く）
3. 受け入れ条件ごとの達成状況
4. 指示書から外れた判断、推測で決めたこと、未決事項
5. ユーザーに確認してほしいこと（グラスをかけて見る必要があることなど）

質問があっても作業を止めず、決められないことは「未決」として最終報告に書き、決められる範囲を最後まで進めること。
