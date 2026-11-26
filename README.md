# aura-3d-maps

XREAL AURA（Android XR）で、街のジオラマと実空間のピンを切り替えて見るアプリです。

- **HOLO** は、建物や道路の立体地図を目の前に置きます。つまんで地図を動かし、ピンの情報を開いたり、実空間にも表示できる自分のピンを立てたりできます。
- **AR** は、現在地と方位をもとに建物のおおよその方向と高さにピンを表示します。ピンを選ぶと情報カードが開きます。

立ち止まって操作してください。初めて AURA で動かすときは、[受け入れ手順](docs/acceptance.md)を参照してください。

## ビルド

Windows では Android Studio 同梱の JDK 21 と Android SDK Platform 36 を使用します。ルートの `local.properties` に自分の SDK のパスを設定します。Windows のパスにもスラッシュを使えます。

```properties
sdk.dir=C:/Users/<ユーザー名>/AppData/Local/Android/Sdk
```

VPS を使う場合は、認証用の `MAPS_API_KEY` を同じファイルに設定します。東京駅デモにはキーが不要です。Cloud の設定は[受け入れ手順](docs/acceptance.md#1-事前の準備約2分)を参照してください。

```powershell
$env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'
.\gradlew.bat testDebugUnitTest assembleDebug
```

APK は `app/build/outputs/apk/debug/app-debug.apk`、ソフトウェア描画の PNG は `build/previews/` に生成されます。

## 東京駅デモ

AURA をワイヤレスデバッグで接続し、Git Bash でインストールします。デバッグビルドの東京駅デモは、同梱のタイルを使います。

```bash
bash scripts/device-check.sh --only build,install
ADB="$LOCALAPPDATA/Android/Sdk/platform-tools/adb.exe"
export MSYS2_ARG_CONV_EXCL='*'
"$ADB" shell am start -S -n io.github.yamichi77.aura3dmaps/.MainActivity --es demo tokyo --es startMode holo
# AR を最初に開くには、末尾の startMode を ar にする
```

現在地で使うときは AURA のランチャーから開きます。

## 自己診断

```bash
bash scripts/device-check.sh --only build,install,holotest
bash scripts/device-check.sh --only meshprobe
bash scripts/device-check.sh --only platetest
bash scripts/device-check.sh --only artest
```

`holotest` は東京駅の形状作成・フレーム・操作を測定します。`meshprobe` は頂点色とメッシュへの入力、`platetest` は水平面と傾いた面への入力、`artest` はピンの投影・ロックオン・方位の印・入力を調べます。後者3つは装着して、スクリプトの案内に沿って操作してください。ログは `build/device-check/<日時>/log.txt` に保存します。複数の AURA を接続している場合は `ANDROID_SERIAL` で対象を指定できます。

## データの出典

- 地図と施設情報は OpenStreetMap contributors（ODbL）。形状は OpenFreeMap が配信する OpenMapTiles、施設情報は Overpass API を利用します。[OpenStreetMap](https://www.openstreetmap.org/copyright)・[OpenFreeMap](https://openfreemap.org/)・[OpenMapTiles](https://openmaptiles.org/)
- 地形の高さは国土地理院の標高タイルを利用します。[標高タイルの詳細仕様](https://maps.gsi.go.jp/development/demtile.html)
- 情報カードの施設説明には Wikipedia の記事要約を利用します。[Wikipedia](https://ja.wikipedia.org/)・[Wikimedia REST API](https://www.mediawiki.org/wiki/Wikimedia_REST_API)

同梱データの出典表記は [ATTRIBUTION.txt](app/src/main/assets/demo/ATTRIBUTION.txt) にもあります。
