# T3: ジオラマの形状（純 Kotlin）と、見た目を確かめるプレビュー描画

まず [README.md](README.md) の共通ルール、[AGENTS.md](../../AGENTS.md)、[PLAN.md](../PLAN.md) §3・§9、[UI.md](../UI.md) §1・§3・§5 を読むこと。

**このタスクは T2（データ層）と別のワークツリーで並行して進む。** 触ってよいのは `diorama/geometry/`、`data/demo/SyntheticCity.kt`、テスト（`src/test/`）。`data/model/` の型は T1 のまま使い、変えない。SceneCore（`androidx.xr.*`）は**このタスクでは使わない**（T4 で受け渡す）。

## 目的

OSM の `MapFeatures` から、ホロテーブルに載せる立体（三角形と頂点の色）を作る。SceneCore に依存しない純 Kotlin にして、JVM でテストし、ソフトウェア描画の PNG で見た目を確かめられるようにする。**見せる（SF 全開）ことが最優先。** UI.md §3 の見た目を形にすること。

## 座標

- テーブルのローカル座標（メートル）: 原点はテーブルの中心の地面、**+X 右、+Y 上、−Z 奥**（ユーザーは +Z 側に立って −Z の方を見る）
- `DioramaView(center: LatLng, radiusMeters: Double, rotationDegrees: Double, tableRadius: Double = 0.40)`。`rotationDegrees` は「テーブルの奥（−Z）が向く方位」（0 = 北が奥、90 = 東が奥）
- `DioramaProjection`: ENU（中心が原点）→ テーブル。θ = rotationDegrees、s = tableRadius / radiusMeters として
  - `e' = e·cosθ − n·sinθ`、`n' = e·sinθ + n·cosθ`、`x = e'·s`、`z = −n'·s`
  - 確かめ: θ = 90 のとき、真東の点は −Z（奥）に来る
- 縦の倍率（PLAN.md §3.1）: 半径 150m → 1.0、300m → 1.6、600m → 2.4（間は線形補間）。テーブルの上の建物の高さは 0.30m で頭打ち

## やること

### 1. メッシュの部品（`diorama/geometry/MeshData.kt`、`MeshBuilder.kt`）

```kotlin
class MeshData(
    val positions: FloatArray,  // xyz
    val colors: FloatArray,     // rgba（0..1、頂点ごと）
    val indices: IntArray,      // 三角形
) { val vertexCount: Int; val triangleCount: Int; fun bounds(): Bounds3 }
```

- `MeshBuilder`: 三角形、四角形、多角形の塗り（`PolygonMath` の耳切り法）、押し出し、**帯**（折れ線を幅のある三角形の帯にする。地面に寝かせる帯と、縦の線を見せるための十字の帯）、**にじみの帯**（3列の頂点で、中央が色・両端が透明。UI.md §1）、破線の帯
- 帯のつなぎ目は、角で隙間や大きな飛び出しが出ないようにする（マイターの長さに上限）

### 2. 多角形の計算（`PolygonMath.kt`）

- 向きをそろえる（反時計回り）、重複点を除く、Douglas–Peucker の間引き、耳切り法（凹多角形。失敗したら扇形の三角形に戻す）、面積と重心、点が中にあるか
- 円での切り取り: 線分を円で切る（道路・線路・格子）。多角形は、円を 64 角形にして Sutherland–Hodgman で切る（水面・公園）

### 3. 層を作る（`DioramaGeometryBuilder.kt`）

`fun build(features: MapFeatures, pois: List<Poi>, view: DioramaView, budget: GeometryBudget = GeometryBudget.DEFAULT): DioramaGeometry`

`DioramaGeometry` に、SceneCore で別々のエンティティにする単位で入れる:

| 名前 | 中身（見た目は UI.md §3） | 地図と動くか |
|---|---|---|
| `buildingFaces[0..5]` | 建物の壁（下 6% → 上 28% の縦のグラデーション）と屋上の面。**中心からの距離で 6 つの輪に分ける**（せり上がりの演出で、輪ごとに縦のスケールを変えるため。各輪の原点は地面） | 動く |
| `buildingEdges[0..5]` | 屋上の輪郭（`core`、2mm、にじみ付き）と、高い建物の角の縦線（十字の帯）。輪の分け方は壁と同じ | 動く |
| `roads` / `rails` / `water` / `parks` | UI.md §3.3 | 動く |
| `grid` | 50m ごとの格子 | 動く |
| `pins` | `PinGeometry` のリスト（下の §4） | 動く |

- 建物の高さ: `heightMeters` → `levels × 3.2` → 分からなければ ID から決まる 8〜14m（毎回同じ値になるように）。`minHeightMeters` があれば下を浮かせる
- 縁の建物: 中心が 0.85R〜R の建物は、色の不透明度に 1.0 → 0.2 の係数を掛ける。中心が R より外の建物は入れない
- 実際の高さ 100m 以上の建物は、屋上の輪郭を `#F4FDFF` に
- **予算（PLAN.md §9）**: 建物 45,000・道路など 15,000・ピン 5,000 三角形まで。超えるときは「面積 × 高さ」の小さい建物から省く。輪郭が 12 点を超える建物は 0.6m で間引く。半径 600m では面積 20m² 未満の建物と PATH の道路を省く
- `DioramaGeometry.stats`: 層ごとの三角形の数、省いた建物の数、作るのにかかった時間

