# CloudSkinLoader 定制版使用说明

本 fork 的首发客户端目标为 Fabric 1.21.11，固定配置版本为 `15.1` / `41`，客户端发行版本为 `15.1-SNAPSHOT-41-r3`，客户端发行标记为 `15.1.41-r3`。启动时会从内置代码重建 `CustomSkinLoader.json` 并覆盖磁盘文件；用户修改该 JSON、ExtraList 或 CSL 扩展默认源都不会改变内置源及顺序。Cloudskin (`https://cloudskin.top/csl/`) 为第一优先级皮肤源。

本 fork 使用独立 Fabric ID `cloudskinloader-bootstrap`、Java 包 `cloudskinloader.*` 和 `.minecraft/CloudSkinLoader/` 数据目录。Fabric 元数据声明与原版 ID `customskinloader-bootstrap` 冲突；两者同时安装时，Fabric Loader 会在启动前报冲突并要求移除旧版。配置文件仍名为 `CustomSkinLoader.json`，位置为 `.minecraft/CloudSkinLoader/CustomSkinLoader.json`。本次修复没有变更模组版本号或服务端握手标记。

服务器将 `CloudSkinLoaderGuard-1.0.4.jar` 放入 Folia 1.21.11 服务端 `plugins/` 目录。插件只接受客户端 brand 中精确的 `cloudskinloader:15.1.41-r3` 标记；旧版客户端将被拒绝。插件使用 Folia API 的 `Player#getClientBrandName()` 读取客户端 brand；纯 Bukkit API 没有标准客户端 brand 读取接口。插件等待默认 100 tick，未安装此版客户端或握手超时时，在客户端断开界面显示红色提示：

`您未安装小云朵交流群群文件万用皮肤补丁模组`

插件的 `config.yml` 可调整等待 tick 数；默认 100 tick。`messages.yml` 控制踢出文本。

## 构建

客户端模组使用仓库根目录的 Gradle wrapper 构建，Universal 安装包位于 `Bootstrap/build/libs/`。服务端插件使用 `ServerPlugin` 独立 Gradle 工程构建，依赖 Folia API 为 `compileOnly`，不会打进插件 Jar。

本地 Gradle 构建已通过。Fabric 客户端与真实 Folia 服务端联机验证仍待执行。

## 许可证

本项目基于上游 CustomSkinLoader（GPL-3.0-or-later）修改。分发 fork 时保留许可证、上游版权和对应源码。
