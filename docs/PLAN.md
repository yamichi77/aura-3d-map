# aura-3d-maps 計画

作成日: 2026-11-25（設計: Opus / 実装: Sol）

XREAL AURA（Android XR の有線XRグラス）で動く 3D マップ。2つのモードを切り替えて使う。

| モード | 何をするか |
|---|---|
| **ホロマップ（HOLO）** — 機能1 | SF 映画のホログラムのテーブルのように、街のジオラマを目の前に浮かべる。ピンをつまむと情報が出る。つまんで動かすと別の場所を見られる。ジオラマにピンを立てると、現実の空間のその場所にもピンが立つ |
| **実空間ピン（AR）** — 機能2 | 現実の空間の、建物があるおおよその方向と高さにピンを立てる。位置と高さ（地形の標高と建物の高さ、あれば）を使う。つまむと情報が出る |

見た目の詳細は [UI.md](UI.md)。丸い量子ボタン、細い線と文字は aura-walk-info にそろえ、ジオラマは「魅せる」を優先して SF 全開にする（2026-11-25 ユーザー指示）。

---

## 1. 前提（aura-walk-info の実機調査から引き継ぐ事実）

aura-walk-info（`C:\Users\<ユーザー名>\Desktop\Projects\aura-walk-info`）の `docs/device-capabilities.md` で、同じ AURA で確かめたこと。

| 項目 | 事実 | このアプリへの影響 |
|---|---|---|
| 表示 | 光学シースルーの加法表示。**黒は透明**。対角 70°（およそ水平 61° × 垂直 41°）、72Hz | 背景を塗らない。明るい線と半透明の面で描く。SF のホログラムと相性がよい |
| 操作 | 手を伸ばして**つまむ操作**が、パネル（`SpatialPanel` / `PanelEntity`）の中の Compose の `clickable` とドラッグに届く。パックのタッチパッドはアプリに届かない | 操作はすべてハンドトラッキングのつまむ操作で行う |
| 頭の追跡 | `ArDevice` の姿勢が取れる。**トラベルモードがオンだと位置を追わない**（回転だけ）。オフなら空間に固定できる | ジオラマは空間に置く。トラベルモードでも回転には追従して破綻しないこと |
| 空間の表示 | `ActivitySpace` と `AnchorSpace` に置いた `MeshEntity`（`CustomMesh`）と `PanelEntity` が見えた。4m・10m・60m で確認 | ジオラマも実空間ピンも SceneCore のエンティティで描く |
| 線の見え方 | 細すぎる線は見えない（39m 先で視角 0.05° は見えず、0.3° 以上で見えた） | 線の見かけの太さに下限を設ける（UI.md） |
| パネルの作成 | パネルを作る・作り直すとメインスレッドが 40〜80ms 止まりカクつく | パネルは最初に作って隠し、使い回す（プール）。毎フレーム作らない |
| 北の向き | パックの方位センサーはパックの向きで頭の向きではない。VPS（Geospatial）は屋外で `TIMEOUT` の例あり。「GPS の進行方向 − 頭の yaw」の推定（walk-info の T29）は歩き始めて約 98 秒で求まり、不確かさ 8° | 方位は VPS → 歩行からの推定、の順で使う（§6.2） |
| 位置 | Google Play services と Fused Location がある。Geocoder がある。屋外の精度の中央値 7.5m | 位置は Fused。住所は Geocoder |
| 通信 | セルラーなし（Wi-Fi かテザリング） | 地図データはキャッシュし、オフラインでも読み込み済みの範囲は見られるようにする。デモ用のデータを同梱する |
| adb | USB は切れやすい。ワイヤレスデバッグで安定（今は接続済み） | 実機の確認はワイヤレスデバッグで行う |

SceneCore 1.1.0-alpha02 で使える API（同梱バイナリで確認、2026-11-25）:
- `CustomMesh` / `MeshBuffer` / `MeshEntity`。頂点属性に `POSITION`・`NORMAL`・`COLOR`・`UV0`。トポロジは `TRIANGLES` と `TRIANGLE_STRIP`（線のプリミティブは無いので、線は細い帯の三角形で描く）
- `KhronosUnlitMaterial`（`AlphaMode.BLEND`、色係数、テクスチャ）
- `Entity.setScale(Vector3)`（軸ごとのスケール）、`setAlpha`、`setEnabled`、`setPose`
- `InteractableComponent`（入力イベントにレイの原点と向きが入る）。`MeshEntity` に付けて届くかは**未確認**（§10 の自己診断で確かめる）
- `PanelEntity.create(session, view, FloatSize2d, name, pose, parent)`

