# XREAL AURA 実機能力調査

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

## T9 クラッシュ修正と非装着での起動（2026-11-26）

- SceneCore 1.1.0-alpha02 の `COLOR` は `UBYTE4_NORM` を受け付ける。修正前の `FLOAT4` は `VertexAttributeDescriptor` が拒否し、`MeshLayerEntity` のクラス初期化で `ExceptionInInitializerError` になった（`build/device-check/20261126-210229-1175/log.txt`）。
- 修正版をワイヤレスデバッグで AURA にインストールし、端末の `dalvikvm` からインストール済み APK の `MeshLayerEntity` を初期化した。例外なしで `POSITION FLOAT3` と `COLOR UBYTE4_NORM` の組み合わせが通り、SceneCore の頂点ストライドは 16 バイトだった。RGBA のパッキングも確認した（`build/device-check/t9-layout-probe/log.txt`）。頂点色が無照明の素材でどう見えるかは装着確認待ち。
- 8 ビットのアルファ値では 30% を最近接に丸めると `77/255` になる。PLAN §8 の不透明度上限を維持するため、30% 以下のアルファ値は `76/255` 以下に収める。レーダー掃引面と歩行中に減光する AR の点に適用される。
- 診断の起動時は `mWakefulness=Asleep`、`mLastSleepReason=xr_doff`。`holotest` の起動後に読み取った XR の空間機能は `SpatialAudio` のみだった。`KEYCODE_WAKEUP` で一時的に `Awake` になっても、すぐ `xr_doff` の `Asleep` に戻った。
- `holotest` は `mode=holotest demo=tokyo`、`SPATIAL PASS` まで到達した。90 秒間で当該アプリの `AndroidRuntime` 例外は出ず、`holotest step=` と `holotest done` のログは出なかった。東京駅デモの形状作成時間・三角形数・アップロード時間・フレーム間隔は未計測。最終 APK のログは `build/device-check/20261126-211354-3414/log.txt`。

| 診断 | 非装着での到達点 | ログ |
| --- | --- | --- |
| `meshprobe` | `mode=meshprobe demo=tokyo`、`SPATIAL PASS`。頂点色の板・入力・負荷計測のログは未出力 | `build/device-check/20261126-210945-1874/log.txt` |
| `platetest` | `mode=platetest demo=tokyo`、`SPATIAL PASS`。`FLAT`、`TILTED` の開始・入力数は未出力 | `build/device-check/20261126-211040-2303/log.txt` |
| `artest` | `mode=artest demo=tokyo`、`SPATIAL PASS`。POI 件数・札・ロックオンのログは未出力 | `build/device-check/20261126-211133-2720/log.txt` |

3 診断とも待機時間内に当該アプリの `AndroidRuntime` 例外は出なかった。スクリプトは各診断の `done` が出ないため、`holotest` を含め終了コード 1 を返した。最終 APK でも 3 診断を起動し、それぞれ `SPATIAL PASS` とプロセスの生存を確認した（`build/device-check/t9-layout-probe/final-launches.txt`）。

## T10 ピンへの入力と地図の移動（2026-11-26）

- 修正前の装着時の `meshprobe` で、`MeshEntity` の `InteractableComponent` に `HOVER_ENTER` / `HOVER_MOVE` / `HOVER_EXIT` と `DOWN` / `MOVE` / `UP` が届いた。手のレイの原点と向きも記録された（`build/device-check/20261126-212617-490/log.txt`）。
- 修正前の装着時の `holotest` では、100mずつの4回の移動で形状生成 143.03〜170.92ms、SceneCore への受け渡し処理の合計 169.61〜179.58ms、フレームの最大間隔 69.44〜69.45ms だった（`build/device-check/20261126-212055-413/log.txt`）。
- 修正版をワイヤレスデバッグ経由でインストールした。前面は起動直前にシステムUIで、起動結果は `Status: ok`、`Aura3d` は `SPATIAL PASS`。非装着（`Asleep` / `xr_doff`）の約2分間でアプリのプロセスは生存し、`AndroidRuntime` の例外と診断の `step=` / `done` は出なかった（`build/device-check/t10-holotest/`）。
- 透明なピンの当たり判定と水平な入力面の優先順位、ホバー表示、修正後の4回のフレーム間隔は、装着して [受け入れ §4](acceptance.md#4-ホロテーブルの東京駅デモ約5分) で確認する。`firstBuildingsMs` は建物の受け渡し後に次のフレームを取得した時点の値。

## T14 空間固定 UI の起動と座標の計測（2026-11-27）

- ワイヤレスデバッグで `Android XR Puck` に APK をインストールし、前面がシステム UI であることを確認してから `--ez worldUiProbe true` で一度起動した。`pm install -r` は `Success`、`am start -W` は `Status: ok`。Full Space で `SPATIAL PASS` から `probe END` まで進み、採取範囲にアプリの例外はなかった。
- 東京駅デモで、AR の操作台、スカイツリーの情報カード、方位合わせのパネル、8つの方位の印を計測した。開始時と10秒後に取得した頭の位置・回転の差は約 1.6cm・3.8°。11点すべてで `ActivitySpace` の位置の差が 0mm（許容 10mm）だった。ログは `build/device-check/t14-20261127-000441/log.txt`。
- グラス越しの見え方、手で実物を指してつまむ入力、歩いて離れたときの操作台の置き直しとトラベルモードでの動作は、[受け入れ §5〜§6](acceptance.md#5-実空間ピンの東京駅デモ約5分) で確認する。


## T15 モード切り替えの起動確認（2026-11-27）

- S6 の再現ログでは、HOLO 復帰時に XR ランタイムのアンカー検索が失敗し、その 3ms 後にアプリがテーブルの親を `AnchorSpace` にしたと記録されている（`build/device-check/s6/logcat.txt` の 00:09:37.106〜.109）。約6秒後の `Aura3dAr: anchor FAIL` は AR の札のアンカーを監視する別のログ。T15 では、テーブルのアンカーの状態と実際に解決できた原点を確認し、使えない場合はテーブルの配置を `ActivitySpace` に保つ。
- ワイヤレスデバッグ経由の `pm install -r` は `Success`。起動前の `topResumedActivity` は出力されず、`ResumedActivity` がシステム UI だった。 `--es mode modeswitch` での起動は `Status: ok`。 `SPATIAL PASS` とプロセスの生存を確認し、起動から約60秒のログにアプリの例外はなかった。ログは `build/device-check/t15-20261127-002224/log.txt`。
- `Asleep` / `xr_doff` で `Aura3dMode` の計測は始まらなかった。5段階の計測とグラス越しの表示は、装着して [受け入れ §5](acceptance.md#5-実空間ピンの東京駅デモ約5分) を実行する。

## T16 AR の引き出し線（2026-11-27）

- ワイヤレスデバッグで `pm install -r` は `Success`。前面がシステム UI であることを確かめてから `--ez worldUiProbe true` で一度起動し、`Status: ok`。診断は `probe END` まで進み、採取範囲にアプリの例外はなかった。
- スカイツリーの情報カードの引き出し線は開始時・10秒後とも `enabled=true alpha=1.0`。芯の視角は 0.574°・0.585°、長さは 12.870°・13.506°。線の根元を含む11点で `position PASS`、線の根元の位置差は 0mm。ログは `build/device-check/t16-20261127-010314/log.txt`。
- グラス越しの芯とにじみの見え方は [受け入れ §5](acceptance.md#5-実空間ピンの東京駅デモ約5分) で確認する。
