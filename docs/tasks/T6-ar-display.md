# T6: 実空間ピンの表示（札・ロックオン・情報カード・方位帯・方位合わせ・HOLO 中の実空間ピン・切り替えの演出）

まず [README.md](README.md) の共通ルール、[AGENTS.md](../../AGENTS.md)、[PLAN.md](../PLAN.md) §4・§5.3・§5.4・§6・§8・§9、[UI.md](../UI.md) §2・§4・§5 を読むこと。T4b（ホロテーブルの操作）と T5（実空間ピンの中身）がマージ済みの前提。

## 目的

T5 の計算結果を、AURA の空間に実空間ピンとして出し、つまむと情報が出るようにする。HOLO でピンを立てると、現実の方向にもピンが立つ。

## やること

### 1. つなぎ込み（`AppContainer`、`ar/ArPipeline.kt`）

- T2 の `PoiAreaRepository`（2km + 遠くの 10km）と `PinCatalog`、`ElevationRepository`（T5 の `GroundElevation` につなぐ）、T5 の `NorthResolver`・`ElevationModel`・`ArProjection`・`PinDeclutter`・`ArSafety` を1本の流れにする
- 投影と間引きは、位置が 5m 以上動いた・北の向きが 1° 以上変わった・ピンの一覧が変わった・選んだピンが変わったときだけ（最大 2Hz、`Dispatchers.Default`）。ロックオンは頭の姿勢から 30Hz
- AR のときは全部のピン。HOLO のときは「実空間ピン ON」のピン（自分のピン・取り込み・OSM で ON にした最大 3 つ）だけ
- T5 から引き継いだこと: 位置の `Location.mslAltitudeMeters`（GPS の海抜高度）を `ElevationModel` に渡す。T5 の `NorthSource.DEMO` に合わせて T1 の `NorthStatus` に `Demo` を足し、ドックに `方位 デモ` を出す（今はデモのときも `Unset` になっている）

### 2. ピンの札（`ar/scene/ArPinLayer.kt`、`ar/scene/PinBillboardPanel.kt`、UI.md §4.1・§4.2）

- `PanelEntity` を 16 枚、最初に作って隠しておく（プール。1 フレームに 1 枚ずつ作ると止まりが小さい。walk-info の T34b の教訓）。空間への固定は walk-info の `spatial/SpatialMarks.kt` と同じく、目の位置のアンカー（`AnchorSpace`）の子にする
- 札の絵は Compose の Canvas（面を塗らない）: 菱形の頭と中心の点、下へ伸びる柱、右に名前と `1.2 km ・ ▲333 m`。ロックオン中は四隅の括弧と `つまむ: 情報`。不確かさが 10° を超えるときは破線と `±15°`。T5 の `ArPinVisual` の不透明度と札の有無に従う
- パネルの実寸は T5 の `headSizeMeters` から決め、yaw だけ目の方へ向ける（30Hz まで）
- 札をつまむと選ぶ（`clickable`）
- 間引かれたピン（`dots`）は、小さな菱形を並べた 1 つの `MeshEntity`（T3 の `MeshBuilder`、2Hz まで作り直し）
- 出る・消えるは 300ms のフェード。高速移動ではすぐ隠す

### 3. 受け皿（`ar/scene/CatchPanel.kt`）

- 頭に追従する、何も描かない透明のパネルを、ピンより奥（40m）に、視野を覆う大きさで置く（画素は小さく、例えば 640 × 400）。つまむと、ロックオン中のピンを選ぶ
- 方位合わせの「回して合わせる」では、このパネルの左右のドラッグで北の向きを回す（画面の幅 = 60°）
- **40m のパネルが入力を受けられるかは未確認**。`--ef catchDistance 3` で 3m に置けるようにする（3m のときは札を直接つまめなくなるので、ロックオンだけで選ぶ）

### 4. AR の情報カード（UI.md §4.3）

- 頭に追従する `SpatialPanel`、右 21°・下 3°・1.5m、0.45m × 0.36m。T4b の共通の `InfoCard` を使う
- 停止中は 30 秒、歩行中は 10 秒、操作が無ければ閉じる（操作で数え直し）。高速移動ですぐ閉じる
- ボタン: `ホロで見る`（HOLO に切り替えて、そのピンを中心に・選んだ状態にする）、`実空間ピン ON/OFF`（自分のピンなど）、`閉じる`

### 5. 方位帯（`ar/ui/CompassBand.kt`、UI.md §4.4）

- 頭に追従する横長の透明パネル 1 枚（上 14°〜19°、左右 ±28°）。T5 の `CompassBandModel` を描く。不透明度 50% 以下
- AR のときだけ。北の向きが無いときは目盛りを出さず、`方位未設定` だけ

### 6. 方位合わせ（`ar/ui/CalibrationPanel.kt`、UI.md §4.5）