**未確認（推測で決めない。自己診断と受け入れで確かめる）**: `COLOR` 頂点属性が無照明の素材で色に反映されるか、数万三角形のメッシュの描画負荷、`MeshEntity` への `InteractableComponent`、水平に寝かせたパネルでつまんで動かす操作。

---

## 2. 全体構成

### 2.1 画面の層

頭に追従する表示は作らない（2026-11-26 ユーザー指示）。

| 層 | 置き方 | 中身 |
|---|---|---|
| ホロテーブル | 空間に固定（`ActivitySpace` / アンカー）。開いたときの頭の前方 | ジオラマ、テーブル上のピンと名前、操作盤（`AR`、状態）、情報カード |
| 実空間ピンと方位の印 | 現実の位置・方位に固定 | 建物のピン、自分のピン、AR の N・E・S・W と中間方位の点。HOLO 中は自分のピンだけ |
| AR の操作台 | AR に入った時点の正面下に空間固定 | `HOLO`、床の高さ、状態。VPS 同意は台の上 |
| AR の情報カード・ピンの一覧 | 札を選んだ時点の同じ方位、地平線より 15° 下、目から 1.4m に空間固定 | 選んだピンの情報と操作、またはまとめの一覧 |
| 初回の注意文 | 起動時の正面 1.5m・下 10° に空間固定 | つまむか 15 秒で閉じる |

### 2.2 データの流れ

```
LocationRepository ─┬─ MotionClassifier ─────────────┐
                    │                                 │
HeadPoseSource ─────┼─ NorthResolver(VPS/歩行) ──┤
                    │                                 ▼
OsmTileRepository ──┼─ MapAreaRepository ──▶ DioramaGeometry ─▶ HoloTableScene
ElevationRepository ┤                                 │
UserPinRepository ──┴─ PinCatalog ──▶ ArProjection ───┴─▶ ArPinLayer
WikipediaSummaryClient / ReverseGeocoder ──▶ PinDetailsRepository ─▶ 情報カード
```

- 状態は `AppState`（`StateFlow`）に集め、`MainActivity` の Compose から読む。手動 DI（`AppContainer`）
- 形状の計算（ジオラマのメッシュ、投影、間引き）は純 Kotlin にし、JVM の単体テストで確かめる。SceneCore への受け渡しだけをシーンのクラスに閉じ込める
- 重い計算（形状の生成、JSON の解析、標高タイルの復号）は `Dispatchers.Default` / `IO`。メインスレッドではバッファの更新とエンティティの姿勢の変更だけを行う

### 2.3 パッケージ

```
app/src/main/java/io/github/yamichi77/aura3dmaps/
├── MainActivity.kt, AppContainer.kt, Aura3dMapsApplication.kt
├── app/          AppMode, AppState, ModeController, AppSettings
├── geo/          LatLng, GeoMath（ENU・方位・距離）, TileMath（XYZ タイル）
├── data/
│   ├── model/    MapFeatures（建物・線・面・POI）, Poi, PoiCategory, UserPin, PinDetails
│   ├── osm/      OverpassClient, OverpassQueries, OverpassParser, OsmTileRepository, PoiClassifier
│   ├── elevation/ GsiDemTileClient, DemDecoder, ElevationRepository
│   ├── wiki/     WikipediaSummaryClient
│   ├── address/  ReverseGeocoder, JapaneseAddressFormatter（walk-info から移植）
│   ├── pins/     UserPinRepository, PinImport（GeoJSON）, PinCatalog
│   └── demo/     DemoDataset（assets）, SyntheticCity
├── location/     LocationRepository, FakeLocationRepository, MotionClassifier（walk-info から移植）
├── heading/      HeadPoseSource, HeadingEstimator, VpsTracking（walk-info から移植）, ManualAlignment, NorthResolver
├── diorama/
│   ├── geometry/ DioramaProjection, PolygonMath, MeshData, BuildingMesher, LineMesher, AreaMesher, BaseMesher, PinMesher, DioramaGeometryBuilder
│   ├── scene/    HoloTableScene, MeshLayerEntity, HoloAnimator, TablePlacement
│   ├── input/    TablePlate, PinPicker
│   └── ui/       ConsolePanel, PinLabelPanel
├── ar/
│   ├── ArProjection, PinDeclutter, LockOn, ElevationModel
│   ├── scene/    ArPinLayer, PinBillboardPanel, CatchMesh, PinFlight, ArWorldUi, CompassMarkLayer
│   └── ui/       ArConsolePanel, CalibrationPanel
├── ui/
│   ├── theme/    HoloPalette, AdditiveDisplayTheme
│   ├── hud/      StatusText, QuantumButton（移植）, QuantumEffects（移植）, InfoCard（HOLO と AR で共通）
│   └── fallback/ PhoneScreen（XR でない端末向けの 2D 画面）
└── diagnostics/  DebugLaunchOptions, MeshProbe, HoloDiagnosis, ArDiagnosis, FrameStats（移植）
```

