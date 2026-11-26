# T18: 情報カードの中身を増やす（Wikidata・Wikipedia・写真・OSM のタグ）

まず [README.md](README.md) の共通ルール、[PLAN.md](../PLAN.md) §5.2・§7、[UI.md](../UI.md) §3.6・§4.3 を読むこと。**このタスクは T17（ピンの数を増やす）と別のワークツリーで並行して進む。** 触ってよいのは `data/wiki/WikipediaSummaryClient.kt`、`data/wikidata/`、`data/PinDetailsRepository.kt`、`data/model/PinDetails.kt`、`data/osm/MapFeaturesCodec.kt`（残すタグの一覧だけ）、`ui/hud/InfoCard.kt`、カードのパネルの大きさ（`diorama/ui/HoloCardPanel.kt` と AR のカードの大きさの定数だけ）、`AppContainer` の登録、テスト、文書。`PoiCategory`・`PoiClassifier`・`OverpassQueries`・ピンの表示には触らない。実機は使わない。

## ユーザーの指示（2026-11-27 01:10）

情報が少ないので、Google の Places API を使えないかと聞かれた。Places API のデータは Google 以外の地図（このアプリの OSM のジオラマ）と一緒に使えず、地図なしでもロゴが要るので、ユーザーは「**A（Wikidata と Wikipedia で増やす。無料・規約の問題なし）**」を選んだ。

## やること

### 1. Wikidata（`data/wikidata/`）

- T8 の `WikidataClient` を広げる。POI の `wikidata` タグがあれば、`wbgetentities`（`props=labels|descriptions|claims|sitelinks`、`languages=ja|en`、50 個ずつ）で取る
- 読むもの: 日本語の説明（description）、P31 種類、P571 創設・竣工、P1619 開業・開館、P1101 地上階数、P84 設計者、P137 運営者、P127 所有者、P1435 文化財などの指定、P3872 利用者数（最新の時点のもの）、P1174 来場者数（年）、P81 接続路線（駅）、P856 公式サイト、P18 画像、`sitelinks.jawiki.title`
- 参照先の名前（P31・P84・P137・P127・P1435・P81 の値の Q-ID）は、2 回目の `wbgetentities`（`props=labels`、`languages=ja|en`）でまとめて取る
- キャッシュは今の高さと同じく 30 日（`files/wikidata/`）。429 は `Retry-After` を守る

### 2. Wikipedia の要約

- `wikipedia` のタグが無くても、Wikidata の `sitelinks.jawiki.title` があれば、その記事の要約を取る（今の `WikipediaSummaryClient`）
- T17 が足す「Wikipedia の名所」（`id = wiki:<pageid>`）は `wikipedia` タグを持つので、今のままで要約が取れる

### 3. 写真（Wikimedia Commons）

- P18 のファイル名から、幅 320px の縮小画像（`https://commons.wikimedia.org/w/index.php?title=Special:FilePath&file=<URL エンコードしたファイル名>&width=320`）を取り、作者とライセンスを `action=query&prop=imageinfo&iiprop=extmetadata`（`Artist`・`LicenseShortName`）で取る。HTML のタグは除く
- 画像は `files/commons/` に 30 日キャッシュ
- カードでは、**シアンの単色に色付け**して出す（加法表示で SF の見た目になじむように。明るいところほど `cyan` に近い明るさ、暗いところは透明）。下に小さく `写真: <作者> / <ライセンス> (Wikimedia Commons)`
- 取れなければ写真の欄は出さない

### 4. OSM のタグ

- `MapFeaturesCodec` で残すタグに `operator`・`architect`・`start_date`・`building:levels`・`heritage`・`heritage:operator`・`phone`・`cuisine` を足す（Wikidata に値が無いときにカードで使う）

### 5. カードの中身と並び（`InfoCard`、`PinDetails`）

- 並び: **写真（左、あれば）と見出し**（名前・種類・方位と距離）→ **要点の行**（最大 6 行。高さ、竣工・開業年、階数、設計者、運営者、指定（重要文化財など）、利用者数・来場者数、接続路線、営業時間、電話、公式サイト、住所、標高 から、ある順に）→ **説明文**（Wikipedia の要約、無ければ Wikidata の説明、無ければ OSM の `description`。120 字）→ 出典の行（`Wikidata`・`Wikipedia (CC BY-SA)`・`© OpenStreetMap contributors` など、使ったものだけ）
- カードの大きさは、HOLO は 0.34m × 0.36m、AR は 0.45m × 0.44m 程度に広げる（文字は 14dp 以上のまま）
- どれかの取得が失敗しても、ほかの項目は出す（今と同じ）

### 6. 文書

- PLAN.md §5.2・§7（データの取得の表に Wikidata の項目・Commons を足す）、UI.md §3.6 を直す。出典の表示の決まり（Wikipedia は CC BY-SA、Commons はファイルごとのライセンス、Wikidata は CC0）を書く

## 受け入れ条件

- `./gradlew testDebugUnitTest` と `assembleDebug` が通る
- 単体テスト: Wikidata の応答の解析（各プロパティ、日付の精度（年だけ等）、単位、参照先の名前の解決、値なし）、sitelink からの要約、Commons の作者・ライセンスの解析（HTML を除く）、カードの要点の行の選び方と順番（6 行まで）、一部の失敗
- Robolectric の Compose UI テスト: 写真ありとなしのカード、要点の行、出典の行。PNG を `build/previews/` に出して自分で見る（東京タワーのような項目の多い例と、項目の少ない例）
- 最終報告に、同梱のデモのデータの東京タワー・東京駅・丸ビルのカードで出る項目の例を書く（ネットワークで取れたもの）
