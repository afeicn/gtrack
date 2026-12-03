# Gtrack 底图与影像接入调研

调研日期：2026-12-02。面向 Android + MapLibre Native 11，公共版由我方运营，私有版允许客户提供有权使用的影像/瓦片。结论优先考虑坐标可控、许可清晰、离线/林区可用。在线服务价格和配额经常调整，签约前以官方控制台/合同确认为准。

## 执行摘要

1. **公共版底图**：继续以 OpenFreeMap 的 OSM 矢量作为免费默认路网/地名底图（有署名、无 SLA；中国农村数据密度仍受 OSM 本地贡献限制），或采用 Protomaps PMTiles 自托管，获得可控性能、缓存和离线；重要测绘任务建议提供天地图用户 key 的影像/注记作为可选官方源。
2. **公共版影像**：优先沿用天地图 img_w/cia_w（按现有授权/key 条件），或采购有明确中国境内商用、移动端和离线授权的国内影像供应商。Esri World Imagery/Maxar、Mapbox Satellite、MapTiler Satellite 均不能仅凭“网页能打开”视作可将影像用于中国测绘采集底图；授权、数据来源与测绘/地图合规需书面确认。Sentinel-2 免费商业开放但 10m 分辨率，适合林地/植被背景，不是高德级清晰度。
3. **坐标纪律**：底图显示投影使用 Web Mercator (EPSG:3857) 很常见，但采集、存储、交换仍明确使用 WGS84/CGCS2000。严禁把 GCJ-02/BD-09 栅格当作 WGS84；官方坐标转换 API 是面向坐标/地图产品互通的有损、限额转换，不是影像正射纠偏，不满足测绘无偏移要求。
4. **私有版**：客户自有正射影像或有授权的 WMS/WMTS/XYZ/COG 服务，使用其明确声明 CRS、分辨率、有效期、覆盖范围的服务；我方只承载其授权内容。尽量让客户提供 CGCS2000/WGS84 对齐成果，另提供 OSM/自托管矢量作路网参照。
5. **明确排除**：裸抓高德/百度/Google/Esri/商业卫星瓦片；将其缓存、离线打包、代理转发或拿来描绘/校验采集成果；GCJ/BD 底图未经许可直接叠加 WGS84 坐标。Google Maps SDK 与 MapLibre 同屏/混用受其条款约束且不能把 Google 瓦片导入 MapLibre。

## 方案对比

“最高 zoom”对全球服务常由服务端限制或按数据分辨率决定，不能只看 XYZ 能请求到 z22 就推断有 z22 原生数据。清晰度建议做目标省份 1:2,000/1:5,000 林区现场试样，对照控制点和影像日期。