### 4. ピン（`PinMesher.kt`）

- テーブルの範囲にある POI の重要度の上位 24 個と、`category = USER` の全部
- `PinGeometry(id, base: Vec3, head: Vec3, color, stemMesh, headMesh, labelAnchor)`:
  - `base`: POI に `buildingId` があり、その建物を描いていれば屋上の高さ、なければ地面（+1mm）
  - `head = base + (0, 0.05, 0)`
  - `stemMesh`（テーブルの座標）: 根元の小さな円（半径 1cm の輪の帯）と光の柱（太さ 1.2mm の十字の帯、下 15% → 上 80%）
  - `headMesh`（**原点が頭の中心**。T4 でエンティティごとに回すため）: 正八面体（半径 9mm、面の不透明度 45%、上の面ほど明るく）
  - 色は UI.md §3.4
- 選んだピンの表示（色の変更や波紋）は T4 で材質とエンティティで行うので、ここでは作らない

### 5. 地図に依存しない土台（`BaseMesher.kt`）

一度だけ作る。中心が原点:
- `rim`（外周の円、`core` 90%、2.5mm、にじみ付き）、`ticks`（5° ごと・30° ごとの目盛り）、`northMarker`（`magenta` の三角。地図の回転に合わせて T4 で回す）、`distanceRings`（1/3R と 2/3R）、`outerDash`（R + 3cm、24 分割の破線）、`sweep`（30° の扇。先端の縁が明るく、後ろへ透明。地面 +1mm）、`projector`（縁から下へ 0.12m の縦の線 36 本、下ほど透明）、`loadingArc`（外周の外の 30° の弧、`amber`）、`currentLocation`（`green` の円と向きの三角。原点が中心）、`ripple`（波紋用の輪。T4 でスケールを変えて広げる）

### 6. 合成の街（`data/demo/SyntheticCity.kt`）

- 乱数の種で決まる街を、指定の中心のまわりに作る: 100m ごとの格子の道路（MAJOR と MINOR）、区画ごとに箱や L 字の建物（高さ 6〜120m、いくつかは高さ無しで階数だけ）、線路 1 本、川 1 本、公園 1 つ、POI（塔・駅・寺社・博物館・名前のある高い建物）
- `fun generate(center: LatLng, radiusMeters: Double, seed: Long, density: Density = NORMAL): Pair<MapFeatures, List<Poi>>`。`DENSE` は建物 5,000 件以上（予算のテスト用）

### 7. プレビュー描画（テスト用、`src/test/.../preview/PreviewRenderer.kt`）

- ソフトウェアのラスタライザ: カメラ（目の位置、注視点、縦の画角 45°）で三角形を透視投影し、頂点の色を補間して**加法で重ねる**（`dst.rgb += src.rgb × src.a`、背景は黒。AURA の見え方に近い）。深度の判定はしない（半透明のホログラムなので）。`javax.imageio` で PNG を書く
- 画像 1600 × 1000。描くものは `(MeshData, 4×4 の変換)` のリスト
- テスト `DioramaPreviewTest`（`@Test` で PNG を書くだけ。失敗にはしない）で、次を `build/previews/` に出す:
  1. `holo-300m.png`: 合成の街を半径 300m で。目は「テーブルの中心から手前 0.95m・上 0.50m」、注視点はテーブルの中心。土台・建物・道路・ピンを全部
  2. `holo-600m.png`: 同じく半径 600m
  3. `holo-150m.png`: 半径 150m
  4. `holo-top.png`: 真上から
  5. `holo-rise.png`: せり上がりの途中（輪 0〜2 は縦のスケール 1、輪 3 は 0.5、輪 4〜5 は 0）
- **自分で PNG を開いて見た目を確かめ、UI.md の SF のホログラムに見えるように色・太さ・密度を調整すること。** 地図が線と光で見え、建物が立体に見え、ピンが目立つこと。白く飛んだ大きな面ができないこと

## 受け入れ条件

- `./gradlew testDebugUnitTest` と `assembleDebug` が通る
- 単体テスト:
  - 投影（θ = 0 / 90 / 180、縮尺）、縦の倍率と 0.30m の頭打ち
  - 耳切り法（凹多角形の面積が保たれる）、円での切り取り、間引き
  - すべての頂点がテーブルの範囲（土台を除き、半径 R + 1cm 以内、高さ 0〜0.30m + ピン）に入ること
  - `DENSE` の合成の街で、各層の三角形が予算以内に収まり、省いた建物が面積×高さの小さい順であること
  - 輪の分け方（中心からの距離）
  - 同じ入力から同じ形ができること（決定的）
  - 作る時間: `DENSE` で JVM 上 400ms 以内（目安。端末では T4 で測る）
- `build/previews/` の 5 枚が出る。最終報告に、それぞれの見た目の説明と、調整したことを書く
- 実機は使わない
