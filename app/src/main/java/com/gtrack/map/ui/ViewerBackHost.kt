package com.gtrack.map.ui

/** 宿主处于「列表→地图查看」模式时，详情卡把系统返回键交还给宿主，一步回列表。 */
interface ViewerBackHost {
    val viewerWantsBack: Boolean
}