---

## 3. 機能1: ホロマップ（HOLO）

### 3.1 テーブル

- 円形のジオラマ。**半径 0.40m**（直径 0.8m）
- 置き方: 開いたとき（と「呼び戻す」）の頭の位置から、水平の正面に 0.95m、目線から 0.50m 下に中心を置く。向きは yaw だけを頭に合わせ、水平に置く（見下ろす角度は中心で約 28°）。その後は空間に固定する（頭に追従しない）。歩いて回り込んだり、のぞき込んだりできる
- 地図の縮尺は「テーブルの半径 = 地図の半径」で決める。半径は **150m / 300m（既定）/ 600m** の3段
- 建物の高さの強調（縦の倍率）: 半径 150m で 1.0、300m で 1.6、600m で 2.4。テーブルの上での建物の高さは 0.30m で頭打ちにする（高い塔が目に刺さらないように）
- 既定は北が奥（テーブルの向こう側が北）。回転ボタンで 15° ずつ回せる

### 3.2 描くもの

- 建物（OSM の `building`）を押し出した立体。壁は下から上へ明るくなる半透明、屋上の輪郭は明るい線、高い建物は角の縦の線も描く
- 道路（太さは道の種類で3段階）、線路、水面、公園
- テーブルの土台: 外周の明るい円、距離の円、方位の目盛り、北の印、ゆっくり回る外側の破線の輪、回り続けるレーダーの掃引
- 現在地: GPS の位置がテーブルの範囲にあれば、緑の印と波紋
- ピン（§5）はテーブル内で最大 80 件。2.5cm 以内に 3 件以上固まる場所はまとめの結晶にし、名前と数の札は合わせて最大 12 枚
- データの出典 `© OpenMapTiles © OpenStreetMap contributors` を操作盤に常に出す

### 3.3 操作（すべてつまむ操作）

| 操作 | 動き |
|---|---|
| ピンをつまむ | 選ぶ。情報カードを開く。もう一度つまむか、カードの `閉じる` で閉じる |
| テーブルの地面をつまんで動かす | 地図が手に合わせて動く（向きは保つ）。範囲外のデータは読み込む |
| テーブルの地面を長くつまむ（0.8 秒） | その場所に自分のピンを立てる（§5.3） |
| 操作盤のボタン | `－` / `＋`（半径 600 / 300 / 150m）、`⟲` / `⟳`（15° 回す）、`現在地`（現在地を中心に戻す）、`北`（北を奥に戻す）、`呼び戻す`（テーブルを今の正面に置き直す） |

- 入力の受け方: テーブルの面に、何も描かない透明のパネル（`TablePlate`）を水平に重ね、つまむ・動かす・長くつまむを Compose で受ける。ピンの判定は、目の位置からパネルのつまんだ点へ向かう線に、いちばん近いピン（頭から根元までの線分）を選ぶ（`PinPicker`。線との距離が 2.5cm 以内）。`MeshEntity` に `InteractableComponent` が届くと分かった場合は、そのレイで判定してよい（自己診断の結果で決める）
- 動かしている間は、ジオラマ全体の位置をずらして見せ、形状の作り直しは 250ms に1回まで（背景のスレッド）。離したら作り直す

### 3.4 データの読み込み

- 表示する範囲（半径 × 1.3）にかかる z14 のベクトルタイル（OpenFreeMap）を読み、端末にキャッシュする（§7）。テーブルの上のピンは、ベクトルタイルの POI に、取れていれば Overpass の POI の情報を重ねる
- 読み込み中は外周の輪に読み込み中の動きを出し、操作盤に `DATA LINK…` と出す。読み込み済みの分は先に出す
- 通信できないときは、キャッシュとデモのデータだけで表示し、操作盤に `OFFLINE` と出す

### 3.5 演出（SF 全開。詳細は UI.md §5）

- 起動・呼び戻す: 外周の円が描かれ → 格子が広がり → 建物が中心から外へ順にせり上がり → ピンが上から落ちて光る（合計約 1.8 秒）
- 回り続けるもの: レーダーの掃引、外側の破線の輪、ピンの頭（ゆっくり回転と上下の揺れ）、選んだピンの波紋

---

## 4. 機能2: 実空間ピン（AR）

### 4.1 出すピン

