<p align="center">
  <img src=".github/assets/cloudxmc.png" width="112" alt="CloudXmc">
</p>

<h1 align="center">CloudSkinLoader</h1>

<p align="center"><strong>CloudSkinLoader：多版本 Fabric 客户端皮肤加载定制项目。</strong></p>

<p align="center">
  <img src=".github/assets/cloudxmc-project.svg" alt="客户端模组">
  <img src=".github/assets/cloudxmc-status.svg" alt="源码迁移">
</p>

<p align="center">
  <a href="https://github.com/CloudXmc">组织首页</a> ·
  <a href="docs/organization/MIGRATION.md">来源与整理记录</a> ·
  <a href="docs/organization/CONTRIBUTING.zh-CN.md">参与贡献</a>
</p>

---

本次依据用户于2026-10-25后发的 `CloudSkinLoader-Client-Source-15.1-build41-r3-conflict.zip` 同步更新；来源SHA-256：`ffd92d6a4a205ba0156d8f5fcb2b58203a5d7d59131b8edcc8676d830a738112`。这是与同版Forge共享Common/Core修复的Fabric客户端工程。

本次沿用五个精确Minecraft版本：**26.1、26.1.1、26.1.2、26.2、26.3**。运行需Java 25，Fabric Loader >=0.19.5；实际Main前加载验证使用0.19.5和0.20.1。安装时从五个带`-mc<版本>.jar`后缀的包中选一个放入对应实例的`mods`目录。

继承上一轮已同步的隔离身份：Fabric ID为`cloudskinloader-bootstrap`，Java包为`cloudskinloader.*`，数据目录为`.minecraft/CloudSkinLoader/`，内嵌/发布的Common载荷为`CloudSkinLoader-Common*.jar`。配置和日志文件名保持`CustomSkinLoader.json`、`CustomSkinLoader.log`，Core位于新目录内的`Core/`。

**不会自动迁移、复制或删除旧`.minecraft/CustomSkinLoader/`目录。**旧配置、皮肤和缓存不会被本版自动读取；需要保留的用户本地文件请自行备份后按新目录放置。Fabric 元数据以 `breaks: {"customskinloader-bootstrap": "*"}` 明确拒绝与原版/旧 ID 模组同装。请移除原版旧包，每个实例只安装一个对应版本的本模组。

保留固定11源与Cloudskin首源、启动覆写配置的r3合同、`CustomSkinLoader/…` User-Agent、协议15.1/build41与精确brand `|cloudskinloader:15.1.41-r3|`。顶层类仍是`CustomSkinLoader`。保留用户指定512×512头像、原作者、GPL全文及NOTICE；没有改用新ZIP内的上游默认头像。

本次新 ZIP 相比前一份仅新增 Fabric 旧 ID 冲突声明并更新 FORK 说明，生产 Java 与共享修复保持不变。

本版同时继承Fabric 15.1.4-r3已修复功能与Forge 15.2.1-r3的共享修复：档案/HTTP缓存、异步臂型、资源代次、跨进程Common发布、日志并发、纹理坏缓存恢复/限额/截止/真实取消、用户名编码和不透明档案身份等。发布索引与CI按五个精确Fabric包生成，排除内部组装模板，不发布Forge、NeoForge或Quilt兼容声明。

每次完整启动客户端时递归清理 `.minecraft/CloudSkinLoader/caches/`、档案缓存和当前纹理缓存目录。初始化阶段专用纹理目录尚未设置时，纹理目录按回退规则指向 `.minecraft/assets/skins/`，该目录内其他功能共用的皮肤图片缓存也会重新下载。失败的单个目录会记录警告，不阻止模组启动。清理不会在返回标题界面或重新连接服务器时再次运行；冷缓存可能增加网络请求和短时加载。

构建器使用JDK25，生产字节码目标Java21：

```powershell
.\gradlew.bat clean build :verification:writeVerificationClasspath --no-daemon
```

已核验本地官方输入时可离线构建：

```powershell
.\gradlew.bat clean build :verification:writeVerificationClasspath '-Pminecraft_manifest=work/metadata/26.3.json' '-Pfabric_manifest=work/metadata/fabric-loader-0.19.5.json' --offline --no-daemon
```

源码包不含游戏、公共依赖或native二进制。验证入口在`verification/`；实际测试数量和成品指纹见交付报告，不能用旧版结果替代本版验证。`Bootstrap/build/libs/CloudSkinLoader_Fabric-15.3.1-r3.jar`只是内部组装模板，不在本次交付中。

上游 README 与历史 FORK 原文保存在 `docs/upstream/`，本次新 FORK 原文为 `FORK-使用说明-r3-conflict原文.md`。其中Universal、旧构建状态和服务端插件描述属于来源历史，不代表本次交付范围。

此项目是客户端模组，不添加Paper/Folia、plugin.yml、数据库或服务端GUI。未运行Minecraft Main、完整窗口/GPU或真实登录/联机测试。静态检查、单元测试和Gradle构建成功，不等于真实Fabric客户端完整运行测试；静态检查、单元测试和 Maven/Gradle 构建成功，不等于真实 Folia 服务端运行测试。
