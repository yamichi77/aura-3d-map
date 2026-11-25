# T1: 骨組み（Gradle・Full Space・モードドック・移植の基盤・データのモデル）

まず [README.md](README.md) の共通ルール、[AGENTS.md](../../AGENTS.md)、[PLAN.md](../PLAN.md)、[UI.md](../UI.md) を読むこと。

## 目的

このあと T2〜T6 が並行して載せられる土台を作る。アプリが Full Space で起動し、頭に追従するモードドック（`HOLO` / `AR` の切り替えと状態の行）が出るところまで。

## やること

### 1. Gradle とマニフェスト

- `settings.gradle.kts`・`build.gradle.kts`・`app/build.gradle.kts`・`gradle/libs.versions.toml`・`gradle.properties`・Gradle wrapper（9.2.1）を aura-walk-info にそろえて作る。依存の版は aura-walk-info と同じにする（キャッシュで解決できるように）。ただし **Google Maps（`play-services-maps`・`maps-compose`）は入れない**
- `namespace` / `applicationId` = `io.github.yamichi77.aura3dmaps`、`minSdk 34`、`compileSdk 36`、`targetSdk 36`、`versionName "0.1.0"`
- secrets-gradle-plugin で `local.properties` の `MAPS_API_KEY` をマニフェストの `com.google.android.ar.API_KEY` に入れる（VPS の認証用。walk-info と同じキー名にして、ユーザーが同じキーを使い回せるようにする）。`local.defaults.properties` にはダミー値 `MAPS_API_KEY=DEFAULT_API_KEY` を入れる（コミットしてよい）
- マニフェスト: `android.software.xr.api.spatial`（required=false）、権限 `ACCESS_FINE_LOCATION`・`ACCESS_COARSE_LOCATION`・`HEAD_TRACKING`・`SCENE_UNDERSTANDING_COARSE`・`INTERNET`、`PROPERTY_XR_ACTIVITY_START_MODE = XR_ACTIVITY_START_MODE_FULL_SPACE_MANAGED`
- アプリ名 `AURA 3D Maps`
- テストの依存（JUnit、coroutines-test、Robolectric、Compose UI テスト、androidx.test）も walk-info と同じに入れる。JVM テストで `org.json` を使えるように `testImplementation("org.json:json:<最新の安定版>")` を足す（キャッシュに無ければ取得してよい）

### 2. 起動と Full Space

- `MainActivity`: 権限の要求（位置・頭の追跡）、`Session` の作成と `DeviceTrackingMode.SPATIAL` の設定（walk-info の `MainActivity` と `heading/HeadPoseSource.kt` を参考に）
- XR のときは Full Space の `Subspace` に HUD を出す。XR でないときは 2D の `PhoneScreen`（今は状態の文字だけでよい）
- 初回起動の注意文（PLAN.md §8）を、ドックの位置に 15 秒またはつまむまで出す（walk-info の `SafetyNotice` を参考）

### 3. 移植の基盤（walk-info からコピーして名前空間を変え、移植元をコメントに残す）

| 移植するもの | 移植元（`app/src/main/java/io/github/yamichi77/aurawalkinfo/`） | 移植先 |
|---|---|---|
| 位置の取得（Fused、Fake） | `location/LocationRepository.kt`、`location/AndroidLocationRepositories.kt`、`diagnostics/replay/FakeLocationRepository.kt` | `location/` |
| 移動状態の判定 | `safety/MotionClassifier.kt` | `location/MotionClassifier.kt` |
| 頭の姿勢 | `heading/HeadPoseSource.kt`（と、それが使う `HeadingAxes` などの最小限） | `heading/` |
| 角度での配置 | `ui/hud/HudPlacement.kt` | `ui/hud/` |
| 丸い量子ボタンと量子演出 | `ui/hud/BigMapButton.kt`、`ui/hud/QuantumHud.kt`（ボタンと演出に要る部分） | `ui/hud/QuantumButton.kt`、`ui/hud/QuantumEffects.kt` |
| 加法表示のテーマ | `ui/theme/AdditiveDisplayTheme.kt` | `ui/theme/` |
| クリックのログ | `ui/hud/HudClick.kt` | `ui/hud/` |
| フレームの計測 | `diagnostics/HudFrameStats.kt` | `diagnostics/FrameStats.kt` |

