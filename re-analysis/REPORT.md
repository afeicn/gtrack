# 奥维互动地图（OvitalMap）逆向分析报告
**目标**：判断「我们能否自己做一个奥维互动地图」
**样本**：`com.ovital.ovitalMap` v10.7.5.37197（versionCode 1075056），从本人手机（adb, 设备 798561d6）拉取
**APK SHA-256**：`066197c8d7fa375d2db6e816fd5e4f959ae4b68e5f692de062c1ff7055f5d0df`（93 MB）
**工具**：REA CLI 6.5.0 + jadx-headless-mcp 0.7.1（SHA-256 校验通过）+ unzip/strings/readelf
**证据文件**：`android-package-evidence.json`、`all-classes.json`、`cls_JNI*.json`、`AndroidManifest.xml`、`classes.txt`
**性质声明**：全部为静态观察（APK 从未执行），结论区分「观察 / 推断 / 未知」。

---

## 1. 一句话结论

**不建议整体克隆。** 奥维的核心竞争力不是 App 界面，而是 ①一个约 15 年积累的 169 MB 单体 C++ 地图引擎（静态链接了 GDAL/PROJ/GEOS/FFmpeg/OpenSSL/ImageMagick/Irrlicht 全家桶，137 MB 机器码），②一套私有二进制对象同步协议和云端，③「聚合各家地图瓦片 + 卖自有合规数据」的灰色数据生意和硬件生态。功能本身没有不可逾越的技术壁垒，但**全量对齐 ≈ 一个 20 人团队 5 年以上的投入**；而**做一个聚焦子集（MVP）在 3–6 个月内完全可行**——前提是想清楚地图数据从哪来（这是真正的生死线，不是代码）。

---

## 2. 产品是什么（功能地图）

从 AndroidManifest 的 ~300 个 Activity 命名（开发者用拼音直白命名）可直接还原全部功能域：

| 功能域 | 证据（Activity/类名前缀） | 说明 |
|---|---|---|
| 地图浏览与图层 | `ChooseMap` `CusMap*`(12个) `SysmapLayer*` `TileMgr` `DownloadMap` `QuickMapSwitch` | 系统地图 + 自定义地图源 + 离线瓦片下载 |
| 轨迹 | `MapTrack*`(15个) `SetTrackRecord` `MapTrackProfile/Simplify/Ellipse/Station` | 记录、剖面、简化、站点、3D 轨迹漫游 |
| 标称/图形对象 | `MapMark*` `MapShape*` `SignAttach*`(8个) `PointBatchEdit` | 点/线/面 + 附件（照片/音频）+ 批量编辑 |
| 坐标系/测绘 | `Prj*` `MercatorCoord` `CoordBatConv` `CalcSevenParam` `AddSevenParam` `CustomCoordSet` `GetAreaHighestAlt` | 七参数/三参数转换、CGCS2000/UTM/EPSG/WKT、自定义坐标系 |
| CAD/GIS 数据 | `Cad*` `PreLoadDxf` `ShpImportOpt` `OsmImportOpt` `KmlExport` `DbfAttr` `ShapeTopology` | DXF/SHP/OSM/KML/DBF 导入导出 |
| 3D | `Set3dModel*`(5个) `Choose3d` `Panorama` `CadTool3DView` `SetBeeline3DView` | 3D 模型、倾斜摄影/3D Tiles、全景 |
| 好友/团队/社区 | `Fnd*`(好友) `Qun*`(群) `Team*` `Bbs*` `Chat` `Forum` | 位置共享、好友、群组、论坛、聊天 |
| 云同步/备份 | `Cloud*`(7个) `MapObjSync` `BackupAndRecovery` `DataTransfer` | 对象级云同步、备份恢复 |
| 外接设备 | `ExtDev*`(9个) `Unit*`(8个) `FindSyncDevice` `Ptp*` | 蓝牙 GPS 终端、定位器、北斗短报文类设备生态 |
| 企业版 | `Comp*`(10个) | 企业服务器、组织用户、共享图层 |
| 商业化 | `Vip*`(7个) `Ob*`(奥维币) `CgBuy` `Cresda*` `AppPay` | VIP 订阅、奥维币、长光卫星(Jilin-1)影像购买、支付宝/微信支付 |

第三方集成（manifest）：支付宝、微信、高德定位(APS)、华为 HMS/小米/OPPO/vivo/荣耀推送、跳转高德/百度/谷歌地图导航。

**产品定位（引擎内嵌原文）**：“OvitalMap is a cross-platform map browser developed by Beijing Ovital Software Co.,Ltd. based on Google map API and Bing map API … OvitalMap does not own the data packet of those maps”——官方自己承认**不拥有地图数据**。

---

## 3. 技术架构（逆向观察）

### 3.1 总体形态：瘦 Java 壳 + 单体 C++ 引擎

