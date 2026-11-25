# T2b: 地図の形状をベクトルタイル（OpenFreeMap）に変える・デモのデータを同梱する

まず [README.md](README.md) の共通ルール、[AGENTS.md](../../AGENTS.md)、[PLAN.md](../PLAN.md) §3.4・§5.1・§7（**2026-11-26 の変更**を必ず読む）を読むこと。

**このタスクは T4a（ホロテーブルのシーン）と別のワークツリーで並行して進む。** 触ってよいのは `data/`、`geo/` への関数の追加、`AppContainer` のデータの登録、テスト、`app/src/main/assets/demo/`、`scripts/`。`diorama/`・`ar/`・`heading/`・`ui/`・`MainActivity` には触らない。**`MapAreaRepository.mapArea(center, radiusMeters, demo): Flow<MapAreaSnapshot>` と `PoiAreaRepository` の公開の形は変えない**（T4a がそのまま使う）。

## 背景（オーケストレーターの調査、2026-11-26）

- T2 で東京駅のデモを取ろうとしたら、Overpass が混雑で止まった。オーケストレーターが curl で測ると、z16 の形状の問い合わせ（建物・道路・線路・水面・公園）は 45 秒・750KB、別の接続先は 60 秒で応答なし、最小の問い合わせも 502 だった
- OpenFreeMap（`https://tiles.openfreemap.org/planet`、API キー不要）の TileJSON の `tiles` は `https://tiles.openfreemap.org/planet/<日付の版>/{z}/{x}/{y}.pbf`。東京駅の z14 タイル（14/14552/6451）は 0.3 秒・421KB で返った
- 層（OpenMapTiles の形式。z14 が最大）: `building`（`render_height`・`render_min_height`・`hide_3d`）、`transportation`（`class`・`subclass`・`brunnel`）、`water`、`park`、`landcover`（`class`）、`poi`（`name`・`class`・`subclass`・`rank`）など。出典の表示は `OpenFreeMap © OpenMapTiles Data from OpenStreetMap`

## やること

### 1. ベクトルタイルの復号（`data/mvt/MvtDecoder.kt`、純 Kotlin）

- Mapbox Vector Tile 2.x の protobuf を、依存を足さずに読む（varint、zigzag、層・地物・タグ・値の表、ジオメトリのコマンド MoveTo / LineTo / ClosePath）。gzip で来たら（先頭が `1f 8b`）展開する
- 点・線・多角形。多角形は、MVT 2 の向きのきまり（外周と穴の向きが逆）で外周を見分け、外周だけ使う（穴は今は使わない）
- タイルの座標（`extent`、ふつう 4096）→ 緯度経度は `TileMath` で

### 2. OpenMapTiles → `MapFeatures`（`data/mvt/OpenMapTilesMapper.kt`）

- `building` → `BuildingFeature`（`render_height` → `heightMeters`、`render_min_height` → `minHeightMeters`、`hide_3d = true` は飛ばす）。ID は地物の ID があればそれ、無ければタイルと順番から決まる値（毎回同じになること）
- タイルの境界をまたぐ建物は、両方のタイルに切れて入る。**重心が入っているタイルの方だけを使う**（形はそのタイルの中で切れたままでよい）
- `transportation` → 道路（`motorway`/`trunk`/`primary`/`secondary` → MAJOR、`tertiary`/`minor`/`service`/`track` → MINOR、`path` → PATH）と線路（`class` が `rail`/`transit` で `subclass` が rail/subway/light_rail/monorail/tram）。`brunnel = tunnel` は描かない（地下なので）
- `water`（多角形）→ WATER、`park` と `landcover` の `grass`・`wood` → PARK
- `poi` → `Poi`（`source = OSM`、ID は `mvt:<z>/<x>/<y>#<地物の ID か順番>`）。`class`/`subclass` から `PoiCategory`（駅、寺社、博物館・美術館、観光地、公園、塔など）、重要度は T2 の `PoiClassifier` の表に合わせ、`rank` が小さいほど少し上げる。高さはタグが無いので、その点を含む建物の `render_height`（`PoiBuildingLinker` で結びつけ、`heightIsEstimated = false`）

### 3. ベクトルタイルの取得とキャッシュ（`data/mvt/VectorTileRepository.kt`）

