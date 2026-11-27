# AURA 受け入れ手順

横に Git Bash の出力を確認できるようにして、各項目を順番に実施する。操作は安全な場所に立ち止まって行う。自己診断のログは `build/device-check/<日時>/log.txt` に保存される。実際の場所で取得したログを渡すときは、私的な座標・住所を除いて該当行を共有する。

## 0. インストールと装着なしの自己診断（約3分）

1. AURA のコンピュートパックを Wi-Fi につなぎ、ワイヤレスデバッグで接続する。Git Bash で次を実行し、`device` かつ `model:Android_XR_Puck` の行を確認する。ペアリング済みの AURA が mDNS の `_adb-tls-connect._tcp` にだけ出る場合は、その端末の IP とポートを使って `adb connect` する。複数の端末が接続済みなら、AURA のシリアルを `ANDROID_SERIAL` に設定する。

   ```bash
   ADB="$LOCALAPPDATA/Android/Sdk/platform-tools/adb.exe"
   export MSYS2_ARG_CONV_EXCL='*'
   "$ADB" devices -l
   "$ADB" mdns services
   "$ADB" shell dumpsys activity activities | grep topResumedActivity
   ```

2. 本アプリまたはランチャーが前面の状態で実行する。別のアプリで作業中の場合は `--only build,install` まで行い、起動は作業が終わってから実施する。VPS のキーをこのあと設定した場合はビルドとインストールを再実行する。

   ```bash
   bash scripts/device-check.sh --only build,install,holotest
   ```

3. **判定**は `PASS assembleDebug`、`PASS pm install`、`Aura3d: mode=holotest demo=tokyo` が出て、本アプリの `AndroidRuntime` の例外がないこと。 `Aura3dProbe` の `holotest step=` から `build`（ms）と `triangles` を記録する。形状作成120 ms以内、三角形70,000以下、各層のバッファ更新8 ms以内が目安。 `Asleep` / `xr_doff` の場合はフレーム値を参考扱いとし、形状のログが出なければ「装着後に再測定」と記録する。ネット接続での現在地・Overpass は §6 で確認する。
4. **報告**は `mWakefulness`、`mLastSleepReason`、`Aura3d` の起動行、`holotest step=` と `holotest done` の行。 `pins`（まとめに含まれる件数を含む）と `clusters` も確認する。クラッシュ時は本アプリの `AndroidRuntime` の例外と最初のスタック行を添える。

## 1. 事前の準備（約2分）

