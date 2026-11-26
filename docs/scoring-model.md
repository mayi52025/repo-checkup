# 接入就绪度评分模型 v1.0

> 本文档定义"接入体检"报告的量化标准。所有检测项、扣分权重、置信度分级与误报治理策略均在 `ScanEngine` 与 `rule` 包中按此实现，评分逻辑有对应的单元测试。

## 1. 设计原则

- **可解释**：每个扣分点都对应一条可定位的证据（文件:行号），拒绝"黑盒打分"。
- **有封顶**：任何单一检测项的扣分都有上限，避免一个含 20 个 `.bat` 的大仓库被直接扣成 0 分而失真。
- **有否决**：高置信密钥泄露属一票否决项，直接置顶告警并压低等级——安全风险不应该被"平均分"稀释。
- **可扩展**：规则即插件，新增检测项只需注册一条 `Rule` 实现，不动引擎主流程。

## 2. 总分构成（0–100）

| 维度 | 满分 | 检测项 | 扣分规则 | 扣分封顶 |
|---|---|---|---|---|
| 上手完备性 | 40 | README | 缺失 -15；存在但正文少于 200 字符 -7 | 15 |
| | | 依赖清单 | 找不到任何依赖清单文件 -15 | 15 |
| | | 启动方式 | 找不到任何启动入口 -10 | 10 |
| 安全风险 | 40 | 疑似密钥 | 高置信 -15/条；中置信 -8/条 | 25 |
| | | .env 提交 | `.env`（非 `.env.example`）被提交 -10 | 10 |
| | | 私钥/证书文件 | `.pem` / `id_rsa` / `.p12` 等 -5 | 5 |
| 跨平台兼容性 | 20 | Windows 脚本 | `.bat`/`.cmd`/`.ps1`/`.vbs` 每个 -2 | 10 |
| | | 硬编码路径 | 源码中 -3/条，文档中 -1/条（降权） | 10 |

加分项（总分封顶 100）：存在 `.env.example` +2；存在 `LICENSE` +2；存在 CI 配置（`.github/workflows`、`.gitlab-ci.yml`）+1。

## 3. 一票否决

出现任意一条**高置信**密钥命中（`sk-` 真实格式 / `AKID` / AWS AKIA / GitHub PAT / 私钥块等）即触发否决：

- 总分上限压至 40，等级直接判 **D**；
- 报告顶部显示红色告警：**检测到疑似真实密钥，建议暂缓接入并立即轮换泄露凭据**。

理由：对 ToB 接入场景而言，密钥泄露的处置优先级高于一切"体验类"缺陷，评分必须体现这一点。

## 4. 等级映射

| 等级 | 分数 | 接入建议 |
|---|---|---|
| A | 85–100 | 可直接接入 |
| B | 70–84 | 小幅整改后接入 |
| C | 50–69 | 需重点整改，建议人工复核 |
| D | <50 或触发否决 | 建议暂不接入 |

## 5. 检测规则明细

### R1 完备性（存在性检查，零误报）

- **README**：`README.md` / `README.rst` / `README.txt` 任一（大小写不敏感）。
- **依赖清单**（任一即可）：`package.json`、`requirements.txt`、`pyproject.toml`、`Pipfile`、`pom.xml`、`build.gradle(.kts)`、`go.mod`、`Cargo.toml`、`Gemfile`、`composer.json`、`*.csproj`。
- **启动入口**（任一即可）：`package.json` 的 `scripts.start`、`Dockerfile`、`docker-compose*.yml`、`Makefile`、`manage.py`、`mvnw`/`gradlew`、`src/main/**/*Application.java`、`main.py`、`app.py`。

### R2 Windows 脚本（扩展名匹配，零误报）

`.bat` / `.cmd` / `.ps1` / `.vbs`，逐个列出文件路径。
风险文案：若接入目标为 Linux 环境，需评估是否移植等效启动/运维脚本。

**排除项**（真实仓库基准测试后引入）：`mvnw.cmd` / `gradlew.bat` 为构建工具标准包装脚本（对应 `mvnw` / `gradlew` 的 Windows 版本，几乎每个 Java 仓库都自带），不属于跨平台风险，不产生命中。

### R3 硬编码路径

匹配模式：

- Windows 盘符路径：`C:\...`、`D:\...`（含正斜杠变体 `C:/`）；
- 用户目录路径：`/Users/<name>/...`、`/home/<name>/...`、`/root/...`、`~/...`。

**误报治理**（按顺序生效，这是本工具与其他"裸正则"扫描器的核心差异）：