- 現在地から **2km 以内**の名前のあるピンを出す。ランドマーク・塔・駅・寺社・博物館・美術館・高さ 40m 以上か Wikipedia の記事がある建物に加え、飲食店・店舗・宿泊施設・公共施設・Wikipedia の名所を含める
- **遠くから見えるもの**（塔と、高さ 150m 以上の建物・構造物）は **10km 以内**まで出す（東京駅から東京タワー 約 3.2km、スカイツリー 約 5km が見えるように）
- 自分のピンと取り込んだピンは常に対象
- 投影するのはスコア上位 1,000 件まで。札は**最大 40 枚**。スコア順に代表を選び、その方向から視角 6° 以内に 3 件以上固まったら、代表の位置に数と名前の札を 1 枚出す。自分のピン・取り込み・選択中のピンは個別に扱う
- スコア = 重要度（0〜1、§5.1）÷（1 + 距離 / 800m）。自分のピン・取り込みと選んだピンは加点

### 4.2 置く位置（§6 の計算）

- 水平の位置は、現在地からの方位と距離。方位は北の向き（§6.2）を使って、ARCore の空間の向きに直す
- 高さは、ピンの頭 = 対象の地面の標高 + 建物の高さ + 6m。目の高さ = 自分の地面の標高 + 1.6m。差を仰角にする
- 遠いピン（30m より遠い）は、**同じ方向（方位と仰角）のまま 30m の距離に置き**、見かけの大きさを保つ（遠くでも描画と立体視の負担を増やさないため。30m より遠いと左右の目のずれはほとんど無い）。札には本当の距離を出す
- 仰角が 35° を超えるときは 35° にそろえる（真上を見上げさせない）

### 4.3 ピンの選び方と情報

- ピンを直接つまむと選ぶ
- **ロックオン**: 頭の正面から 4° 以内にあるいちばん近いピンを、括弧の印で強調する。空中をつまむ操作は、頭の正面 3m に追従する透明メッシュ（`CatchMesh`）で受ける。手のレイから 4° 以内でいちばん角度の小さい札を選び、該当する札がなければロックオン中の札を選ぶ
- 選択時の目から 1.4m、札と同じ方位で地平線より 15° 下に情報カードまたはまとめの一覧を空間固定する。一覧の項目をつまむとそのピンの情報カードを開き、札を強調する。左右 15° 以内のほかの札は 30% に減光して名前を隠す。停止中は無操作 30 秒、歩行中は 10 秒で閉じる。高速移動、モード切り替え、頭がカードから 3m 以上離れた場合も閉じる。

### 4.4 方位の印

- 北が分かる場合に、現実の N・E・S・W と中間方位の印を距離 30m・仰角 +2° に置く。現在地が動いたらピンと同じ基準で置き直す。

### 4.5 方位が無いとき

- AR の操作台に `方位: 歩くと決まります` を出す（§6.2）。方位が分かってから現実の方向にピンと印を表示する。

---

## 5. ピンとデータ（HOLO と AR で共通）

### 5.1 ピンの種類と重要度

| 種類 | 元のデータ（OSM のタグ） | 重要度の目安 |
|---|---|---|
| ランドマーク | `tourism=attraction`、`historic=*`、`wikipedia` / `wikidata` がある | 0.8〜1.0 |
| 塔 | `man_made=tower`・`communications_tower` で名前がある、高さ 100m 以上の建物 | 0.9 |
| 駅 | `railway=station`、`public_transport=station` | 0.7 |
| 寺社 | `amenity=place_of_worship` | 0.5 |
| 博物館・美術館 | `tourism=museum`・`gallery` | 0.6 |
| 建物 | 名前のある `building`（高さで加点） | 0.2〜0.6 |
| 公園 | 名前のある `leisure=park` | 0.3 |
| 飲食 | `amenity=restaurant`・`cafe`・`fast_food` など | 0.25 |
| 買物 | `shop=convenience`・`supermarket`・`mall` など | 0.25 |
| 宿泊 | `tourism=hotel`・`hostel`・`guest_house` など | 0.3 |
| 公共 | `amenity=townhall`・`hospital`・`school`・`library` など | 0.3 |
| Wikipedia の名所 | 日本語 Wikipedia の GeoSearch | 0.5 |
| 自分のピン | ユーザーが立てた | 1.0 |
| 取り込み | GeoJSON で取り込んだ | 0.9 |

