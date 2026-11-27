# AGENTS.md

XREAL AURA（Android XR の有線XRグラス）向けの 3D マップアプリ。2つのモードを切り替えて使う。

- **ホロマップ（HOLO）**: SF 映画のホログラムのテーブルのように、街のジオラマを目の前に浮かべる。ピンをつまむと情報が出る。つまんで動かすと別の場所を見られる。ジオラマにピンを立てると、現実の空間のその場所にもピンが立つ
- **実空間ピン（AR）**: 現実の空間の、建物があるおおよその方向と高さにピンを立てる。つまむと情報が出る

## 進め方

- ユーザーとのやり取りは日本語で行う
- オーケストレーターは Opus、実装は Sol（Codex CLI の `codex exec -m gpt-6.2-sol`）。指示書は `docs/tasks/`
- 計画は [docs/PLAN.md](docs/PLAN.md) を正とする。見た目は [docs/UI.md](docs/UI.md) に従う
- 参考にする既存アプリ: [aura-walk-info](https://github.com/yamichi77/aura-walk-info)（同じ端末向けの徒歩 HUD。ローカルではこのリポジトリと同じフォルダーに `../aura-walk-info` として置く。実機で確かめた知見が `docs/device-capabilities.md` にある）。そこから移植したコードには、移植元のファイル名をコメントで残す
- **PLAN.md §8（安全）の数値とルールを変える場合は、ユーザーに確認してから変える**
- ドキュメントに書かれていない挙動（回転の符号、入力イベントの種類、描画できるかなど）は推測で決めない。実機で確かめ、`docs/device-capabilities.md` に記録する

## 技術

- Kotlin / Jetpack Compose for XR / Jetpack XR SceneCore（`CustomMesh` / `MeshEntity` / `PanelEntity`）/ ARCore for Jetpack XR、単一モジュール、手動 DI
- 地図のデータは OpenStreetMap（形状は OpenFreeMap のベクトルタイル、ピンの情報は Overpass API）、地形の高さは国土地理院の標高タイル。Google Maps SDK と有料の 3D タイルは使わない。ほかのデータに変える場合はユーザーに確認する
- 依存バージョンは `gradle/libs.versions.toml` で固定する。実験的 API には `@OptIn` を明記する

## 秘密情報と個人情報

- GitHub で public に公開できる状態で管理する
- API キーや署名鍵は `local.properties` などの .gitignore 済みのファイルに置き、コミットしない
- テスト用の位置データは合成データか公共の場所（駅前の広場など）のものを使う。自宅周辺の実際の位置ログはコミットしない
- コミット前に betterleaks が pre-commit フックで走る。`--no-verify` で回避しない
- 外部 API（Overpass・国土地理院・Wikipedia）へ送るのは座標の範囲と施設名だけ。User-Agent に個人の情報を入れない