- 移植したものは、walk-info のテストのうち対応するもの（`MotionClassifierTest`、`HudPlacementTest` など）も移植して通す
- walk-info に固有のもの（歩行の距離、ナビ、信号、地図）は持ってこない

### 4. アプリの状態とモード

- `app/AppMode.kt`: `enum class AppMode { HOLO, AR }`。既定は `HOLO`
- `app/AppState.kt`: 画面が読む状態をまとめる（モード、位置と精度、移動状態、方位の状態 `NorthStatus`（未設定 / VPS / 手動 / 歩行 と不確かさ）、データの状態 `DataStatus`（OK / LINK / OFFLINE）、選んだピンの ID）。`StateFlow` で公開する
- `app/ModeController.kt`: モードの切り替え。高速移動中は切り替えても表示は隠したまま
- `app/AppSettings.kt`: SharedPreferences で、最後のモード、床の高さ（0/5/10/20/50）、注意文を見たか、VPS の同意を保存する
- `palette`: `ui/theme/HoloPalette.kt` に UI.md §1 の色を定数で置く

### 5. データのモデル（T2・T3・T5 が並行で使うので、この形で作る）

`geo/` と `data/model/` に、次のデータクラスを作る（中身のロジックは T2 以降。ここでは型と簡単なテストだけ）。

```kotlin
// geo/LatLng.kt
data class LatLng(val lat: Double, val lng: Double)

// geo/GeoMath.kt — 現在地などを原点にした東・北（メートル）。正距円筒の近似（walk-info の GpsSpatialProjector と同じ式）
data class Enu(val east: Double, val north: Double, val up: Double = 0.0)
object GeoMath {
    const val EARTH_RADIUS_METERS = 6_371_000.0
    fun toEnu(origin: LatLng, target: LatLng): Enu
    fun fromEnu(origin: LatLng, east: Double, north: Double): LatLng
    fun distanceMeters(a: LatLng, b: LatLng): Double   // haversine
    fun bearingDegrees(from: LatLng, to: LatLng): Double // 0=北、時計回り、[0, 360)
}

// geo/TileMath.kt — XYZ（スリッピーマップ）のタイル
data class TileKey(val z: Int, val x: Int, val y: Int)
object TileMath {
    fun tileOf(p: LatLng, z: Int): TileKey
    fun bounds(t: TileKey): LatLngBounds
    fun tilesCovering(center: LatLng, radiusMeters: Double, z: Int): List<TileKey>
}
data class LatLngBounds(val south: Double, val west: Double, val north: Double, val east: Double)

// data/model/MapFeatures.kt
enum class RoadClass { MAJOR, MINOR, PATH }
enum class AreaKind { WATER, PARK }
data class BuildingFeature(
    val id: Long,
    val outline: List<LatLng>,      // 外周のみ。閉じていなくてよい（最初と最後が同じなら除く）
    val heightMeters: Double?,      // height タグ
    val minHeightMeters: Double?,   // min_height タグ
    val levels: Int?,               // building:levels タグ
    val name: String?,
    val type: String?,              // building=* の値
)
data class RoadFeature(val id: Long, val roadClass: RoadClass, val points: List<LatLng>)
data class RailFeature(val id: Long, val points: List<LatLng>)
data class AreaFeature(val id: Long, val kind: AreaKind, val outline: List<LatLng>)
data class MapFeatures(
    val buildings: List<BuildingFeature> = emptyList(),
    val roads: List<RoadFeature> = emptyList(),
    val rails: List<RailFeature> = emptyList(),
    val areas: List<AreaFeature> = emptyList(),
    val pois: List<Poi> = emptyList(),
) { operator fun plus(other: MapFeatures): MapFeatures } // id で重複を除いて合わせる

// data/model/Poi.kt
enum class PoiCategory { LANDMARK, TOWER, STATION, TEMPLE_SHRINE, MUSEUM, BUILDING, PARK, USER, IMPORTED, OTHER }
enum class PoiSource { OSM, USER, IMPORT, DEMO }
data class Poi(
    val id: String,                    // "osm:node/123"、"osm:way/45"、"user:<uuid>"、"import:<file>#<n>"
    val name: String,
    val position: LatLng,
    val category: PoiCategory,
    val heightMeters: Double?,         // 構造物の高さ（分かれば）
    val heightIsEstimated: Boolean,    // 階数や既定値から推定したら true
    val groundElevationMeters: Double?,// ele タグなど（標高タイルの値は T2 以降で別に引く）
    val importance: Double,            // 0..1
    val tags: Map<String, String> = emptyMap(),
    val source: PoiSource,
    val buildingId: Long? = null,      // 対応する建物（分かれば）。ジオラマで屋上に柱を立てるのに使う
)

// data/model/UserPin.kt
data class UserPin(
    val id: String,          // UUID
    val name: String,
    val position: LatLng,
    val createdAtMillis: Long,
    val note: String = "",
    val showInRealSpace: Boolean = true,
)

// data/model/PinDetails.kt — 情報カードに出す中身（T2 で埋める）
data class PinDetails(
    val poi: Poi,
    val address: String?,
    val description: String?,
    val descriptionSource: String?,   // "Wikipedia" / "OpenStreetMap"
    val groundElevationMeters: Double?,
    val openingHours: String?,
    val website: String?,
)
```