- ドックの `方位合わせ` で開く。T5 の `CalibrationCandidates` の 5 つを丸いボタンで並べる。`回して合わせる`、`やめる`
- 目印を選んだら、視野の中央に照準（直径 1.5°）を出し、`<名前> を照準に合わせて、どこかをつまむ`。つまんだら T5 の `ManualAlignment.alignToLandmark`
- 北の向きが無いときは、候補を「方向の目安なし」で距離と高さの順に出す（ユーザーは名前で探す）
- 終わったら `方位を合わせました` を 2 秒

### 7. ドック（UI.md §2）

- AR のときだけ `方位合わせ` と `床 +0m`（つまむたびに 0 → 5 → 10 → 20 → 50、`AppSettings` に保存）を足す
- 状態の行に、北の向きの出どころと不確かさ、高さの出どころ（`高度 DEM` など）

### 8. VPS の同意

- 初めて AR に入ったとき、walk-info の `ui/hud/GeospatialConsentPanel.kt` と同じく、カメラの映像を位置合わせのために Google に送ることの確認と `使う` / `使わない`。`使わない` なら VPS を動かさない

### 9. HOLO で立てたピンを現実にも（PLAN.md §5.3、UI.md §5）

- T4b の `PinPlaced` を受けたら、テーブルのピンの頭（テーブルのローカル → perception space に変換）から、その実空間ピンの位置へ、`amber` の光の筋（短い帯が 0.6 秒で飛ぶ `MeshEntity`）を飛ばし、着いたら札を量子演出で出す
- 北の向きが無いときは光の筋を出さず、操作盤に `実空間ピン: 方位未設定`

### 10. モードの切り替えの演出（UI.md §5）

- HOLO → AR: T4a の消える演出と同時に、テーブルの上のピンのうち AR にも出るものが、テーブルの位置から AR の位置へ 0.9 秒で飛ぶ（頭の結晶のメッシュを使う一時的なエンティティ、ease-in-out）。着いたら札にする
- AR → HOLO: 逆に、AR の札がテーブルのピンの位置へ吸い込まれ、テーブルが現れる
- 北の向きが無いときは飛ばさない。高速移動では打ち切る

### 11. 自己診断（`--es mode artest`）

- デモの現在地（東京駅）と、デモの北（起動時の頭の yaw = 北）で AR を開く
- ログ（`Aura3dAr`）: 出したピンの名前・方位・距離・仰角・置いた距離・頭の大きさ。東京タワー（方位 約 218°・約 3.2km）やスカイツリー（方位 約 50°台・約 5km）など、遠くから見えるものが入っているか。間引きの数、ロックオンの切り替わり、フレーム（p95・max）
- 頭を右に 90° 向けて、と案内し（ログにだけ出す）、ロックオンと方位帯がそれに合わせて動くことを数値で確かめる。結果は `artest done pass=… fail=…`
- 受け皿の距離（40m / 3m）を `--ef catchDistance` で変えて、つまんだときの入力のログ

### 12. プレビュー（JVM テスト）

- T3 の `PreviewRenderer` に、AR の見え方の簡易な描画（目から見た札の位置を円と文字の代わりの印で）を足し、`build/previews/ar-demo-tokyo-north.png`（北を向いたとき）・`ar-demo-tokyo-south.png` を出す。札の重なりと位置を自分で確かめる

## 受け入れ条件

- `./gradlew testDebugUnitTest` と `assembleDebug` が通る
- 単体テスト: つなぎ込みの更新の条件（5m・1°・一覧・選択）、HOLO のときの絞り込み（ON のものだけ、OSM は 3 つまで）、テーブル → perception space の変換（光の筋と飛ぶ演出の始点）、飛ぶ演出の時間の関数、情報カードの自動で閉じる時間、床の高さの切り替え、方位合わせの流れ（状態の遷移）
- Robolectric の Compose UI テスト: 札の絵の中身（名前・距離・高さ・不確かさ・ロックオン）、方位合わせのパネル、ドックの AR のボタンと状態の行、同意のパネル
- `build/previews/` の AR のプレビュー 2 枚
- 実機は使わない（T7 で走らせる）

## 最終報告

README の形式で。「ユーザーに確認してほしいこと」に `artest` の手順を書く。

## ついでに直すこと（オーケストレーターのレビューから）

- T4b の操作盤（`diorama/ui/ConsolePanel.kt`）で、`呼び戻す` と `現在地` の文字が丸いボタンの円からはみ出している（`build/previews/holo-console.png`）。文字は円の下に出す（UI.md §2 の「円の下に小さく文字」の作り。円の中は線のアイコン）
- 情報カードの出典の行: ベクトルタイル由来の POI（ID が `mvt:` で始まる）は `© OpenMapTiles © OpenStreetMap contributors` にする
