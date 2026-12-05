# MCP 查证 —— 原版源码 / Fabric 文档 / mixin 校验

开发机（DSH）挂了三个 MCP 服务，模型侧工具名带 `mcp__<server>__` 前缀。它们解决同一件事：**别凭记忆写原版成员名与注入点**。

| 服务 | 前缀 | 用途 |
| --- | --- | --- |
| minecraft-dev | `mcp__minecraft-dev__` | 反编译/搜索 Minecraft 源码、映射互转、mixin 与 access widener/AT 校验、版本对比、模组 jar 分析 |
| fabric-docs | `mcp__fabric-docs__` | 官方 Fabric 文档检索（已 pin `1.21.11`） |
| baritone-docs | `mcp__baritone-docs__` | Baritone API 文档（`ClientContext.baritoneBridge` 桥接时用） |

口径固定：`minecraft_version=1.21.11`、映射 `mojmap`（`build.gradle` 用 `loom.officialMojangMappings()`）。写代码一律用 Mojang 官方名；社区示例、旧教程里的 Yarn 名先用 `find_mapping` 转成 mojmap，别把两种名字混进同一处。

> 没挂 MCP 的机器上这些工具不存在。此时按仓库源码与 `references/` 判断，**不要**在代码注释或提交信息里声称调用过 MCP。

## 1. minecraft-dev

### 1.1 读源码

| 工具 | 参数要点 |
| --- | --- |
| `get_minecraft_source` | `version`、`className`（全限定 Mojang 名，如 `net.minecraft.client.Minecraft`）、`mapping: mojmap`；可用 `startLine` / `endLine` / `maxLines` 截取 |
| `decompile_minecraft_version` | 整版反编译；`version`、`mapping`。默认自动下载 + 重映射，`force` 才重做 |
| `search_minecraft_code` | `query`（支持正则）、`searchType: class`/`method`/`field`/`content`/`all`、`limit` |
| `index_minecraft_version` → `search_indexed` | 先建索引，再全文搜；`search_indexed` 支持 `AND`/`OR`/`NOT`、`"短语"`、前缀 `foo*` |

首次对 `1.21.11` 调 `get_minecraft_source` 或 `decompile_minecraft_version` 要下载客户端 jar、重映射、反编译（数分钟、几百 MB 磁盘），之后走缓存。别在一次任务里反复 `force`。

### 1.2 映射与注册表

| 工具 | 用途 |
| --- | --- |
| `find_mapping` | `symbol` + `sourceMapping`/`targetMapping`（official / intermediary / yarn / mojmap）互转，方法带描述符 |
| `get_registry_data` | `registry` 取 `blocks`/`items`/`entities`/`biomes` 等；查 ID，别猜 |
| `list_minecraft_versions` | 本机已缓存版本与可下载版本 |

### 1.3 写 mixin（必须校验）

| 工具 | 用途 |
| --- | --- |
| `analyze_mixin` | 传 Java 源码字符串或 jar/目录路径，`mcVersion: 1.21.11`、`mapping: mojmap`；解析 `@Mixin` 注解、校验注入目标、给出修复建议 |
| `validate_access_widener` | 传 `evernight.accesswidener` 的内容或文件路径，`mapping: mojmap`（文件是 `named` 命名空间，条目名就是项目 dev 名）；校验条目存在与签名 |
| `validate_access_transformer` | 同形态；`extraFiles` 用于多个 AT 之间的冲突检查（Forge/NeoForge 场景） |

顺序：`get_minecraft_source` 看目标方法与注入点 → 写 mixin → `analyze_mixin` → 登记 `evernight.mixins.<分类>.json` → `gradlew.bat build`。

`method` / `target` 的描述符按 Mojang 名写；仓库里带 `remap = false` 的注入点（如 `BoolArgumentTypeMixin`）用的是 dev 名，改签名时要逐字核对。

**边界**：`analyze_mixin` 校验的是注解形状与 Minecraft 侧目标；本仓库自定义类型（`ClientContext`、事件、HUD 基类等）它没有源码可对照，报「未解析/未知类型」不代表注入点错，不要据此改注入点。它不能替代编译，最终以 `gradlew.bat build` 为准。