| 候选 | URL/MapLibre | 坐标与 zoom | 覆盖、清晰度 | 许可/费用/国内访问 | 判断 |
|---|---|---|---|---|---|
| Esri World Imagery / Maxar | ArcGIS REST MapServer 可作为 raster source（需核实服务条款和身份认证）；标准服务一般 Web Mercator，常见可视 z23 | EPSG:3857 瓦片；底层影像可能多源、多日期、多分辨率，不承诺中国林区统一高分辨率 | 城镇可能较清晰，偏远林区可能是较低分辨率旧影像；World Imagery 底层含 Maxar 等第三方内容 | Esri 通用站点服务条款不等于免费商用许可；第三方影像许可另有限制。离线、缓存、再分发需逐项核合同。境外服务在中国时延/连通性不宜作为关键外业依赖 | **高风险/须商务书面授权**。不能以免费可访问等同可用于商业 App |
| Sentinel-2 / Copernicus | 通过 Copernicus Data Space Browser/API、Sentinel Hub Process API/WMS；MapLibre可将授权的 WMS/XYZ 结果作为 raster，但需自行做时序合成/瓦片缓存 | 原始数据 UTM (各景带号)，服务可重投影 EPSG:3857；S2 多光谱 10/20/60m，常见服务显示可到 z14-16，放大不增加细节 | 免费开放、覆盖好、重访频率高；10m 像元对林班/植被和大尺度背景有用，无法看清道路/林缘小目标 | Copernicus Sentinel 数据采取免费、完整、开放原则并允许商业使用，须遵守法律声明/来源标识；CDSE 有免费服务配额，超出用商用处理服务。国内访问、API 稳定性建议压测或自建处理缓存 | **适合植被背景/专题分析，不是日常高清影像底图** |
| MapTiler Cloud | MapLibre 可用其官方 style/vector/raster/WMTS；key 必须是自己的 | 通常 Web Mercator，服务产品最高级别视 tileset 而定 | 全球 OSM 街道/地形风格；Satellite 有影像层但中国农村清晰度不作保证。中文注记取决于 style/data coverage | Free $0，100k API requests/月、5k map sessions/月，条款明确仅非商用/R&D；Flex $30/月起，含 500k API 请求及 25k sessions，超量计费。禁止批量下载；终端单用户临时缓存。国内访问应实测，不能默认有大陆 CDN | **矢量可商用付费评估；Free 不可用于公共商业版。卫星授权/离线另核** |
| Mapbox | MapLibre 可接其公开 style/tiles API 的技术端点不代表许可；官方 SDK 用 Mapbox SDK。MapLibre Native 与 Mapbox token/服务授权是否允许，需按当期账户条款确认 | Web Mercator；按样式/数据 zoom 定义 | 街道地图质量高、英文/多语注记能力较好；中文境内数据和访问质量不能保证达到国内导航图 | 按 MAU/服务定价，免费额度和计费随产品变化。官方 SDK 可下离线区域，有 tile pack 限制；内容不能代理/重分发，离线遵其 SDK/合同限制。China APIs 是额外授权，不应把全球 endpoint 当中国合法/本地化底图 | **非首选；高风险在 MapLibre 混用、国内数据/连通及离线权利** |
| OpenFreeMap（OSM/OpenMapTiles） | `https://tiles.openfreemap.org/styles/liberty` 等 style URL；MapLibre Native 直接加载矢量 | EPSG:3857；公开 vector tiles 通常到 z14/15（样式可放大，但细节不增） | 全球 OSM，南方城镇/主路可用，村道林道取决于 OSM 贡献；中文标签和样式选择要在目标地实测。它是矢量地图，不含卫星影像 | 项目称可商用；署名 OpenStreetMap contributors/OpenMapTiles；小范围离线下载限每次 3,000 tiles、50MB、最多4并发，超出联系；无 SLA。公共服务国内连通/限流无保证 | **公共版低成本默认矢量可用；配自托管备份** |
| Protomaps / PMTiles | 下载 PMTiles 到对象存储或客户端；MapLibre Native 可通过 PMTiles protocol 插件/自定义资源协议读取，需验证 Android 集成。自托管可用 Martin/tileserver-gl/自有 CDN | EPSG:3857；官方 planet 包含 z0–15，区域裁剪 | OSM 矢量，近似 OpenFreeMap 的数据上限；样式可自定义中文字体、林业要素 | PMTiles/基础数据产品 ODbL Produced Work，需 OSM 署名；planet 完整包约120GB，官方建议复制到自有云而非热链；每日构建可更新。无逐请求供应商费，需存储/CDN/运维 | **长期公共版/离线最可控候选** |
| Carto | CARTO basemap raster/vector 服务可按其文档接 MapLibre，但 key/账户许可必需 | EPSG:3857；服务 zoom 依 basemap | OSM 底图较偏全球风格；不提供适合中国测绘的高分影像 | 商业服务按套餐/合同；不要把旧的无 key Carto CDN URL 用于生产。国内网络/中文数据需压测，离线不得默认允许 | **备选矢量服务，逐条看套餐** |
| Stadia Maps | 官方有 MapLibre 矢量/栅格 tile endpoint | EPSG:3857；随数据集 zoom | 标准底图 OSM 衍生；Satellite 需更高套餐；中国乡村本地细节有限 | 免费 200k credits/月但不允许商用；Starter $20/月、1m credits，商用；Standard $80/月含卫星。必须署名。付费可用专用 cacheable static endpoint 存储图像；普通瓦片持久离线需合同确认。境外服务国内质量未知 | **可作商业在线矢量备选；卫星需确认影像许可与国内可达** |
| Thunderforest | XYZ raster tile，可作 MapLibre raster | Web Mercator，公开产品通常 z22，但数据样式有效分辨率有限 | Outdoors/landscape/cycle 等专题可辅助外业，不是影像；OSM 数据覆盖 | key 与订阅配额，商用授权和 attribution 按 plan；大量离线/预取受限。中国访问质量未知 | **专题补充，不做主底图** |
| OpenTopoMap / OpenSeaMap | XYZ raster，可直接作 MapLibre raster source | Web Mercator；OpenTopoMap 常见上限 z17 | 地形/等高线、海图要素；非高清影像，国内林道较依赖 OSM | OpenTopoMap CC-BY-SA/OSM attribution，服务容量有限、无 SLA；OpenSeaMap 数据及图层各有许可并非通用测绘底图授权；不要批量抓公共服务器 | **仅专题叠加，生产应自托管或采购** |
| 高德开放平台 | SDK 官方地图可直接使用；开放平台未发现可供 MapLibre 直接生产使用的、明确公开 XYZ/WMTS 瓦片授权。不要仿造/抓内部 tile URL | 高德底图通常 GCJ-02；显示服务以其 SDK 坐标为准 | 中国日常清晰、POI/路网丰富，遥感影像可用性按产品和区域；这正是其导航消费用途优势 | key、配额、服务协议和展示要求；坐标转换 API 提供 GPS→GCJ 等，但不能认为坐标转换后可用于测绘。高德官方坐标体系与 WGS84不同 | **消费级导航可作独立参考，不应混入测绘主视图/采集** |
| 百度开放平台 | 官方百度 SDK 展示；未确认开放给 MapLibre 直连的合法公开 XYZ 瓦片接口 | BD-09（在 GCJ-02上二次偏移）；官方提供坐标转换 API | 中国消费地图清晰、POI强 | key/配额/SDK和展示条款；坐标转换是 API 坐标互通，不是测量级校准，偏差与转换误差不可作为控制 | **排除测绘主视图** |
| Google Maps Platform | Maps SDK for Android 是官方接入方式；不允许把瓦片接入 MapLibre；Map Tiles API 也受专门产品政策约束 | Google 内容坐标/投影由官方 SDK 管理；不能假设与项目坐标成果严格对齐 | 影像和道路在部分区域清晰，但中国大陆可达性、数据覆盖及本地合规不适合产品依赖 | 需 Google Cloud billing/key；地图内容仅限平台内用，禁止预取/批量下载/离线非许可使用、缓存再分发与从影像描绘建库；Android SDK 与 MapLibre 混合不解决许可边界 | **不接入** |
| 天地图/省级节点 | 现有 WMTS `img_w/cia_w`；MapLibre raster source 可接入，按用户 key/服务规则 | Web Mercator 瓦片；项目现用到 z18，应按实际元数据/有效分辨率控制；数据源可能存在测绘坐标标准与互联网坐标转换边界，需核底层元数据 | 官方国内覆盖稳定性相对优，影像/注记可用；乡村分辨率与日期仍需逐省实测 | 国家/省/市县节点提供公共服务；调用配额、商用、离线缓存/转售需看接口协议与授权，不能推定公众 key 可供商业 App 共用。高级授权价格未在公开官方渠道查到，需联系国家/省级节点商务 | **现有最合适国内在线参考，但确认商业、离线、用户 key 策略** |
| 客户自有影像/WMTS/WMS/XYZ/COG | MapLibre 可接 XYZ/TMS raster；WMTS 需转成兼容 URL 模板，WMS 参数请求可配置 source；COG 通常需服务端切片/范围请求适配 | 建议 EPSG:4490/CGCS2000 或 WGS84成果；若源影像是本地坐标/其他基准，客户提供转换参数/控制点 | 可达到客户航测/卫星分辨率（厘米至米），是林草调查最佳底图；完整性由客户数据负责 | B2B合同写明授权范围、设备/用户、地域、期限、离线缓存和派生数据权；私有部署成本取决于影像量和并发 | **私有版首选** |

