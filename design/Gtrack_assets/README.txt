Gtrack 品牌素材包

母版：最后确认的修正版 Logo。使用原始像素轮廓进行去底、颜色统一与 G 形通道填色，不重新绘制迷宫。
品牌色：深蓝 #01243C，橙色 #FE7402（由母版取样）。
01_Logo：标准透明、反白透明（保留橙色 G）、全白透明、白底与深蓝底版本。
02_App_Icon：1024x1024 浅色、深色及透明版本；App Icon 只保留迷宫，G 形通道填橙色。
03_iOS：现代 Xcode 通用 1024px AppIcon.appiconset，白底不含透明度。
04_Android：五种密度的传统及自适应 launcher 图标，复制 res 子目录到 app/src/main/res 并检查 Manifest 的 android:icon 指向 @mipmap/ic_launcher。若项目设置了 android:roundIcon，请同步调整引用。
本包为 PNG 位图素材，并非原生 SVG 矢量文件；未在实际项目中编译或上机测试。