```
Java/Kotlin UI 层（9,515 类，其中自有仅 ~1,100）
  com.ovital.ovitalMap   1,012 类（Activity/View/适配）
  com.ovital.ovitalLib      60（控件库）
  com.ovital.locate         17（定位封装）
  其余 = HMS/推送/Guava/Kotlin/media3/CameraX 等 SDK
        │  16 个 JNIO* 桥类，共 ~2,300 个 native 方法
        ▼
lib/arm64-v8a/libovitalMap.so   169 MB（.text 137 MB）
  = 自研引擎 + 静态链接开源全家桶
```

- 渲染：`oGlSurfaceView` + OpenGL ES 2（libGLESv2 符号）；3D 用 **Irrlicht** 引擎 + **GeoVisEarth** 三维地球（tiles%d.geovisearth.com）。
- 存储：SQLite（配置、对象库、缓存）。
- Java 层几乎无业务逻辑：登录、同步、对象树、坐标转换、搜索、导航全部在 native 侧（见 §3.3）。

### 3.2 引擎里静态链接的开源组件（strings 观察）

| 组件 | 作用 | 证据 |
|---|---|---|
| **GDAL/OGR** | 全部地理数据格式读写（KML/GPX/DXF/SHP/GeoJSON/TIFF…） | `osgeo.org/gdal`、`ogr.maptools.org`、驱动名 |
| **PROJ 9.x** | 投影与大地基准（含全球 geoid 格网下载表） | `cdn.proj.org`、`PROJ 9.0/9.2/9.6` 字符串 |
| **GEOS** | 几何拓扑运算 | `geos` 符号 |
| **FFmpeg** | 视频/音频附件 | libavcodec/libavformat/libswscale 符号 |
| **OpenSSL / libcurl / libpng / libjpeg / freetype / expat / zlib** | 网络与图像 | 符号 |
| **ImageMagick 6.8/7.0** | 图像处理（水印、标称图标） | 版本字符串 |
| **Irrlicht** | 3D 渲染 | `irrlicht.sourceforge.net` |
| Mapbox Vector Tiles 支持 | MVT 瓦片 | `Mapbox Vector Tiles` 字符串 |

**推断**：169 MB 中大部分是上述 OSS；自研代码估计 .text 在 10–30 MB 量级（未知精确值），对应 10 年以上、多名 C++ 工程师的积累。

### 3.3 JNI API 面 = 引擎能力清单（观察）

| 桥类 | 方法数 | 覆盖 |
|---|---|---|
| JNIOMapSrv | 1,027 | 对象树/属性、地图缓存、七参数计算、3D 模式、脚本、水印… |
| JNIOCommon | 564 | 通用算法、EXIF、UTM、二维码、自定义地图校验(`checkCusMap`)、模板(`SetCusMapTemplateXml`) |
| JNIOMapLib | 267 | 引擎初始化(`InitOmap`)、瓦片请求(`RequestMap`)、搜索、导航、DXF/3DS/SRTM 解码、对象哈希同步(`SendObjHashInfo*`/`DiffObjHashItem*`) |
| JNIOmClient | 249 | 好友/群/单位/服务器对象、登录 token |
| JNIOm3d | 62 | 3D 视角、太阳时、模型碰撞 |
| 其余 11 类 | ~130 | 设备、分享、企业、解码、多语言、单位换算 |

**关键观察**：对象同步走**私有二进制哈希协议**（ObjHashItem 分块 diff/sync），这是「多端同步 + 好友分享 + 云端」的地基，也是复刻时最被低估的工作量。

### 3.4 数据源与云端（strings 观察）

- 系统地图：Google（`cbk0.google.com/cbk`、`maps.google.com/maps/api/elevation`）、Bing（logo 符号）、天地图（`map.tianditu.gov.cn`，用户自备 key：`SelTiandituApiKeyActivity`）、腾讯（`map.qq.com`）、OpenStreetMap、Mapbox。
- 自有云：`gpsov.com`（老服务端）、`omap.map-world.com.cn`、`ovital.21atcloud.com.cn`（3D Tiles、中国区域瓦片 `img/china%d/3857`）、`ovital.jl1mall.com`（**长光卫星 Jilin-1 商城**合作卖影像）。
- 高程：SRTM 本地解码 + Google elevation API + geoid 格网。
- 自定义地图：URL 模板机制（`map.%s.com`、模板 XML、二维码分享自定义地图配置）——这是奥维用户生态的核心玩法。

---

## 4. 「自己做一个」的可行性拆解

### 4.1 技术上：没有不可复刻的部分

现代开源生态比奥维当年（2010 年代自研瓦片引擎）强得多：

| 奥维自研的部分 | 今天可直接用的开源替代 |
|---|---|
| 2D 瓦片地图渲染引擎 | **MapLibre GL Native**（跨平台，矢量瓦片、离线、3D 地形） |
| GDAL/PROJ/GEOS | 同样可用（甚至就是奥维在用的） |
| 3D 地球 | CesiumJS / MapLibre 3D |
| 轨迹记录 | 手机 OS 定位 API + 简单算法 |
| DXF/SHP/KML 读写 | GDAL/OGR 一行搞定 |
| 对象云同步 | 通用 CRDT/同步框架或普通 REST+版本化 |