## 坐标转换评估

- MapLibre 常见瓦片渲染 CRS 是 EPSG:3857；这只是显示投影，不意味着业务坐标要改成 Web Mercator。以 CGCS2000/WGS84 保存 GNSS 观测，投影/显示前做明示转换，并在 UI 标出数据基准。
- 高德提供坐标转换 API，把 GPS/百度等转换为高德坐标；百度转换服务可把 GPS/高德/腾讯坐标转换成 BD-09。两者目的是让点在自家互联网地图上对齐，而非提供国家测绘成果级坐标变换。API 在线、限额、供应商算法非透明，不能纠正影像正射误差、时相偏差或局部非刚性偏移。
- 以 GCJ-02/BD-09 地图为屏幕底图，同时把 WGS84 测点点位做“逆偏移”来对齐，画面可接近日常消费地图，但测点的屏显位置不再忠实表达真实坐标；导出/截图/测距容易误用。官方 SDK 内部坐标转换也不赋予影像数据的测绘授权。
- 应为生产采集设置 CRS 一致性门禁：不兼容源拒绝作为主采集底图；参考图层标红“消费互联网坐标，非测绘定位依据”；禁止基于其影像数字化并作为测绘成果。

## 自托管成本与运维路径

**矢量底图**：从 OSM PBF/Protomaps daily PMTiles 下载并按目标省域裁剪，使用 MapLibre 样式（Protomaps/openfreemap 的 Liberty、Bright、Fiord 可作为样式起点；中文字体需自行部署并检查字形覆盖）。如需从 PBF 重建，Planetiler 生成矢量瓦片；tileserver-gl 可发布 MBTiles/部分 PMTiles 或栅格化服务，Martin 更适合矢量/PMTiles服务。App 若直接读 PMTiles 可减少后端，但需实现并压测 Android Range 请求、本地缓存及更新。