1. 跳过目录黑名单：`node_modules`、`.git`、`target`、`dist`、`build`、`vendor`、`.idea` 等；
2. 跳过二进制与超大文件：扩展名黑名单、单文件 >512KB、仓库文件数 >8000 截断并提示；
3. 先剥离 `https?://` 与 `//host` 形式的 URL，再匹配路径，避免把网址当路径；
4. shebang 行（`#!/usr/bin/env`）与系统目录（`/usr`、`/bin`、`/sbin`、`/lib`）加入白名单；
5. **工具包装脚本白名单**：`mvnw` / `mvnw.cmd` / `gradlew` / `gradlew.bat` 整文件跳过（其中 `~/.m2`、`~/.gradle` 是构建工具标准行为）；
6. **盘符前置字符约束**：盘符前一位不能是字母/数字/点——`redirect:/owners` 的尾字母 `t:`、`jdbc:postgresql://` 的尾字母 `l:`、`./conf.d:` 的尾字母 `d:` 均被排除（真实仓库 spring-petclinic 回归发现的 20+ 条误报由此消除）；
7. **盘符路径分段校验**：匹配结果须包含 ≥2 个路径段，或单段长度 ≥4——排除 `\d\n`、`\w\n` 这类正则转义片段；
8. 位置降权：README / docs 目录命中 → `info` 级（文档示例属正常情况）；`src/`、应用源码目录命中 → 默认级别；
9. 单文件命中封顶 5 条、单仓库证据封顶 200 条，防止刷屏。

### R4 敏感信息

| 规则 ID | 模式（示意） | 置信度 |
|---|---|---|
| SEC-SK | `sk-[A-Za-z0-9]{20,}`（OpenAI / DeepSeek 风格） | high |
| SEC-AWS | `AKIA[0-9A-Z]{16}` | high |
| SEC-ALI | `LTAI[A-Za-z0-9]{12,}`、`AKID[A-Za-z0-9]{16,}` | high |
| SEC-GH | `ghp_/gho_/ghu_/ghs_` + 36 位、`github_pat_...` | high |
| SEC-KEYBLOCK | `-----BEGIN ... PRIVATE KEY-----` | high |
| SEC-SLACK | `xox[baprs]-...` | high |
| SEC-GOOGLE | `AIza[0-9A-Za-z\-_]{35}` | high |
| SEC-BEARER | `Bearer ` + 24 位以上 token | medium |
| SEC-GENERIC | `(api_key|secret|token|password)\s*[:=]\s*"..."` | low |
| SEC-ENVFILE | `.env` 被提交（`.env.example` 不算） | high |
| SEC-KEYFILE | `.pem`、`id_rsa*`、`.p12`、`.pfx`、`credentials.json`、`service-account*.json` | high |

**辅助校验与降级**：

- 对 `SEC-GENERIC` 类命中做 **长度 + 香农熵（>3.5）双重校验**，纯单词/示例值直接排除；
- 占位符排除：`your-api-key`、`${VAR}`、`%s`、`changeme`、`xxx`、`<...>`、`process.env` 引用等；
- 位置调整：README/docs 中命中 → 置信度降一级（文档示例常见）；tests/fixtures 中命中 → 置信度降一级。

### 脱敏

所有密钥证据展示时只保留前 4 后 4 字符：`sk-ab****wxyz`。完整匹配值不落盘、不回传前端——工具自身不能成为泄密源。

## 6. 报告结构（JSON，按 仓库 + commitSHA 归档）

```json
{
  "repoUrl": "https://github.com/org/repo",
  "branch": "HEAD",
  "commitSha": "9f3c...",
  "scannedAt": "2026-11-26T10:00:00+08:00",
  "score": {
    "total": 72,
    "grade": "B",
    "veto": false,
    "dimensions": [
      { "key": "completeness", "name": "上手完备性", "score": 35, "max": 40 },
      { "key": "security", "name": "安全风险", "score": 25, "max": 40 },
      { "key": "portability", "name": "跨平台兼容性", "score": 12, "max": 20 }
    ]
  },
  "findings": [
    {
      "ruleId": "SEC-SK",
      "category": "secret",
      "severity": "high",
      "confidence": "high",
      "file": "src/main/resources/application.yml",
      "line": 12,
      "maskedSnippet": "sk-ab****wxyz",
      "suggestion": "移除硬编码密钥，改用环境变量或密钥管理服务，并轮换已泄露凭据"
    }
  ],
  "stats": { "filesScanned": 341, "durationMs": 8213 },
  "aiAdvice": { "enabled": true, "provider": "ollama", "text": "..." }
}
```

## 7. 量化验证计划

- **回归基准**：构造 fixture 仓库（含已知数量与位置的风险项），手工核算预期分数，单元测试断言；
- **真实仓库抽样**：选取 3–5 个知名开源仓库（如规范项目的 spring-petclinic）跑分，核对误报率与耗时；
- **指标**：单仓库（<50MB）扫描 P50 耗时 < 30s；文档类命中全部降权为 info，不影响等级判定。