- Overpass の `relation` からは `type=route`、`type=boundary`、`boundary=*` を除く。`highway=*`、駅以外の `railway=*`、`waterway=*` も除く
- 飲食・買物・宿泊・公共のピンは Wikipedia の記事があれば 0.1 を加点する。GeoSearch の記事は、同名または片方がもう片方の名称を含む OSM のピンが 150m 以内にあれば、OSM のピンに `wikipedia` タグを付けて統合する
- ベクトルタイルの `poi` 層も既存の名所・駅と新しい施設種別に対応する。停留所・地下鉄の出入口などは除く
- `名所` `駅` `飲食` `買物` `宿泊・公共` の表示設定は HOLO・AR で共有して保存し、初期値はすべてオン。自分のピンと取り込んだピンは設定に関係なく表示対象になる
- AR では公園を除く。旧キャッシュや同梱デモのランドマークは、保存されたタグ・建物との対応・高さから対象を判定する
- OSM の分類と重要度は `PoiClassifier` と `NearbyPoiCategory` で決める

### 5.2 情報カードの中身

- 見出しに名前、種類、現在地からの方位と距離（例 `北東 1.2 km`）。種類の横にピンと同じ色の菱形を置く。飲食・買物・宿泊・公共施設・Wikipedia の名所はその種類名を表示し、Wikidata の詳しい種類や OSM の料理の種類があれば添える。Wikimedia Commons の写真があれば左に置き、下に作者とライセンスを表示する
- 要点は高さ、成立／開業年、地上階数、設計者、運営者（なければ所有者）、指定、利用者数、来場者数、接続路線、営業時間、電話、公式サイト、住所、標高の順で、取得できたものを最大 6 項目表示する。成立年は Wikidata の P571 または OSM の `start_date` を使う。Wikidata に対応する値がなければ OSM のタグを使う。住所は Geocoder、取れなければ OSM の `addr:*` を使う
- 説明は日本語 Wikipedia の要約、Wikidata の日本語説明、OSM の `description` の順で使い、先頭 120 文字まで表示する
- 出典は表示に使ったものを添える。Wikipedia は `Wikipedia（CC BY-SA）` から記事を開け、短縮時は抜粋と表示する。Wikidata の構造化データは CC0。Commons の写真はファイルごとのライセンスに従い、画像をシアンに加工したことを明記して元のファイルページへリンクする
- ボタン: `実空間ピン ON/OFF`（自分のピンと取り込んだピン、HOLO で選んだピン）、`ホロで見る`（AR のとき）、`ここを中心に`（HOLO のとき）、`削除`（自分のピン）、`閉じる`

### 5.3 自分のピン（「ジオラマにピンを立てると現実にも立つ」）

- HOLO でテーブルの地面を長くつまむと、その緯度経度に自分のピンを立てる。名前は `PIN 01` から順に付け、Geocoder で場所の名前が取れたら置き換える
- 立てたピンは**実空間ピンを ON** にして保存する。HOLO 中でも、方位が分かっていれば、現実の空間のその方向にピンが立つ（立てた瞬間、テーブルのピンから現実の方向へ光の筋が飛ぶ演出）
- 保存先はアプリの内部ストレージの JSON（`files/pins.json`）。端末の外には送らない
- 取り込み: アプリの外部ファイル領域の `pins/*.geojson`（Point の Feature。`properties.name`、任意で `description`・`height`）を起動時に読み込む。adb で置ける

### 5.4 HOLO で選んだ建物を現実でも見る

- 情報カードの `実空間ピン ON` で、OSM の建物のピンも HOLO 中に現実の空間に出せる（同時に3つまで）

---

## 6. 位置・方位・高度

### 6.1 座標

- 緯度経度 → 現在地を原点にした東・北・上（ENU、メートル）。範囲が数 km なので、正距円筒の近似（walk-info の `GpsSpatialProjector` と同じ）でよい
- ENU → ARCore の空間（perception space）: 北の向きのずれ（`northOffsetDegrees`）で水平に回し、目の位置を足す。軸の向きと yaw の符号は walk-info の `HeadingAxes` の実測値を使う（`YAW_TO_CLOCKWISE = -1`）
- ジオラマ: ENU（ジオラマの中心を原点）→ 縮尺と回転 → テーブルのローカル座標（+X 右、+Y 上、−Z 奥）

### 6.2 北の向き（`NorthResolver`）

使う順番:
1. **VPS（Geospatial）**: 使えて、方位の精度が 10° 以内のとき。walk-info の `VpsTracking` を移植。カメラの映像を位置合わせのために Google に送るので、初回に確認を出し、同意が無ければ使わない。認証は `local.properties` の API キー（ARCore API を有効にしたもの）
2. **歩行からの推定**: walk-info の `HeadingEstimator`（T29: GPS の進行方向と頭の yaw の差）。不確かさが 15° 以内のとき

デモでは起動時の正面を北とする。実際の場所では北の向きが求まるまでピンと方位の印を隠す。