**容量/费用估算（粗略工程量级，不是报价）**：全球 OSM PBF 数十 GB，区域 PMTiles 可从几十 MB 到数 GB，完整 Protomaps planet basemap 当前约120GB（z0–15）；对象存储 120GB 约数美元/月级，CDN 流量、请求与运维另计。全球 planet 自行 Planetiler 构建建议 16–32核、64–128GB RAM、NVMe 数百 GB；云上单次构建可达数十到数百美元量级，按更新周期摊销。只覆盖中国或业务省份并按所需 zoom裁剪，成本通常显著下降。生产需版本化、每日/每周更新、回滚、瓦片完整性/缺失监控，避免依赖上游热链。

**影像不建议从 Sentinel-2 拼到 z22**：即使缓存放大到高 zoom，也只有10m原生分辨率。做影像服务应使用客户/合法商业影像，GDAL/云优化 GeoTIFF 生成 COG 或 WMTS/XYZ 金字塔，放私有对象存储/CDN；合同约定禁止客户未授权数据外流。Maxar/Planet 等高分数据按区域、分辨率、年限和用途询价，不给通用公开单价。

## 推荐组合矩阵

| 版本/场景 | 默认底图 | 影像层 | 注记/专题 | 成本模型 |
|---|---|---|---|---|
| 公共版默认在线 | OpenFreeMap Liberty/Bright 矢量（明确 OSM 署名），预留自托管 PMTiles 回退 | 用户自行输入天地图 key 的 img_w；若商业运营要共用我方 key，先拿到书面授权；Sentinel-2 只作低清专题背景 | 同一矢量样式内中文路名；cia_w 可选但跟影像授权一起核 | 起步 $0 服务费但无 SLA；自托管增对象存储/CDN/运维费；天地图 key 配额约束 |
| 公共版稳定商用 | 自托管 Protomaps/OSM 区域 PMTiles + 自有 MapLibre style | 采购覆盖目标省份、明确 WGS84/CGCS2000对齐、允许 App/离线的影像授权；在获得书面商用权前不启用 Esri/Maxar | OSM 中文注记 + 天地图注记（仅在有授权且坐标对齐验证后） | 区域数据构建+对象存储/CDN；高分影像需询价，成本主要由影像授权驱动 |
| 私有版 B2B | 客户指定底图或自托管 OSM 矢量 | 客户自有正射影像/授权 WMTS/WMS/COG | 客户林班/小班/界线等私有专题服务 | 客户影像授权及部署、存储/带宽、实施费用写入项目报价；离线由客户数据权利决定 |

