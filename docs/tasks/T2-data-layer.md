# T2: データ層（OSM・標高・Wikipedia・住所・ピンの保存と取り込み・デモのデータ）

まず [README.md](README.md) の共通ルール、[AGENTS.md](../../AGENTS.md)、[PLAN.md](../PLAN.md) §5〜§7 を読むこと。

**このタスクは T3（ジオラマの形状）と別のワークツリーで並行して進む。** 触ってよいのは `data/`（`data/model/` の型は T1 のまま。足すのはよいが、既存の項目の名前と型は変えない）、`geo/` への関数の追加、`AppContainer` への登録、テスト、`app/src/main/assets/demo/`、`scripts/`。`diorama/`・`ar/`・`ui/` には触らない。

## やること

### 1. Overpass（`data/osm/`）

- `OverpassClient`: `HttpURLConnection` で `https://overpass-api.de/api/interpreter` に POST（`data=<クエリ>`）。接続 15 秒・読み取り 40 秒。User-Agent は `aura-3d-maps/<versionName> (Android XR)`（個人の情報を入れない）
  - 同時に 1 件だけ（`Mutex`）。429 / 504 / 通信の失敗は 10 → 30 → 60 秒待って最大 3 回再試行（待ち時間は `Clock` を差し替えてテストできるようにする）
  - 接続先は引数で受ける（予備の接続先へ勝手に切り替えない）
- `OverpassQueries`:
  - 地図のタイル（z16 の範囲）: 建物（`way` と `relation` の `building`）、道路（`highway` を MAJOR = motorway/trunk/primary/secondary、MINOR = tertiary/unclassified/residential/living_street/service/pedestrian、PATH = footway/path/cycleway/steps に分類）、線路（`railway` = rail/subway/light_rail/monorail/tram）、水面（`natural=water`、`waterway=riverbank`）、公園（`leisure=park`）。`out geom;`
  - POI のタイル（z14 の範囲、実空間ピンの候補）: PLAN.md §5.1 の種類に当たる、名前のあるもの。`out center tags;`
  - 遠くから見えるもののタイル（z12 の範囲、PLAN.md §4.1・§7）: 名前のある `man_made=tower|communications_tower` と、名前と `height` のある建物・構造物。`out center tags;`。解析したあと、塔以外は高さ 150m 以上だけ残す
- `OverpassParser`: `org.json` で読んで `MapFeatures` にする
  - 名前は `name:ja` → `name`
  - `height` / `min_height` は `45`、`45 m`、`45m`、`45.5`、`150 ft`（フィートは換算）を読む。読めなければ null
  - `relation` の建物は、外周（role `outer`）のウェイをつないで輪にする（つながらないものは捨てる）
  - 閉じた輪は最後の点を除く。点が 3 つ未満のものは捨てる
- `PoiClassifier`: タグから `PoiCategory` と重要度（PLAN.md §5.1）と高さ（§6.3: `height` → `building:levels` × 3.2 → 種類ごとの既定。推定なら `heightIsEstimated = true`）を決める。高さ 100m 以上の建物は TOWER
- `PoiBuildingLinker`: POI を建物に結びつける（POI が建物のウェイそのもの、または POI の点が建物の輪郭の中にある）→ `Poi.buildingId`
- `MapFeaturesCodec`: `MapFeatures` を小さな JSON にする・戻す（キャッシュとデモのデータで使う。使わないタグは落とす。POI のタグは `wikipedia`・`wikidata`・`description`・`opening_hours`・`website`・`addr:*`・`ele`・`height`・`building:levels` だけ残す）
- `OsmTileRepository`:
  - `suspend fun mapTile(key: TileKey): TileResult` と `suspend fun poiTile(key: TileKey): TileResult`
  - キャッシュは `files/osm/16/<x>_<y>.json.gz` と `files/osm/poi/14/<x>_<y>.json.gz`（`MapFeaturesCodec` の形式、gzip）。30 日を過ぎたら、通信できれば取り直し、できなければ古いものを使う
  - デモのデータ（下の §5）が使えるタイルは、デモのモードのときアセットから読む
  - `TileResult` は、中身・どこから来たか（CACHE / NETWORK / ASSET / NONE）・失敗の理由
- `MapAreaRepository`: 中心と半径を受け、`TileMath.tilesCovering(center, radius * 1.3, 16)` のタイルを順に読み、読めた分から合わせた `MapFeatures` を `Flow<MapAreaSnapshot>` で流す（`MapAreaSnapshot(features, loadingTiles, failedTiles, offline)`）。同じタイルは重ねて取りに行かない
- `PoiAreaRepository`: 現在地の周り 2km の POI を z14 のタイルで、10km の遠くから見えるものを z12 のタイルで読み、合わせた `List<Poi>`（同じ ID は1つに）を流す。キャッシュは `files/osm/far/12/<x>_<y>.json.gz`

### 2. 標高（`data/elevation/`）

