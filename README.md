# 叶舟 LeafBook

一叶小舟：书在岸上，人从水上走。

LeafBook 是一款开源的 Android 电子书阅读器。它离线优先、没有账号、没有广告、没有遥测；书留在你自己的手机里，同步可以放在你自己的 WebDAV 上，AI 可以用你自己的密钥。所有功能都由本仓库的代码实现，任何人都能自己编译。

> 项目状态：0.1（MVP）。全部模块共 455 个单元测试（JVM 与 Robolectric），Debug 与 Release APK 均可构建；但**尚未在真机/模拟器上做过人工验收**，请把当前版本当作可以读、可以改的基础，而不是已经打磨好的成品。

## 功能

| 方面 | 现在能做什么 |
| --- | --- |
| 格式 | EPUB 2 / EPUB 3（导航、封面、脚注、SVG 回退）、TXT（BOM、GB18030/Big5/Shift_JIS/EUC-KR/西里尔/西欧编码自动探测、硬换行重排、章节识别）、FB2（含 `.fb2.zip`、注释体）、Markdown（标题分章、setext、链接、代码块）、CBZ（漫画：按文件名自然排序，一页一章，首图作封面） |
| 阅读 | 分页与连续滚动；五套纸张主题；字号五档，行距、段距、首行缩进与页边距按屏幕宽度和这本书的文字自动适配（可随时切回手工）；五种翻页动画；点击/滑动/音量键翻页；屏幕常亮；屏幕压暗 |
| 标注 | 长按整句选中（触摸层有问题的屏幕可改成双击选中）；八种颜色、三种样式；笔记；书签；目录跳转；全书搜索；EPUB/FB2 脚注以弹窗显示，不离开当前页 |
| 朗读 | 系统 TTS 逐句朗读，页面跟随当前句子，停止/继续；不下载语音包 |
| 统计 | 今日、本周、累计阅读时长；连续阅读天数；每日目标；正在读的书 |
| 书架 | 封面（缺失时按书名生成书衣）、进度条、网格、五种排序、分组、归档、搜索、批量删除；导入时按内容哈希去重 |
| 同步 | 自建 WebDAV：阅读进度、划线/笔记/书签、阅读设置。书本身不上传，两台设备按内容哈希匹配同一个文件 |
| AI | 任意 OpenAI 兼容接口（BYOK）：对选中段落总结、讲解、翻译，流式输出；默认每次发送前确认；密钥用 Android Keystore 加密 |
| 隐私 | 无统计、无崩溃上报、无账号；只有在你配置并触发时才连接 WebDAV 与你自己的 AI 接口 |

尚未实现：PDF / MOBI、后台朗读、导出备份、全文索引、云端托管服务、商店结算。见 [路线图](docs/roadmap.md)。

## 构建

需要 JDK 21 与 Android SDK（compileSdk 35）。不需要模拟器。

```bash
export JAVA_HOME=/path/to/jdk-21
./gradlew assembleDebug
# 产物：app/build/outputs/apk/debug/app-debug.apk
```

跑测试（JVM 单测 + Robolectric）：

```bash
./gradlew testDebugUnitTest :core:model:test :core:parser:test :core:layout:test :core:network:test
```

Maven 镜像：默认走华为云镜像（`gradle.properties` 中的 `leafbook.mavenMirror=huawei`），也可以用 `-Pleafbook.mavenMirror=none` 改回 Google Maven + Maven Central。见 [settings.gradle.kts](settings.gradle.kts) 顶部注释。

## 模块

```
app              导航、主题、文件打开意图、音量键
feature/         bookshelf · reader · settings · stats（互不依赖）
core/ui          自有设计系统（纸墨配色、字阶、自研控件）、封面
core/data        仓库层：导入、进度、标注、统计、同步、AI、AppGraph
core/network     OkHttp、WebDAV 客户端、OpenAI 兼容流式客户端
core/datastore   DataStore 设置存储、Android Keystore 加密、授权闸门
core/database    Room（书、进度、划线、书签、分组、阅读日志、同步状态）
core/parser      EPUB / TXT / FB2 / Markdown 与编码探测（纯 JVM）
core/layout      分页与位置映射（纯 JVM）
core/model       领域模型与文本坐标
core/common      日志、时钟、哈希、调度器
core/tts         系统 TTS 封装
```

`core/parser` 与 `core/layout` 是纯 Kotlin JVM 模块，不依赖 Android，因此解析和分页可以在普通 JUnit 中跑，速度快、回归成本低。详见 [架构说明](docs/architecture.md)。

## 许可证与商业模式

代码以 **AGPL-3.0** 发布（见 [LICENSE](LICENSE)）。你可以自由使用、修改、分发；如果你把修改后的版本作为网络服务提供，也需要公开修改后的源码。依赖库的许可证与署名见 [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md)。

从源码编译的版本**解锁全部功能**。只有项目自己发布到应用商店的构建，才会把需要项目付费的托管服务（托管同步、托管 AI）放在 Pro 之后；自建 WebDAV 同步与自带密钥的 AI 永远免费。这不是功能阉割，而是让许可证允许的每一份构建都完整可用。商业设想见 [商业方案](docs/business-plan.md)。

## 参与

- 阅读 [CONTRIBUTING.md](CONTRIBUTING.md)：构建、测试、模块依赖规则、提交检查。
- 适合上手的任务：CBZ 解析、导出/恢复备份、更多 TTS 引擎适配、繁简/日文排版细节、无障碍。
- 提交改动前请确认 `./gradlew testDebugUnitTest :core:model:test :core:parser:test :core:layout:test :core:network:test` 全绿。

English: [README.en.md](README.en.md)
