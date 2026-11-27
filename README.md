# aura-3d-maps

[![secret-scan](https://github.com/yamichi77/aura-3d-map/actions/workflows/secret-scan.yml/badge.svg)](https://github.com/yamichi77/aura-3d-map/actions/workflows/secret-scan.yml)

XREAL AURA（Android XR の有線 XR グラス）向けの 3D マップアプリです。街のジオラマを目の前に浮かべる **HOLO** と、現実の建物の方向にピンを立てる **AR** の2つのモードを切り替えて使います。

> 開発中（v0.1.0）です。XREAL AURA の実機で受け入れ確認を進めています。

## できること

- **HOLO（ホロマップ）**: 建物・道路・地形の立体地図を、テーブルのように目の前に置きます。つまんで地図を動かすと別の場所を見られます。ピンをつまむと情報カードが開きます。
- **AR（実空間ピン）**: 現在地と方位から、建物があるおおよその方向と高さにピンを立てます。ピンを選ぶと情報カードが開きます。
- **自分のピン**: ジオラマに立てたピンは、現実の空間の同じ場所にも表示されます。
- **情報カード**: OpenStreetMap のタグに加えて、Wikidata の高さ・開業年・設計者など、Wikipedia の要約、Wikimedia Commons の写真を表示します。
- **東京駅デモ**: タイルを同梱しているので、ネットにつながなくても東京駅周辺で HOLO と AR を試せます。

UI はすべて空間に固定します。頭に追従する HUD は使いません。

## 安全について

立ち止まって操作する前提のアプリです。歩きながら使われることも考えて、歩行中はテーブルやピンを薄くし、乗り物などの速い移動中は表示をすべて隠します。初回起動時には注意文を表示します。詳細は [PLAN.md §8](docs/PLAN.md#8-安全暫定変える場合はユーザーに確認) にあります。

## 動作環境

| 項目 | 内容 |
| --- | --- |
| 端末 | XREAL AURA（Android XR）。minSdk 34 / targetSdk 36 |
| 位置と方位 | 端末の位置情報とセンサー。VPS（ARCore Geospatial）は任意で、使う場合は API キーが必要 |
| 通信 | 現在地の地図と施設情報を取得するときに必要。東京駅デモは不要 |

## 技術

- Kotlin / Jetpack Compose for XR / Jetpack XR SceneCore（`CustomMesh`・`MeshEntity`・`PanelEntity`）/ ARCore for Jetpack XR
- 単一モジュール、手動 DI。依存のバージョンは [gradle/libs.versions.toml](gradle/libs.versions.toml) で固定しています
- 地図は OpenStreetMap のデータを使います。形状は OpenFreeMap のベクトルタイル、施設情報は Overpass API から取得します。地形の高さは国土地理院の標高タイルを使います。Google Maps SDK や有料の 3D タイルは使いません

## ビルド

Android Studio に同梱の JDK 21 と、Android SDK Platform 36 を使います。

1. ルートに `local.properties` を作り、自分の SDK のパスを書きます。Windows のパスもスラッシュで書けます。このファイルは `.gitignore` に入っているので、コミットされません。

   ```properties
   sdk.dir=C:/Users/<ユーザー名>/AppData/Local/Android/Sdk
   ```

2. VPS を使う場合は、認証用の `MAPS_API_KEY` を同じファイルに書きます。東京駅デモにキーは不要です。Google Cloud 側の設定は[受け入れ手順 §1](docs/acceptance.md#1-事前の準備約2分) にあります。

   ```properties
   MAPS_API_KEY=<自分の API キー>
   ```

3. テストを実行して APK をビルドします。

   ```powershell
   $env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'
   .\gradlew.bat testDebugUnitTest assembleDebug
   ```

APK は `app/build/outputs/apk/debug/app-debug.apk` に、ソフトウェア描画のプレビュー PNG は `build/previews/` に出力されます。

## 東京駅デモ

AURA をワイヤレスデバッグで接続し、Git Bash でインストールして起動します。デバッグビルドの東京駅デモは同梱のタイルを使います。

```bash
bash scripts/device-check.sh --only build,install
ADB="$LOCALAPPDATA/Android/Sdk/platform-tools/adb.exe"
export MSYS2_ARG_CONV_EXCL='*'
"$ADB" shell am start -S -n io.github.yamichi77.aura3dmaps/.MainActivity --es demo tokyo --es startMode holo
# AR から始めるときは、末尾の startMode を ar にする
```

現在地で使うときは、AURA のランチャーから開きます。初めて AURA で動かすときは、[受け入れ手順](docs/acceptance.md)に沿って確認してください。

## 自己診断

```bash
bash scripts/device-check.sh --only build,install,holotest
bash scripts/device-check.sh --only meshprobe
bash scripts/device-check.sh --only platetest
bash scripts/device-check.sh --only artest
```

| 項目 | 調べること |
| --- | --- |
| `holotest` | 東京駅の形状の作成時間、フレーム、操作 |
| `meshprobe` | 頂点色と、メッシュへの入力 |
| `platetest` | 水平な面と傾いた面への入力 |
| `artest` | ピンの投影、ロックオン、方位の印、入力 |

`meshprobe`・`platetest`・`artest` は AURA を装着し、スクリプトの案内に沿って操作します。ログは `build/device-check/<日時>/log.txt` に保存されます。複数の端末を接続している場合は、`ANDROID_SERIAL` で対象を指定します。

## 東京駅デモのデータを取り直す

同梱データは公開 API から取得したものです。取り直すときは、PowerShell で次を実行します。結果は `app/src/main/assets/demo/tokyo_station/` に書き込まれます。

```powershell
.\scripts\fetch-demo-data.ps1      # ベクトルタイル・標高タイル・OSM・Wikipedia GeoSearch
.\scripts\fetch-demo-heights.ps1   # Wikidata の高さ
```

## ディレクトリ構成

```text
app/src/main/java/io/github/yamichi77/aura3dmaps/
  app/          モードの切り替えと設定
  diorama/      HOLO（形状の生成・入力・シーン・パネル）
  ar/           AR（投影・ロックオン・ピン・パネル）
  data/         OSM・ベクトルタイル・標高・Wikipedia / Wikidata・自分のピン
  geo/          座標とタイルの計算
  heading/      方位の推定（センサー・VPS）
  location/     現在地と移動状態の判定
  diagnostics/  実機の自己診断
  ui/           共通の部品とテーマ
app/src/main/assets/demo/  東京駅デモの同梱データ
docs/                      計画・UI 仕様・受け入れ手順・実機の記録・タスク指示書
scripts/                   実機確認とデモデータ取得のスクリプト
```

## ドキュメント

- [PLAN.md](docs/PLAN.md): 計画。仕様はこれを正とします
- [UI.md](docs/UI.md): 見た目の仕様
- [acceptance.md](docs/acceptance.md): 実機での受け入れ手順
- [device-capabilities.md](docs/device-capabilities.md): 実機で確かめた挙動の記録
- [docs/tasks/](docs/tasks/README.md): 実装タスクの指示書
- [AGENTS.md](AGENTS.md): AI エージェント向けの開発ルール

同じ端末向けの徒歩 HUD アプリ [aura-walk-info](https://github.com/yamichi77/aura-walk-info) から一部のコードを移植しています。移植したコードには、移植元のファイル名をコメントで残しています。

## 秘密情報と個人情報

- API キーや署名鍵は `local.properties` などの `.gitignore` 済みのファイルに置きます。[local.defaults.properties](local.defaults.properties) にはダミー値だけを入れています
- コミット前に [betterleaks](https://github.com/betterleaks/betterleaks) が pre-commit フックで差分を検査します。初回は `pre-commit install` を実行してください。push と pull request では、GitHub Actions が全履歴を検査します
- テスト用の位置データは、合成データか公共の場所（東京駅・東京タワー・東京スカイツリー）のものだけを使います
- 外部 API に送るのは座標の範囲と施設名だけです。User-Agent は `aura-3d-maps/<版> (Android XR)` で、個人の情報は含めません

## データの出典

- 地図と施設情報: © OpenStreetMap contributors（ODbL）。形状は OpenFreeMap が配信する OpenMapTiles、施設情報は Overpass API を利用しています。[OpenStreetMap](https://www.openstreetmap.org/copyright)・[OpenFreeMap](https://openfreemap.org/)・[OpenMapTiles](https://openmaptiles.org/)
- 地形の高さ: 国土地理院の標高タイル。[標高タイルの詳細仕様](https://maps.gsi.go.jp/development/demtile.html)
- 建物の高さと施設の詳細: [Wikidata](https://www.wikidata.org/)（CC0）
- 施設の説明と名所の位置: [日本語 Wikipedia](https://ja.wikipedia.org/)（CC BY-SA）の記事要約と GeoSearch
- 写真: [Wikimedia Commons](https://commons.wikimedia.org/)。ファイルごとのライセンスに従い、カードに作者・ライセンス・元のファイルページを表示します。表示用にシアン単色に加工しています

同梱データの出典表記は [ATTRIBUTION.txt](app/src/main/assets/demo/ATTRIBUTION.txt) にもあります。

## ライセンス

ソースコードは [MIT License](LICENSE) です。`app/src/main/assets/demo/` の同梱データと、アプリが実行時に取得するデータには、上記の各出典のライセンスが適用されます。