### 4.2 真正的成本在「广度」而不是「深度」

奥维 = 地图浏览器 × GIS 工具箱 × 社交/团队 × 硬件生态 × 内容社区。按功能域估算（3–5 人熟练移动端+GIS 团队）：

| 范围 | 工作量 | 说明 |
|---|---|---|
| **MVP**：地图浏览（多源瓦片+离线下载）、标称/轨迹/图形记录与编辑、KML/GPX 导入导出、简单分享 | **3–6 个月** | MapLibre 打底，全是常规移动端开发 |
| 测绘级坐标系统（七参数、自定义投影、CGCS2000） | +2–3 个月 | PROJ 现成，UI 工作为主 |
| 对象级多端云同步 + 团队位置共享 | +3–6 个月 | 协议设计 + 服务端，奥维的护城河之一 |
| CAD/DXF、3D 模型、拓扑、脚本引擎等专业工具 | +6–12 个月 | 长尾，逐项堆 |
| 外接硬件生态（蓝牙 GPS 终端、北斗短报文） | 持续投入 | 是硬件生意，不是纯软件 |
| 社区/论坛/群组 + 运营 | 持续投入 | 网络效应，钱买不来时间 |
| **全量对齐** | **≈ 20 人 × 5 年** | 奥维自己就是这么走过来的 |

### 4.3 生死线：地图数据合规（比代码风险大一个量级）

1. **奥维的根基是灰色地带**：聚合 Google/Bing 瓦片在中国大陆既违反 Google/Bing ToS，也是被墙/不稳定的来源；奥维靠「用户自选地图 + 不拥有数据」的免责声明活了十几年（引擎内嵌声明原文可证）。**新入场者今天照抄这条路，App 上架和运营风险远大于 2012 年的奥维**（应用商店审核、测绘资质——互联网地图服务在中国需要**导航电子地图制作/互联网地图服务甲级资质**或挂靠）。
2. 合规路线只有两条：
   - **天地图/高德/百度官方授权**（免费 key 有商用限制，商用要谈）；
   - **OpenStreetMap + 自有/采购数据**（OSM 在中国大陆路网覆盖可用但 POI 弱；卫星影像需采购，如奥维与长光卫星的合作——这是商务壁垒不是技术壁垒）。
3. 复刻**功能**不侵权（功能不受版权保护）；但**不得**复用其私有同步协议、美术资源、名称商标，且直接抓取其云端瓦片服务（`21atcloud`/`jl1mall`）属于明确侵权。

### 4.4 商业面（决定「要不要」而非「能不能」）

- 奥维收入：VIP 订阅 + 奥维币 + 硬件 + 企业版 + 卫星影像分销。个人用户付费意愿低，核心付费方是**户外/测绘/工程/电力/林业等行业团队**。
- 市场现状：两步路、六只脚、Locus、Gaia 等已分食户外场景；奥维的差异化是「测绘级工具 + 自由加图源 + 团队协同」。
- 直接对标=红海+资质壁垒；**切入空白**（如某行业的现场作业协同、AI 辅助的野外数据整编）才有胜算。

---

## 5. 决策建议

| 选项 | 判定 |
|---|---|
| A. 全量克隆奥维 | ❌ 不建议。20人×5年 + 测绘资质 + 数据采购，且对方有 15 年先发和网络效应 |
| B. 做「奥维式」MVP（多源地图+轨迹+标称+KML，MapLibre 打底） | ✅ 技术可行，3–6 个月出可用版本；但先解决**图源合规**再写第一行代码 |
| C. 做垂直场景（行业巡检/户外团队/工程放样）的窄版奥维 | ✅✅ 推荐路径：MVP 同 B，功能广度按行业需求裁剪，避开奥维正面 |
| D. 只做引擎/组件（如给现有产品加离线地图+DXF 能力） | ✅ 成本最低，GDAL+MapLibre 直接集成，1–2 个月 |

**行动前置项（无论选 B/C/D）**：
1. 确认目标场景的地图数据来源与预算（天地图商用授权 / OSM / 采购影像）；
2. 确认是否需要互联网地图服务资质（国内 to C 发布基本绕不开）；
3. 技术选型：MapLibre GL Native + GDAL/PROJ + 移动端原生，不必自研渲染引擎——奥维自研是因为它起步于 2010 年。

---

## 6. 证据与局限

- 观察：APK 清单/manifest/类清单/JNI 方法签名/strings 均出自 REA 证据（`evidence_id` 见 JSON 文件）与 shell 工具（unzip/strings/readelf，标注为普通 shell 观察）。
- 推断：自研代码体量、工作量估算、商业判断为分析者推断。
- 未知：未执行 APK，未抓包验证运行时行为；未分析 iOS 版与桌面版；未逆向 native 代码内部算法（需要 Ghidra/IDA，本机未配置）；`.so` 内自研/OSS 代码占比未精确切分。
- 合规声明：本次分析用于产品可行性评估；任何复刻只应参考功能与公开行为，不应复用其私有协议、代码、数据与服务。
