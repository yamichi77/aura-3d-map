# T8: ランドマークの高さを Wikidata で補う

まず [README.md](README.md) の共通ルール、[PLAN.md](../PLAN.md) §6.3（**2026-11-26 追加**）を読むこと。

## 背景（オーケストレーターのレビュー、2026-11-26）

- 同梱の東京駅のデモで、東京タワーの POI（`osm:relation:4247312`）の高さが `height=21`（根元の建物の高さ）になっていた。このままだと AR のピンが 3.2km 先の地平線すれすれに出る（本来は 333m の塔の先端、仰角 約 6°）。OSM のタグだけではランドマークの高さが当てにならない
- Wikidata の API で高さ（P2048）が取れることを確かめた: `https://www.wikidata.org/w/api.php?action=wbgetentities&ids=Q183536|Q22908&props=claims&format=json` → Q183536（東京タワー）は `+332.6`、単位 `Q11573`（メートル）、rank `normal`。1.6 秒・98KB。`ids` は 1 回に 50 個まで

## やること

1. `data/wikidata/WikidataClient.kt`: `wbgetentities`（`props=claims`）で、最大 50 個ずつまとめて取る。User-Agent は `aura-3d-maps/<版> (Android XR)`。P2048（高さ）を読む: rank は preferred → normal（deprecated は使わない）、単位はメートル（Q11573）・センチメートル（Q174728）・フィート（Q3710）を換算、それ以外は捨てる。値が複数なら最大。キャッシュは `files/wikidata/heights.json`、30 日（値が無かったことも覚える）
2. `data/osm/HeightResolver.kt`（純 Kotlin）: PLAN.md §6.3 の順で高さを決める。Wikidata → `height` タグ → 塔なら近く（40m 以内）のベクトルタイルの建物の `render_height` の最大（読み込み済みのときだけ）→ 階数 → 既定。`Poi` に高さの出どころ（`heightSource`: WIKIDATA / OSM_TAG / VECTOR_TILE / LEVELS / DEFAULT）を足し、`heightIsEstimated` は LEVELS と DEFAULT のとき true
3. `PoiAreaRepository`: いままでどおり POI を先に流し、Wikidata の高さが取れたら、高さを直した一覧をもう一度流す（公開の形は変えない）。通信できないときはキャッシュだけ
4. 情報カード: 高さの行に出どころを添える（`高さ 333 m（Wikidata）`、`高さ 21 m（OSM）`、`約 38 m（12 階）`）
5. デモ: 同梱の POI（近距離 9 タイル・遠距離 9 タイル）のうち `wikidata` タグがあるものの高さを、開発時に1回だけ取って `assets/demo/tokyo_station/wikidata/heights.json` に同梱する（デモのモードではこれを使う）。取得のスクリプトは `scripts/` に。出典の `ATTRIBUTION.txt` に `高さ: Wikidata（CC0）` を足す

## 受け入れ条件

- `./gradlew testDebugUnitTest` と `assembleDebug` が通る
- 単体テスト: Wikidata の応答の解析（単位の換算、rank、値なし、複数の値）、50 個ずつの分割、キャッシュ、`HeightResolver` の順番（東京タワー: タグ 21m・Wikidata 332.6m → 332.6m）
- **同梱のデモのデータで**、東京駅から見た東京タワーの AR のピンの頭の仰角が 5°〜7° になること、スカイツリーの高さが 600m 以上になることをテストで確かめる（スカイツリーの `wikidata` が無いか高さが無い場合は、どの値を使ったかを最終報告に書く）
- 実機は使わない
