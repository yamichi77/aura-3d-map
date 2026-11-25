package io.github.yamichi77.aura3dmaps.ar

import io.github.yamichi77.aura3dmaps.data.model.Poi
import io.github.yamichi77.aura3dmaps.data.model.PoiCategory
import io.github.yamichi77.aura3dmaps.data.model.PoiSource
import io.github.yamichi77.aura3dmaps.geo.LatLng

/** Public landmarks used by the JVM previews and when the artest assets have no distant POIs. */
internal object ArDemo {
    val towers = listOf(
        landmark("tokyo-tower", "東京タワー", 35.65858, 139.74543, 333.0, PoiCategory.TOWER),
        landmark("skytree", "東京スカイツリー", 35.71006, 139.81070, 634.0, PoiCategory.TOWER),
    )

    val previewPins = towers + listOf(
        landmark("station", "東京駅", 35.68139, 139.76606, 15.0, PoiCategory.STATION),
        landmark("marunouchi", "丸の内ビルディング", 35.68105, 139.76389, 180.0),
        landmark("shin-marunouchi", "新丸の内ビルディング", 35.68227, 139.76400, 198.0),
        landmark("otemachi", "大手町タワー", 35.68435, 139.76658, 200.0),
        landmark("nikkei", "日経ビル", 35.68714, 139.76375, 151.0),
        landmark("otemachi-station", "大手町駅", 35.68520, 139.76600, 15.0, PoiCategory.STATION),
        landmark("nihonbashi-exit", "東京駅日本橋口", 35.68304, 139.76775, 8.0, PoiCategory.STATION),
        landmark("mitsui", "日本橋三井タワー", 35.68660, 139.77210, 195.0),
        landmark("forum", "東京国際フォーラム", 35.67689, 139.76351, 60.0),
        landmark("yurakucho", "有楽町駅", 35.67504, 139.76330, 15.0, PoiCategory.STATION),
        landmark("kyobashi-station", "京橋駅", 35.67688, 139.77004, 15.0, PoiCategory.STATION),
        landmark("mitsubishi", "三菱一号館美術館", 35.67885, 139.76325, 12.0, PoiCategory.MUSEUM),
        landmark("artizon", "アーティゾン美術館", 35.67856, 139.77020, 23.0, PoiCategory.MUSEUM),
        landmark("kyobashi", "京橋エドグラン", 35.67698, 139.77028, 170.0),
        landmark("hibiya", "東京ミッドタウン日比谷", 35.67365, 139.75982, 192.0),
        landmark("ginza", "銀座和光", 35.67163, 139.76514, 30.0),
    )

    private fun landmark(id: String, name: String, lat: Double, lng: Double, height: Double,
                         category: PoiCategory = PoiCategory.LANDMARK) =
        Poi("ardemo:$id", name, LatLng(lat, lng), category, height, false, 5.0, 0.9, source = PoiSource.DEMO)
}