- `GeoMath` と `TileMath` は単体テストを書く（東京駅 → 東京タワーの距離が約 2.9km・方位が南南西、など公共の場所で）

### 6. モードドック（UI.md §2）

- `ui/hud/ModeDock.kt`: 頭に追従する `Subspace` の中、`HudPlacement` で左 22°・下 14°・1.5m に置く `SpatialPanel`
- 丸い量子ボタン `HOLO` と `AR`（アイコンは線で描く。HOLO はテーブル（楕円と下の縦線）、AR はピン）。選んでいる方を強調。つまむとモードが変わる
- 状態の行（`位置 ±8m`・`方位 未設定`・`DATA OK` など）。値は `AppState` から
- 高速移動中は `高速移動中のため非表示` だけ
- 今の段階では、モードを変えると、正面の少し下に仮の文字 `HOLO MODE` / `AR MODE` を 2 秒出すだけでよい（中身は T4・T6）

### 7. デバッグの起動オプション

- `diagnostics/DebugLaunchOptions.kt`: デバッグビルドだけで、Intent の extra を読む
  - `--es mode <name>`: 自己診断のモード（`meshprobe`・`holotest`・`artest` は T4・T6 で作る。今は名前を受けてログに出すだけ）
  - `--es demo tokyo`: デモの現在地（東京駅丸の内駅前広場、35.6812, 139.7671、精度 5m）を `FakeLocationRepository` で流す
  - `--es startMode holo|ar`
- 受けた値は `Log.i("Aura3d", ...)` に出す

## 受け入れ条件

- `./gradlew assembleDebug` と `./gradlew testDebugUnitTest` が通る（JAVA_HOME を JDK 21 に向ける）
- 移植したテストと、`GeoMath`・`TileMath`・`MapFeatures.plus` のテストが通る
- Robolectric の Compose UI テストで、ModeDock がモードの切り替えと状態の行を表示すること、高速移動中は `高速移動中のため非表示` だけになることを確かめる
- 実機は使わない

## 最終報告

README の形式で。移植したファイルと移植元の対応表を含める。