### 6.3 高さ（「高度情報（あれば）」）

| 値 | 使う順番 |
|---|---|
| 地面の標高 | 国土地理院の標高タイル（`dem_png`、z14、約 10m 間隔。双線形補間）→ OSM の `ele` → 分からなければ自分の地面と同じとする |
| 自分の目の高さ | 自分の位置の地面の標高 + 1.6m（VPS の高度があればそれを優先）。高い所にいるときのために、設定で床の高さを足せる（0 / +5 / +10 / +20 / +50m） |
| 建物の高さ | **Wikidata の高さ（P2048）**（OSM の `wikidata` タグがあるとき）→ `height` → 近くのベクトルタイルの建物の `render_height` の最大（塔のとき）→ `building:levels` × 3.2m → 種類ごとの既定（塔 60m、駅 15m、寺社 10m、建物 12m、その他 5m）。既定を使ったときはカードに `約` を付ける。2026-11-26 追加: OSM の「東京タワー」の要素は `height=21`（根元の建物の高さ）で、タグだけではランドマークの高さが当てにならなかったため、Wikidata を最優先にした |

- GPS の高度は誤差が大きいので、標高タイルがあるときは使わない（国土地理院のタイルは日本だけ。外国では GPS の海抜高度に戻す）

---

## 7. データの取得

| データ | 取り方 | キャッシュ | 出典の表示 |
|---|---|---|---|
| 建物・道路・線路・水面・公園 | **OpenFreeMap のベクトルタイル**（OpenMapTiles の形式、z14、`https://tiles.openfreemap.org/planet` の TileJSON から URL を得る）。建物の高さは `render_height` | `files/mvt/14/x_y.pbf`、30 日 | `© OpenMapTiles © OpenStreetMap contributors`（ODbL）、OpenFreeMap |
| 近隣ピンの候補 | Overpass API（名前のあるもの、ノードは座標付き、ウェイとリレーションは `out center tags`）。z14 タイルの `poi` 層と建物の高さで補う | `files/osm/poi-v2/14/x_y.json.gz`、30 日。旧キャッシュは取得失敗時に利用 | `© OpenStreetMap contributors` |
| Wikipedia の名所 | 日本語 Wikipedia の GeoSearch。半径 2km、最大 500 件 | 緯度・経度を小数 3 桁に丸めたキーで 7 日 | 日本語 Wikipedia |
| 遠くから見えるもの | Overpass API（名前のある塔と、高さのタグがある建物・構造物。高さ 150m 以上だけ残す）。z12 のタイルごと（10km の範囲） | `files/osm/far/12/x_y.json.gz`、30 日 | 同上 |
| 標高 | 国土地理院 `https://cyberjapandata.gsi.go.jp/xyz/dem_png/{z}/{x}/{y}.png`（z14） | `files/dem/14/x_y.png`、無期限 | `標高: 国土地理院` |
| Wikidata の高さ・カード詳細 | OSM の `wikidata` タグから `wbgetentities` を 50 ID ずつ呼ぶ。高さは P2048。カードを開いたときは日本語の説明と記事名、種類・創設・開業・階数・設計者・運営者・所有者・指定・利用者数・来場者数・接続路線・公式サイト・画像を読み、参照先のラベルを日本語優先でまとめて取得する。429 では `Retry-After` に従う | `files/wikidata/`、30 日 | `Wikidata`（CC0） |
| 説明 | カードを開いたときに、ピンの `wikipedia=ja:…` タグ（OSM または GeoSearch）か Wikidata の日本語 sitelink を使って Wikipedia REST `https://ja.wikipedia.org/api/rest_v1/page/summary/{title}` を呼ぶ | メモリと `files/wiki/`、7 日 | `Wikipedia（CC BY-SA）` と記事へのリンク |
| カードの写真 | Wikidata の P18 から Wikimedia Commons の幅 320px の縮小画像を要求し、`imageinfo` で作者とライセンスを取得する | `files/commons/`、30 日 | 作者、ファイルごとのライセンス、ファイルページへのリンク、シアン加工の表示 |
| 住所 | Android の Geocoder | メモリ | — |