- `GsiDemTileClient`: `https://cyberjapandata.gsi.go.jp/xyz/dem_png/14/{x}/{y}.png` を取る。404 は「データなし」（海や国外）として覚える
- `DemDecoder`: 256×256 の ARGB 画素（`IntArray`）から標高の格子にする。国土地理院の仕様: `x = 2^16·R + 2^8·G + B`、`x < 2^23` なら `h = x · 0.01m`、`x = 2^23` は無効、`x > 2^23` なら `h = (x − 2^24) · 0.01m`。PNG の復号は、アプリでは `BitmapFactory`、JVM テストでは `javax.imageio` を使い、`DemDecoder` 自体は画素の配列だけを受ける
- `ElevationRepository`: `suspend fun groundElevation(p: LatLng): Double?`。双線形補間。タイルはメモリ（16 枚の LRU）と `files/dem/14/<x>_<y>.png`
- 国外・無効値・取れないときは null

### 3. 説明と住所（`data/wiki/`、`data/address/`）

- `WikipediaSummaryClient`: POI の `wikipedia` タグが `ja:<タイトル>` のとき、`https://ja.wikipedia.org/api/rest_v1/page/summary/<URL エンコードしたタイトル>` の `extract` を取る。7 日のキャッシュ（`files/wiki/`）。`ja:` 以外の言語は今は使わない
- walk-info の `location/AndroidReverseGeocoder.kt` と `location/JapaneseAddressFormatter.kt` を移植（テストも）。`ReverseGeocoder` は interface にし、テストで差し替えられるようにする
- `PinDetailsRepository`: `suspend fun details(poi: Poi): PinDetails`。住所（Geocoder → OSM の `addr:*`）、説明（Wikipedia → OSM の `description`。冒頭 120 文字で「…」）、標高（`ElevationRepository` → `ele`）、営業時間、Web サイト。どれかが失敗しても、ほかの項目は返す

### 4. 自分のピンと取り込み（`data/pins/`）

- `UserPinRepository`: `files/pins.json` に保存（一時ファイルに書いてから置き換える）。`StateFlow<List<UserPin>>`、`add(position): UserPin`（名前は `PIN 01`、`PIN 02`…で空いている番号）、`rename`、`setShowInRealSpace`、`delete`
- `PinImport`: `getExternalFilesDir(null)/pins/*.geojson` の Point の Feature を `Poi`（`source = IMPORT`、`category = IMPORTED`、重要度 0.9、`properties.name` / `description` / `height`）にする。読めない Feature は飛ばしてログに出す
- `PinCatalog`: OSM の POI・自分のピン（`Poi` に直す。`category = USER`、重要度 1.0、`id = "user:<uuid>"`）・取り込んだピンをまとめる。`fun all(): StateFlow<List<Poi>>`、`fun find(id: String): Poi?`、`fun near(center: LatLng, radiusMeters: Double): List<Poi>`

### 5. デモのデータ（`app/src/main/assets/demo/tokyo_station/`）

- 東京駅丸の内駅前広場（35.6812, 139.7671）を中心に、地図のタイル（z16）を半径 700m、POI のタイル（z14）を半径 2km、遠くから見えるもののタイル（z12）を半径 10km、標高タイル（z14）を半径 2km の範囲で、開発時に1回だけ取得して同梱する（取得のスクリプトは `scripts/fetch-demo-data.*`。Overpass には間を空けて1件ずつ）
- 地図と POI は `MapFeaturesCodec` の形式（gzip）、標高は PNG のまま。**合計 8MB 以下**。超えるなら PATH の道路を落とすなどで削る
- 出典を `assets/demo/ATTRIBUTION.txt` に書く（`© OpenStreetMap contributors (ODbL)`、`標高: 国土地理院 標高タイル`）
- 取得できなかった場合は、その旨を最終報告に書き、デモのデータ無しで残りを進める（合成の街は T3 が作る）

### 6. ネットワークの状態

- `NetworkMonitor`（`ConnectivityManager`）で通信できるかを `StateFlow<Boolean>` にし、`AppState` の `DataStatus` に反映できるようにする（`AppContainer` で配線するところまで）

## 受け入れ条件

- `./gradlew testDebugUnitTest` と `assembleDebug` が通る
- 単体テスト（テスト用の小さな Overpass の応答は手で書いた合成の JSON を `src/test/resources/` に置く）:
  - 解析: 建物（way と relation）、道路の分類、線路、水面、公園、POI、高さの単位、名前の優先、壊れた要素を捨てること
  - 分類と重要度と高さの推定、建物との結びつけ
  - `MapFeaturesCodec` の往復で中身が変わらない
  - キャッシュ: 新しいときは通信しない、30 日を過ぎて通信できれば取り直す、通信できなければ古いものを使う、再試行の待ち時間（偽の時計と偽のクライアントで）
  - 標高: 復号（正・負・無効値）と双線形補間
  - Wikipedia の応答の解析、`PinDetailsRepository` が一部の失敗でも残りを返すこと
  - 自分のピン: 追加・番号の付け方・名前の変更・削除・保存と読み直し（一時ディレクトリ）
  - GeoJSON の取り込み（壊れた Feature を飛ばす）
- デモのデータを同梱した場合は、アセットから読んで建物が 500 件以上あることをテストで確かめる
- 実機は使わない

## 最終報告

README の形式で。デモのデータの取得の可否、件数、サイズを含める。
