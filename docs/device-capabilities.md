# XREAL AURA 実機能力調査（T7）

## 接続と装着なしの確認（2026-11-26）

- **接続**。作業開始時の `adb devices -l` と `adb mdns services` に端末は出なかった。
- **実機の結果**。APK のインストール、起動と `AndroidRuntime` の例外、東京駅デモの実機読み込み、`holotest` の形状生成時間と三角形数は未計測。再開手順は [受け入れ §0](acceptance.md#0-インストールと装着なしの自己診断約3分)。
- **参考アプリで確認済みのこと**。aura-walk-info の T2・T4 では、非装着時に `mWakefulness=Asleep`、`mLastSleepReason=xr_doff` となり、表示や追跡が止まる場合があった。T20 ではワイヤレスデバッグと、APK を `adb push` して端末側の `pm install` で入れる手順が使えた。

## 実機で記録する項目

| 項目 | ログ・見る点 | T7 の結果 |
| --- | --- | --- |
| APK、起動、例外 | `pm install`、`Aura3d`、`AndroidRuntime` | 未計測 |
| 東京駅デモの形状 | `Aura3dProbe` の `holotest step=`。作成時間（ms）、三角形数、各層の更新時間 | 未計測 |
| フレーム | `frameP95`、`frameMax`。非装着の値は参考扱い | 未計測 |
| 頂点色、立方体への入力 | `meshprobe` のグラデーションを目視、`interactable action=` の有無 | 装着確認待ち |
| 水平・30°の面への入力 | `platetest` のタップ、ドラッグ、長押しの各件数 | 装着確認待ち |
| 実空間の札と頭の向き | `artest` の `pin`、`lock`、`compass`、`catch` | 装着確認待ち |
| 現在地、Overpass、VPS | 現在地モードの施設表示と `AuraGeo` の状態 | 装着確認待ち |