- **2026-11-26 の変更**: Overpass は混雑時に応答が遅く（東京駅の z16 の形状で 45 秒、502 もあった）、ジオラマの形状を毎回 Overpass で取るのは実用にならない。形状は CDN で配られる OpenFreeMap のベクトルタイル（中身は同じ OSM。東京駅の z14 で 0.3 秒・約 420KB）に変え、Overpass はピンの情報とカードに使う OSM タグの取得に使う
- Overpass は利用規約に沿って控えめに使う: 同時に1件、サーバーのタイムアウト 60 秒・読み取り 90 秒、429/502/504 は 10 → 30 → 60 秒待って再試行、User-Agent は `aura-3d-maps/<版> (Android XR)`。予備の接続先は設定で持つだけにし、勝手に切り替えない
- HTTP は `HttpURLConnection`（依存を増やさない）
- **デモのデータ**: 東京駅の周辺（公共の場所）の OSM・標高タイル・Wikipedia GeoSearch の結果を `assets/demo/` に 8 MB 以下で同梱する。通信できない室内での確認と受け入れに使う。デモの現在地は東京駅丸の内駅前広場
- **合成の街**: 単体テストと、デモのデータも無いときのために、乱数の種で決まる街（格子の道路と箱の建物）を作る

---

## 8. 安全（暫定。変える場合はユーザーに確認）

立ち止まって使う前提の機能だが、歩きながら使われることを考えて次を守る。移動状態の判定は walk-info の `MotionClassifier`（歩行 ≥ 0.5m/s、高速 > 4.5m/s が 5 秒）を移植する。

| 状態 | HOLO | AR |
|---|---|---|
| 停止中 | 通常 | 通常 |
| 歩行中 | テーブルの不透明度を 35% に下げ、操作盤に `歩行中: 立ち止まって操作` と出す（操作はできる） | ピンは出す。視野の中央（左右 ±12°、仰角 +3° より下）にかかるピンは不透明度 30%、名前の札は出さない。情報カードは 10 秒で閉じる |
| 高速移動 | AURA の表示をすべて隠す | 同左 |
| 頭の追跡が途切れた | テーブルはそのまま（回転のみの追従で破綻しない） | ピンを隠す（方位が無効になるため） |

- 初回起動時に注意文を出す: 「歩きながら使うときは周りを優先してください。自転車や運転中は使えません」
- 面を明るく塗らない。テーブルの面の不透明度は 30% 以下

---

## 9. 性能の予算

| 項目 | 予算 |
|---|---|
| ジオラマの三角形 | 合計 70,000 以下（建物 45,000・道路など 15,000・土台 5,000・ピン 5,000）。超えるときは小さい建物から省き、輪郭の頂点を間引く |
| 形状の作り直し | 背景のスレッドで 120ms 以内。メインスレッドでのバッファ更新は1層あたり 8ms 以内 |
| パネル | HOLO: 名前と数の札 ≤ 12、ほかに入力の面・操作盤・情報カード・一覧。AR: ピンの札 ≤ 40、ほかに操作台・情報カードと共用の一覧・VPS 同意。方位の印はメッシュ。AR の札はプールし、作成・新しい札の割り当ては 1 フレームにつき 1 枚まで |
| フレーム | 72Hz。メインスレッドの処理は 95 パーセンタイルで 14ms 以内。モードの切り替えでも 50ms を超える止まりを作らない |
| 毎フレームの更新 | 姿勢・スケール・不透明度の変更だけ。ピンの向きの更新は 30Hz まで |

---

## 10. 確かめ方

方針は aura-walk-info と同じ: **なるべく内部のテストで終わらせ、ユーザーにグラスで見てもらうのは物理的にそれしか無いことだけにする。**

- 純粋なロジック（座標、解析、分類、形状、投影、間引き、方位）は JVM の単体テスト
- **見た目の確認用に、ジオラマと AR の見え方を PNG に描くテスト用のソフトウェア描画**（`PreviewRenderer`）を作る。三角形を透視投影して加法的に重ね、`build/previews/*.png` に出す。オーケストレーターとユーザーが画像で確かめられるようにする
- Compose の表示（文字、色、表示・非表示）は Robolectric + Compose UI テスト
- 実機でしか分からないことは、デバッグビルドの自己診断（`--es mode meshprobe|holotest|artest`）にし、`PASS` / `FAIL` と数値を logcat に出す。`scripts/device-check.sh`（walk-info から移植）で、インストールから結果の集計までを1回で行う
- グラスをかけて見る必要があることは、受け入れの手順書（`docs/acceptance.md`）に、手順と所要時間つきで書く

---

## 11. タスク

指示書は `docs/tasks/T<番号>-<名前>.md`。オーケストレーター（Opus）が書き、Sol が実装し、オーケストレーターがレビューしてコミットする。

