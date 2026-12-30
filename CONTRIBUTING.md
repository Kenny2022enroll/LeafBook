# 参与 LeafBook

感谢你愿意花时间。这个项目最看重两件事：**不丢数据**、**读起来舒服**。任何改动如果可能让
用户的书或标注出问题，请在 PR 里明确说明风险与回滚方式。

## 环境

- JDK 21（`JAVA_HOME` 指向它）
- Android SDK，compileSdk 35；不需要模拟器也能编译和跑单测
- Gradle 由 wrapper 提供；默认使用华为云 Maven 镜像，海外网络可用
  `./gradlew -Pleafbook.mavenMirror=none …`

```bash
export JAVA_HOME=/path/to/jdk-21
./gradlew assembleDebug
./gradlew testDebugUnitTest :core:model:test :core:parser:test :core:layout:test :core:network:test
```

纯 JVM 的模块（只需要 JDK 21，不需要 Android SDK）：

```bash
./gradlew :core:sync:test       # 同步格式与合并规则
./gradlew :core:files:test      # 书与封面的存放规则
./gradlew :core:web:testDebugUnitTest   # 网页版的协议与服务器
```

## 代码位置

- 解析器：`core/parser`（纯 JVM）。新增格式请实现 `BookDocument`，并在
  `BookDocumentFactory.supportedFormats` 与 `detect` 里登记；坏文件必须抛 `ParseException`。
- 分页与位置：`core/layout`（纯 JVM）。改分页规则请先加 `PaginatorTest` 用例。
- 数据：`core/data`。导入、进度、标注、统计、同步、AI 都在这里；界面不直接碰 DAO。
- 网络：`core/network`。不得记录请求头/请求体（含密码、密钥、书内容）。
- 界面：`feature/*`，彼此不得依赖；共享组件放 `core/ui`。`app` 只做导航与进程级装配。
- 网页版：`core/web`。手机在局域网里当一个小服务器（`WebServerService`），别的设备用浏览器读。
  协议与传输是分开的：回答在 `WebApi.kt`，服务器在 `HttpServer.kt`；书的来处是手机自己的
  架子（`core/data` 的 `PhoneBookSource`），浏览器写的进度与划线直接落进手机自己的数据库。
- 同步格式：`core/sync`（纯 JVM）。文档格式、文件名、合并规则与请求配额的记忆都在这里，
  手机与别的设备共用同一份；改同步规则请同时看 `core/data/SyncRepository.kt` 与
  `core/web/WebApi.kt`，两边的行为必须一样。
- 文案：界面目前以中文为主，英文按模块逐步补齐；新增用户可见字符串请同时考虑英文长度。

## 注释与命名

- 注释用英文，解释“为什么”，不解释“是什么”。
- 公开 API 写 KDoc；私有函数靠命名与结构自解释。
- 金额、时间、大小、偏移等数字要写明单位与基准（epoch 毫秒、UTF-16 偏移、dp）。

## 测试要求

- 纯逻辑必须有 JUnit 测试；解析/分页的边界条件优先覆盖。
- 涉及数据库的改动请在 `core/database` 的 Robolectric 测试里补一条，尤其是级联与事务。
- 涉及同步的改动请扩展 `SyncRepositoryTest` 的“两台设备”往返。
- 不要用 `java.util.Random`（不可复现）；测试里用固定序列。
- 哈希只用 SHA-256；不要引入 MD5/SHA-1（安全扫描会拒绝）。

## 提交检查清单

- [ ] 全量测试通过（上面的命令）
- [ ] `./gradlew assembleDebug` 通过
- [ ] 没有把密钥、服务器地址、个人路径写进代码或测试
- [ ] 新增依赖说明理由，并确认 Apache-2.0/ MIT 等与 AGPL 兼容
- [ ] 用户可见行为变化写进 PR 描述；破坏性改动更新 `docs/roadmap.md`
- [ ] 如果改了排版/分页，附一张前后对比截图或一组位置断言
- [ ] 新增或删除了功能时，已按 [理念与取舍](docs/principles.md) 过一遍三道关，并在 `docs/decisions/` 留了记录

## 提交信息

用一句话说清“改了什么、为什么”，例如：

```
Fix stale sync state resurrecting the progress flag

A second upsert in the same sync wrote back a snapshot taken before the
first flag was cleared, so the other device's newer position could be
overwritten. Reload the row before clearing each flag.
```

## 讨论

- 大改动先开 issue：说明使用场景、备选方案、对数据格式的影响。
- 加功能或删功能，先按 [理念与取舍](docs/principles.md) 的三道关过一遍，在 `docs/decisions/` 留一条记录；维护者拍板才算数。
- 安全相关问题请不要公开细节，先私下联系维护者。