- TileJSON を取り、`tiles` の URL の型を覚える（`files/mvt/tilejson.json`、1 日。取れなければ前のもの。それも無ければ失敗として扱う）
- タイルは `files/mvt/14/<x>_<y>.pbf`（取ったバイト列のまま）、30 日。通信できなければ古いものを使う。同じタイルを重ねて取りに行かない。同時に 2 件まで
- デモのモードでは、アセット（下の §6）から読む
- 復号した `MapFeatures` はメモリに 6 タイルまで持つ

### 4. `MapAreaRepository` の中身を入れ替える

- 形状は `TileMath.tilesCovering(center, radius * 1.3, 14)` のベクトルタイルから（Overpass の z16 の形状の問い合わせは使わない。`OverpassQueries.mapTile` は消してよい）
- テーブルの上のピン（`MapFeatures.pois`）は、ベクトルタイルの `poi` に、`PoiAreaRepository` の Overpass の POI（取れていれば）を重ねる。同じ名前で 40m 以内なら同じものとして、Overpass の方（Wikipedia や高さのタグがある）を残す
- 公開の形（`Flow<MapAreaSnapshot>`）は変えない

### 5. Overpass を軽く・粘り強くする（`data/osm/`）

- サーバーのタイムアウト `[timeout:60]`、読み取り 90 秒。429・502・504 と読み取りのタイムアウトは、10 → 30 → 60 秒待って再試行（最大 3 回）
- POI の問い合わせを軽くする: 名前の条件は正規表現のキー（`[~"^name(:ja)?$"~"."]`、Overpass では遅い）をやめて `[name]` にする。名前のある建物は全部ではなく、`[building][name][height]`、`[building][name]["building:levels"]`、`[building][name][wikipedia]` だけにする
- `PoiAreaRepository`: Overpass の POI タイルが取れない（失敗・オフライン）ときは、同じ範囲のベクトルタイルの `poi` で代わりにする（§2）。どちらから来たかを結果に入れる

### 6. デモのデータ（`app/src/main/assets/demo/tokyo_station/`）

東京駅丸の内駅前広場（35.6812, 139.7671）を中心に、開発時に取得して同梱する。取得のスクリプトは `scripts/fetch-demo-data.*`（T2 のものを直す）。
- ベクトルタイル z14: 半径 1.5km にかかるもの（`.pbf` のまま）
- 標高タイル z14: 半径 2km にかかるもの（PNG）
- Overpass の POI（z14、半径 2km）と遠くから見えるもの（z12、半径 10km）: **Overpass が応答するまで、間を 1 分以上空けて何度か試す**（合計 15 分まで）。取れなければ同梱しない（デモの POI はベクトルタイルの `poi` になる）。取れた分だけでもよい
- **合計 8MB 以下**。出典を `assets/demo/ATTRIBUTION.txt` に（`OpenFreeMap © OpenMapTiles Data from OpenStreetMap (ODbL)`、`© OpenStreetMap contributors`、`標高: 国土地理院 標高タイル`）

## 受け入れ条件

- `./gradlew testDebugUnitTest` と `assembleDebug` が通る
- 単体テスト:
  - MVT の復号: 手で作った小さなタイル（テストの中でバイト列を組み立てる）で、点・線・多角形（外周と穴）・タグ・gzip を確かめる
  - **同梱した東京駅の実際のタイル**を復号して、建物が 1,000 件以上・高さのある建物がある・道路と線路と水面がある・駅の POI があること
  - OpenMapTiles → `MapFeatures` の対応（道路の分類、トンネルを除く、`hide_3d` を除く、重心でタイルを選ぶ）
  - ベクトルタイルのキャッシュ（新しいときは通信しない、古くて通信できれば取り直す、できなければ古いものを使う、TileJSON の URL の型）
  - `MapAreaRepository`: ベクトルタイルの形状と、POI の重ね方（同じ名前で 40m 以内）
  - `PoiAreaRepository`: Overpass が失敗したらベクトルタイルの `poi` に代わること
  - Overpass の再試行（読み取りのタイムアウトを含む）と、軽くした問い合わせの文字列
- 実機は使わない

## 最終報告

README の形式で。同梱したデモのデータの中身（タイルの数・サイズ・建物と POI の件数、Overpass の POI が取れたか）を含める。