1. 装着してロックを解除する。AURA のクイック設定でトラベルモードをオフにする。Wi-Fi またはテザリングにつなぐ。初回の注意文は起動時の正面 1.5m・下 10° に出る。頭を少し動かしても同じ場所にあることを確認し、つまむか 15 秒待って閉じる。
2. VPS を試す場合は、Google Cloud プロジェクトで ARCore API を有効にし、API キーの API 制限に ARCore API を足す。Android アプリの制限には、下表のパッケージ名と、ビルドする PC のデバッグ証明書の SHA-1 を登録する。SHA-1 は PC ごとに異なるため、`./gradlew :app:signingReport` を実行して `Variant: debug` の `SHA1` を写す。[Android Developers の設定手順](https://developer.android.com/develop/xr/jetpack-xr-sdk/arcore/geospatial/setup)・[Google Cloud の API キー制限](https://docs.cloud.google.com/docs/authentication/api-keys#android)

   | 項目 | 値 |
   | --- | --- |
   | パッケージ名 | `io.github.yamichi77.aura3dmaps` |
   | デバッグ証明書の SHA-1 | `./gradlew :app:signingReport` の `Variant: debug` の `SHA1`（PC ごとに異なる） |

3. VPS を試す場合は、ユーザー自身がルートの `local.properties` に `MAPS_API_KEY` を設定し、`bash scripts/device-check.sh --only build,install` で入れ直す。実際の場所の AR で、操作台の上に出る同意パネルを読み、`使う` を選ぶ。VPS を使わない場合は `使わない` を選び、§6 で歩行からの方位推定を試す。
4. **判定と報告**はトラベルモードがオフで、通信が使え、注意文を閉じられること。準備で止まった場合は、設定項目名と `pm grant` または `Aura3d` の該当行を添える。

## 2. 頂点色と立方体（約1分）

1. 正面を向いて `bash scripts/device-check.sh --only meshprobe` を起動する。左の板の赤から緑の変化と、右の比較用の単色板を見る。中央の立方体を一度つまむ。
2. **判定**は左の色がなめらかに変わり、立方体をつまむと `meshprobe interactable action=` が出ること。70,000三角形の描画と10,000三角形の更新については `stress` と `rebuild` の結果を見る。
3. **報告**はどの板がどんな色に見えたかと、`Aura3dProbe` の `vertexColor`、`attached`、`action=`、`stress`、`rebuild` の行。`attached=true` のあと入力行が無い場合は、その旨も添える。

## 3. 入力の面（約1分）

1. `bash scripts/device-check.sh --only platetest` を起動する。`FLAT` の案内で水平の面を短くつまむ、つまんで横に動かして放す、長くつまむ。次の `TILTED` の案内で30°起きた面でも繰り返す。各15秒。
2. **判定**は両方の面で `taps`、`drags`、`longPresses` が各1以上で、どちらの集計も `PASS` になること。
3. **報告**は入力が難しかった面と操作、`Aura3dInput` の `platetest plate=` の集計行。

## 4. ホロテーブルの東京駅デモ（約5分）

1. 装着したまま、前面が本アプリ、ランチャー、システムUIのいずれかであることを確かめ、東京駅デモを開く。

   ```bash
   "$ADB" shell am start -S -n io.github.yamichi77.aura3dmaps/.MainActivity --es demo tokyo --es startMode holo
   "$ADB" logcat -v threadtime -s Aura3d Aura3dInput Aura3dHolo Aura3dPins Aura3dAr AndroidRuntime
   ```

2. **現れ方と見た目**。外周、格子、建物、ピンの順に現れる。建物の輪郭と道路が見分けられ、線がにじみでつぶれず、周りの景色が見えること。直径0.80 m、正面0.95 m、目線の下0.50 mの初期配置で、無理なく見下ろしてつまめるか見る。頭を少し動かしてもテーブルが空間に留まること。
3. **ピンと移動**。手のレイを宙のピンの頭に向けると、頭が大きく明るくなり、外すと戻ること。頭を短くつまむと、背後の地面よりピンが優先され、同じ施設の情報カードが開くこと。名前の札もつまんで確かめる。ピンから外れた地面をつまんで引くと地図が移動し、放すと周囲の建物が入れ替わること。
4. **操作盤**。`－` と `＋` で半径が150／300／600 mの間で変わる。 `⟲` と `⟳` は反対向きに回り、`北` で北が上に戻る。`現在地` で東京駅を中心に戻せる。`呼び戻す` でテーブルが今の正面に現れ直すこと。位置・方位・データの状態が操作盤にあり、`AR` で切り替わること。下段で種類を切り替え、ピンと札に反映されること。まとめの結晶をつまむとその位置を中心に半径が 1 段小さくなり、150m でつまむと右に一覧が開く。
5. **自分のピン**。空いた地面を約0.8秒つまんで、照準、ピンの落下、根元の波紋を確認する。方位が取れていれば光の筋が飛び、実空間にも札が出る。必要なら情報カードからテスト用のピンを削除する。
6. **移動の計測（約1分）**。装着して `bash scripts/device-check.sh --only holotest` を実行する。 `shift-100m`〜`shift-400m` の4行で `firstBuildingsMs` が 300ms 以下、`frameMax` が 50ms 以下かを見る。 `completeMs` は全層の受け渡し完了までの時間。
7. **報告**は気になった寸法や線、操作の名前、期待と実際の動き。操作は `Aura3dInput`、ピンの詳細や保存は `Aura3dPins` を参照する。手動のドラッグは `Aura3dHolo`、自動計測は `Aura3dProbe` の該当行を添える。

## 5. 実空間ピンの東京駅デモ（約5分）

1. 正面を向いたまま `bash scripts/device-check.sh --only artest` を実行する。起動時の正面がデモの北。案内に合わせて札を正面に捉え、括弧が出た位置で頭を止めたあと、頭を右に約90°向けて次の案内まで止める。最後の案内で再び札に括弧を出し、札やカードから外れた空中をつまむ。
2. **操作台**。AR に切り替えたときの正面 0.75m・目線より 0.55m 下を見下ろす。`HOLO` と `床 +0m` と、位置・方位・高度・データの状態が見えること。種類のボタンが HOLO で選んだ状態を引き継ぎ、オフにすると対応するピンが消えること。頭を左右に向けても台が同じ場所にあること。足元が安全な場所で台から水平に 3m 以上離れ、2 秒以上止まると、正面下に現れ直すこと。
3. **札・ロックオン・情報カード**。札を直接狙ってつまむ操作と、正面 4° 以内に捉えて括弧を出し空中をつまむ操作を試す。カードは札と同じ方位で地平線より 15° 下・目から 1.4m に開く。頭を動かしてもカードはその場に留まり、別の札で置き直すこと。左右 15° 以内のほかの札は 30% に減光して名前が消え、カードを閉じると戻ること。カードから 3m 以上離れると閉じること。数が入ったまとめの札をつまみ、同じ位置の一覧に色の印・名前・距離が出ること、一覧の行で個別カードが開いて札が強調されること。東京タワーは南西に約 3.2km・仰角約 6°、東京スカイツリーは北東に約 5km。高さはそれぞれ 333m・634m で、札に `（Wikidata）` が出る。
4. **方位の印**。地平線より 2° 上の N・E・S・W と中間方位の点を見つける。頭を振っても現実の同じ方位に留まること。
5. **判定と報告**。`Aura3dAr` の `pinCounts`（種類ごとの候補数、札の数、まとめの個数と件数）、`declutter`、`lock`、`compassMarks`、`catch`、`frame intervals`、`artest done` を添える。`frame intervals` の最長間隔の目標は 100ms 以下。

6. **空間固定の自己診断**。装着して正面を向き、前面が本アプリ、ランチャー、システムUIのいずれかであることを確かめて実行する。`probe BEGIN` から 10 秒の間に頭を少し動かす。操作台、スカイツリーの情報カード、方位の印について、`Aura3dWorldUi` の `sampleMillis=0` / `10000`、`driftMeters` と `position PASS` / `FAIL` を確認する。

   ```bash
   "$ADB" shell am start -S -n io.github.yamichi77.aura3dmaps/.MainActivity --ez worldUiProbe true
   "$ADB" logcat -v threadtime -s Aura3dWorldUi AndroidRuntime
   ```

7. **モード切り替えの自己診断**。装着して立ち止まり、前面のアプリを確認してから実行する。初回の注意文があれば閉じ、正面を水平に向いて約 25 秒待つ。HOLO → AR → HOLO → AR → HOLO の 5 段階について、`Aura3dMode` にテーブルと操作台の位置・有効状態・不透明度が出る。HOLO ではテーブルが正面 ±10°・下 20°〜35°・距離 0.9〜1.2m にあり、有効かつ不透明度が 0 より大きいことを確認する。AR では操作台が見えることを確認する。ログの最後は `END PASS pass=5 fail=0 total=5` が目安。通常の切り替えでも、操作台の `HOLO` をつまむとテーブルが正面下に現れることをグラス越しに確認する。

   ```bash
   "$ADB" shell dumpsys activity activities | grep topResumedActivity
   "$ADB" shell am start -S -n io.github.yamichi77.aura3dmaps/.MainActivity --es mode modeswitch
   "$ADB" logcat -v threadtime -s Aura3dMode Aura3d AndroidRuntime
   ```

## 6. 実際の場所（約10分）

1. 位置が取れる屋外か窓際で、ランチャーからアプリを起動する。`HOLO` の `現在地` を選び、今いる場所の建物と道路が出ること、近くの施設のピンとカードが読み込まれることを見る。Geospatial や位置の更新を待つ間も、操作は立ち止まって行う。
2. HOLO の操作盤から `AR` に切り替える。操作台の方位が VPS のときは、その状態で建物の札のずれを確認する。VPS が使われていないときは、未推定の間に `方位: 歩くと決まります` が出て札と方位の印が隠れることを確認する。安全な経路でしばらく前を向いて歩き、`方位 歩行 ±…°` が出たら立ち止まり、建物の札が実物からずれている向きとおおよその角度を控える。
3. VPS を試す場合は、操作台に `方位 VPS ±…°` が出るかを見る。VPS の結果と追跡状態は `"$ADB" logcat -v threadtime -s AuraGeo` の `availability=` と `VPS reason=` に出る。未対応・時間切れの場合は歩行からの推定で確認を続ける。
4. **判定と報告**は現在地の地図と施設が表示され、方位が求まったら建物の方向に札が出ること。他の札のずれと、VPS は利用できたか（試した場合）を記録する。失敗時は操作台の位置・方位・データ状態、`Aura3dAr` の `POI area unavailable`、`Aura3dPins`、`AuraGeo` の該当行を添える。

## 7. 初期値の判断（約2分）

1. [計画の未決事項](PLAN.md#12-決定事項と未決事項)について、HOLO のテーブルの大きさ・高さ・距離、建物の高さの強調、線の太さが使いやすいか決める。
2. AR のピンの上限16個、近距離の範囲2 km、遠方のピンの表示距離30 mが見やすいか決める。VPS を使うかも決める。
3. **判定と報告**は、項目ごとに「現設定でよい」「変えたい」のどちらかを記録すること。変えたい項目には、確認したモード・場面・対象と希望値を添える。AR の数は `Aura3dAr` の `declutter`、HOLO の処理負荷は `Aura3dProbe` の `holotest step=` を参照する。
