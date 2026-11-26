# Repo Checkup · Git 仓库接入体检工具

输入一个公开 Git 仓库地址，30 秒内产出**接入就绪度评分（0-100）**、**风险清单**与**整改建议**，帮助平台接入评审人员在动手 clone/试跑之前，先对仓库的"可接入性"做出量化判断。

## 解决什么问题

ToB 平台接入第三方仓库时，评审人员普遍面临三个痛点：

1. **不知道该不该接**：仓库是否完备、是否有安全风险、能否在 Linux 环境跑起来，全靠人工逐个打开看；
2. **密钥泄露不可见**：第三方仓库里硬编码的 API Key / 私钥一旦被接入流程复制分发，就是安全事故；
3. **跨平台陷阱**：仓库只提供 `.bat` 启动脚本、源码里写死 `D:\` 绝对路径，接入工程师在 Linux 服务器上处处碰壁。

本工具把这三个判断自动化为一次体检，全部检测**只依赖系统 git + 浅克隆**，零 GitHub API 调用，从架构层面规避了 API 限流问题。

## 功能一览

| 维度 | 满分 | 检测内容 |
|---|---|---|
| 上手完备性 | 40 | README 质量、依赖清单、启动入口（Dockerfile/Makefile/mvnw/package.json scripts.start…） |
| 安全风险 | 40 | 11 类密钥签名（OpenAI/AWS/阿里云/GitHub/私钥块/Slack/Google…）、`.env` 误提交、私钥证书文件 |
| 跨平台兼容性 | 20 | Windows 脚本（`.bat/.cmd/.ps1/.vbs`）、硬编码绝对路径 |

- **一票否决**：命中高置信真实密钥 → 总分压至 40、等级直接 D，报告顶部红色告警；
- **误报治理**：这是本项目与其他"裸正则"扫描器的核心差异，详见 [docs/scoring-model.md](docs/scoring-model.md)——包括 URL 剥离、盘符前置字符约束（`redirect:/` 不再误判为 `t:/` 盘符）、熵校验、占位符排除、构建工具包装脚本白名单、文档位置降权；
- **脱敏展示**：密钥证据只保留前 4 后 4 字符（`sk-p****c0Sa`），完整值不落盘、不回传前端，工具自身不成为泄密源；
- **AI 整改建议**（可选）：将结构化报告交给本地大模型，输出 ToB 视角的整改清单与工作量估计，见 [AI_USAGE.md](AI_USAGE.md)；
- **报告归档**：每次体检结果按 `仓库名-commitSHA-时间戳.json` 落盘 `data/reports/`，可追溯。

## 架构

```
Web 前端（单页，零依赖）
        │  POST /api/scan { repoUrl }        GET /api/scan/{taskId} 轮询
        ▼
