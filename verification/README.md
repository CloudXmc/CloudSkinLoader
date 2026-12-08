# r3 Fabric 五版本验证

生产基线为独立解压的 `CloudSkinLoader-Client-Source-15.1-build41-r3.zip`，不是上次的 build41 ZIP 或上次修改工程。部分纯验证工具和 Core 回归用例复用测试方法；来源在 `work/r3-verification/tool-provenance.json` 记录。旧生产代码、旧运行产物和旧测试结论均不作为本次产物。

协议／配置值与发行名称分开：配置版本保持 15.1 / 41，brand 必须包含精确 `|cloudskinloader:15.1.41-r3|`，同时拒绝旧 `|cloudskinloader:15.1.41|` 混入。打包名称读取 `build.info.json` 的 `release_version`。

## Core 回归和正式构建

完整 Gradle build 执行 Core 与 Common 的 JUnit。Core 的 16 个用例验证版本选择、26.2 渲染分支、26.3 SessionService 分支互斥、映射回退／重载匹配、冲突与必需转换失败拒绝、结果防御性复制。r3 自身品牌／配置契约由专门的 r3 测试检查。

## 官方字节码矩阵

准备来自 Mojang 官方元数据且 SHA-1 匹配的五个客户端到 `work/clients/<版本>.jar`，并运行 Gradle `:verification:writeVerificationClasspath`。随后：

```powershell
.\verification\Run-CompatibilityMatrix.ps1 -JavaHome $env:JAVA_HOME -ClasspathFile work/verification-classpath.txt -Artifact Bootstrap/build/libs/CloudSkinLoader_Fabric-15.1.4-r3.jar -ReportDirectory work/r3-fix-all/compatibility
```

逐版独立 JVM 检查官方协议／世界版本、转换规则选择与命中、BasicVerifier 栈和数据流、注入至 Common 的成员链接。它不证明 Common 全部业务和 GPU 渲染。

## 真实 Fabric Knot 增强矩阵

`verification/smoke/prepare-runtime.ps1` 可下载官方客户端和运行库；本次复用的只是已下载官方输入，仍逐项核验官方 SHA-1。执行：

```powershell
.\verification\smoke\run-deep-matrix.ps1 -JavaHome $env:JAVA_HOME -IncludeExactArtifacts -CheckWrongVersions
```

使用 Loader 0.19.5 / 0.20.1、Java 25、-Xverify:all。通用包与五个独立包共 20 个允许加载组合，并检查四个错版本拒绝。实际解析转换目标全部声明成员、调用 CacheKey/authlib 桥接与 ELYTRA 转换、链接修复后的 V2，以及调用 brand Mixin 并断言 r3 标记。所有结果绑定当前各 JAR SHA-256。

## 真实 NativeImage CPU 验证

Windows 下执行 `verification/smoke/run-native-smoke.ps1 -JavaHome $env:JAVA_HOME`。官方必要 LWJGL natives 逐 SHA-1 核验。每版在真实 Knot 中分配三张 NativeImage，验证生产 ImageSnapshot 在原图关闭后的两次像素恢复、透明/半透明值往返，并核对关闭后原生像素指针归零；同时断言品牌为 r3。

本工具不运行 Minecraft Main、窗口、GPU、登录或真实皮肤站网络请求，也不构成真实 Fabric 客户端渲染／联机测试。Paper/Folia 为服务端环境，不属于本客户端模组的验证目标。

15.1.4-r3另有正式Common/Core回归测试，覆盖三轮确认问题。`TextureTypeContextSmoke.java`检查真实Knot中的类型上下文捕获；新增修复后的NativeImage诊断与全量矩阵结果单独写入`work/r3-fix-all`，不覆盖15.1.3-r3的交付报告。测试桩只放test/work目录，禁止进入成品。不要原样运行断言“旧缺陷仍存在”的审查探针来判断修复是否通过。
