# T5: 実空間ピンの中身（北の向き・高さ・投影・間引き・ロックオン）

まず [README.md](README.md) の共通ルール、[AGENTS.md](../../AGENTS.md)、[PLAN.md](../PLAN.md) §4・§6・§8、[UI.md](../UI.md) §4 を読むこと。

**このタスクは T4（ホロテーブル）と別のワークツリーで並行して進む。** 触ってよいのは `heading/`、`ar/`（`ar/scene/` と `ar/ui/` は除く。表示は T6）、`AppContainer` への登録、テスト。`diorama/`・`ui/`・`MainActivity` には触らない。

## 目的

実空間ピンを「どこに、どの大きさで、どれを出すか」を決める部分を、純 Kotlin で作ってテストする（SceneCore への受け渡しは T6）。ARCore に依存する VPS だけは Android のコードになる。

## やること

### 1. 北の向き（`heading/`）

[aura-walk-info](https://github.com/yamichi77/aura-walk-info)（ローカルでは `../aura-walk-info`）から移植する（移植元をコメントに残す。テストも移植する）:
- `heading/HeadingEstimator.kt`（T29 の方式: 歩いている間の「GPS の進行方向 − 頭の yaw」を集めて北の向きと不確かさを出す）と、それが使う `HeadingAxes`・`NorthEstimate` など
- `geospatial/VpsTracking.kt`（Geospatial。利用の同意、使えるかの問い合わせ、精度の判定）。同意は `AppSettings` に保存する（T1 で項目がある）

新しく作る:
- `ManualAlignment`:
  - **目印で合わせる**: `fun alignToLandmark(headYawDegrees: Double, from: LatLng, landmark: LatLng): NorthEstimate` — そのときの頭の正面（yaw）が目印の方位を向いている、として北の向きを決める。`HeadingAxes` の符号（`YAW_TO_CLOCKWISE = -1` など）は walk-info の実測値に合わせる。不確かさは 3°
  - **回して合わせる**: `fun rotate(current: NorthEstimate, deltaDegrees: Double): NorthEstimate`
  - 頭の追跡が 1 秒以上途切れたら無効にする（`invalidate()`）
- `NorthResolver`: VPS（方位の精度 10° 以内）→ 手動 → 歩行の推定（不確かさ 15° 以内）の順に選び、`StateFlow<NorthStatus>`（T1 の型。出どころと不確かさ）と、使う `NorthEstimate?` を出す。デモのモード（T1 の `--es demo tokyo`）では「起動時の頭の yaw が北」とする（ドックに `方位 デモ` と出せるように出どころを `DEMO` にする。`NorthStatus` に足してよい）

### 2. 高さ（`ar/ElevationModel.kt`）

PLAN.md §6.3 のとおり:
- 目の高さ = VPS の高度（あれば）→ 自分の地面の標高（T2 の `ElevationRepository` を使う。T2 と並行なので、この中では `fun interface GroundElevation { suspend fun at(p: LatLng): Double? }` を受け、`AppContainer` で T2 のものにつなぐのは T6 でよい）+ 1.6m + 床の高さ（設定）→ どちらも無ければ GPS の海抜高度（`Location.mslAltitudeMeters`）→ それも無ければ「相手の地面と同じ」
- 相手の頂上 = 相手の地面の標高（無ければ `Poi.groundElevationMeters`、無ければ自分の地面）+ `Poi.heightMeters`（無ければ種類ごとの既定。PLAN.md §6.3）
- ピンの頭 = 相手の頂上 + 6m
- 結果に「どの値を使ったか」（`ElevationSource`: VPS / DEM / GPS / NONE）を入れる（ドックと情報カードに出すため）

### 3. 投影（`ar/ArProjection.kt`）

`fun place(pois: List<Poi>, fix: ArFix): List<ArPinPlacement>`（`ArFix` = 現在地、目の位置（perception space）、北の向き、高さの情報）

- 水平: `GeoMath.toEnu` → 北の向きで perception space に回す（walk-info の `spatial/SpatialMarkModel.kt` の `GpsSpatialProjector` / `directionInPerception` と同じ式・同じ符号）
- 仰角 = atan2(頭の高さの差, 水平距離)。35° を超えたら 35° にして `elevationClamped = true`
- **置く距離**: 水平距離が 30m 以下なら本当の位置。30m より遠ければ、同じ方位・同じ仰角のまま、目からの距離 30m の位置に置く（`renderDistance`）
- 見かけの大きさ: 頭が視角 2.2° になるパネルの実寸 `= 2 · renderDistance · tan(1.1°)` を基準に、札の全体の大きさを返す（札の絵の比率は T6 で決めるので、ここでは「頭の視角 2.2° に当たる長さ」を返す）
- 2km より遠い POI と、50m より近い建物の POI（足元すぎて方向が定まらない）は除く。ただし塔（`TOWER`）と高さ 150m 以上のものは 10km まで残す（PLAN.md §4.1）。自分のピンと取り込んだピンは距離の上限・下限なし
- `ArPinPlacement(id, poi, trueDistanceMeters, bearingDegrees, elevationDegrees, elevationClamped, position: Vec3, headSizeMeters, uncertaintyDegrees, elevationSource)`

### 4. 間引き（`ar/PinDeclutter.kt`）

- スコア = 重要度 ÷（1 + 距離 / 800m）。自分のピン +1.0、選んだピン +2.0
- スコアの高い順に、方位 5° 以内かつ仰角 4° 以内に、すでに残したピンがあれば「点」にする。残すのは最大 16 個
- 結果: `visible`（札で出す）、`dots`（点だけ）

### 5. ロックオン（`ar/LockOn.kt`）

- 頭の正面の向き（perception space の単位ベクトル）と、`visible` の位置から、角度がいちばん小さいピンを選ぶ。4° 以内で選び、選んだものは 5.5° を超えるまで外さない（ちらつき防止）
- 照準の判定（方位合わせ用）: 「頭の正面と目印の方向の角度」も返す

### 6. 安全のフィルタ（`ar/ArSafety.kt`、PLAN.md §8）

- 高速移動 → 何も出さない。頭の追跡が途切れた・北の向きが無い → 何も出さない（理由を返す）
- 歩行中 → 頭の正面から左右 ±12° かつ仰角 +3° より下にあるピンは不透明度 30%・札の文字なし
- 結果は `ArPinVisual(placement, opacity, showLabel, isLocked, isSelected, style)`（`style` は色の種類と、不確かさ 10° 超なら破線）

### 7. 方位帯のモデル（`ar/CompassBandModel.kt`、UI.md §4.4）

- 頭の yaw と北の向きから、左右 ±28° に入る 15° ごとの目盛り・東西南北の文字・ピンの印の、帯の上の横の位置（−1..1）を出す。視野の外のピンは左右の数
- walk-info の `ui/hud/SkyBandModel.kt` を参考にする

### 8. 方位合わせの候補（`ar/CalibrationCandidates.kt`）

- 100m〜1.5km にある、重要度 0.6 以上か高さ 60m 以上のピンから、スコア（重要度・高さ・近さ）の上位 5 つ。方位が 20° 以内に重なるものは片方にする

## 受け入れ条件

- `./gradlew testDebugUnitTest` と `assembleDebug` が通る
- 単体テスト（場所は東京駅・東京タワー・スカイツリーなど公共の場所の緯度経度で）:
  - 移植したテスト（`HeadingEstimatorTest`、`VpsTrackingTest` の該当分）
  - 目印で合わせると、その目印が頭の正面に来ること（北の向きを使って投影し直して、正面の向きとの角度が 0.5° 以内）。yaw を変えても成り立つこと
  - `NorthResolver` の優先順位と、手動の無効化、デモの北
  - 高さ: 標高・建物の高さ・既定値・床の高さ・VPS の優先、`ElevationSource`
  - 投影: 方位と距離、30m への置き換えで方位と仰角が変わらないこと、35° の頭打ち、2km と 50m の除外、頭の大きさ
  - 間引き: 16 個の上限、重なりが点になること、スコアの順
  - ロックオン: 4° で入り 5.5° まで外れない
  - 安全: 高速・追跡なし・北なし・歩行中の中央
  - 方位帯: 目印の位置、視野の外の数、北の向きを回したときの動き
- 実機は使わない
