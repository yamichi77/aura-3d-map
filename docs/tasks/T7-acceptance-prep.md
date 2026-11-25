# T7: 受け入れの準備（実機へのインストール・装着なしでできる自己診断・手順書）

まず [README.md](README.md) の共通ルール、[AGENTS.md](../../AGENTS.md)、[PLAN.md](../PLAN.md) §10 を読むこと。T6 までマージ済みの前提。**このタスクでは実機（AURA）を使う。**

## 目的

ユーザーがグラスをかけて受け入れの確認をすぐ始められる状態にする。装着しなくても確かめられることは、ここで全部確かめる。

## 実機がつながっていないとき（2026-11-26 オーケストレーターの注記）

- 作業の開始時に `adb devices` と `adb mdns services` で AURA を探す。**見つからなければ、実機の作業（§2）は行わず**、そのほかを全部進め、実機の手順は `docs/acceptance.md` の最初の項目（インストールと装着なしの自己診断）としてユーザーに渡す。ユーザーに接続を頼んで待つことはしない
- 見つかっても、`dumpsys activity activities` の `topResumedActivity` が、このアプリ・ランチャー以外のアプリ（例: `dev.sona.*`）なら、ほかの作業中なので**起動しない**（インストールだけはしてよい）。その旨を報告する

## やること

### 0. 手書きのデモのデータを、同梱の実データに置き換える（オーケストレーターのレビューから）

- T6 の `ar/ArDemo.kt` は、東京タワー・スカイツリー・丸の内のビルなどの緯度経度と高さを手で書いている。T2b で東京駅のデモのデータ（OSM の POI 9 タイルと遠くのもの 9 タイル。東京タワーは近距離の POI のタイル `osm/poi/14/14551_6452`、スカイツリーは遠距離の `osm/far/12/3638_1612` に入っている）を同梱したので、**アプリ本体から手書きの値を無くす**
  - `ArSession` の `useDemoFallback` と `withDiagnosticTowers` は、同梱のデモのデータ（`PoiAreaRepository` のデモのモード）を使うようにし、`ArDemo` の手書きの POI を使わない
  - `artest` は `--es demo tokyo` で同梱のデータを使う。東京タワーとスカイツリーが同梱のデータから出ることを、JVM のテスト（アセットを読む）で確かめる
  - AR のプレビュー（`ArPreviewTest`）も同梱のデータから描く。`ArDemo` はテストからも不要なら消す

### 1. 確認のスクリプト（`scripts/device-check.sh`）

- walk-info の `scripts/device-check.sh` を移植する（`MSYS2_ARG_CONV_EXCL`、`adb_retry`、ワイヤレスデバッグの端末名、`adb push` → 端末内で `pm install` の方式、ログを `build/device-check/<日時>/log.txt` に保存）
- `--only build,install,meshprobe,holotest,platetest,artest` を選べる。各自己診断は `am start -S -n io.github.yamichi77.aura3dmaps/.MainActivity --es mode <名前> --es demo tokyo` で起動し、`Aura3d*` のタグを集めて `PASS` / `FAIL` を数える
- 権限は `pm grant` で事前に付与する（位置・頭の追跡・シーンの認識）
- 装着が必要な診断（`platetest`、`meshprobe` の目視、`artest` の頭の向き）は、始める前に「今から○秒」「何をするか」を端末のログとスクリプトの出力の両方に出し、終わったら「終わり」と出す

### 2. 実機で確かめる（装着なしでできる範囲）

- `adb devices` で AURA を確認し、デバッグビルドをインストールする
- グラスを装着していない（`mWakefulness=Asleep`、`xr_doff`）と描画や追跡が止まることがある（walk-info の記録）。その場合でも、起動・クラッシュしないこと・データの読み込み（デモのデータ、通信があれば Overpass）・形状の作成時間・自己診断のログが出るところまでは確かめる
- `holotest` を走らせ、形状の作成時間と三角形の数を記録する（フレームの値は非装着では参考値）
- `adb logcat` で `AndroidRuntime` の例外が無いことを確かめる
- 結果を `docs/device-capabilities.md`（新規）に、walk-info と同じ書き方で記録する（座標や住所は書かない。デモの東京駅は公共の場所なので書いてよい）

### 3. 受け入れの手順書（`docs/acceptance.md`）

ユーザーがグラスをかけて行う確認を、1項目ずつ、手順・所要時間・見てほしい点・判定の基準つきで書く。順番:
1. 事前の準備（ユーザー作業）: トラベルモードをオフ、Wi-Fi かテザリング、VPS を使うなら API キーに ARCore API とパッケージ名 `io.github.yamichi77.aura3dmaps`・デバッグ署名の SHA-1（この PC のデバッグ鍵から求めて書く）を足す
2. `meshprobe`: 頂点の色のグラデーションが見えるか、立方体をつまんだときのログ（約 1 分）
3. `platetest`: 水平と起こした入力の面で、タップ・ドラッグ・長押しが届くか（約 1 分）
4. ホロテーブル（デモ）: 現れる演出、建物の見え方、線の太さ、テーブルの大きさ・高さ・距離、ピンをつまむ → 情報カード、つまんで動かす、操作盤の各ボタン、長くつまんでピンを立てる（約 5 分）
5. 実空間ピン（デモ）: `artest` → 札の見え方・大きさ、ロックオン、情報カード、方位帯、方位合わせ（約 5 分）
6. 実際の場所（屋外か窓際）: 現在地でホロテーブルと実空間ピン。方位合わせで目印に合わせ、ほかの建物のピンのずれを見る。VPS が使えるか（約 10 分）
7. 決めてほしい初期値（PLAN.md §12 の未決）
- 各項目に、問題があったときにオーケストレーターへ伝えてほしいこと（どのログを見るか）を書く

### 4. README

- `README.md`（新規）: アプリの説明、2つのモード、ビルドの方法（JAVA_HOME、`local.properties`）、デモの起動、自己診断、データの出典（OpenStreetMap、国土地理院、Wikipedia）

## 受け入れ条件

- `./gradlew testDebugUnitTest` と `assembleDebug` が通る
- AURA にインストールでき、起動してクラッシュしない（装着なしで確かめられた範囲を報告）
- `scripts/device-check.sh --only build,install,holotest` が最後まで走り、ログが保存される
- `docs/acceptance.md`・`docs/device-capabilities.md`・`README.md` ができている

## 最終報告

README の形式で。装着なしで確かめられたことと、ユーザーの確認が要ることを分けて書く。
