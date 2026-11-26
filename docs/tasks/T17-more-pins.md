# T17: ピンの数を増やす（種類を広げる・種類ごとのオン/オフ・まとめて数を出す）・AR の線を消す

まず [README.md](README.md) の共通ルール、[PLAN.md](../PLAN.md) §4・§5.1、[UI.md](../UI.md) の冒頭の原則（頭に追従する表示は作らない）・§3・§4 を読むこと。**このタスクは T18（カードの中身を増やす）と別のワークツリーで並行して進む。** 次のファイルには触らない: `data/wiki/WikipediaSummaryClient.kt`、`data/wikidata/`、`data/PinDetailsRepository.kt`、`data/model/PinDetails.kt`、`data/osm/MapFeaturesCodec.kt`、`ui/hud/InfoCard.kt`。実機はこのタスクでは使わない（オーケストレーターが最後に確かめる）。

## ユーザーの指示（2026-11-27 01:20、受け入れ中）

- 「AR での線ダサいから、これならない方がマシ」→ **AR の情報カードから札への線（T16）を消す**
- 「ピン内の情報というより、**ピン数自体増やしたい**」
- 出したい種類（ユーザーが選んだ）: **飲食・カフェ、買い物、宿泊・公共施設、Wikipedia の名所**（今までの駅・塔・寺社・博物館・ランドマーク・高い建物に足す）
- 重なるところ: **まとめて数を出す**（近くに固まったピンを「◆ 12」の 1 つにし、つまむと広がる）

## やること

### 1. 種類を広げる（`data/model/Poi.kt` の `PoiCategory`、`data/osm/PoiClassifier.kt`、`OverpassQueries.kt`、`data/mvt/OpenMapTilesMapper.kt`）

- 足す種類: `FOOD`（restaurant・cafe・fast_food・bar・pub・food_court・ice_cream など）、`SHOP`（convenience・supermarket・department_store・mall・`shop=*`）、`LODGING`（hotel・hostel・guest_house など）、`PUBLIC`（townhall・hospital・clinic・school・university・library・post_office・police・fire_station・community_centre など）、`WIKI`（下の §2）
- 今までの除外（路線の relation・行政区の境界・道路・線路の線）は続ける。名前の無いものは出さない
- Overpass の POI の問い合わせとベクトルタイルの `poi` の対応に、上の種類を足す。重要度は種類ごとに決める（ランドマーク・塔・駅より低め。例: FOOD 0.25、SHOP 0.25、LODGING 0.3、PUBLIC 0.3、WIKI 0.5。Wikipedia の記事があるものは加点）
- 色（UI.md §1 に足す）: 加法表示で見分けやすく、今の色（`amber` は自分のピン、`violet` は取り込み、`magenta` は選択）とぶつからないものを選ぶ
- **デモのデータ**: 同梱の Overpass の POI（`assets/demo/tokyo_station/osm/poi/14/`）は古い問い合わせ（新しい種類が入っていない）。`scripts/fetch-demo-data.*` で新しい問い合わせで取り直す（Overpass は遅いので、間を空けて最大 20 分まで。取れなかったタイルは古いものを残し、ベクトルタイルの `poi` で補う）。合計 8MB 以下

### 2. Wikipedia の名所（`data/wiki/WikipediaGeoSearchClient.kt`、新規）

- `https://ja.wikipedia.org/w/api.php?action=query&list=geosearch&gscoord=<lat>|<lon>&gsradius=<最大 10000>&gslimit=500&format=json` で、現在地のまわり 2km の記事を取る（User-Agent は `aura-3d-maps/<版> (Android XR)`）。z14 のタイルごとか、位置を丸めてキャッシュ（7 日）
- `Poi(id = "wiki:<pageid>", category = WIKI, tags = mapOf("wikipedia" to "ja:<title>"))`。**`wikipedia` のタグを入れること**（T18 と今の `PinDetailsRepository` が、それで要約を取る）
- OSM の POI と同じもの（記事名と名前が一致、または片方がもう片方を含み、150m 以内）は、OSM の方に `wikipedia` のタグを足して 1 つにする
- デモ: 東京駅の 2km の結果を `assets/demo/tokyo_station/wiki/geosearch.json` に同梱する

### 3. 種類ごとのオン/オフ

- HOLO の操作盤と AR の操作台に、種類のボタン（`名所`（ランドマーク・塔・寺社・博物館・建物・公園・WIKI）、`駅`、`飲食`、`買物`、`宿泊・公共`）を足す。初めは全部オン。`AppSettings` に保存。オフの種類は HOLO・AR の両方で出さない（自分のピンと取り込んだピンは常に出す）
- 操作盤が狭いなら、2 段にするか、`種類` ボタンで開く小さなパネル（空間に固定。操作盤の上）にする。**頭に追従させない**

### 4. 上限を上げて、混んだところはまとめる

- AR: 投影の前の候補の上限を 1,000、札の上限を 40 にする（パネルのプールも 40。1 フレームに 1 枚ずつ作る）。今の「点」（`dots`）はやめて、**まとめ（クラスタ）**にする
  - まとめ方: 目から見た方向（方位・仰角）で、6° 以内に固まった 3 個以上のピンを 1 つの「まとめピン」にする（貪欲法でよい。スコアの高いピンを核にする）。まとめピンの札は、菱形の中に数（`12`）と、いちばんスコアの高い名前 + `ほか 11`
  - まとめピンをつまむと、そのまとめの一覧のパネルを、情報カードと同じ置き方（同じ方位・地平線より 15° 下・1.4m、空間に固定）で出す。一覧は名前・種類の色の印・距離（最大 12 行、それ以上はスクロールか `次へ`）。名前をつまむと、そのピンの情報カードを開く（そのピンを選んだ状態にして、札を強調）
- HOLO: テーブルの範囲のピンの上限を 80 にする。テーブルの上で 2.5cm 以内に固まった 3 個以上のピンは、1 つの「まとめの結晶」（少し大きい頭と数の札）にする。つまむと、そのまとめの位置を中心に、半径を 1 段小さくする（300 → 150m。150m のときは一覧のパネルをテーブルの右に出す）
- 名前の札（パネル）は、HOLO は 12 枚、AR は 40 枚まで。数の札もこの中から使う

### 5. AR の線を消す

- T16 の `ArLeaderLine` と、線のエンティティ・`worldUiProbe` の線の計測を消す。UI.md・acceptance.md の線の記述も消す

### 6. 自己診断と文書

- `artest` に、種類ごとの候補数・札の数・まとめの数と大きさをログ（`Aura3dAr`）に出す
- `holotest` に、テーブルの範囲のピン数・まとめの数を出す
- PLAN.md §4.1・§5.1、UI.md（色・操作盤・まとめピン・一覧のパネル）、acceptance.md を直す

## 受け入れ条件

- `./gradlew testDebugUnitTest` と `assembleDebug` が通る
- 単体テスト: 新しい種類の分類（例: カフェ → FOOD、コンビニ → SHOP、ホテル → LODGING、病院 → PUBLIC）、Wikipedia の検索結果の解析と OSM との重ね合わせ、種類のオン/オフ、まとめ方（6° の境、3 個未満はまとめない、核の選び方）、まとめピンの一覧と選択、HOLO のまとめの判定（2.5cm）
- **同梱のデモのデータで、東京駅の AR の候補数（種類ごと）・札の数・まとめの数を最終報告に書く**（今は候補 627・札 16・点 37）
- Robolectric: 操作盤・操作台の種類のボタン、まとめピンの札、一覧のパネル
