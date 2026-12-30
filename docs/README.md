# 文档导航

## KToast 2.0.0

三个模块均已发布到 Maven Central。新项目从[安装与第一条提示](../README.md#快速开始)开始。已有 1.x 项目请先阅读[旧调用对照](MIGRATION_2.md#旧调用对照)，升级后需要重新编译所有调用方。

| 场景 | 入口 |
| --- | --- |
| Kotlin 和 Java 全局提示、页面作用域 | [快速开始](../README.md) / [English](../README_EN.md) · [句柄与终态](MIGRATION_2.md#怎样判断提示是否结束) |
| Fragment 和 Compose | [绑定页面生命周期](MIGRATION_2.md#页面和-compose) |
| 样式、进度与完成反馈 | [模板与进度](MIGRATION_2.md#模板与进度) · [示例工程](../app/src/main/java/com/logan/ktoastapp) |
| 自定义内容、取消和调度 | [View 与 Compose](design/2.0.0-p6.md) · [运行契约](design/2.0.0.md) |
| 版本与兼容性 | [变更记录](../CHANGELOG.md) · [2.0.0 发布验收](releases/2.0.0.md) |

## 使用库

以下专题保留 **1.x** 的调用方式。使用 1.3.0 依赖时，请查看[旧版安装示例](https://github.com/logan0817/KToast/blob/217f27db33ee00f9412228ac0d72f5edd6cacaa4/README.md)。

| 文档 | 内容 |
| --- | --- |
| [核心用法](USAGE.md) / [English](USAGE_EN.md) | 样式、延时、队列、去重、取消、回调和自定义 View |
| [语义样式与品牌主题](STYLES.md) | 成功/失败等内置样式、品牌 XML、日夜配色与覆盖顺序 |
| [Activity 作用域](PAGE_SCOPE.md) | 页面停止与恢复、窗口约束、输入法、无障碍、主题和 Java 接口 |
| [LifecycleOwner 作用域](LIFECYCLE_SCOPE.md) | Fragment View 或独立生命周期绑定、停止与关闭规则 |
| [Compose 页面与内容](COMPOSE.md) | 点击事件、页面作用域、自定义 Composable 内容与 Preview |
| [运行策略](RUNTIME_POLICY.md) | 可选的待处理容量、等待超时、去重历史上限及拒绝原因 |
| [排障指南](../TROUBLESHOOTING.md) | 提示未显示、策略冻结、生命周期、工具链及设备测试诊断 |
| [版本变更](../CHANGELOG.md) | 已发布版本与待发布变更、兼容及迁移说明 |

## 开发与维护

| 文档 | 内容 |
| --- | --- |
| [贡献指南](../CONTRIBUTING.md) | 项目结构、环境、构建、验证、问题报告与 PR |
| [发布指南](RELEASING.md) | 三模块候选、正式签名、上传、审核与发布后验证 |
| [2.0.0 验收记录](releases/2.0.0.md) | 三模块签名、公开仓库、设备和兼容性 |
| [1.3.0 验收记录](releases/1.3.0.md) | 正式发布、三模块验证及本机发布方式 |
| [1.2.0 验收记录](releases/1.2.0.md) | 发布结果、CI 矩阵、产物摘要及覆盖限制 |
| [1.1.0 发布归档](releases/1.1.0.md) | 历史验收和正式发布证据，不作为当前操作步骤 |
| [版本路线](ROADMAP.md) | 已交付范围与待评估方向 |
| [2.0 设计与验收](design/2.0.0.md) | 公共契约、调度内核与分阶段验收 |
| [1.3.0 设计约束](design/1.3.0.md) | 样式、Compose、动画、兼容要求与验收标准 |
| [1.2.0 设计约束](design/1.2.0.md) | 设计取舍、兼容要求与验收标准 |

源码和 CI 候选使用 `-PVERSION=2.0.0-SNAPSHOT`。应用从 Maven Central 接入时使用正式版本 `2.0.0`。

## API 与架构

核心 Dokka 模块说明为 [API.md](API.md)，扩展为 [library-lifecycle/API.md](../library-lifecycle/API.md) 和 [library-compose/API.md](../library-compose/API.md)。生成 API 文档：

```bash
./gradlew :library-android:apiDocsJar :library-lifecycle:apiDocsJar :library-compose:apiDocsJar -PVERSION=2.0.0-SNAPSHOT --console=plain
```

HTML 分别位于 `library-android/build/docs/api-v2/index.html`、`library-lifecycle/build/docs/api-v2/index.html` 和 `library-compose/build/docs/api-v2/index.html`，并作为各模块的 `javadoc` 包发布。当前没有承诺另行托管的在线 API 站点。

`api/` 下的 JSON 是机器检查用的公开 JVM API 基线，当前版本按三模块的 `2.0.0` 清单严格比对。1.x 基线与增量仅用于历史审计。不得用当前扫描结果自动覆盖基线来消除兼容失败。

下图展示 1.x 的调用链。2.0 的调度和生命周期规则见[运行契约](design/2.0.0.md)。

![KToast 调用链](images/toast-call-flow-zh.svg)

该图概览全局与页面提示的共享调度路径；1.2.0 的准入治理和每轮生命周期代理详见[设计约束](design/1.2.0.md)。

## 文档维护约定

- 产品名称为 **KToast**，扩展名称为 **KToast Lifecycle** 和 **KToast Compose**；坐标使用 `ktoast`、`ktoast-lifecycle`、`ktoast-compose`，代码标识符保持既有命名。
- README 提供入门，专题指南解释当前行为，CHANGELOG 记录用户可见变更，发布指南提供当前步骤，逐版本归档保存历史证据。
- 文档默认使用中文；中英文首页与核心示例保持版本、默认值、依赖和行为一致。未翻译专题在英文入口标明语言。
- 保留现有 `README_EN.md`、`docs/API.md` 等已被引用或参与构建的名称；不为格式统一改变公开接口或发布坐标。
- 文件使用可辨识的功能名称；设计与验收记录按版本归档。旧 `NEXT_VERSION_PLAN.md` 保留导航，后续版本不会覆盖旧设计。
- 发布前检查相对链接、代码块、示例符号和版本状态；构建缓存、日志、签名材料、个人环境及临时报告不提交。
