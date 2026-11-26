# T9: 実機（AURA）で見つかったクラッシュを直す

まず [README.md](README.md) の共通ルールを読むこと。**このタスクでは実機（AURA）を使ってよい。** ユーザーが接続済みで、受け入れの §0 を進めている（グラスは外している。`mLastSleepReason=xr_doff`）。

## 見つかったこと（オーケストレーター、2026-11-26 21:02）

`bash scripts/device-check.sh --only install,holotest` で、起動の約 1 秒後にクラッシュした（ログ `build/device-check/20261126-210229-1175/log.txt`）:

```
java.lang.ExceptionInInitializerError
  at ...diorama.scene.HoloTableScene$Uploads.layer(HoloTableScene.kt:585)
Caused by: java.lang.IllegalArgumentException: Incompatible type FLOAT4 for attribute COLOR.
  at androidx.xr.scenecore.VertexAttributeDescriptor.<init>(VertexLayout.kt:169)
  at ...diorama.scene.MeshLayerEntity.<clinit>(MeshLayerEntity.kt:80)
```

SceneCore 1.1.0-alpha02 の `VertexAttributeDescriptor` の検査（バイトコードで確認）: `POSITION` → `FLOAT3`、`NORMAL` → `FLOAT3`/`FLOAT4`、**`COLOR` → `UBYTE4_NORM` だけ**、`UV0`/`UV1` → `FLOAT2`、`BONE_INDICES` → `UBYTE4`、`BONE_WEIGHTS` → `UBYTE4_NORM`。

## やること

1. `diorama/scene/MeshLayerEntity.kt` の頂点の形を `POSITION FLOAT3` + `COLOR UBYTE4_NORM` にし、`diorama/scene/MeshPacking.kt` で色を RGBA 各 1 バイト（0..1 を ×255 して丸め、0..255 に収める）で詰める（1 頂点 16 バイト）。メッシュはすべて `pack()` を通るので、ほかの呼び出し元は変えなくてよいはず。テスト（`HoloSceneModelTest` のバイト列の検査）も合わせる
2. 実機で `bash scripts/device-check.sh --only install,holotest` を走らせ、**`holotest done` まで `AndroidRuntime` の例外なしで走るまで**、見つかったクラッシュを直しては試す。続けて `meshprobe`・`platetest`・`artest` も起動だけ確かめ（`--only meshprobe` など。グラスを外しているので目視や入力はいらない）、クラッシュがあれば直す
   - 端末が2つ見える（mDNS の重複）ときは、スクリプトが `getprop ro.product.model` で選ぶようにオーケストレーターが直してある
   - 起動の前に `topResumedActivity` を見て、このアプリ・ランチャー・システム UI 以外が前面なら起動しない
3. 非装着で描画やフレームが止まることがある（walk-info の記録）。止まって `holotest` の段階が進まないときは、そのことを記録し、例外が無ければ失敗扱いにしない
4. 実機で分かったことを `docs/device-capabilities.md` に追記する（COLOR の型、各診断が非装着でどこまで進んだか、形状の作成時間と三角形の数）

## 受け入れ条件

- `./gradlew testDebugUnitTest` と `assembleDebug` が通る
- AURA で `holotest` が例外なしで最後まで（または非装着で止まるところまで）走り、`meshprobe`・`platetest`・`artest` も起動してクラッシュしない
- 最終報告に、実機で見つけて直したクラッシュの一覧、各診断のログの要点（`holotest step=` の build・triangles など）を書く