### 1.4 第三方/可选模组 jar

| 工具 | 用途 |
| --- | --- |
| `analyze_mod_jar` | `jarPath`；读元数据、依赖、入口、mixin 配置；`includeAllClasses`/`includeRawMetadata` 控制细节 |
| `decompile_mod_jar` | 反编译进本地缓存；`mapping` 要与 jar 当前映射一致（映射前先用 `remap_mod_jar`） |
| `remap_mod_jar` | `inputJar`、`outputJar`、`toMapping: mojmap`、`mcVersion` |
| `search_mod_code` / `index_mod` + `search_mod_indexed` | 在反编译结果里找类/方法/字段 |

典型对象：Litematica `0.26.16`、MaLiLib `0.27.20`、Baritone（`run/mods` 下），以及 `integrations/` 里的可选模组。路径直接给 Windows 形式即可（工具同时接受 WSL 路径）。

### 1.5 版本差异

`compare_versions(fromVersion, toVersion, mapping, category)` 看概览，`category` 取 `classes` / `registry` / `all`；`compare_versions_detailed(..., packages, maxClasses)` 看方法/字段级变更。升级 `minecraft_version` 或移植模块时先跑这个。

## 2. fabric-docs

已 pin `1.21.11`（`version_info` 确认），检索结果只含该版本文档。

| 工具 | 用途 |
| --- | --- |
| `search_docs` | `query`、`limit`；返回 `slug`、标题、分类、评分、摘要 |
| `get_doc` | 按 `slug` 读整页 Markdown（代码 include 已解析） |
| `list_pages` / `list_categories` | 浏览目录与分类计数 |
| `get_builtins` | 分类下的惯用法清单（先查有没有现成扩展点，别重造） |

**更新**：文档来自本机 `FabricMC/fabric-docs` 克隆（DSH 的 mcp-manager 配置里的 `FABRIC_DOCS_DIR`）。在该克隆目录 `git pull`，再到 DSH「设置 → MCP」重启 `fabric-docs`；升级项目版本时同步改 `FABRIC_DOCS_VERSION`，否则会拿旧版文档套新 API。

## 3. baritone-docs

| 工具 | 用途 |
| --- | --- |
| `baritone_search_docs` | 模糊搜索，返回相对路径 |
| `baritone_read_doc` | 按 `baritone/...` 路径读全文 |
| `baritone_refresh_docs` | 从 GitHub 拉取/更新本地缓存；**新机器第一次必须跑** |

只在改 `integrations/` 的 Baritone 桥接或相关模块时用，字段隔离规则见 `references/module-settings.md` §6。

## 4. 组合流程

1. **新增/修改 mixin**：`get_minecraft_source`（确认目标方法真实签名）→ 写 → `analyze_mixin` → 登记 mixin 清单 → `gradlew.bat build`。
2. **调用原版 API**：`search_minecraft_code` 确认类/方法在 `1.21.11` 官方映射下存在与可见性；注册表项走 `get_registry_data`。
3. **接可选模组**：`analyze_mod_jar` →（需要时）`remap_mod_jar` → `decompile_mod_jar` → `search_mod_code`；字段仍按桥接隔离。
4. **升级 Minecraft 版本**：`compare_versions_detailed` 定位破坏点 + 改 `fabric-docs` 的 pin 版本 + 全量 `build`。

## 5. 坑

- 反编译缓存与索引都落本机磁盘；`force: true` 或重复 `decompile` 会白等几分钟。
- 反编译结果里的合成/桥接方法与运行时字节码不完全一一对应，以编译通过为准。
- `1.21.11` 的官方名换过一批（例：`net.minecraft.resources.Identifier`，旧 mojmap 叫 `ResourceLocation`）；抄网上代码前先 `find_mapping` 核对，别直接粘。
- `analyze_mixin` 的「通过」不等于行为正确：注入点选 `HEAD` 还是 `RETURN`、要不要 `cancellable`，仍要读目标方法体判断。
- Fabric 文档是教程文本，签名冲突时以 `minecraft-dev` 的源码与 `build` 为准。
