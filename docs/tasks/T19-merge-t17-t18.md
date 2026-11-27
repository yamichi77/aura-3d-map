# T19: T17 と T18 のマージの衝突を解消し、情報カードで新しい種類の名前を出す

まず [README.md](README.md) の共通ルールを読むこと。**main は今、`git merge --no-ff t18`（T18: 情報カードの中身を増やす）の途中で、4 つのファイルが衝突している**: `AppContainer.kt`、`ar/ArUiPlacementTest.kt`、`diorama/ui/HoloPanelsTest.kt`、`docs/PLAN.md`。T17（ピンの数を増やす）はコミット済み。実機は最後のインストールと起動の確認だけ使ってよい。

## やること

1. 衝突を解消する。両方の変更を残す。ただし T17 で AR の引き出し線（`ArLeaderLine`）を消したので、T18 の線に関するテストの変更は捨て、T18 のカードの高さ（AR 0.44m など）は残す。`docs/PLAN.md` は両方の記述を残して、矛盾が無いようにまとめる
2. T17 は、`InfoCard.kt` に触れなかったため、新しい種類（飲食・買物・宿泊・公共・Wikipedia の名所。`NearbyPoiCategory`）を情報カードで「その他」「ランドマーク」と出している。T18 がマージされたので、`InfoCard` で新しい種類の名前（`飲食`・`買物`・`宿泊`・`公共施設`・`Wikipedia の名所` など）を出すように直す。種類の色の印もカードの見出しに付ける（T17 の色）
3. `./gradlew testDebugUnitTest assembleDebug` を通す。**マージのコミットはしない**（オーケストレーターがする）。`git add` で衝突を解消済みにするところまでする
4. AURA にインストールし、起動して例外が無いことを確かめる（起動の前に前面のアプリを確かめる）

## 受け入れ条件

- 衝突が残っていない（`git diff --name-only --diff-filter=U` が空）
- `./gradlew testDebugUnitTest` と `assembleDebug` が通る
- 単体テスト（Robolectric）: カードで新しい種類の名前が出る
