# T4a: ホロテーブルのシーン（描画・置き方・演出・自己診断）

まず [README.md](README.md) の共通ルール、[AGENTS.md](../../AGENTS.md)、[PLAN.md](../PLAN.md) §1・§3・§8・§9、[UI.md](../UI.md) §3・§5 を読むこと。T3 の `diorama/geometry/` と T2 の `data/` がマージ済みの前提。

**このタスクは T5（実空間ピンの中身）と並行して進む。** `heading/` と `ar/` には触らない。操作（つまむ・動かす・ピンを選ぶ・操作盤・情報カード）は次の T4b で作るので、このタスクでは作らない。

## 目的

T3 の形状を SceneCore に渡して、AURA の空間にホロテーブルを本物の立体として浮かべ、SF の演出を動かす。実機でしか分からないこと（頂点の色が効くか、描画の負荷）を確かめる自己診断を作る。

## やること

### 1. メッシュの受け渡し（`diorama/scene/MeshLayerEntity.kt`）

- T3 の `MeshData`（位置・頂点の色 RGBA・インデックス）から `MeshBuffer` → `CustomMesh` → `MeshEntity` を作る。材質は `KhronosUnlitMaterial`（`AlphaMode.BLEND`）。頂点属性は `POSITION`（FLOAT3）と `COLOR`（FLOAT4）
- 作り直し: 中身が変わったら、新しいメッシュを作ってから古いエンティティを外す（ちらつかないように）。容量が足りていれば `updateVertexData` で上書きしてよい
- **頂点の色が効かない場合の逃げ道**: `useVertexColors = false` のときは、層ごとの代表色（`MeshData` から平均をとるか、T3 の層の色）を材質の色にする。どちらにするかは自己診断の結果で決めるので、起動オプション `--ez vertexColors false` で切り替えられるようにする
- 参考: walk-info の `spatial/SpatialMarkMesh.kt`（`MeshBuffer.createDynamic`、`CustomMesh.BuilderFromMeshBuffer`、境界の設定）
- **walk-info の教訓（T30）**: 描画資源（材質・メッシュ）を Activity の終了時に `close()` すると `SIGBUS` が出た。エンティティの `dispose()` だけにし、材質とメッシュは閉じない

### 2. 置き方（`diorama/scene/TablePlacement.kt`）

- PLAN.md §3.1: 頭の位置から水平の正面に 0.95m、目線から 0.50m 下。yaw だけを頭に合わせる
- 頭の姿勢は T1 の `HeadPoseSource`。空間への固定は、walk-info の `spatial/SpatialMarks.kt` のやり方（目の位置にアンカーを作り `AnchorSpace` の子にする。アンカーが使えなければ `ActivitySpace`）にそろえる
- 頭の追跡がまだ無いときは、追跡が始まるまで最長 2 秒待ち、それでも無ければ `ActivitySpace` の既定の位置（正面 0.95m・下 0.50m）に置く
- `fun recenter()`（呼び戻す）で置き直す

### 3. シーン（`diorama/scene/HoloTableScene.kt`）

エンティティの木:
```
tableRoot（置き方の姿勢）
├── base（土台: rim を 12 分割したもの・ticks・distanceRings・projector）
├── northGroup（northMarker。地図の回転で回す）
├── outerDash（回る） / sweep（回る） / loadingArc（読み込み中だけ回る）
├── contentRoot（地図と一緒に動くもの。T4b のドラッグで位置をずらす）
│   ├── buildingFaces[0..5] / buildingEdges[0..5]（輪ごと。縦のスケールでせり上がり）
│   ├── roads / rails / water / parks / grid
│   └── pins[i]: stem + head（head は自分の位置を中心に回る）
├── currentLocation（現在地。姿勢だけ更新）
└── ripples（波紋。プール）
```
- 形状の作り直しは `Dispatchers.Default` で T3 の `DioramaGeometryBuilder` を呼び、メインスレッドでは受け渡しだけ（PLAN.md §9 の予算: 1 層 8ms 以内）
- データは T2 の `MapAreaRepository`。中心は、デモのモードならデモの地点、そうでなければ現在地（5 秒以内に位置が無ければ最後の位置、それも無ければデモの地点にして状態の行に `NO FIX`）
- 半径（150/300/600m）・回転・中心は `HoloViewState`（T4b の操作で変わる）。このタスクでは起動オプションで変えられればよい（`--ei holoRadius 300`、`--ef holoRotation 0`）
- 現在地の印: 位置が範囲内なら、テーブルの上の位置に置く（姿勢だけ更新）
- 移動状態（PLAN.md §8）: 歩行中は `tableRoot` の不透明度 35%、高速移動では `setEnabled(false)` ですぐ隠す（演出の途中でも打ち切る）

### 4. 演出（`diorama/scene/HoloAnimator.kt`、UI.md §5）