ScanController ──► ScanTaskService（异步编排：克隆 → 扫描 → 评分 → AI → 归档）
        │                                        │
        │                                        ├─► GitService（系统 git 浅克隆 --depth 1，URL 白名单校验，超时控制）
        │                                        ├─► ScanEngine（文件遍历 + 可插拔规则引擎）
        │                                        │        ├─ CompletenessChecker（完备性，存在性检查零误报）
        │                                        │        ├─ SecretRule（密钥签名 + 误报治理 + 脱敏）
        │                                        │        ├─ HardcodedPathRule（盘符/用户目录路径）
        │                                        │        └─ WindowsScriptRule（Windows 脚本）
        │                                        ├─► ScoreCalculator（分维度扣分封顶 + 加分项 + 一票否决）
        │                                        └─► AiAdvisor（可选，失败不阻断主流程）
        ▼
  data/reports/*.json（按 仓库+commit 归档）
```

- **为什么不用 GitHub API / JGit**：GitHub API 有 60 次/小时的匿名限流，JGit 引入额外依赖且对浅克隆支持一般。系统 git 的 `--depth 1` 单次网络传输只拉最新提交，中等仓库（<50MB）克隆 3-10s，全程无第三方 API 依赖；
- **为什么是规则引擎而非大模型**：密钥/路径/脚本检测是确定性任务，规则可解释、可单测、毫秒级完成；大模型用于"看懂报告给出建议"这一归纳型任务，各司其职。

## 快速开始

```bash
# 环境：JDK 21+、系统 git、Maven 3.9+
mvn package -DskipTests
java -jar out/repo-checkup-1.0.0.jar
# 打开 http://localhost:8080
```

Web 页面输入仓库地址即可体检，也支持 `https://github.com/owner/repo#dev` 片段指定分支。

### API

| 方法 | 路径 | 说明 |
|---|---|---|
| POST | `/api/scan` | 提交体检任务，body：`{"repoUrl": "https://github.com/owner/repo"}`，立即返回 taskId |
| GET | `/api/scan/{taskId}` | 查询任务状态；`DONE` 时返回完整报告 JSON |
| GET | `/api/tasks` | 最近任务列表 |

报告示例（节选）：

```json
{
  "repoUrl": "https://github.com/spring-projects/spring-petclinic",
  "score": { "total": 100, "grade": "A", "veto": false,
    "dimensions": [
      { "key": "completeness", "name": "上手完备性", "score": 40, "max": 40 },
      { "key": "security", "name": "安全风险", "score": 40, "max": 40 },
      { "key": "portability", "name": "跨平台兼容性", "score": 20, "max": 20 } ] },
  "stats": { "filesScanned": 123, "truncated": false, "durationMs": 460 }
}
```

## 量化验证

- **单元测试**：40 个用例覆盖评分模型、URL 安全校验、四类检测规则的正例/误报样本；
- **真实仓库基准**：spring-petclinic（123 个文件）扫描 0.46s，评分 100/A，零误报；
- **误报回归**：基准仓库曾暴露 26 条误报（`redirect:/`、`jdbc://` 尾字母误判盘符、正则转义片段等），全部通过规则治理消除并固化为回归测试；
- **安全语义**：非法 URL（非白名单 host、内嵌凭据、命令注入片段）在入口被拒，单测覆盖 9 类攻击样本。

评分模型全量定义（扣分权重、封顶、否决规则）见 [docs/scoring-model.md](docs/scoring-model.md)。

## 更新跟踪设计（题目问答）

若被体检的仓库后续有代码更新，工具如何发现并报告？设计说明如下（v1.1 规划，完整测算见 [docs/incremental-update.md](docs/incremental-update.md)）：

- **如何检测更新**：体检前先用 `git ls-remote <url> HEAD` 做一次秒级探测拿最新 commit SHA，与本地缓存比对；SHA 变了才触发重新扫描，没变直接返回缓存报告并标记 `"cached": true`。
- **如何避免全量重算**：两层。第一层按 `commit SHA + 规则版本` 双键复用历史报告（报告落盘文件名已含 SHA），同 commit 复检从 20–40s 降到 <1s；第二层对首次克隆过的仓库在本地保留裸仓库，后续只做 `git fetch --depth 1` 增量拉取，网络传输从全量降到仅新对象。
- **报告如何标记基于哪个 commit**：报告 JSON 顶层已有 `commitSha` 字段（v1.0 已实现），归档文件名也含 SHA 前 8 位，任何一份历史报告都能精确追溯到当时的代码版本。
- **如何处理失败或限流**：本工具全链路只依赖系统 git 与 GitHub 的 git 协议端点，不调用 GitHub REST API，因此**不存在 API 限流问题**；`ls-remote`/克隆失败或超时（默认 120s 可配置）时任务直接进入 FAILED 并给出可读的错误原因（仓库不存在/分支不存在/网络超时），不会产出残缺报告；缓存命中前的探测失败则降级走全量流程。

## 项目结构

```
src/main/java/com/repocheckup/
├── controller/   ScanController（REST 接口）
├── service/      ScanTaskService（编排）/ GitService / ScanEngine / ScoreCalculator / AiAdvisor
│   └── rule/     Rule 接口 + 四条检测规则（可插拔，新增规则只需注册一个 Bean）
├── model/        RepoReport / ScoreResult / Finding / ScanTask 等不可变模型（record）
├── config/       ScanProperties / AiProperties
└── exception/    ScanException + 全局异常处理
src/main/resources/static/index.html   单文件前端（评分环/维度条/风险筛选/任务轮询）
```