| ID | 内容 | 前提 | 並行 |
|---|---|---|---|
| T1 | 骨組み: Gradle、マニフェスト、Full Space、モードドック、テーマ、walk-info からの移植の基盤（位置・移動状態・頭の姿勢・HudPlacement・量子ボタン）、データのモデル、デバッグの起動オプション | なし | — |
| T2 | データ層: Overpass、標高タイル、Wikipedia、住所、POI の分類、キャッシュ、自分のピンの保存と取り込み、デモのデータ | T1 | T3 と並行 |
| T2b | 地図の形状を OpenFreeMap のベクトルタイルに変える。Overpass を軽く・粘り強く。デモのデータの同梱（2026-11-26 追加） | T2 | T4a と並行 |
| T3 | ジオラマの形状（純 Kotlin）: 投影、押し出し、線と面、土台、ピン、予算と間引き、せり上がりの輪の分け方、合成の街、`PreviewRenderer` | T1 | T2 と並行 |
| T4a | ホロテーブルのシーン: SceneCore への受け渡し、置き方、演出、安全、`meshprobe` と `holotest` | T2・T3 | T5 と並行 |
| T4c | 実データ（東京駅）でのジオラマの見た目の調整: 縦の倍率、白飛びの防止、円で切り落とす（2026-11-26 追加） | T2b・T4b | T6 と並行 |
| T4b | ホロテーブルの操作: 入力の面、ピンを選ぶ、地図を動かす、操作盤、名前の札、情報カード、自分のピンを立てる | T4a | T5 と並行 |
| T5 | 実空間ピンの中身（純 Kotlin）: 北の向き（VPS・手動・歩行）、高さ、投影、間引き、ロックオン | T2 | T4 と並行 |
| T6 | 実空間ピンの表示: ピンの札、受け皿、AR の情報カード、方位帯、方位合わせ、HOLO 中の実空間ピン、モード切り替えの演出、`artest` | T4b・T5 | — |
| T8 | ランドマークの高さを Wikidata で補う（2026-11-26 追加） | T7 | — |
| T7 | 受け入れの準備: 実機へのインストールと装着なしでできる自己診断、`device-check.sh`、受け入れの手順書、README | T6 | — |

- 進み具合（2026-11-26）: T1〜T8 をすべて main にマージした（JVM と Robolectric のテスト 148 件が通過、2 件は開発時のデータ取得専用でスキップ）。デバッグ APK のビルドまで確認。AURA は作業中に adb から見えなくなったため、実機のインストールと自己診断は [acceptance.md](acceptance.md) §0 からユーザーが行う
- 進み具合（2026-11-27）: 実機の受け入れ §0〜§5 を行い、指摘を T9〜T19 で直した（起動時のクラッシュ、宙のピンを直接つまむ、移動の演出、AR の候補の絞り込みと空中のつまみ、頭に追従する UI をすべて空間に固定、HOLO に戻ると消える不具合、方位は自動、AR のカードを札の下へ、ピンの種類と数を増やしてまとめピン、カードの中身を Wikidata・Wikipedia・写真で増やす）。テスト 182 件が通過。ユーザーの評価は「問題なさそう、一旦使ってみる」。残りは §6（屋外で歩いて方位の自動推定と札のずれ）と §7（初期値の判断）
- 作業中の追加の判断（2026-11-26）: ジオラマの形状を Overpass から OpenFreeMap のベクトルタイルに変えた（§7）。ランドマークの高さを Wikidata で補った（§6.3）。実データの東京で白飛びしたので、縦の倍率と明るさを調整した（T4c、UI.md §3.1）

---

## 12. 決定事項と未決事項

決定（2026-11-25、オーケストレーターの判断。受け入れでユーザーに確認する）
- 地図のデータは OpenStreetMap。Google の写実的な 3D タイルは有料で、明るい航空写真が加法表示の視界をふさぎ、SF の見た目にも合わないので使わない
- ジオラマは SceneCore のメッシュで本物の立体として描く（平面のパネルに地図を描くのではない）
- ピンの情報は OSM のタグ、Wikipedia の要約、Geocoder、国土地理院の標高から作る。有料の Places API は使わない
- パッケージ名は `io.github.yamichi77.aura3dmaps`（aura-walk-info にそろえた）
- 立ち止まって使う前提。歩行中・高速移動中の扱いは §8 の暫定値
- ジオラマの形状は OpenFreeMap のベクトルタイル（中身は OSM）、ピンの情報は Overpass、ランドマークの高さは Wikidata（2026-11-26）

未決（受け入れでユーザーに確認）
1. テーブルの大きさ・高さ・距離、建物の高さの強調、線の太さ（UI.md の初期値）
2. AR の札の数（40）、範囲（2km）、遠いピンを置く距離（30m）
3. VPS を使うには、Google Cloud の API キーに ARCore API を有効にし、キーの制限に新しいパッケージ名とデバッグ署名の SHA-1 を足す必要がある（ユーザー作業）。使わない場合は歩行からの推定で動く