- 1 本のフレームのループ（`withFrameNanos` か `Choreographer`）で、姿勢・スケール・不透明度だけを変える。メッシュは作り直さない
- 常に動くもの: 掃引（8 秒で1周）、外側の破線（40 秒で1周）、ピンの頭（6 秒で1回転、±3mm・2.5 秒で上下。ピンごとに位相をずらす）、読み込み中の弧（1.2 秒で1周）、現在地の波紋
- 現れる: rim の 12 分割を順に出す（0.5 秒）→ 目盛りと格子のフェードイン（0.3 秒）→ 輪 0〜5 の縦のスケール 0 → 1（各 0.4 秒、0.12 秒ずつずらす、ease-out）→ ピンが 6cm 上から落ちて波紋。合計約 1.8 秒
- 消える: 輪 5 → 0 の順に沈む・rim が縮む（約 0.6 秒）
- 半径の切り替え: 沈む（0.25 秒）→ 作り直し → せり上がる（0.5 秒）
- 高速移動になったら打ち切って隠す

### 5. モードとの結びつけ

- `AppMode.HOLO` でテーブルを出し（現れる演出）、`AR` で消す（消える演出のあと `setEnabled(false)`）。T1 の仮の文字 `HOLO MODE` は消す
- モードドックはそのまま

### 6. 自己診断（デバッグビルド、`diagnostics/`）

**`--es mode meshprobe`**（描画の能力を確かめる。結果は `Log.i("Aura3dProbe", ...)`）:
1. 頂点の色: 正面 1.2m に 2 枚の四角を並べる。左は頂点の色（左端 赤 → 右端 緑のグラデーション、材質の色は白）、右は材質の色だけ（青）。ログに `meshprobe vertexColor created=...`。グラデーションが見えるかはユーザーが見る（手順を最終報告に書く）
2. 負荷: 70,000 三角形の格子のメッシュを正面に置き、10 秒間フレームを測る（T1 の `FrameStats`）。`meshprobe stress triangles=70000 p50=… p95=… max=… PASS/FAIL`（p95 ≤ 14ms で PASS）
3. 作り直しの時間: 1 万三角形のメッシュを 20 回作り直し、メインスレッドの時間の中央値と最大
4. `InteractableComponent`: 小さな立方体の `MeshEntity` に付け、届いた入力をログに出す（`meshprobe interactable action=… origin=… direction=…`）。つまんで確かめるのはユーザー
5. 30 秒で終わり、`meshprobe done` と集計

**`--es mode holotest`**（ホロテーブルを自動で動かして測る）:
- デモのデータ（無ければ合成の街）で、現れる → 半径 300 → 600 → 150 → 300 → 回転 90° → 中心を 100m ずつ 4 回ずらす → 消える、を自動で行う
- 各段階で `holotest step=<名前> build=<ms> upload=<ms> triangles=<数> skippedBuildings=<数> frameP95=<ms> frameMax=<ms>` を出し、PLAN.md §9 の予算で PASS/FAIL
- 最後に `holotest done pass=<n> fail=<n>`

### 7. プレビュー（JVM テスト）

- T3 の `PreviewRenderer` で、デモのデータ（東京駅）の `holo-demo-tokyo-300m.png` と `holo-demo-tokyo-600m.png` を `build/previews/` に出す。自分で開いて、建物の密度と見た目を確かめる（必要なら T3 の色・太さ・予算を調整してよい）
- **建物の数について（オーケストレーターの指摘）**: T3 では 1 棟あたり約 50 三角形（主に屋上の輪郭のにじみと角の縦線）で、合成の密な街では 7,810 棟中 872 棟しか描けなかった。東京のデモで街がまばらに見える場合は、三角形の予算（PLAN.md §9）は変えずに、小さい・低い建物のにじみと角の縦線を省く（重要な建物と高い建物だけに付ける）などで 1 棟あたりの三角形を減らし、描ける棟数を増やす。目安は半径 300m で範囲内の建物の 8 割以上。調整の前後の棟数を最終報告に書く

## 受け入れ条件

- `./gradlew testDebugUnitTest` と `assembleDebug` が通る
- 単体テスト: 置き方の計算（頭の姿勢 → テーブルの姿勢。yaw だけ合わせること）、演出の時間の関数（各時刻の輪のスケール・rim の分割の表示・ピンの落下）、移動状態での不透明度と非表示、`MeshData` → バイト列の詰め方（頂点数・ストライド・色の並び）
- Robolectric は SceneCore を動かせないので、SceneCore に触る部分は薄くし、計算は純 Kotlin に分ける
- `build/previews/` の東京のプレビュー 2 枚
- 実機は使わない（自己診断は T7 で実機で走らせる）。ただし `adb install` までは試してよい（起動はしない）

## 最終報告

README の形式で。「ユーザーに確認してほしいこと」に、`meshprobe` で見てほしいこと（頂点の色のグラデーション、立方体をつまんだときのログ）を、手順と所要時間つきで書く。