## 不要接 / 高风险清单

- 不要裸抓高德、百度、Google、Esri、Mapbox 或 OpenStreetMap 官方标准瓦片服务器；不要把公开浏览器/网页瓦片 URL 当成 API 服务。
- 不要把 GCJ-02/BD-09 底图与 WGS84/CGCS2000采集点叠加后宣称测绘无偏差；不要依赖坐标转换 API 达到测量控制精度。
- 不要对任何第三方影像做批量预取、离线打包、代理缓存、二次分发或影像描绘，除非对应合同/许可逐项明确允许。
- 不要以 MapTiler、Stadia 的免费额度部署我方营收/商业公共 App；其免费条款限制非商业/评估用途。
- 不要将 Sentinel-2 10m影像宣传为可替代高德/百度/Google的高分日常卫星底图。
- 不要把国外可达性视为国内外业可用性：上线前在目标省份移动网络/弱网环境测 DNS、TLS、首屏、漫游和断网恢复；关键任务配置本地离线数据和国内可达服务。

## 来源（官方文档优先）

- Esri 服务条款与第三方数据限制：https://www.esri.com/en-us/legal/terms/web-site-service
- MapTiler Cloud 定价：https://www.maptiler.com/cloud/pricing/；Cloud 条款（免费仅非商业/R&D、禁止批量下载、终端个人临时缓存）：https://www.maptiler.com/terms/cloud/
- Mapbox Offline Android 概览：https://docs.mapbox.com/android/maps/guides/offline/concepts/；离线限制：https://docs.mapbox.com/help/dive-deeper/mobile-offline/
- OpenFreeMap：https://openfreemap.org/ （商用、离线限制及技术说明）
- OSM 官方瓦片政策：https://operations.osmfoundation.org/policies/tiles/
- Protomaps PMTiles basemap 下载/ODbL 及约120GB说明：https://docs.protomaps.com/basemaps/downloads
- Stadia Maps 定价：https://stadiamaps.com/pricing；条款：https://stadiamaps.com/terms-of-service/
- Sentinel Hub / Copernicus Data Space 服务及免费/商业路径：https://dataspace.copernicus.eu/ecosystem/services/sentinel-hub；Sentinel Hub FAQ（试用不可商用）：https://www.sentinel-hub.com/faq/；Copernicus 法律声明：https://sgx.geodatenzentrum.de/web_public/gdz/lizenz/eng/sentinel_data_legal_notice_eng.pdf
- Google Maps Android policies（缓存、抓取、衍生内容限制）：https://developers.google.com/maps/documentation/android-sdk/policies；Map Tiles API policies：https://developers.google.com/maps/documentation/tile/policies；FAQ：https://developers.google.com/maps/faq
- 高德 API 目录（坐标转换 API）：https://lbs.amap.com/api；高德认证/配额 FAQ：https://lbs.amap.com/faq/account/certification/39670
- 百度坐标转换官方文档：https://lbsyun.baidu.com/docs/webapi?title=geoconv/guide/changeposition；百度坐标体系 FAQ：https://lbsyun.baidu.com/index.php?title=open/question
- 新一代天地图建设方案（省级/市县节点职责）：https://app.www.gov.cn/govdata/gov/202403/13/512938/article.html
- OSMF OSM 数据与瓦片服务器许可说明：https://osmfoundation.org/wiki/Licence/Licence_and_Legal_FAQ

## 待签约前核验

公开资料未能确认天地图“高级授权”的统一价格、外部商业 App 共用 key/离线缓存权；ESRI World Imagery 在中国的具体第三方影像授权范围；MapTiler/Mapbox/Stadia 在中国的服务级连通承诺；省级节点可公开商用的高分影像授权和更新频率。以上均应取得书面授权/报价，避免用试用 key 或网页瓦片替代合同。
