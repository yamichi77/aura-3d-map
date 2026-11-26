# T13: AR の HUD のパネル（情報カード・方位帯・方位合わせ・照準）が実機で表示されない

まず [README.md](README.md) の共通ルールを読むこと。**このタスクでは実機（AURA）を使ってよい。** ユーザーはグラスをかけて待っていることがある（最後にユーザーが目で確かめる）。起動の前に `topResumedActivity` を確かめる。

## 受け入れで分かったこと（2026-11-26 22:43、装着）

- AR の東京駅のデモ（`--es demo tokyo --es startMode ar`）で、スカイツリーの札を狙ってつまむと、受け皿（T12 の `CatchMesh`）で選ばれた（`catch action=UP angleToNearest=2.89 selected=osm:way:288269147 pinch=true`、ログ `build/device-check/s5c/logcat.txt`）。`ArSession.choose()` → `selection` → `refresh()` → `ArHudState.selected` まではコードの上でつながっている
- **それでも右側（右 21°・下 3°）に情報カードが出ない。視界の上端の方位帯（`CompassBand`）も見えていない**（ユーザー確認）。いつも出ているドック（`ModeDock`）と、HOLO の情報カード（`HoloCardPanel`、別の作り）は見えている
- 見えないものは、どれも `ui/hud/SpatialHud.kt` の `Panel(...)`（`SceneCoreEntity(factory = { Entity.create(...).apply { setEnabled(false) } }, modifier = placement, update = { setEnabled(enabled) }) { SpatialPanel(width/height) }`）で出している。ドックは `SpatialPanel(HudPlacement.modifier(...).width().height())` で、配置の `SubspaceModifier` を `SpatialPanel` 自体に付けている
- 参考: walk-info の `ui/hud/HudScene.kt` の 385〜400 行あたりは、`SceneCoreEntity` を使いつつ、`SubspaceModifier` に `.scale()`・`.alpha()` を付けて出し入れしている

## やること

1. 原因を実機で確かめる: `Panel` のエンティティ（と中の `SpatialPanel`）の、`ActivitySpace` での位置と向き、`isEnabled`、大きさを、出したときにログに出し、頭の姿勢と比べて「視界のどこにあるか（左右・上下の角度と距離）」を計算して出す（`Aura3dHud panel=<名前> yaw=… pitch=… distance=… enabled=…`）。ドックも同じ計算で出し、比べる
2. 直す: ドックと同じく、配置の `SubspaceModifier`（`HudPlacement.modifier`）を `SpatialPanel` に直接付ける形にする。出し入れは、パネルを作り直さずに済むよう `SubspaceModifier.alpha(0f/1f)` などで行い、隠している間は入力を受けないようにする（または、出すときだけ組み立てる。そのときの止まりの時間をログに出す）。`Panel(...)` を使っている、AR のカード・方位帯・方位合わせ・照準をすべて直す
3. 実機で、同じ計算で 4 つのパネルが意図した角度（カード 右 21°・下 3°、方位帯 上 16.5°、方位合わせ 左 22°・上 2°、照準 正面）の ±2° 以内・距離 1.5m 前後にあることをログで確かめる。デバッグ用に、起動オプション `--ez hudPanelProbe true` で、4 つのパネルを全部 10 秒間出す診断を足す（ユーザーが目で見る用）
4. ほかに同じ `Panel` の作りが無いか探して、あれば同じく直す

## 受け入れ条件

- `./gradlew testDebugUnitTest` と `assembleDebug` が通る
- 実機のログで、4 つのパネルが意図した角度と距離にある
- 最終報告に、原因（ログの数字）と直し方、ユーザーが `hudPanelProbe` で確かめる手順（何がどこに見えるはずか）を書く
