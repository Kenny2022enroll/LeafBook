# 叶舟 LeafBook

一款开源的 Android 电子书阅读器。

装好就能读，不用注册。书放在手机里，广告和统计都没有。想同步，用你自己的 WebDAV；想用 AI，填你自己的密钥。源码以 AGPL-3.0 公开，可以自己编译。

当前版本 0.2.0，仍在持续开发。

## 它能帮你做什么

**读各种格式的书**

- EPUB 2 / EPUB 3，支持目录、封面、脚注和 SVG 回退。
- TXT：自动识别 GB18030、Big5、Shift_JIS、EUC-KR、西里尔和西欧编码，去掉硬换行，按章节拆分。
- FB2，包括 `.fb2.zip` 和注释。
- Markdown：标题分章，支持链接和代码块。
- CBZ 漫画：一页一章，第一张图作封面。

**按自己的习惯读**

分页或滚动，五套纸张主题，五种翻页动画，点击、滑动或音量键翻页。字号、行距、段距、首行缩进和页边距可以手调；交给应用的话，它会按屏幕宽度和文字种类算一套。屏幕可以常亮，也可以压暗。

**留下你的想法**

长按选中整句，划线（八种颜色、三种样式），写笔记，加书签。能看目录、搜全书。EPUB 和 FB2 的脚注在当前页弹出，读完直接回去。

**听书**

用系统自带的语音引擎逐句朗读，页面跟着读到的句子走。不下载语音包。

**看自己读了多少**

今天、本周和累计的阅读时长，连续阅读天数，每日目标。

**整理书架**

封面、进度、分组、归档、搜索、批量删除，五种排序。文件没有封面时，应用按书名生成一张。重复导入同一本书会被跳过。

**在几台设备之间接着读**

进度、划线、笔记、书签和阅读设置通过你自己的 WebDAV 服务器同步。书本原件和封面也会传到这台服务器（可以关掉），按文件内容去重，另一台设备缺哪本才下载哪本。

**读不懂的段落，让 AI 讲讲**

选中一段文字，总结、讲解或翻译。任何 OpenAI 兼容的接口都行，密钥存在你自己的手机上，由 Android Keystore 加密。每次发送前默认会先问你。

**你的数据归你**

没有账号，没有统计，没有崩溃上报。只有你配好了 WebDAV 或 AI 并主动触发时，应用才联网。

## 还做不到的

PDF、MOBI、后台朗读、导出备份、全文索引、托管服务、应用商店内购。计划见 [路线图](docs/roadmap.md)。

已知问题：自动化测试里有 7 个没有通过，集中在 WebDAV 同步和设置页，正在修。

## 下载与安装

还没有发布安装包，请自己编译，步骤见下一节。

## 自己编译

需要 JDK 21 和 Android SDK（compileSdk 35），不需要模拟器。

```bash
export JAVA_HOME=/path/to/jdk-21
./gradlew assembleDebug
# 产物：app/build/outputs/apk/debug/app-debug.apk
```

跑测试：

```bash
./gradlew testDebugUnitTest :core:model:test :core:parser:test :core:layout:test :core:network:test
```

依赖默认从华为云镜像下载。想改用 Google Maven 和 Maven Central，加参数 `-Pleafbook.mavenMirror=none`。说明见 [settings.gradle.kts](settings.gradle.kts) 顶部的注释。

## 代码结构

```
app              导航、主题、文件打开意图、音量键
feature/         bookshelf · reader · settings · stats（互不依赖）
core/ui          设计系统、封面
core/data        导入、进度、标注、统计、同步、AI
core/network     OkHttp、WebDAV、OpenAI 兼容接口
core/datastore   设置存储、密钥加密、授权
core/database    Room 数据库
core/parser      EPUB / TXT / FB2 / Markdown 解析、编码探测（纯 JVM）
core/layout      分页与位置映射（纯 JVM）
core/model       领域模型
core/common      日志、时钟、哈希、调度器
core/tts         系统语音
```

`core/parser` 和 `core/layout` 不依赖 Android，解析和分页可以用普通 JUnit 测试。详见 [架构说明](docs/architecture.md)。

## 许可

代码以 AGPL-3.0 发布，见 [LICENSE](LICENSE)。你可以使用、修改和分发；修改后作为网络服务提供时，也要公开源码。用到的第三方库见 [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md)。

自己编译的版本包含全部功能。以后官方发到应用商店的版本，会把项目需要付费的托管服务（托管同步、托管 AI）放进 Pro；自建 WebDAV 和自带密钥的 AI 始终免费。商业设想见 [商业方案](docs/business-plan.md)。

## 参与开发

先读 [CONTRIBUTING.md](CONTRIBUTING.md)。适合上手的任务：CBZ 解析、导出和恢复备份、适配更多 TTS 引擎、繁简和日文排版、无障碍。提 PR 之前，请确认上面的测试命令全部通过。

English: [README.en.md](README.en.md)
